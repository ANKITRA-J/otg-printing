#pragma once

#include <Arduino.h>
#include <ArduinoJson.h>
#include "config.h"

inline String buildHelloJson(const String &deviceId, const String &token, const String &fwVersion) {
    StaticJsonDocument<384> doc;
    doc["type"] = "hello";
    doc["device_id"] = deviceId;
    doc["token"] = token;
    doc["fw_version"] = fwVersion;
    doc["zlib"] = true;
    doc["zlib_chunk"] = BRIDGE_ZLIB_INBUF_BYTES;
    String out;
    serializeJson(doc, out);
    return out;
}

inline String buildStatusJson(bool connected, const String &vidPid, const String &ieee1284,
                              int portStatus = -1, const String &usbDebug = "") {
    StaticJsonDocument<1024> doc;
    doc["type"] = "status";
    doc["printer_connected"] = connected;
    doc["usb_vid_pid"] = vidPid;
    if (ieee1284.length() > 0) {
        doc["device_id_str"] = ieee1284;
    }
    if (usbDebug.length() > 0) {
        doc["usb_debug"] = usbDebug;
    }
    if (connected && portStatus >= 0) {
        doc["port_status"] = portStatus;
        doc["paper_empty"] = ((portStatus & 0x20) != 0);
        doc["selected"] = ((portStatus & 0x10) != 0);
        doc["port_error"] = ((portStatus & 0x08) == 0);
    }
    String out;
    serializeJson(doc, out);
    return out;
}

inline String buildAckJson(const String &jobId, uint32_t seq) {
    StaticJsonDocument<192> doc;
    doc["type"] = "ack";
    doc["job_id"] = jobId;
    doc["seq"] = seq;
    String out;
    serializeJson(doc, out);
    return out;
}

inline String buildJobDoneJson(const String &jobId, uint32_t totalBytes) {
    StaticJsonDocument<256> doc;
    doc["type"] = "job_done";
    doc["job_id"] = jobId;
    doc["total_bytes"] = totalBytes;
    String out;
    serializeJson(doc, out);
    return out;
}

inline String buildErrorJson(const String &code, const String &detail, const String &jobId = "") {
    StaticJsonDocument<384> doc;
    doc["type"] = "error";
    doc["code"] = code;
    doc["detail"] = detail;
    if (jobId.length() > 0) {
        doc["job_id"] = jobId;
    }
    String out;
    serializeJson(doc, out);
    return out;
}

inline String buildPingJson() {
    return "{\"type\":\"ping\"}";
}

inline String buildPongJson() {
    return "{\"type\":\"pong\"}";
}
