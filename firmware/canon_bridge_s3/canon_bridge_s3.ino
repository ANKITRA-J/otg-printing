#include <Arduino.h>
#include <WiFi.h>
#include <WebServer.h>
#include <ESPmDNS.h>
#include <Preferences.h>
#include <ArduinoJson.h>
#include <lwip/sockets.h>
#include "miniz.h"

#include "config.h"
#include "bridge_protocol.h"
#include "usb_printer_host.h"
#include "ws_client.h"

namespace {

Preferences prefs;
UsbPrinterHost printerHost;
BridgeWsClient wsClient;
WebServer lanHttpServer(BRIDGE_LAN_HTTP_PORT);
WiFiServer lanStreamServer(BRIDGE_LAN_STREAM_PORT);
WiFiClient lanClient;

constexpr uint8_t LAN_OP_DATA       = 0x01;
constexpr uint8_t LAN_OP_END        = 0x02;
constexpr uint8_t LAN_OP_DONE       = 0x03;
constexpr uint8_t LAN_OP_USB_IN     = 0x04;
constexpr uint8_t LAN_OP_ERROR      = 0x05;
constexpr uint8_t LAN_OP_SOFT_RESET = 0x06;
constexpr uint8_t LAN_OP_FLUSH_IN   = 0x07;

enum LanRxState {
    LAN_WAIT_HDR = 0,
    LAN_RECV_PAYLOAD = 1,
    LAN_WAIT_USB_DRAIN = 2,
    LAN_DRAIN_BULK_IN = 3
};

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

// Active WebSocket relay job state
bool jobActive = false;
bool pendingJobEnd = false;
bool jobEncodingZlib = false;
String activeJobId;
uint32_t nextQueueSeq = 0;
uint32_t jobBytesReceived = 0;

// Dynamically allocated ROM miniz lossless zlib decompressor context (active only during zlib jobs)
struct ZlibContext {
    tinfl_decompressor *state;
    uint8_t *dict;
    uint8_t *inBuf;
    size_t inLen;
    size_t inPos;
    bool pendingAck;
    size_t dictOfs;
    size_t pendingOutOff;
    size_t pendingOutLen;
    int outSlot;
    uint8_t *outBuf;
    size_t outCap;
    size_t outPos;
    uint32_t usbSeq;
    uint32_t lastUsbProgressMs;
    bool streamDone;
};
ZlibContext *zlibCtx = nullptr;

// Direct LAN Wi-Fi streaming job state (port 9102)
bool lanServersStarted = false;
bool mdnsStarted = false;
bool lanJobActive = false;
bool lanFlushOnly = false;
bool lanEndCompleted = false;
LanRxState lanState = LAN_WAIT_HDR;
uint8_t lanHdr[5];
size_t lanHdrPos = 0;
uint8_t lanCurOp = 0;
uint32_t lanCurLen = 0;
uint32_t lanPayOff = 0;
int lanUsbSlot = -1;
uint8_t *lanUsbBuf = nullptr;
size_t lanUsbCap = 0;
uint32_t lanBytesSent = 0;
uint32_t lanDrainStartMs = 0;
uint32_t lanLastActivityMs = 0;
volatile bool lanUsbFailed = false;
String lanUsbErrDetail;
String lastLanErr;
String lastWsErr;
String lastJobErr;
uint8_t lastWsBulkIn[512];
size_t lastWsBulkInLen = 0;
uint32_t lastWsBulkInMs = 0;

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

bool isRelayConfigured() {
    if (cfg.wsUrl.length() == 0) return false;
    if (cfg.wsUrl.equalsIgnoreCase("off") || cfg.wsUrl.equalsIgnoreCase("none")) return false;
    return true;
}

void drainStaleBulkInRing() {
    uint8_t discard[256];
    for (int i = 0; i < 16; i++) {
        if (printerHost.readBulkIn(discard, sizeof(discard)) == 0) break;
    }
}

void configureLanSocketKeepalive(WiFiClient &client) {
    int fd = client.fd();
    if (fd < 0) return;
    int yes = 1;
    setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, &yes, sizeof(yes));
#ifdef TCP_KEEPIDLE
    int idleSec = 10;
    setsockopt(fd, IPPROTO_TCP, TCP_KEEPIDLE, &idleSec, sizeof(idleSec));
#endif
#ifdef TCP_KEEPINTVL
    int intvlSec = 5;
    setsockopt(fd, IPPROTO_TCP, TCP_KEEPINTVL, &intvlSec, sizeof(intvlSec));
#endif
#ifdef TCP_KEEPCNT
    int cnt = 3;
    setsockopt(fd, IPPROTO_TCP, TCP_KEEPCNT, &cnt, sizeof(cnt));
#endif
}

void sendLanFrame(uint8_t op, const uint8_t *payload, uint32_t len) {
    if (!lanClient || !lanClient.connected()) return;
    uint8_t hdr[5] = {
        op,
        static_cast<uint8_t>((len >> 24) & 0xFF),
        static_cast<uint8_t>((len >> 16) & 0xFF),
        static_cast<uint8_t>((len >> 8) & 0xFF),
        static_cast<uint8_t>(len & 0xFF)
    };
    lanClient.write(hdr, sizeof(hdr));
    if (payload && len > 0) {
        size_t off = 0;
        while (off < len && lanClient.connected()) {
            size_t wrote = lanClient.write(payload + off, len - off);
            if (wrote == 0) break;
            off += wrote;
        }
    }
}

void sendLanErrorAndClose(const char *msg) {
    const char *text = msg ? msg : "Bridge USB error";
    lastLanErr = String(text);
    bool abortedMidStream = (lanJobActive && lanBytesSent > 0 && !lanEndCompleted && printerHost.isConnected());
    sendLanFrame(LAN_OP_ERROR, reinterpret_cast<const uint8_t *>(text), strlen(text));
    delay(20);
    if (lanUsbSlot >= 0) {
        printerHost.abortOutSlot(lanUsbSlot);
        lanUsbSlot = -1;
    }
    if (lanClient) lanClient.stop();
    lanJobActive = false;
    lanFlushOnly = false;
    lanEndCompleted = false;
    printerHost.setBulkInActive(false);
    lanState = LAN_WAIT_HDR;
    lanHdrPos = 0;
    lanPayOff = 0;
    lanBytesSent = 0;
    lanUsbFailed = false;
    lanUsbErrDetail = "";
    lastPortStatus = -1;
    if (abortedMidStream) {
        Serial.println("[LAN] Mid-job error -> issuing USB SOFT_RESET to recover printer");
        printerHost.softReset();
    }
}

void resetLanSession() {
    bool abortedMidStream = (lanJobActive && lanBytesSent > 0 && !lanEndCompleted && printerHost.isConnected());
    if (lanUsbSlot >= 0) {
        printerHost.abortOutSlot(lanUsbSlot);
        lanUsbSlot = -1;
    }
    if (lanClient) lanClient.stop();
    lanJobActive = false;
    lanFlushOnly = false;
    lanEndCompleted = false;
    printerHost.setBulkInActive(false);
    lanState = LAN_WAIT_HDR;
    lanHdrPos = 0;
    lanPayOff = 0;
    lanBytesSent = 0;
    lanUsbFailed = false;
    lanUsbErrDetail = "";
    lastPortStatus = -1;
    if (abortedMidStream) {
        Serial.println("[LAN] Client disconnected mid-stream -> issuing USB SOFT_RESET to eject/recover printer");
        printerHost.softReset();
    }
}

void loadConfig() {
    prefs.begin("canon_bridge", false);
    cfg.wifiSsid = prefs.getString("wifi_ssid", DEFAULT_WIFI_SSID);
    cfg.wifiPass = prefs.getString("wifi_pass", DEFAULT_WIFI_PASS);
    cfg.wsUrl = prefs.getString("ws_url", DEFAULT_WS_URL);
    cfg.deviceId = prefs.getString("device_id", DEFAULT_DEVICE_ID);
    cfg.deviceToken = prefs.getString("dev_token", DEFAULT_DEVICE_TOKEN);
    cfg.tlsInsecure = prefs.getBool("tls_insec", DEFAULT_TLS_INSECURE);
}

void abortZlibOutSlot();
void freeZlibContext();
bool ensureZlibContext();
bool flushZlibOutSlot();
bool zlibHasPendingWork();
bool pumpZlibInflate();
void clearActiveCloudJob();
void relayPrinterResponses();

void onPrinterStatusChange(bool connected, const String &vidPid, const String &ieee1284, void *ctx) {
    (void)ctx;
    Serial.printf("[BRIDGE] Printer status changed: connected=%s vid_pid=%s id=%s\n",
                  connected ? "true" : "false", vidPid.c_str(), ieee1284.c_str());
    lastPortStatus = -1;
    pendingStatusUpdate = true;
    if (!connected && jobActive) {
        lastJobErr = "printer_disconnected_status";
        clearActiveCloudJob();
    }
    if (!connected && lanJobActive) {
        lanUsbFailed = true;
        lanUsbErrDetail = "Printer disconnected mid-job";
    }
}

void abortZlibOutSlot() {
    if (!zlibCtx) return;
    if (zlibCtx->outSlot >= 0) {
        printerHost.abortOutSlot(zlibCtx->outSlot);
        zlibCtx->outSlot = -1;
        zlibCtx->outBuf = nullptr;
        zlibCtx->outCap = 0;
        zlibCtx->outPos = 0;
    }
}

void freeZlibContext() {
    if (!zlibCtx) return;
    abortZlibOutSlot();
    free(zlibCtx->inBuf);
    free(zlibCtx->dict);
    free(zlibCtx->state);
    free(zlibCtx);
    zlibCtx = nullptr;
}

bool ensureZlibContext() {
    freeZlibContext();
    zlibCtx = static_cast<ZlibContext *>(calloc(1, sizeof(ZlibContext)));
    if (!zlibCtx) {
        Serial.printf("[ZLIB] Out of heap for ZlibContext (free=%lu max=%lu)\n",
                      (unsigned long)ESP.getFreeHeap(), (unsigned long)ESP.getMaxAllocHeap());
        return false;
    }
    zlibCtx->outSlot = -1;
    zlibCtx->lastUsbProgressMs = millis();
    // Allocate largest contiguous blocks first to minimize heap fragmentation.
    zlibCtx->dict = static_cast<uint8_t *>(malloc(TINFL_LZ_DICT_SIZE));
    zlibCtx->state = static_cast<tinfl_decompressor *>(calloc(1, sizeof(tinfl_decompressor)));
    zlibCtx->inBuf = static_cast<uint8_t *>(malloc(BRIDGE_ZLIB_INBUF_BYTES));
    if (!zlibCtx->state || !zlibCtx->dict || !zlibCtx->inBuf) {
        Serial.printf("[ZLIB] Out of heap for inflate buffers (free=%lu max=%lu)\n",
                      (unsigned long)ESP.getFreeHeap(), (unsigned long)ESP.getMaxAllocHeap());
        freeZlibContext();
        return false;
    }
    tinfl_init(zlibCtx->state);
    return true;
}

void clearActiveCloudJob() {
    freeZlibContext();
    jobActive = false;
    jobEncodingZlib = false;
    pendingJobEnd = false;
    activeJobId = "";
    lastWsBulkInLen = 0;
    printerHost.setBulkInActive(false);
}

void onBulkOutDone(uint32_t seq, uint32_t bytesSent, bool ok, const char *errDetail, void *ctx) {
    (void)ctx;
    if (lanJobActive) {
        if (!ok) {
            lanUsbFailed = true;
            lanUsbErrDetail = errDetail ? String(errDetail) : "USB Bulk OUT failed";
        } else {
            // Keep idle watchdog alive while the printer actively drains USB packets.
            lanLastActivityMs = millis();
        }
        return;
    }
    if (!jobActive || !wsClient.isConnected()) return;
    if (!ok) {
        lastJobErr = errDetail ? String(errDetail) : "usb_bulk_out_err";
        wsClient.sendText(buildErrorJson("usb_write_failed", errDetail ? errDetail : "USB Bulk OUT failed", activeJobId));
        clearActiveCloudJob();
        return;
    }
    if (zlibCtx) {
        zlibCtx->lastUsbProgressMs = millis();
    }
    jobBytesReceived += bytesSent;
    if (!jobEncodingZlib) {
        wsClient.sendText(buildAckJson(activeJobId, seq));
    }
}

void updateStatusLed() {
    uint32_t now = millis();
    if (jobActive || lanJobActive) {
        // Printing active: fast flicker
        if (now - lastLedMs >= 80) {
            lastLedMs = now;
            ledState = !ledState;
            digitalWrite(SHRIKE_MCU_LED_PIN, ledState ? HIGH : LOW);
        }
        return;
    }
    bool wifiOk = (WiFi.status() == WL_CONNECTED);
    bool prnOk = printerHost.isConnected();
    if (prnOk && wifiOk) {
        // Ready on Wi-Fi with printer detected: solid ON
        digitalWrite(SHRIKE_MCU_LED_PIN, HIGH);
        ledState = true;
        return;
    }
    if (prnOk && !wifiOk) {
        // Printer detected, still waiting for Wi-Fi: long ON pulse (1200ms ON / 200ms OFF)
        uint32_t phase = now % 1400;
        digitalWrite(SHRIKE_MCU_LED_PIN, (phase < 1200) ? HIGH : LOW);
        return;
    }
    // Wi-Fi up waiting for printer (450ms) vs offline waiting for Wi-Fi (180ms)
    uint32_t intervalMs = wifiOk ? 450 : 180;
    if (now - lastLedMs >= intervalMs) {
        lastLedMs = now;
        ledState = !ledState;
        digitalWrite(SHRIKE_MCU_LED_PIN, ledState ? HIGH : LOW);
    }
}

String buildHealthJson() {
    if (printerHost.isConnected() && lastPortStatus < 0) {
        uint8_t st = 0;
        if (printerHost.getPortStatus(&st)) {
            lastPortStatus = static_cast<int>(st);
        }
    }
    StaticJsonDocument<1024> doc;
    doc["ok"] = true;
    doc["service"] = "canon-g2770-shrike";
    doc["fw_version"] = BRIDGE_FW_VERSION;
    doc["device_id"] = cfg.deviceId;
    doc["ip"] = WiFi.localIP().toString();
    doc["rssi"] = WiFi.RSSI();
    doc["stream_port"] = BRIDGE_LAN_STREAM_PORT;
    doc["printer_connected"] = printerHost.isConnected();
    doc["usb_vid_pid"] = printerHost.vidPid();
    doc["iface_proto"] = printerHost.ifaceProto();
    if (printerHost.ieee1284Id().length() > 0) {
        doc["device_id_str"] = printerHost.ieee1284Id();
    }
    if (printerHost.usbDebug().length() > 0) {
        doc["usb_debug"] = printerHost.usbDebug();
    } else if (!printerHost.isConnected()) {
        doc["usb_debug"] = printerHost.usbPhyDiag();
    }
    if (printerHost.isConnected() && lastPortStatus >= 0) {
        doc["port_status"] = lastPortStatus;
        doc["paper_empty"] = ((lastPortStatus & 0x20) != 0);
        doc["selected"] = ((lastPortStatus & 0x10) != 0);
        doc["port_error"] = ((lastPortStatus & 0x08) == 0);
    } else {
        doc["paper_empty"] = false;
        doc["selected"] = false;
        doc["port_error"] = false;
    }
    doc["job_active"] = (jobActive || lanJobActive);
    doc["ws_connected"] = wsClient.isConnected();
    doc["bulk_out_pending"] = printerHost.pendingOutCount();
    doc["uptime_ms"] = millis();
    doc["free_heap"] = ESP.getFreeHeap();
    doc["max_alloc_heap"] = ESP.getMaxAllocHeap();
    if (lastLanErr.length() > 0) {
        doc["last_lan_err"] = lastLanErr;
    }
    if (lastWsErr.length() > 0) {
        doc["last_ws_err"] = lastWsErr;
    }
    if (lastJobErr.length() > 0) {
        doc["last_job_err"] = lastJobErr;
    }
    String out;
    serializeJson(doc, out);
    return out;
}

void startLanServersIfNeeded() {
    if (WiFi.status() != WL_CONNECTED) return;
    if (!lanServersStarted) {
        lanHttpServer.on("/healthz", HTTP_GET, []() {
            lanHttpServer.send(200, "application/json", buildHealthJson());
        });
        lanHttpServer.on("/api/status", HTTP_GET, []() {
            lanHttpServer.send(200, "application/json", buildHealthJson());
        });
        lanHttpServer.on("/api/reset", HTTP_POST, []() {
            resetLanSession();
            clearActiveCloudJob();
            bool ok = printerHost.softReset();
            drainStaleBulkInRing();
            StaticJsonDocument<128> doc;
            doc["ok"] = ok;
            String out;
            serializeJson(doc, out);
            lanHttpServer.send(ok ? 200 : 409, "application/json", out);
        });
        lanHttpServer.begin();
        lanStreamServer.begin();
        lanStreamServer.setNoDelay(true);
        lanServersStarted = true;
        Serial.printf("[LAN] Direct print server ready on http://%s:%u (stream :%u)\n",
                      WiFi.localIP().toString().c_str(),
                      BRIDGE_LAN_HTTP_PORT,
                      BRIDGE_LAN_STREAM_PORT);
    }
    if (!mdnsStarted) {
        if (MDNS.begin(BRIDGE_MDNS_HOST)) {
            MDNS.setInstanceName("Canon G2770 Shrike Bridge");
            MDNS.addService(BRIDGE_MDNS_SERVICE, "tcp", BRIDGE_LAN_HTTP_PORT);
            MDNS.addServiceTxt(BRIDGE_MDNS_SERVICE, "tcp", "fw", BRIDGE_FW_VERSION);
            MDNS.addServiceTxt(BRIDGE_MDNS_SERVICE, "tcp", "stream", String(BRIDGE_LAN_STREAM_PORT));
            mdnsStarted = true;
            Serial.printf("[MDNS] Advertising %s.local (_canonbridge._tcp:%u)\n",
                          BRIDGE_MDNS_HOST, BRIDGE_LAN_HTTP_PORT);
        }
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
    if (!isRelayConfigured()) {
        if (wsClient.isConnected()) wsClient.disconnect();
        return;
    }
    if (WiFi.status() != WL_CONNECTED) return;

    if (wsClient.isConnected()) {
        uint32_t now = millis();
        if (now - lastServerActivityMs > BRIDGE_PONG_TIMEOUT_MS) {
            Serial.println("[WS] Keepalive timeout; reconnecting");
            lastWsErr = "keepalive_timeout";
            wsClient.disconnect();
            return;
        }
        if (now - lastPingMs > BRIDGE_PING_INTERVAL_MS) {
            lastPingMs = now;
            if (!wsClient.sendText(buildPingJson())) {
                lastWsErr = "ping_send_failed";
            }
        }
        return;
    }

    uint32_t now = millis();
    if (lastWsAttemptMs != 0 && now - lastWsAttemptMs < 5000) return;
    lastWsAttemptMs = now;

    if (wsClient.connect(cfg.wsUrl, cfg.tlsInsecure)) {
        lastWsErr = "";
        lastWsBulkInLen = 0;
        lastServerActivityMs = millis();
        lastPingMs = millis();
        wsClient.sendText(buildHelloJson(cfg.deviceId, cfg.deviceToken, BRIDGE_FW_VERSION));
        sendCurrentStatus();
    } else {
        lastWsErr = "tls_connect_failed";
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
        const char *enc = doc["encoding"] | "raw";
        if (!printerHost.isConnected()) {
            wsClient.sendText(buildErrorJson("printer_disconnected", "USB printer is not connected", jid));
            return;
        }
        clearActiveCloudJob();
        lastJobErr = "";
        activeJobId = String(jid);
        nextQueueSeq = doc["seq_start"] | 0;
        jobBytesReceived = 0;
        pendingJobEnd = false;
        jobEncodingZlib = (strcmp(enc, "zlib") == 0);
        if (jobEncodingZlib && !ensureZlibContext()) {
            lastJobErr = "out_of_memory";
            wsClient.sendText(buildErrorJson("out_of_memory", "Insufficient ESP32 heap for zlib print", activeJobId));
            clearActiveCloudJob();
            return;
        }
        jobActive = true;
        printerHost.setBulkInActive(true);
        Serial.printf("[JOB] Started job=%s enc=%s free_heap=%lu\n",
                      activeJobId.c_str(), jobEncodingZlib ? "zlib" : "raw",
                      (unsigned long)ESP.getFreeHeap());
        return;
    }

    if (strcmp(type, "job_end") == 0) {
        const char *jid = doc["job_id"] | "";
        if (jobActive && activeJobId == jid) {
            if (jobEncodingZlib && zlibCtx && !zlibHasPendingWork() && zlibCtx->outSlot >= 0) {
                if (!flushZlibOutSlot()) {
                    lastJobErr = "usb_write_failed_job_end";
                    wsClient.sendText(buildErrorJson("usb_write_failed", "USB Bulk OUT final flush failed", activeJobId));
                    clearActiveCloudJob();
                    return;
                }
            }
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
            clearActiveCloudJob();
        } else if (strcmp(action, "status") == 0) {
            sendCurrentStatus();
        }
        return;
    }

    if (strcmp(type, "error") == 0) {
        const char *code = doc["code"] | "server_error";
        const char *detail = doc["detail"] | "";
        Serial.printf("[WS] Server error: %s (%s)\n", code, detail);
        clearActiveCloudJob();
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
        clearActiveCloudJob();
        return;
    }
    if (!printerHost.submitOutSlot(binSlot, len, nextQueueSeq)) {
        wsClient.sendText(buildErrorJson("usb_write_failed", "USB Bulk OUT async submit failed", activeJobId));
        clearActiveCloudJob();
        return;
    }
    nextQueueSeq++;
}

uint8_t *allocZlibBinaryBuffer(size_t totalNeeded, int *slotOut, size_t *capOut, void *ctx) {
    (void)ctx;
    if (!zlibCtx || !zlibCtx->inBuf || totalNeeded > BRIDGE_ZLIB_INBUF_BYTES) {
        return nullptr;
    }
    *slotOut = 0;
    *capOut = BRIDGE_ZLIB_INBUF_BYTES;
    return zlibCtx->inBuf;
}

bool flushZlibOutSlot() {
    if (!zlibCtx || zlibCtx->outSlot < 0) return true;
    if (zlibCtx->outPos == 0) {
        abortZlibOutSlot();
        return true;
    }
    int slot = zlibCtx->outSlot;
    size_t len = zlibCtx->outPos;
    zlibCtx->outSlot = -1;
    zlibCtx->outBuf = nullptr;
    zlibCtx->outCap = 0;
    zlibCtx->outPos = 0;
    bool ok = printerHost.submitOutSlot(slot, len, zlibCtx->usbSeq++);
    if (ok) {
        zlibCtx->lastUsbProgressMs = millis();
    }
    return ok;
}

bool zlibHasPendingWork() {
    return jobActive && jobEncodingZlib && zlibCtx &&
           (zlibCtx->pendingOutLen > 0 || zlibCtx->inPos < zlibCtx->inLen || zlibCtx->pendingAck);
}

bool flushPendingZlibDictToUsb() {
    while (zlibCtx && zlibCtx->pendingOutLen > 0) {
        if (zlibCtx->outSlot < 0) {
            int slot = printerHost.acquireOutSlot(&zlibCtx->outBuf, &zlibCtx->outCap);
            if (slot < 0) {
                return true;  // All USB DMA slots busy: yield cleanly to loop()
            }
            zlibCtx->outSlot = slot;
            zlibCtx->outPos = 0;
            zlibCtx->lastUsbProgressMs = millis();
        }
        size_t space = zlibCtx->outCap - zlibCtx->outPos;
        size_t take = zlibCtx->pendingOutLen;
        if (take > space) take = space;
        memcpy(zlibCtx->outBuf + zlibCtx->outPos,
               zlibCtx->dict + zlibCtx->pendingOutOff, take);
        zlibCtx->outPos += take;
        zlibCtx->pendingOutOff += take;
        zlibCtx->pendingOutLen -= take;
        zlibCtx->lastUsbProgressMs = millis();
        if (zlibCtx->outPos == zlibCtx->outCap && !flushZlibOutSlot()) {
            return false;
        }
    }
    return true;
}

bool pumpZlibInflate() {
    if (!jobActive || !jobEncodingZlib || !zlibCtx) return false;
    if (!printerHost.isConnected()) {
        lastJobErr = "printer_disconnected_inflate";
        wsClient.sendText(buildErrorJson("printer_disconnected", "Printer disconnected mid-job", activeJobId));
        clearActiveCloudJob();
        return true;
    }

    bool work = false;
    for (int iter = 0; iter < 8; iter++) {
        if (zlibCtx->pendingOutLen > 0) {
            size_t before = zlibCtx->pendingOutLen;
            if (!flushPendingZlibDictToUsb()) {
                lastJobErr = "usb_write_failed_inflate";
                wsClient.sendText(buildErrorJson("usb_write_failed", "USB Bulk OUT failed during inflate", activeJobId));
                clearActiveCloudJob();
                return true;
            }
            if (zlibCtx->pendingOutLen < before) {
                work = true;
            }
            if (zlibCtx->pendingOutLen > 0) {
                if (millis() - zlibCtx->lastUsbProgressMs > BRIDGE_USB_WRITE_TIMEOUT_MS) {
                    lastJobErr = "usb_write_timeout_inflate";
                    wsClient.sendText(buildErrorJson("usb_write_failed", "USB Bulk OUT timed out during inflate", activeJobId));
                    clearActiveCloudJob();
                    return true;
                }
                break;
            }
        }

        if (zlibCtx->streamDone) {
            if (zlibCtx->outSlot >= 0 && !flushZlibOutSlot()) {
                lastJobErr = "usb_flush_failed_done";
                wsClient.sendText(buildErrorJson("usb_write_failed", "USB Bulk OUT flush failed", activeJobId));
                clearActiveCloudJob();
                return true;
            }
            if (zlibCtx->pendingAck && wsClient.isConnected()) {
                zlibCtx->pendingAck = false;
                wsClient.sendText(buildAckJson(activeJobId, nextQueueSeq++));
                work = true;
            }
            break;
        }

        if (zlibCtx->inPos >= zlibCtx->inLen) {
            if (zlibCtx->pendingAck && wsClient.isConnected()) {
                zlibCtx->pendingAck = false;
                wsClient.sendText(buildAckJson(activeJobId, nextQueueSeq++));
                work = true;
            }
            break;
        }

        size_t inAvail = zlibCtx->inLen - zlibCtx->inPos;
        size_t outAvail = TINFL_LZ_DICT_SIZE - zlibCtx->dictOfs;
        uint32_t flags = TINFL_FLAG_PARSE_ZLIB_HEADER | TINFL_FLAG_HAS_MORE_INPUT;
        tinfl_status st = tinfl_decompress(
            zlibCtx->state,
            zlibCtx->inBuf + zlibCtx->inPos,
            &inAvail,
            zlibCtx->dict,
            zlibCtx->dict + zlibCtx->dictOfs,
            &outAvail,
            flags);
        zlibCtx->inPos += inAvail;
        work = true;
        if (outAvail > 0) {
            zlibCtx->pendingOutOff = zlibCtx->dictOfs;
            zlibCtx->pendingOutLen = outAvail;
            zlibCtx->dictOfs = (zlibCtx->dictOfs + outAvail) & (TINFL_LZ_DICT_SIZE - 1);
        }
        if (st == TINFL_STATUS_DONE) {
            zlibCtx->streamDone = true;
        } else if (st < 0) {
            lastJobErr = "inflate_corrupt_" + String(static_cast<int>(st));
            wsClient.sendText(buildErrorJson("inflate_failed", "Compressed stream error", activeJobId));
            clearActiveCloudJob();
            return true;
        } else if (st == TINFL_STATUS_NEEDS_MORE_INPUT || (inAvail == 0 && outAvail == 0)) {
            zlibCtx->inPos = zlibCtx->inLen;
        }
    }
    return work;
}

void handleZlibBinaryChunk(size_t inLen) {
    if (!jobActive) {
        wsClient.sendText(buildErrorJson("no_active_job", "Received binary chunk with no active job"));
        return;
    }
    if (!zlibCtx) {
        lastJobErr = "zlib_ctx_missing";
        wsClient.sendText(buildErrorJson("inflate_failed", "Zlib context not initialized", activeJobId));
        clearActiveCloudJob();
        return;
    }
    zlibCtx->inLen = inLen;
    zlibCtx->inPos = 0;
    zlibCtx->pendingAck = true;
    zlibCtx->lastUsbProgressMs = millis();
    pumpZlibInflate();
}

void relayPrinterResponses() {
    uint8_t inBuf[512];
    uint32_t now = millis();
    for (int chunk = 0; chunk < 4; chunk++) {
        size_t got = printerHost.readBulkIn(inBuf, sizeof(inBuf));
        if (got == 0) break;
        if (lanJobActive) {
            sendLanFrame(LAN_OP_USB_IN, inBuf, static_cast<uint32_t>(got));
        } else if (wsClient.isConnected()) {
            // Avoid flooding upstream WAN TLS with identical 512B idle IVEC status frames.
            bool changed = (got != lastWsBulkInLen) || (memcmp(inBuf, lastWsBulkIn, got) != 0);
            if (changed || (now - lastWsBulkInMs >= 1000)) {
                if (wsClient.sendBinary(inBuf, got)) {
                    memcpy(lastWsBulkIn, inBuf, got);
                    lastWsBulkInLen = got;
                    lastWsBulkInMs = now;
                }
            }
        }
        // Discard stray idle Bulk IN bytes without blocking 115200-baud Serial/Wi-Fi.
    }
}

bool pollLanStream() {
    bool work = false;
    if (!lanJobActive && lanStreamServer.hasClient()) {
        WiFiClient incoming = lanStreamServer.available();
        if (incoming) {
            if (!printerHost.isConnected()) {
                lanClient = incoming;
                lanClient.setNoDelay(true);
                sendLanErrorAndClose("Printer not connected on Shrike-Fi POWER port");
                return true;
            }
            if (jobActive) {
                lanClient = incoming;
                lanClient.setNoDelay(true);
                sendLanErrorAndClose("Printer busy with relay job");
                return true;
            }
            lanClient = incoming;
            lanClient.setNoDelay(true);
            configureLanSocketKeepalive(lanClient);
            drainStaleBulkInRing();
            lanJobActive = true;
            printerHost.setBulkInActive(true);
            lanFlushOnly = false;
            lanEndCompleted = false;
            lanState = LAN_WAIT_HDR;
            lanHdrPos = 0;
            lanPayOff = 0;
            lanUsbSlot = -1;
            lanBytesSent = 0;
            lanUsbFailed = false;
            lanUsbErrDetail = "";
            lanLastActivityMs = millis();
            Serial.printf("[LAN] Client connected from %s\n", lanClient.remoteIP().toString().c_str());
            work = true;
        }
    }
    if (!lanJobActive) return work;

    if (!lanClient.connected() && lanClient.available() == 0) {
        Serial.printf("[LAN] Client disconnected bytes=%lu\n", (unsigned long)lanBytesSent);
        lastLanErr = "Client closed TCP mid-job";
        resetLanSession();
        return true;
    }

    if (lanUsbFailed) {
        sendLanErrorAndClose(lanUsbErrDetail.length() > 0 ? lanUsbErrDetail.c_str() : "USB Bulk OUT failed");
        return true;
    }

    if (millis() - lanLastActivityMs > BRIDGE_USB_WRITE_TIMEOUT_MS) {
        Serial.println("[LAN] Print stream timeout");
        sendLanErrorAndClose("Print stream timed out");
        return true;
    }

    if (lanState == LAN_WAIT_USB_DRAIN) {
        if (printerHost.pendingOutCount() == 0) {
            lanDrainStartMs = millis();
            lanState = LAN_DRAIN_BULK_IN;
            work = true;
        }
        return work;
    }

    if (lanState == LAN_DRAIN_BULK_IN) {
        uint32_t waitMs = lanFlushOnly ? 120 : 250;
        if (millis() - lanDrainStartMs >= waitMs) {
            if (lanFlushOnly) {
                sendLanFrame(LAN_OP_DONE, nullptr, 0);
                lanState = LAN_WAIT_HDR;
                lanLastActivityMs = millis();
            } else {
                Serial.printf("[LAN] Job completed bytes=%lu\n", (unsigned long)lanBytesSent);
                sendLanFrame(LAN_OP_DONE, nullptr, 0);
                lanState = LAN_WAIT_HDR;
                lanBytesSent = 0;
                lanEndCompleted = true;
                lastPortStatus = -1;
                lanLastActivityMs = millis();
            }
            work = true;
        }
        return work;
    }

    for (int batch = 0; batch < 8 && lanJobActive; batch++) {
        if (lanState == LAN_WAIT_HDR) {
            while (lanHdrPos < 5 && lanClient.available() > 0) {
                int b = lanClient.read();
                if (b < 0) break;
                lanHdr[lanHdrPos++] = static_cast<uint8_t>(b);
                lanLastActivityMs = millis();
                work = true;
            }
            if (lanHdrPos < 5) {
                break;
            }
            lanCurOp = lanHdr[0];
            lanCurLen = (static_cast<uint32_t>(lanHdr[1]) << 24) |
                        (static_cast<uint32_t>(lanHdr[2]) << 16) |
                        (static_cast<uint32_t>(lanHdr[3]) << 8) |
                        static_cast<uint32_t>(lanHdr[4]);
            if (lanCurOp == LAN_OP_DATA) {
                if (lanCurLen > BRIDGE_MAX_CHUNK_BYTES) {
                    sendLanErrorAndClose("Chunk exceeds USB DMA buffer limit");
                    return true;
                }
                if (lanCurLen == 0) {
                    lanHdrPos = 0;
                    continue;
                }
                lanPayOff = 0;
                lanUsbSlot = -1;
                lanState = LAN_RECV_PAYLOAD;
            } else if (lanCurOp == LAN_OP_END) {
                lanFlushOnly = false;
                lanState = LAN_WAIT_USB_DRAIN;
                lanHdrPos = 0;
                return true;
            } else if (lanCurOp == LAN_OP_FLUSH_IN) {
                lanFlushOnly = true;
                lanState = LAN_WAIT_USB_DRAIN;
                lanHdrPos = 0;
                return true;
            } else if (lanCurOp == LAN_OP_SOFT_RESET) {
                printerHost.softReset();
                lanHdrPos = 0;
                continue;
            } else {
                sendLanErrorAndClose("Unsupported LAN frame opcode");
                return true;
            }
        }

        if (lanState == LAN_RECV_PAYLOAD) {
            if (lanUsbSlot < 0) {
                lanUsbSlot = printerHost.acquireOutSlot(&lanUsbBuf, &lanUsbCap);
                if (lanUsbSlot < 0) {
                    // Backpressure: pause socket reads so LWIP TCP window throttles sender cleanly
                    break;
                }
            }
            while (lanPayOff < lanCurLen && lanClient.available() > 0) {
                size_t avail = static_cast<size_t>(lanClient.available());
                size_t rem = static_cast<size_t>(lanCurLen - lanPayOff);
                int got = lanClient.read(lanUsbBuf + lanPayOff, avail < rem ? avail : rem);
                if (got <= 0) break;
                lanPayOff += static_cast<uint32_t>(got);
                lanLastActivityMs = millis();
                work = true;
            }
            if (lanPayOff < lanCurLen) {
                break;
            }
            if (!printerHost.submitOutSlot(lanUsbSlot, lanCurLen, nextQueueSeq++)) {
                sendLanErrorAndClose("USB Bulk OUT async submit failed");
                return true;
            }
            lanBytesSent += lanCurLen;
            lanEndCompleted = false;
            lanUsbSlot = -1;
            lanHdrPos = 0;
            lanPayOff = 0;
            lanState = LAN_WAIT_HDR;
            printerHost.poll();
            work = true;
        } else {
            break;
        }
    }

    if (lanJobActive && !lanClient.connected() && lanClient.available() == 0) {
        Serial.printf("[LAN] Client disconnected bytes=%lu\n", (unsigned long)lanBytesSent);
        lastLanErr = "Client closed TCP mid-job";
        resetLanSession();
    }
    return work;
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
    Serial.println("  server <ws_url|off>     - Save WebSocket server URL or 'off' for local-only mode");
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
        if (lanServersStarted) {
            Serial.printf("LAN Direct: http://%s:%u (stream=%u, mDNS=%s.local)\n",
                          WiFi.localIP().toString().c_str(),
                          BRIDGE_LAN_HTTP_PORT, BRIDGE_LAN_STREAM_PORT, BRIDGE_MDNS_HOST);
        }
        Serial.printf("Relay URL: %s (tls_insecure=%s, connected=%s)\n",
                      isRelayConfigured() ? cfg.wsUrl.c_str() : "off (Direct Wi-Fi mode)",
                      cfg.tlsInsecure ? "true" : "false",
                      wsClient.isConnected() ? "true" : "false");
        Serial.printf("Device ID: %s\n", cfg.deviceId.c_str());
        Serial.printf("Heap: free=%lu max=%lu\n",
                      (unsigned long)ESP.getFreeHeap(), (unsigned long)ESP.getMaxAllocHeap());
        Serial.printf("Printer: %s vid_pid=%s proto=%u\n",
                      printerHost.isConnected() ? "CONNECTED" : "DISCONNECTED",
                      printerHost.vidPid().c_str(),
                      printerHost.ifaceProto());
        if (printerHost.usbDebug().length() > 0) {
            Serial.printf("USB Debug: %s\n", printerHost.usbDebug().c_str());
        }
        if (printerHost.ieee1284Id().length() > 0) {
            Serial.printf("IEEE-1284: %s\n", printerHost.ieee1284Id().c_str());
        }
    } else if (cmd == "usb_info") {
        if (!printerHost.isConnected()) {
            usb_host_lib_info_t libInfo = {};
            usb_host_lib_info(&libInfo);
            Serial.printf("[USB] No printer connected on J1 (enum_hits=%lu devs=%d clients=%d %s debug=%s)\n",
                          (unsigned long)printerHost.enumHits(),
                          libInfo.num_devices,
                          libInfo.num_clients,
                          printerHost.usbPhyDiag().c_str(),
                          printerHost.usbDebug().c_str());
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
            Serial.println("Usage: server <ws://... | wss://... | off>");
            return;
        }
        if (rest.equalsIgnoreCase("off") || rest.equalsIgnoreCase("none")) {
            cfg.wsUrl = "";
            prefs.putString("ws_url", "");
            wsClient.disconnect();
            Serial.println("Disabled outbound WS relay (Direct Wi-Fi mode active)");
        } else {
            cfg.wsUrl = rest;
            prefs.putString("ws_url", cfg.wsUrl);
            Serial.printf("Saved server URL=%s. Reconnecting...\n", cfg.wsUrl.c_str());
            wsClient.disconnect();
            lastWsAttemptMs = 0;
        }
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
    startLanServersIfNeeded();
    if (lanServersStarted) {
        lanHttpServer.handleClient();
        if (pollLanStream()) {
            didWork = true;
        }
    }
    ensureWsConnected();
    if ((jobActive || zlibCtx != nullptr) && !wsClient.isConnected()) {
        Serial.println("[WS] Disconnected mid-job; clearing active job");
        clearActiveCloudJob();
    }

    if (pumpZlibInflate()) {
        didWork = true;
    }

    if (!jobActive && !lanJobActive && printerHost.isConnected()) {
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

    if (wsClient.isConnected() && !zlibHasPendingWork()) {
        for (int i = 0; i < 8; i++) {
            if (zlibHasPendingWork()) {
                break;
            }
            size_t frameLen = 0;
            int binSlot = -1;
            BridgeWsClient::BinaryAllocCb allocCb = jobEncodingZlib ? allocZlibBinaryBuffer : allocUsbBinaryBuffer;
            BridgeWsClient::FrameType ftype = wsClient.pollFrame(
                wsCtrlBuf, WS_CTRL_BUF_SIZE, &frameLen,
                allocCb, nullptr, &binSlot);
            if (!jobEncodingZlib && ftype != BridgeWsClient::FRAME_BINARY && binSlot >= 0) {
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
                if (jobEncodingZlib) {
                    handleZlibBinaryChunk(frameLen);
                } else {
                    handleZeroCopyBinarySlot(binSlot, frameLen);
                }
                printerHost.poll();  // Drain any completed URBs immediately
            } else if (ftype == BridgeWsClient::FRAME_CLOSED || ftype == BridgeWsClient::FRAME_ERROR) {
                Serial.println("[WS] Disconnected by peer or error");
                lastWsErr = (ftype == BridgeWsClient::FRAME_CLOSED) ? "peer_closed" : "ws_frame_err";
                clearActiveCloudJob();
                break;
            }
        }
    }

    if ((jobActive || zlibCtx != nullptr) && !wsClient.isConnected()) {
        if (lastWsErr.length() == 0) {
            lastWsErr = "ws_lost_loop";
        }
        clearActiveCloudJob();
    }

    if (jobActive && pendingJobEnd && !zlibHasPendingWork()) {
        if (jobEncodingZlib && zlibCtx && zlibCtx->outSlot >= 0) {
            if (!flushZlibOutSlot()) {
                lastJobErr = "usb_flush_failed_pending_end";
                if (wsClient.isConnected()) {
                    wsClient.sendText(buildErrorJson("usb_write_failed", "USB Bulk OUT final flush failed", activeJobId));
                }
                clearActiveCloudJob();
                didWork = true;
            }
        }
        if (jobActive && printerHost.pendingOutCount() == 0) {
            Serial.printf("[JOB] Completed job=%s bytes=%lu\n",
                          activeJobId.c_str(), (unsigned long)jobBytesReceived);
            if (wsClient.isConnected()) {
                wsClient.sendText(buildJobDoneJson(activeJobId, jobBytesReceived));
            }
            clearActiveCloudJob();
            didWork = true;
        }
    }

    relayPrinterResponses();
    updateStatusLed();
    if (!didWork) {
        delay(1);
    }
}
