#pragma once

#include <Arduino.h>
#include <WiFi.h>
#include <WiFiClient.h>
#include <WiFiClientSecure.h>

class BridgeWsClient {
public:
    enum FrameType {
        FRAME_NONE = 0,
        FRAME_TEXT = 1,
        FRAME_BINARY = 2,
        FRAME_CLOSED = 8,
        FRAME_PING = 9,
        FRAME_PONG = 10,
        FRAME_ERROR = 255
    };

    typedef uint8_t *(*BinaryAllocCb)(size_t totalNeeded, int *slotOut, size_t *capOut, void *ctx);

    BridgeWsClient();
    ~BridgeWsClient();

    bool connect(const String &wsUrl, bool tlsInsecure = false);
    void disconnect();
    bool isConnected();

    bool sendText(const String &text);
    bool sendBinary(const uint8_t *data, size_t len);
    bool sendPong(const uint8_t *data, size_t len);
    bool sendPing();

    // Reads at most one complete WebSocket frame.
    // For binary frames, if binAlloc is provided, reads payload straight into the allocated USB buffer (zero-copy).
    FrameType pollFrame(uint8_t *ctrlBuf, size_t ctrlMaxLen, size_t *outLen,
                        BinaryAllocCb binAlloc = nullptr, void *allocCtx = nullptr, int *binSlotOut = nullptr);

private:
    bool parseUrl(const String &url, bool &useTls, String &host, uint16_t &port, String &path);
    bool performHandshake(const String &host, uint16_t port, const String &path);
    bool sendFrame(uint8_t opcode, const uint8_t *data, size_t len);
    bool writeAll(const uint8_t *data, size_t len);
    bool readExact(uint8_t *buf, size_t len, uint32_t timeoutMs);
    String computeAcceptKey(const String &clientKey);

    WiFiClient _plain;
    WiFiClientSecure _secure;
    Client *_client;
    bool _useTls;
    bool _connected;
};
