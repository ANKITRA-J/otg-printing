#pragma once

#include <Arduino.h>
#include "usb/usb_host.h"
#include "freertos/FreeRTOS.h"
#include "freertos/semphr.h"
#include "config.h"

class UsbPrinterHost {
public:
    typedef void (*StatusCallback)(bool connected, const String &vidPid, const String &ieee1284, void *ctx);
    typedef void (*BulkOutDoneCallback)(uint32_t seq, uint32_t bytesSent, bool ok, const char *errDetail, void *ctx);

    UsbPrinterHost();

    bool begin(StatusCallback statusCb, BulkOutDoneCallback outDoneCb, void *ctx);
    void poll();
    bool isConnected() const;
    String vidPid() const;
    String ieee1284Id() const;
    String descriptorSummary() const;
    String usbDebug() const;
    String usbPhyDiag() const;
    uint32_t enumHits() const;
    uint8_t ifaceProto() const;

    // Zero-copy async Bulk OUT API: acquire a free DMA slot, fill it, then submit or abort.
    int acquireOutSlot(uint8_t **bufOut, size_t *capOut);
    bool submitOutSlot(int slotIdx, size_t len, uint32_t seq);
    void abortOutSlot(int slotIdx);

    // Async pipelined Bulk OUT API (returns false if printer disconnected or all slots busy)
    bool canQueueBulkOut() const;
    uint8_t pendingOutCount() const;
    bool queueBulkOut(const uint8_t *data, size_t len, uint32_t seq);

    // Synchronous helper for small CLI tests (drains queue first)
    bool writeBulkOut(const uint8_t *data, size_t len, uint32_t timeoutMs = BRIDGE_USB_WRITE_TIMEOUT_MS);

    size_t readBulkIn(uint8_t *outBuf, size_t maxLen);
    void setBulkInActive(bool active);
    bool softReset();
    bool getPortStatus(uint8_t *statusOut);

private:
    struct OutSlot {
        UsbPrinterHost *owner;
        usb_transfer_t *xfer;
        volatile bool borrowed;
        volatile bool aborted;
        volatile bool inFlight;
        volatile bool completed;
        uint32_t seq;
        size_t requestedLen;
        int actualLen;
        usb_transfer_status_t status;
    };

    static void usbLibTaskEntry(void *arg);
    static void usbClientTaskEntry(void *arg);
    static bool enumFilterCallback(const usb_device_desc_t *devDesc, uint8_t *bConfigurationValue);
    static void clientEventCallback(const usb_host_client_event_msg_t *eventMsg, void *arg);
    static void bulkOutCallback(usb_transfer_t *transfer);
    static void bulkInCallback(usb_transfer_t *transfer);
    static void ctrlCallback(usb_transfer_t *transfer);

    static volatile uint32_t _enumHits;
    static volatile uint16_t _lastEnumVid;
    static volatile uint16_t _lastEnumPid;
    static volatile uint8_t _lastEnumClass;

    void handleNewDevice(uint8_t devAddr);
    void handleDeviceGone(usb_device_handle_t devHdl);
    void finalizeCleanup();
    bool allTransfersIdle() const;
    bool submitControlSync(uint8_t bmRequestType, uint8_t bRequest, uint16_t wValue, uint16_t wIndex,
                         uint8_t *data, uint16_t wLength, uint16_t *actualLenOut, uint32_t timeoutMs = 3000);
    bool queryDeviceId();
    void startBulkInLoop();
    void pushInRing(const uint8_t *data, size_t len);
    void notifyStatus();
    void appendUsbDebug(const char *note);

    usb_host_client_handle_t _clientHdl;
    usb_device_handle_t _devHdl;
    volatile bool _connected;
    volatile bool _closing;
    volatile bool _pendingDeviceInit;
    volatile bool _pendingCleanup;
    volatile bool _pendingDebugNotify;

    uint8_t _ifaceNum;
    uint8_t _altSetting;
    uint8_t _ifaceProto;
    uint8_t _epOutAddr;
    uint8_t _epInAddr;
    uint16_t _epOutMps;
    uint16_t _epInMps;
    uint16_t _vid;
    uint16_t _pid;

    String _vidPid;
    String _ieee1284;
    String _descSummary;
    String _usbDebug;

    OutSlot _outSlots[BRIDGE_USB_OUT_SLOTS];
    uint8_t _outHead;
    uint8_t _outTail;
    volatile uint8_t _outCount;

    usb_transfer_t *_bulkInXfer;
    usb_transfer_t *_ctrlXfer;
    volatile bool _bulkInInFlight;
    volatile bool _bulkInActive;
    volatile bool _ctrlInFlight;

    SemaphoreHandle_t _ctrlSem;

    uint8_t _inRing[BRIDGE_IN_RING_SIZE];
    volatile size_t _inHead;
    volatile size_t _inTail;
    portMUX_TYPE _ringMux;
    portMUX_TYPE _outMux;
    mutable portMUX_TYPE _debugMux;

    StatusCallback _statusCb;
    BulkOutDoneCallback _outDoneCb;
    void *_cbCtx;
};
