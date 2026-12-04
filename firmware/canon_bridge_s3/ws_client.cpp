#include "ws_client.h"
#include <SHA1Builder.h>
#include <mbedtls/base64.h>
#include <esp_random.h>

BridgeWsClient::BridgeWsClient() : _client(nullptr), _useTls(false), _connected(false) {}

BridgeWsClient::~BridgeWsClient() {
    disconnect();
}

bool BridgeWsClient::parseUrl(const String &url, bool &useTls, String &host, uint16_t &port, String &path) {
    String rest;
    if (url.startsWith("wss://")) {
        useTls = true;
        port = 443;
        rest = url.substring(6);
    } else if (url.startsWith("ws://")) {
        useTls = false;
        port = 80;
        rest = url.substring(5);
    } else {
        return false;
    }

    int slashIdx = rest.indexOf('/');
    String authority = (slashIdx >= 0) ? rest.substring(0, slashIdx) : rest;
    path = (slashIdx >= 0) ? rest.substring(slashIdx) : "/";

    int colonIdx = authority.indexOf(':');
    if (colonIdx >= 0) {
        host = authority.substring(0, colonIdx);
        port = static_cast<uint16_t>(authority.substring(colonIdx + 1).toInt());
    } else {
        host = authority;
    }
    return host.length() > 0 && port > 0;
}

bool BridgeWsClient::connect(const String &wsUrl, bool tlsInsecure) {
    disconnect();

    String host, path;
    uint16_t port = 0;
    if (!parseUrl(wsUrl, _useTls, host, port, path)) {
        Serial.printf("[WS] Invalid WebSocket URL: %s\n", wsUrl.c_str());
        return false;
    }

    if (_useTls) {
        if (tlsInsecure) {
            _secure.setInsecure();
        } else {
            _secure.useBuiltinCACertBundle();
        }
        _secure.setHandshakeTimeout(10);
        _client = &_secure;
    } else {
        _client = &_plain;
    }

    Serial.printf("[WS] Connecting to %s:%u%s (tls=%s heap=%lu max=%lu)\n",
                  host.c_str(), port, path.c_str(), _useTls ? "yes" : "no",
                  (unsigned long)ESP.getFreeHeap(), (unsigned long)ESP.getMaxAllocHeap());

    if (!_client->connect(host.c_str(), port)) {
        Serial.printf("[WS] TCP/TLS connect failed (heap=%lu max=%lu)\n",
                      (unsigned long)ESP.getFreeHeap(), (unsigned long)ESP.getMaxAllocHeap());
        _client = nullptr;
        return false;
    }
    if (_useTls) {
        _secure.setNoDelay(true);
    } else {
        _plain.setNoDelay(true);
    }
    _client->setTimeout(5000);

    if (!performHandshake(host, port, path)) {
        Serial.println("[WS] WebSocket handshake failed");
        disconnect();
        return false;
    }

    _connected = true;
    Serial.println("[WS] Handshake OK");
    return true;
}

void BridgeWsClient::disconnect() {
    if (_connected && _client && _client->connected()) {
        sendFrame(0x08, nullptr, 0);
    }
    if (_client) {
        _client->stop();
        _client = nullptr;
    }
    _connected = false;
}

bool BridgeWsClient::isConnected() {
    if (!_connected || !_client) return false;
    if (!_client->connected()) {
        _connected = false;
        return false;
    }
    return true;
}

String BridgeWsClient::computeAcceptKey(const String &clientKey) {
    static const char *WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    String combined = clientKey + WS_GUID;

    SHA1Builder sha1;
    sha1.begin();
    sha1.add(reinterpret_cast<const uint8_t *>(combined.c_str()), combined.length());
    sha1.calculate();

    uint8_t hash[SHA1_HASH_SIZE];
    sha1.getBytes(hash);

    char b64[48];
    size_t outLen = 0;
    mbedtls_base64_encode(reinterpret_cast<unsigned char *>(b64), sizeof(b64), &outLen, hash, SHA1_HASH_SIZE);
    b64[outLen] = '\0';
    return String(b64);
}

bool BridgeWsClient::performHandshake(const String &host, uint16_t port, const String &path) {
    uint8_t nonce[16];
    for (int i = 0; i < 16; i += 4) {
        uint32_t r = esp_random();
        memcpy(nonce + i, &r, 4);
    }
    char keyB64[48];
    size_t keyLen = 0;
    mbedtls_base64_encode(reinterpret_cast<unsigned char *>(keyB64), sizeof(keyB64), &keyLen, nonce, sizeof(nonce));
    keyB64[keyLen] = '\0';
    String clientKey(keyB64);

    String hostHeader = host;
    if ((!_useTls && port != 80) || (_useTls && port != 443)) {
        hostHeader += ":" + String(port);
    }

    String req;
    req.reserve(256);
    req += "GET " + path + " HTTP/1.1\r\n";
    req += "Host: " + hostHeader + "\r\n";
    req += "Upgrade: websocket\r\n";
    req += "Connection: Upgrade\r\n";
    req += "Sec-WebSocket-Key: " + clientKey + "\r\n";
    req += "Sec-WebSocket-Version: 13\r\n\r\n";

    if (!writeAll(reinterpret_cast<const uint8_t *>(req.c_str()), req.length())) {
        return false;
    }

    uint32_t start = millis();
    String statusLine;
    while (millis() - start < 5000) {
        if (_client->available()) {
            statusLine = _client->readStringUntil('\n');
            statusLine.trim();
            break;
        }
        delay(5);
    }
    if (!statusLine.startsWith("HTTP/1.1 101")) {
        Serial.printf("[WS] Unexpected status: %s\n", statusLine.c_str());
        return false;
    }

    String expectedAccept = computeAcceptKey(clientKey);
    bool acceptOk = false;
    while (millis() - start < 5000) {
        String line = _client->readStringUntil('\n');
        line.trim();
        if (line.length() == 0) {
            break;
        }
        int colon = line.indexOf(':');
        if (colon > 0) {
            String hName = line.substring(0, colon);
            String hVal = line.substring(colon + 1);
            hName.toLowerCase();
            hVal.trim();
            if (hName == "sec-websocket-accept" && hVal == expectedAccept) {
                acceptOk = true;
            }
        }
    }
    return acceptOk;
}

bool BridgeWsClient::writeAll(const uint8_t *data, size_t len) {
    if (!_client) return false;
    size_t sent = 0;
    uint32_t lastProgress = millis();
    while (sent < len) {
        if (!_client->connected()) return false;
        size_t chunk = _client->write(data + sent, len - sent);
        if (chunk > 0) {
            sent += chunk;
            lastProgress = millis();
        } else {
            if (millis() - lastProgress > 5000) return false;
            delay(1);
        }
    }
    return true;
}

bool BridgeWsClient::readExact(uint8_t *buf, size_t len, uint32_t timeoutMs) {
    if (!_client) return false;
    size_t got = 0;
    uint32_t start = millis();
    uint16_t emptySpins = 0;
    while (got < len) {
        int avail = _client->available();
        if (avail > 0) {
            size_t toRead = len - got;
            if (static_cast<size_t>(avail) < toRead) toRead = static_cast<size_t>(avail);
            int n = _client->read(buf + got, toRead);
            if (n > 0) {
                got += static_cast<size_t>(n);
                start = millis();
                emptySpins = 0;
                continue;
            }
        }
        if (!_client->connected()) return false;
        if (millis() - start > timeoutMs) return false;
        if (++emptySpins > 8) {
            delay(1);
        } else {
            yield();
        }
    }
    return true;
}

bool BridgeWsClient::sendFrame(uint8_t opcode, const uint8_t *data, size_t len) {
    if (!isConnected()) return false;

    uint8_t header[14];
    size_t hLen = 0;
    header[hLen++] = 0x80 | (opcode & 0x0F);

    if (len < 126) {
        header[hLen++] = 0x80 | static_cast<uint8_t>(len);
    } else if (len <= 0xFFFF) {
        header[hLen++] = 0x80 | 126;
        header[hLen++] = static_cast<uint8_t>((len >> 8) & 0xFF);
        header[hLen++] = static_cast<uint8_t>(len & 0xFF);
    } else {
        header[hLen++] = 0x80 | 127;
        uint64_t l64 = len;
        for (int i = 7; i >= 0; i--) {
            header[hLen++] = static_cast<uint8_t>((l64 >> (i * 8)) & 0xFF);
        }
    }

    uint32_t maskVal = esp_random();
    uint8_t mask[4];
    memcpy(mask, &maskVal, 4);
    memcpy(header + hLen, mask, 4);
    hLen += 4;

    if (len <= 112) {
        uint8_t smallFrame[128];
        memcpy(smallFrame, header, hLen);
        if (len > 0 && data != nullptr) {
            for (size_t i = 0; i < len; i++) {
                smallFrame[hLen + i] = data[i] ^ mask[i & 3];
            }
        }
        if (!writeAll(smallFrame, hLen + len)) {
            _connected = false;
            return false;
        }
        return true;
    }

    if (!writeAll(header, hLen)) {
        _connected = false;
        return false;
    }

    if (len > 0 && data != nullptr) {
        uint8_t tmp[512];
        size_t pos = 0;
        while (pos < len) {
            size_t block = len - pos;
            if (block > sizeof(tmp)) block = sizeof(tmp);
            for (size_t i = 0; i < block; i++) {
                tmp[i] = data[pos + i] ^ mask[(pos + i) & 3];
            }
            if (!writeAll(tmp, block)) {
                _connected = false;
                return false;
            }
            pos += block;
        }
    }
    return true;
}

bool BridgeWsClient::sendText(const String &text) {
    return sendFrame(0x01, reinterpret_cast<const uint8_t *>(text.c_str()), text.length());
}

bool BridgeWsClient::sendBinary(const uint8_t *data, size_t len) {
    return sendFrame(0x02, data, len);
}

bool BridgeWsClient::sendPong(const uint8_t *data, size_t len) {
    return sendFrame(0x0A, data, len);
}

bool BridgeWsClient::sendPing() {
    return sendFrame(0x09, nullptr, 0);
}

BridgeWsClient::FrameType BridgeWsClient::pollFrame(
    uint8_t *ctrlBuf, size_t ctrlMaxLen, size_t *outLen,
    BinaryAllocCb binAlloc, void *allocCtx, int *binSlotOut) {
    if (outLen) *outLen = 0;
    if (binSlotOut) *binSlotOut = -1;
    if (!isConnected()) return FRAME_CLOSED;
    if (_client->available() < 2) return FRAME_NONE;

    size_t totalRead = 0;
    uint8_t firstOpcode = 0;
    uint8_t *destBuf = ctrlBuf;
    size_t destCap = ctrlMaxLen;
    bool binaryAllocated = false;

    while (true) {
        uint8_t hdr[2];
        if (!readExact(hdr, 2, 3000)) {
            _connected = false;
            return FRAME_ERROR;
        }

        bool fin = (hdr[0] & 0x80) != 0;
        uint8_t opcode = hdr[0] & 0x0F;
        bool masked = (hdr[1] & 0x80) != 0;
        uint64_t payloadLen = hdr[1] & 0x7F;

        if (payloadLen == 126) {
            uint8_t ext[2];
            if (!readExact(ext, 2, 3000)) return FRAME_ERROR;
            payloadLen = (static_cast<uint64_t>(ext[0]) << 8) | ext[1];
        } else if (payloadLen == 127) {
            uint8_t ext[8];
            if (!readExact(ext, 8, 3000)) return FRAME_ERROR;
            payloadLen = 0;
            for (int i = 0; i < 8; i++) {
                payloadLen = (payloadLen << 8) | ext[i];
            }
        }

        uint8_t mask[4] = {0, 0, 0, 0};
        if (masked) {
            if (!readExact(mask, 4, 3000)) return FRAME_ERROR;
        }

        if (opcode >= 0x08) {
            uint8_t tmpCtrl[128];
            size_t copyLen = payloadLen <= 125 ? static_cast<size_t>(payloadLen) : 0;
            if (copyLen > 0 && !readExact(tmpCtrl, copyLen, 3000)) return FRAME_ERROR;
            if (masked) {
                for (size_t i = 0; i < copyLen; i++) tmpCtrl[i] ^= mask[i & 3];
            }
            if (opcode == 0x08) {
                disconnect();
                return FRAME_CLOSED;
            } else if (opcode == 0x09) {
                sendPong(tmpCtrl, copyLen);
                if (totalRead == 0) return FRAME_PING;
                continue;
            } else if (opcode == 0x0A) {
                if (totalRead == 0) return FRAME_PONG;
                continue;
            }
            return FRAME_NONE;
        }

        if (opcode != 0x00) {
            firstOpcode = opcode;
        }

        if (firstOpcode == 0x02 && !binaryAllocated && binAlloc != nullptr) {
            int slot = -1;
            size_t slotCap = 0;
            uint8_t *usbBuf = binAlloc(static_cast<size_t>(totalRead + payloadLen), &slot, &slotCap, allocCtx);
            if (!usbBuf || slot < 0) {
                Serial.println("[WS] Failed to borrow USB OUT buffer for zero-copy frame");
                disconnect();
                return FRAME_ERROR;
            }
            destBuf = usbBuf;
            destCap = slotCap;
            binaryAllocated = true;
            if (binSlotOut) *binSlotOut = slot;
        }

        if (totalRead + payloadLen > destCap) {
            Serial.printf("[WS] Frame too large: %llu bytes (max %u)\n",
                          (unsigned long long)(totalRead + payloadLen), (unsigned)destCap);
            disconnect();
            return FRAME_ERROR;
        }

        if (payloadLen > 0) {
            if (!readExact(destBuf + totalRead, static_cast<size_t>(payloadLen), 10000)) {
                _connected = false;
                return FRAME_ERROR;
            }
            if (masked) {
                for (size_t i = 0; i < payloadLen; i++) {
                    destBuf[totalRead + i] ^= mask[i & 3];
                }
            }
            totalRead += static_cast<size_t>(payloadLen);
        }

        if (fin) break;
    }

    if (outLen) *outLen = totalRead;
    if (firstOpcode == 0x01) return FRAME_TEXT;
    if (firstOpcode == 0x02) return FRAME_BINARY;
    return FRAME_NONE;
}
