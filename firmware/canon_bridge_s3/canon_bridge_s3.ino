#include <Arduino.h>
#include <WiFi.h>
#include <Preferences.h>
#include <ArduinoJson.h>

#include "config.h"
#include "bridge_protocol.h"
#include "usb_printer_host.h"
#include "ws_client.h"

namespace {

Preferences prefs;
UsbPrinterHost printerHost;
BridgeWsClient wsClient;

struct BridgeConfig {
    String wifiSsid;
    String wifiPass;
    String wsUrl;
    String deviceId;
    String deviceToken;
    bool tlsInsecure;
} cfg;

// Control receive buffer (binary chunks go zero-copy straight into USB URB DMA buffers)
constexpr size_t WS_CTRL_BUF_SIZE = 1024;
uint8_t wsCtrlBuf[WS_CTRL_BUF_SIZE + 1];

// Active job state
bool jobActive = false;
bool pendingJobEnd = false;
String activeJobId;
uint32_t nextQueueSeq = 0;
uint32_t jobBytesReceived = 0;

// Timing & status flags
volatile bool pendingStatusUpdate = false;
int lastPortStatus = -1;
uint32_t lastPortPollMs = 0;
uint32_t lastWifiAttemptMs = 0;
uint32_t lastWsAttemptMs = 0;
uint32_t lastPingMs = 0;
uint32_t lastServerActivityMs = 0;
uint32_t lastLedMs = 0;
bool ledState = false;
String serialLine;

void loadConfig() {
    prefs.begin("canon_bridge", false);
    cfg.wifiSsid = prefs.getString("wifi_ssid", DEFAULT_WIFI_SSID);
    cfg.wifiPass = prefs.getString("wifi_pass", DEFAULT_WIFI_PASS);
    cfg.wsUrl = prefs.getString("ws_url", DEFAULT_WS_URL);
    cfg.deviceId = prefs.getString("device_id", DEFAULT_DEVICE_ID);
    cfg.deviceToken = prefs.getString("dev_token", DEFAULT_DEVICE_TOKEN);
    cfg.tlsInsecure = prefs.getBool("tls_insec", DEFAULT_TLS_INSECURE);
}

void onPrinterStatusChange(bool connected, const String &vidPid, const String &ieee1284, void *ctx) {
    (void)ctx;
    Serial.printf("[BRIDGE] Printer status changed: connected=%s vid_pid=%s id=%s\n",
                  connected ? "true" : "false", vidPid.c_str(), ieee1284.c_str());
    lastPortStatus = -1;
    pendingStatusUpdate = true;
    if (!connected && jobActive) {
        jobActive = false;
        pendingJobEnd = false;
        activeJobId = "";
    }
}

void onBulkOutDone(uint32_t seq, uint32_t bytesSent, bool ok, const char *errDetail, void *ctx) {
    (void)ctx;
    if (!jobActive || !wsClient.isConnected()) return;
    if (!ok) {
        wsClient.sendText(buildErrorJson("usb_write_failed", errDetail ? errDetail : "USB Bulk OUT failed", activeJobId));
        jobActive = false;
        pendingJobEnd = false;
        activeJobId = "";
        return;
    }
    jobBytesReceived += bytesSent;
    wsClient.sendText(buildAckJson(activeJobId, seq));
}

void updateStatusLed() {
    uint32_t now = millis();
    uint32_t intervalMs = 800;
    if (jobActive) {
        intervalMs = 80;
    } else if (wsClient.isConnected() && printerHost.isConnected()) {
        digitalWrite(SHRIKE_MCU_LED_PIN, HIGH);
        return;
    } else if (wsClient.isConnected()) {
        intervalMs = 400;
    }
    if (now - lastLedMs >= intervalMs) {
        lastLedMs = now;
        ledState = !ledState;
        digitalWrite(SHRIKE_MCU_LED_PIN, ledState ? HIGH : LOW);
    }
}

void sendCurrentStatus() {
    if (!wsClient.isConnected()) return;
    if (printerHost.isConnected() && lastPortStatus < 0) {
        uint8_t st = 0;
        if (printerHost.getPortStatus(&st)) {
            lastPortStatus = static_cast<int>(st);
        }
    }
    String msg = buildStatusJson(printerHost.isConnected(), printerHost.vidPid(),
                                 printerHost.ieee1284Id(), lastPortStatus, printerHost.usbDebug());
    wsClient.sendText(msg);
    pendingStatusUpdate = false;
}

bool wifiConnecting = false;

void onWiFiEvent(WiFiEvent_t event, WiFiEventInfo_t info) {
    if (event == ARDUINO_EVENT_WIFI_STA_GOT_IP) {
        wifiConnecting = false;
        Serial.printf("[WIFI] Connected! IP=%s RSSI=%d dBm\n",
                      WiFi.localIP().toString().c_str(), WiFi.RSSI());
    } else if (event == ARDUINO_EVENT_WIFI_STA_DISCONNECTED) {
        wifiConnecting = false;
        Serial.printf("[WIFI] Disconnected reason=%d\n",
                      static_cast<int>(info.wifi_sta_disconnected.reason));
    }
}

void ensureWifiConnected() {
    if (cfg.wifiSsid.length() == 0) return;
    if (WiFi.status() == WL_CONNECTED) {
        wifiConnecting = false;
        return;
    }

    uint32_t now = millis();
    if (wifiConnecting && (now - lastWifiAttemptMs < 20000)) {
        return;
    }
    if (lastWifiAttemptMs == 0 || now - lastWifiAttemptMs >= 20000) {
        lastWifiAttemptMs = now;
        wifiConnecting = true;
        Serial.printf("[WIFI] Connecting to %s...\n", cfg.wifiSsid.c_str());
        WiFi.disconnect(false, false);
        WiFi.mode(WIFI_STA);
        WiFi.setSleep(false);  // Disable modem sleep for low-latency WebSocket ACKs
        WiFi.setAutoReconnect(true);
        WiFi.begin(cfg.wifiSsid.c_str(), cfg.wifiPass.c_str());
    }
}

void ensureWsConnected() {
    if (WiFi.status() != WL_CONNECTED) return;
    if (cfg.wsUrl.length() == 0) return;

    if (wsClient.isConnected()) {
        uint32_t now = millis();
        if (now - lastServerActivityMs > BRIDGE_PONG_TIMEOUT_MS) {
            Serial.println("[WS] Keepalive timeout; reconnecting");
            wsClient.disconnect();
            return;
        }
        if (now - lastPingMs > BRIDGE_PING_INTERVAL_MS) {
            lastPingMs = now;
            wsClient.sendText(buildPingJson());
        }
        return;
    }

    uint32_t now = millis();
    if (lastWsAttemptMs != 0 && now - lastWsAttemptMs < 5000) return;
    lastWsAttemptMs = now;

    if (wsClient.connect(cfg.wsUrl, cfg.tlsInsecure)) {
        lastServerActivityMs = millis();
        lastPingMs = millis();
        wsClient.sendText(buildHelloJson(cfg.deviceId, cfg.deviceToken, BRIDGE_FW_VERSION));
        sendCurrentStatus();
    }
}

void handleControlJson(const char *jsonText, size_t len) {
    StaticJsonDocument<512> doc;
    DeserializationError err = deserializeJson(doc, jsonText, len);
    if (err) {
        Serial.printf("[WS] Invalid JSON control message: %s\n", err.c_str());
        return;
    }

    const char *type = doc["type"] | "";
    if (strcmp(type, "ping") == 0) {
        wsClient.sendText(buildPongJson());
        return;
    }
    if (strcmp(type, "pong") == 0 || strcmp(type, "hello_ack") == 0) {
        return;
    }

    if (strcmp(type, "job_start") == 0) {
        const char *jid = doc["job_id"] | "";
        if (!printerHost.isConnected()) {
            wsClient.sendText(buildErrorJson("printer_disconnected", "USB printer is not connected", jid));
            return;
        }
        activeJobId = String(jid);
        nextQueueSeq = doc["seq_start"] | 0;
        jobBytesReceived = 0;
        pendingJobEnd = false;
        jobActive = true;
        Serial.printf("[JOB] Started job=%s\n", activeJobId.c_str());
        return;
    }

    if (strcmp(type, "job_end") == 0) {
        const char *jid = doc["job_id"] | "";
        if (jobActive && activeJobId == jid) {
            pendingJobEnd = true;
        }
        return;
    }

    if (strcmp(type, "control") == 0) {
        const char *action = doc["action"] | "";
        if (strcmp(action, "soft_reset") == 0) {
            bool ok = printerHost.softReset();
            if (!ok) {
                wsClient.sendText(buildErrorJson("soft_reset_failed", "Printer SOFT_RESET control transfer failed", activeJobId));
            }
            jobActive = false;
            pendingJobEnd = false;
            activeJobId = "";
        } else if (strcmp(action, "status") == 0) {
            sendCurrentStatus();
        }
        return;
    }

    if (strcmp(type, "error") == 0) {
        const char *code = doc["code"] | "server_error";
        const char *detail = doc["detail"] | "";
        Serial.printf("[WS] Server error: %s (%s)\n", code, detail);
        jobActive = false;
        pendingJobEnd = false;
        activeJobId = "";
    }
}

uint8_t *allocUsbBinaryBuffer(size_t totalNeeded, int *slotOut, size_t *capOut, void *ctx) {
    (void)ctx;
    if (totalNeeded > BRIDGE_MAX_CHUNK_BYTES) {
        return nullptr;
    }
    uint32_t waitStart = millis();
    while (true) {
        printerHost.poll();
        if (!printerHost.isConnected()) {
            return nullptr;
        }
        uint8_t *buf = nullptr;
        size_t cap = 0;
        int slot = printerHost.acquireOutSlot(&buf, &cap);
        if (slot >= 0 && cap >= totalNeeded) {
            *slotOut = slot;
            *capOut = cap;
            return buf;
        }
        if (slot >= 0) {
            printerHost.abortOutSlot(slot);
            return nullptr;
        }
        if (millis() - waitStart > BRIDGE_USB_WRITE_TIMEOUT_MS) {
            return nullptr;
        }
        delay(1);
    }
}

void handleZeroCopyBinarySlot(int binSlot, size_t len) {
    if (!jobActive) {
        printerHost.abortOutSlot(binSlot);
        wsClient.sendText(buildErrorJson("no_active_job", "Received binary chunk with no active job"));
        return;
    }
    if (!printerHost.isConnected()) {
        printerHost.abortOutSlot(binSlot);
        wsClient.sendText(buildErrorJson("printer_disconnected", "Printer disconnected mid-job", activeJobId));
        jobActive = false;
        pendingJobEnd = false;
        activeJobId = "";
        return;
    }
    if (!printerHost.submitOutSlot(binSlot, len, nextQueueSeq)) {
        wsClient.sendText(buildErrorJson("usb_write_failed", "USB Bulk OUT async submit failed", activeJobId));
        jobActive = false;
        pendingJobEnd = false;
        activeJobId = "";
        return;
    }
    nextQueueSeq++;
}

void relayPrinterResponses() {
    uint8_t inBuf[512];
    size_t got = printerHost.readBulkIn(inBuf, sizeof(inBuf));
    while (got > 0) {
        if (wsClient.isConnected()) {
            wsClient.sendBinary(inBuf, got);
        } else {
            Serial.printf("[USB-IN] (%u bytes): %.*s\n", (unsigned)got, (int)got, reinterpret_cast<const char *>(inBuf));
        }
        got = printerHost.readBulkIn(inBuf, sizeof(inBuf));
    }
}

void printHelp() {
    Serial.println("\n=== Canon G2770 Shrike-Fi Bridge CLI ===");
    Serial.println("Commands (over J2 UART 115200 baud):");
    Serial.println("  status                  - Show WiFi, WS, and USB printer status");
    Serial.println("  usb_info                - Dump enumerated USB descriptors and IEEE-1284 ID");
    Serial.println("  port_status             - Query USB printer GET_PORT_STATUS (0xA1 0x01)");
    Serial.println("  reset_printer           - Send USB printer SOFT_RESET (0x21 0x02)");
    Serial.println("  raw_hex <hex_bytes>     - Send raw hex bytes to Bulk OUT (Phase 3 bench test)");
    Serial.println("  wifi <ssid> <pass>      - Save WiFi credentials to NVS");
    Serial.println("  scan                    - Scan nearby 2.4 GHz WiFi networks");
    Serial.println("  server <ws_or_wss_url>  - Save WebSocket server URL to NVS");
    Serial.println("  auth <dev_id> <token>   - Save device_id and token to NVS");
    Serial.println("  tls <verify|insecure>   - Set TLS certificate verification mode");
    Serial.println("  reboot                  - Restart ESP32-S3");
}

void handleSerialCommand(const String &cmdLine) {
    String line = cmdLine;
    line.trim();
    if (line.length() == 0) return;

    int sp1 = line.indexOf(' ');
    String cmd = (sp1 < 0) ? line : line.substring(0, sp1);
    String rest = (sp1 < 0) ? "" : line.substring(sp1 + 1);
    rest.trim();

    if (cmd == "help") {
        printHelp();
    } else if (cmd == "status") {
        Serial.printf("FW: %s\n", BRIDGE_FW_VERSION);
        Serial.printf("WiFi SSID: %s (%s IP=%s)\n",
                      cfg.wifiSsid.c_str(),
                      WiFi.status() == WL_CONNECTED ? "CONNECTED" : "DISCONNECTED",
                      WiFi.localIP().toString().c_str());
        Serial.printf("Server URL: %s (tls_insecure=%s, connected=%s)\n",
                      cfg.wsUrl.c_str(),
                      cfg.tlsInsecure ? "true" : "false",
                      wsClient.isConnected() ? "true" : "false");
        Serial.printf("Device ID: %s\n", cfg.deviceId.c_str());
        Serial.printf("Printer: %s vid_pid=%s\n",
                      printerHost.isConnected() ? "CONNECTED" : "DISCONNECTED",
                      printerHost.vidPid().c_str());
        if (printerHost.ieee1284Id().length() > 0) {
            Serial.printf("IEEE-1284: %s\n", printerHost.ieee1284Id().c_str());
        }
    } else if (cmd == "usb_info") {
        if (!printerHost.isConnected()) {
            Serial.println("[USB] No printer connected on J1");
        } else {
            Serial.print(printerHost.descriptorSummary());
            Serial.printf("IEEE-1284: %s\n", printerHost.ieee1284Id().c_str());
        }
    } else if (cmd == "port_status") {
        uint8_t st = 0;
        if (printerHost.getPortStatus(&st)) {
            Serial.printf("[USB] GET_PORT_STATUS=0x%02x (paper_empty=%d selected=%d no_error=%d)\n",
                          st, (st >> 5) & 1, (st >> 4) & 1, (st >> 3) & 1);
        } else {
            Serial.println("[USB] GET_PORT_STATUS failed");
        }
    } else if (cmd == "reset_printer") {
        printerHost.softReset();
    } else if (cmd == "raw_hex") {
        if (!printerHost.isConnected()) {
            Serial.println("[USB] Printer not connected");
            return;
        }
        uint8_t buf[512];
        size_t len = 0;
        for (size_t i = 0; i + 1 < rest.length() && len < sizeof(buf);) {
            if (rest[i] == ' ') { i++; continue; }
            char hexPair[3] = { rest[i], rest[i + 1], '\0' };
            buf[len++] = static_cast<uint8_t>(strtoul(hexPair, nullptr, 16));
            i += 2;
        }
        bool ok = printerHost.writeBulkOut(buf, len);
        Serial.printf("[USB] Sent %u raw bytes -> %s\n", (unsigned)len, ok ? "OK" : "FAIL");
    } else if (cmd == "scan") {
        Serial.println("[WIFI] Scanning 2.4 GHz networks...");
        WiFi.mode(WIFI_STA);
        WiFi.disconnect(false, false);
        wifiConnecting = false;
        int n = WiFi.scanNetworks(false, false);
        for (int i = 0; i < n; i++) {
            Serial.printf("  #%d: '%s' rssi=%d ch=%d enc=%d\n",
                          i + 1, WiFi.SSID(i).c_str(), WiFi.RSSI(i),
                          WiFi.channel(i), WiFi.encryptionType(i));
        }
        if (n <= 0) Serial.println("  (no 2.4 GHz networks found)");
        lastWifiAttemptMs = 0;
    } else if (cmd == "wifi") {
        int sp2 = rest.indexOf(' ');
        if (sp2 < 0) {
            Serial.println("Usage: wifi <ssid> <password>");
            return;
        }
        cfg.wifiSsid = rest.substring(0, sp2);
        cfg.wifiPass = rest.substring(sp2 + 1);
        prefs.putString("wifi_ssid", cfg.wifiSsid);
        prefs.putString("wifi_pass", cfg.wifiPass);
        Serial.printf("Saved WiFi SSID=%s. Reconnecting...\n", cfg.wifiSsid.c_str());
        WiFi.disconnect(false, false);
        wifiConnecting = false;
        lastWifiAttemptMs = 0;
    } else if (cmd == "server") {
        if (rest.length() == 0) {
            Serial.println("Usage: server <ws://... or wss://...>");
            return;
        }
        cfg.wsUrl = rest;
        prefs.putString("ws_url", cfg.wsUrl);
        Serial.printf("Saved server URL=%s. Reconnecting...\n", cfg.wsUrl.c_str());
        wsClient.disconnect();
        lastWsAttemptMs = 0;
    } else if (cmd == "auth") {
        int sp2 = rest.indexOf(' ');
        if (sp2 < 0) {
            Serial.println("Usage: auth <device_id> <token>");
            return;
        }
        cfg.deviceId = rest.substring(0, sp2);
        cfg.deviceToken = rest.substring(sp2 + 1);
        prefs.putString("device_id", cfg.deviceId);
        prefs.putString("dev_token", cfg.deviceToken);
        Serial.printf("Saved device_id=%s\n", cfg.deviceId.c_str());
        wsClient.disconnect();
        lastWsAttemptMs = 0;
    } else if (cmd == "tls") {
        if (rest == "insecure") {
            cfg.tlsInsecure = true;
            prefs.putBool("tls_insec", true);
            Serial.println("TLS verification disabled (development only)");
        } else if (rest == "verify") {
            cfg.tlsInsecure = false;
            prefs.putBool("tls_insec", false);
            Serial.println("TLS verification enabled (built-in CA bundle)");
        } else {
            Serial.println("Usage: tls <verify|insecure>");
        }
        wsClient.disconnect();
        lastWsAttemptMs = 0;
    } else if (cmd == "reboot") {
        Serial.println("Rebooting...");
        delay(100);
        ESP.restart();
    } else {
        Serial.printf("Unknown command: %s (type 'help')\n", cmd.c_str());
    }
}

void pollSerialCli() {
    while (Serial.available()) {
        char c = static_cast<char>(Serial.read());
        if (c == '\r' || c == '\n') {
            if (serialLine.length() > 0) {
                handleSerialCommand(serialLine);
                serialLine = "";
            }
        } else if (serialLine.length() < 512) {
            serialLine += c;
        }
    }
}

}  // namespace

void setup() {
    pinMode(SHRIKE_MCU_LED_PIN, OUTPUT);
    digitalWrite(SHRIKE_MCU_LED_PIN, LOW);

    Serial.begin(115200);
    delay(300);
    Serial.println("\n[BOOT] Canon G2770 WiFi Print Bridge starting...");

    loadConfig();
    WiFi.onEvent(onWiFiEvent);
    printerHost.begin(onPrinterStatusChange, onBulkOutDone, nullptr);
    printHelp();
}

void loop() {
    bool didWork = false;
    printerHost.poll();
    pollSerialCli();
    ensureWifiConnected();
    ensureWsConnected();

    if (!jobActive && printerHost.isConnected() && wsClient.isConnected()) {
        uint32_t now = millis();
        if (now - lastPortPollMs >= BRIDGE_PORT_STATUS_POLL_MS) {
            lastPortPollMs = now;
            uint8_t st = 0;
            if (printerHost.getPortStatus(&st) && static_cast<int>(st) != lastPortStatus) {
                lastPortStatus = static_cast<int>(st);
                pendingStatusUpdate = true;
            }
        }
    }

    if (pendingStatusUpdate && wsClient.isConnected()) {
        sendCurrentStatus();
        didWork = true;
    }

    if (wsClient.isConnected()) {
        for (int i = 0; i < 8; i++) {
            size_t frameLen = 0;
            int binSlot = -1;
            BridgeWsClient::FrameType ftype = wsClient.pollFrame(
                wsCtrlBuf, WS_CTRL_BUF_SIZE, &frameLen,
                allocUsbBinaryBuffer, nullptr, &binSlot);
            if (ftype != BridgeWsClient::FRAME_BINARY && binSlot >= 0) {
                printerHost.abortOutSlot(binSlot);
            }
            if (ftype == BridgeWsClient::FRAME_NONE) {
                break;
            }
            didWork = true;
            lastServerActivityMs = millis();
            if (ftype == BridgeWsClient::FRAME_TEXT) {
                wsCtrlBuf[frameLen] = '\0';
                handleControlJson(reinterpret_cast<const char *>(wsCtrlBuf), frameLen);
            } else if (ftype == BridgeWsClient::FRAME_BINARY) {
                handleZeroCopyBinarySlot(binSlot, frameLen);
                printerHost.poll();  // Drain any completed URBs immediately
            } else if (ftype == BridgeWsClient::FRAME_CLOSED || ftype == BridgeWsClient::FRAME_ERROR) {
                Serial.println("[WS] Disconnected by peer or error");
                jobActive = false;
                pendingJobEnd = false;
                activeJobId = "";
                break;
            }
        }
    }

    if (jobActive && pendingJobEnd && printerHost.pendingOutCount() == 0) {
        Serial.printf("[JOB] Completed job=%s bytes=%lu\n",
                      activeJobId.c_str(), (unsigned long)jobBytesReceived);
        if (wsClient.isConnected()) {
            wsClient.sendText(buildJobDoneJson(activeJobId, jobBytesReceived));
        }
        jobActive = false;
        pendingJobEnd = false;
        activeJobId = "";
        didWork = true;
    }

    relayPrinterResponses();
    updateStatusLed();
    if (!didWork) {
        delay(1);
    }
}
