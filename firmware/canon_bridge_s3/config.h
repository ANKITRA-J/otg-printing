#pragma once

// Compile-time defaults (can be overridden at runtime via Serial CLI and saved in NVS)
#define DEFAULT_WIFI_SSID       ""
#define DEFAULT_WIFI_PASS       ""
#define DEFAULT_WS_URL          ""
#define DEFAULT_DEVICE_ID       "device1"
#define DEFAULT_DEVICE_TOKEN    "change-me-device-token"
#define DEFAULT_TLS_INSECURE    false

#define BRIDGE_FW_VERSION       "1.2.0-shrike-fi"

// Vicharak Shrike-Fi hardware pins (verified from shrike-fi_schematics.pdf v1_r0.3)
// Native USB: GPIO19 (D-), GPIO20 (D+) -> USB-C J1 (POWER)
// UART0 Serial: GPIO43 (TX), GPIO44 (RX) -> CH340/CH9102 -> USB-C J2 (UART)
// Built-in ESP32-S3 user LED: GPIO21 (D13, active HIGH)
#define SHRIKE_MCU_LED_PIN      21

// Local direct Wi-Fi endpoints (zero Mac / zero Cloud required)
#define BRIDGE_LAN_HTTP_PORT    9101
#define BRIDGE_LAN_STREAM_PORT  9102
#define BRIDGE_MDNS_HOST        "canon-g2770"
#define BRIDGE_MDNS_SERVICE     "canonbridge"

// USB Host & Bridge stream buffers
#define BRIDGE_MAX_CHUNK_BYTES  16384
#define BRIDGE_ZLIB_INBUF_BYTES 8192
#define BRIDGE_USB_OUT_SLOTS    2
#define BRIDGE_BULK_IN_BUF_LEN  1024
#define BRIDGE_IN_RING_SIZE     4096
#define BRIDGE_USB_WRITE_TIMEOUT_MS 180000
#define BRIDGE_PORT_STATUS_POLL_MS  2500

// Canon USB Vendor ID & Printer interface protocols (Class 0x07, SubClass 0x01)
#define CANON_USB_VID           0x04A9
#define USB_PRINTER_PROTO_UNI   1
#define USB_PRINTER_PROTO_BIDIR 2
#define USB_PRINTER_PROTO_IPP   4

// Keepalive intervals
#define BRIDGE_PING_INTERVAL_MS 15000
#define BRIDGE_PONG_TIMEOUT_MS  45000
