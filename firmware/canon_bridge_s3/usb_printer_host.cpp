#include "usb_printer_host.h"
#include <string.h>
#include "soc/usb_dwc_struct.h"

volatile uint32_t UsbPrinterHost::_enumHits = 0;
volatile uint16_t UsbPrinterHost::_lastEnumVid = 0;
volatile uint16_t UsbPrinterHost::_lastEnumPid = 0;
volatile uint8_t UsbPrinterHost::_lastEnumClass = 0;

bool UsbPrinterHost::enumFilterCallback(const usb_device_desc_t *devDesc, uint8_t *bConfigurationValue) {
    // Arduino ESP32 core 3.3.11+ enables CONFIG_USB_HOST_ENABLE_ENUM_FILTER_CALLBACK=1;
    // a NULL callback causes ESP-IDF to silently reject every hub and USB device.
    // Allow USB Hubs (0x09), Printer Class (0x07), and Canon devices (0x04A9);
    // skip extra hub peripherals (e.g. LAN/SD/Billboard) before enum.c requests strings.
    if (bConfigurationValue) {
        *bConfigurationValue = 1;
    }
    if (!devDesc) {
        return false;
    }
    _enumHits++;
    _lastEnumVid = devDesc->idVendor;
    _lastEnumPid = devDesc->idProduct;
    _lastEnumClass = devDesc->bDeviceClass;

    const bool isHub = (devDesc->bDeviceClass == 0x09);
    const bool isPrinter = (devDesc->bDeviceClass == USB_CLASS_PRINTER) || (devDesc->idVendor == CANON_USB_VID);
    return isHub || isPrinter;
}

UsbPrinterHost::UsbPrinterHost()
    : _clientHdl(nullptr),
      _devHdl(nullptr),
      _connected(false),
      _closing(false),
      _pendingDeviceInit(false),
      _pendingCleanup(false),
      _pendingDebugNotify(false),
      _ifaceNum(0),
      _altSetting(0),
      _ifaceProto(0),
      _epOutAddr(0),
      _epInAddr(0),
      _epOutMps(64),
      _epInMps(64),
      _vid(0),
      _pid(0),
      _outHead(0),
      _outTail(0),
      _outCount(0),
      _bulkInXfer(nullptr),
      _ctrlXfer(nullptr),
      _bulkInInFlight(false),
      _bulkInActive(false),
      _ctrlInFlight(false),
      _ctrlSem(nullptr),
      _inHead(0),
      _inTail(0),
      _ringMux(portMUX_INITIALIZER_UNLOCKED),
      _outMux(portMUX_INITIALIZER_UNLOCKED),
      _debugMux(portMUX_INITIALIZER_UNLOCKED),
      _statusCb(nullptr),
      _outDoneCb(nullptr),
      _cbCtx(nullptr) {
    memset(_outSlots, 0, sizeof(_outSlots));
    for (int i = 0; i < BRIDGE_USB_OUT_SLOTS; i++) {
        _outSlots[i].owner = this;
    }
}

bool UsbPrinterHost::begin(StatusCallback statusCb, BulkOutDoneCallback outDoneCb, void *ctx) {
    _statusCb = statusCb;
    _outDoneCb = outDoneCb;
    _cbCtx = ctx;

    _ctrlSem = xSemaphoreCreateBinary();
    if (!_ctrlSem) {
        Serial.println("[USB] Failed to allocate FreeRTOS semaphore");
        return false;
    }

    usb_host_config_t hostCfg = {};
    hostCfg.skip_phy_setup = false;
    hostCfg.root_port_unpowered = false;
    hostCfg.intr_flags = ESP_INTR_FLAG_LEVEL1;
#if defined(CONFIG_USB_HOST_ENABLE_ENUM_FILTER_CALLBACK) && CONFIG_USB_HOST_ENABLE_ENUM_FILTER_CALLBACK
    hostCfg.enum_filter_cb = UsbPrinterHost::enumFilterCallback;
#endif

    esp_err_t err = usb_host_install(&hostCfg);
    if (err != ESP_OK) {
        Serial.printf("[USB] usb_host_install failed: 0x%x\n", err);
        return false;
    }

    // Register client before starting usb_lib task so devices already present on boot never miss NEW_DEV.
    usb_host_client_config_t clientCfg = {};
    clientCfg.is_synchronous = false;
    clientCfg.max_num_event_msg = 6;
    clientCfg.async.client_event_callback = UsbPrinterHost::clientEventCallback;
    clientCfg.async.callback_arg = this;

    err = usb_host_client_register(&clientCfg, &_clientHdl);
    if (err != ESP_OK) {
        Serial.printf("[USB] usb_host_client_register failed: 0x%x\n", err);
        return false;
    }
    Serial.println("[USB] Native USB Host installed (GPIO19=D-, GPIO20=D+ / J1)");

    if (xTaskCreatePinnedToCore(usbLibTaskEntry, "usb_lib", 4096, this, 10, nullptr, 0) != pdPASS) {
        Serial.println("[USB] Failed to create usb_lib task");
        return false;
    }
    if (xTaskCreatePinnedToCore(usbClientTaskEntry, "usb_client", 6144, this, 9, nullptr, 0) != pdPASS) {
        Serial.println("[USB] Failed to create usb_client task");
        return false;
    }
    return true;
}

bool UsbPrinterHost::isConnected() const { return _connected; }
String UsbPrinterHost::vidPid() const { return _vidPid; }
String UsbPrinterHost::ieee1284Id() const { return _ieee1284; }
String UsbPrinterHost::descriptorSummary() const { return _descSummary; }
uint32_t UsbPrinterHost::enumHits() const { return _enumHits; }
uint8_t UsbPrinterHost::ifaceProto() const { return _ifaceProto; }
String UsbPrinterHost::usbDebug() const {
    portENTER_CRITICAL(&_debugMux);
    String copy = _usbDebug;
    portEXIT_CRITICAL(&_debugMux);
    if (copy.length() == 0 && _enumHits > 0) {
        char buf[48];
        snprintf(buf, sizeof(buf), "enum#%lu(%04x:%04x c=%02x)",
                 (unsigned long)_enumHits,
                 (unsigned)_lastEnumVid,
                 (unsigned)_lastEnumPid,
                 (unsigned)_lastEnumClass);
        return String(buf);
    }
    return copy;
}
String UsbPrinterHost::usbPhyDiag() const {
    uint32_t hprt = USB_DWC.hprt_reg.val;
    uint32_t gotg = USB_DWC.gotgctl_reg.val;
    unsigned ln = (hprt >> 10) & 0x3;
    unsigned pwr = (hprt >> 12) & 0x1;
    unsigned conn = hprt & 0x1;
    unsigned mod = (gotg >> 21) & 0x1;
    unsigned av = (gotg >> 18) & 0x1;
    unsigned bv = (gotg >> 19) & 0x1;
    char buf[72];
    snprintf(buf, sizeof(buf), "phy(ln=%u pwr=%u conn=%u mod=%u av=%u bv=%u)",
             ln, pwr, conn, mod, av, bv);
    return String(buf);
}

void UsbPrinterHost::appendUsbDebug(const char *note) {
    if (!note || !*note) return;
    portENTER_CRITICAL(&_debugMux);
    if (_usbDebug.length() > 0) _usbDebug += "; ";
    _usbDebug += note;
    if (_usbDebug.length() > 140) {
        _usbDebug = _usbDebug.substring(_usbDebug.length() - 140);
    }
    _pendingDebugNotify = true;
    portEXIT_CRITICAL(&_debugMux);
}
bool UsbPrinterHost::canQueueBulkOut() const { return _connected && !_closing && (_outCount < BRIDGE_USB_OUT_SLOTS); }
uint8_t UsbPrinterHost::pendingOutCount() const { return _outCount; }

bool UsbPrinterHost::allTransfersIdle() const {
    if (_bulkInInFlight || _ctrlInFlight) return false;
    for (int i = 0; i < BRIDGE_USB_OUT_SLOTS; i++) {
        if (_outSlots[i].inFlight || _outSlots[i].borrowed) return false;
    }
    return true;
}

void UsbPrinterHost::usbLibTaskEntry(void *arg) {
    (void)arg;
    while (true) {
        uint32_t eventFlags = 0;
        esp_err_t err = usb_host_lib_handle_events(portMAX_DELAY, &eventFlags);
        if (err == ESP_OK && (eventFlags & USB_HOST_LIB_EVENT_FLAGS_NO_CLIENTS)) {
            usb_host_device_free_all();
        }
    }
}

void UsbPrinterHost::usbClientTaskEntry(void *arg) {
    UsbPrinterHost *self = static_cast<UsbPrinterHost *>(arg);
    while (true) {
        usb_host_client_handle_events(self->_clientHdl, pdMS_TO_TICKS(10));
        if (self->_pendingCleanup && self->allTransfersIdle()) {
            self->finalizeCleanup();
        }
    }
}

void UsbPrinterHost::poll() {
    if (_pendingDeviceInit && !_closing && _devHdl) {
        _pendingDeviceInit = false;
        queryDeviceId();

        portENTER_CRITICAL(&_ringMux);
        _inHead = 0;
        _inTail = 0;
        portEXIT_CRITICAL(&_ringMux);

        portENTER_CRITICAL(&_outMux);
        _outHead = 0;
        _outTail = 0;
        _outCount = 0;
        for (int i = 0; i < BRIDGE_USB_OUT_SLOTS; i++) {
            _outSlots[i].borrowed = false;
            _outSlots[i].aborted = false;
            _outSlots[i].inFlight = false;
            _outSlots[i].completed = false;
        }
        portEXIT_CRITICAL(&_outMux);

        _connected = true;
        _bulkInActive = false;
        notifyStatus();
    } else if (_pendingDebugNotify) {
        _pendingDebugNotify = false;
        notifyStatus();
    }

    // Drain completed Bulk OUT slots in submission order and notify callback
    while (true) {
        OutSlot snapshot;
        bool hasDone = false;

        portENTER_CRITICAL(&_outMux);
        if (_outCount > 0 && _outSlots[_outTail].completed) {
            snapshot = _outSlots[_outTail];
            _outSlots[_outTail].completed = false;
            _outTail = (_outTail + 1) % BRIDGE_USB_OUT_SLOTS;
            _outCount--;
            hasDone = true;
        }
        portEXIT_CRITICAL(&_outMux);

        if (!hasDone) break;
        if (snapshot.aborted) continue;

        bool ok = (snapshot.status == USB_TRANSFER_STATUS_COMPLETED) &&
                  (snapshot.actualLen == static_cast<int>(snapshot.requestedLen));
        const char *errDetail = nullptr;
        if (!ok) {
            if (snapshot.status == USB_TRANSFER_STATUS_STALL && _devHdl && _epOutAddr) {
                usb_host_endpoint_clear(_devHdl, _epOutAddr);
                errDetail = "USB Bulk OUT stalled";
            } else {
                errDetail = "USB Bulk OUT transfer failed";
            }
        }
        if (_outDoneCb) {
            _outDoneCb(snapshot.seq, static_cast<uint32_t>(snapshot.actualLen), ok, errDetail, _cbCtx);
        }
    }
}

void UsbPrinterHost::clientEventCallback(const usb_host_client_event_msg_t *eventMsg, void *arg) {
    UsbPrinterHost *self = static_cast<UsbPrinterHost *>(arg);
    if (!eventMsg || !self) return;

    if (eventMsg->event == USB_HOST_CLIENT_EVENT_NEW_DEV) {
        self->handleNewDevice(eventMsg->new_dev.address);
    } else if (eventMsg->event == USB_HOST_CLIENT_EVENT_DEV_GONE) {
        self->handleDeviceGone(eventMsg->dev_gone.dev_hdl);
    }
}

void UsbPrinterHost::handleNewDevice(uint8_t devAddr) {
    if (_devHdl != nullptr) {
        Serial.println("[USB] Printer already open; ignoring extra USB device");
        return;
    }

    Serial.printf("[USB] New device enumerated at address %u\n", devAddr);
    usb_device_handle_t cand = nullptr;
    esp_err_t err = usb_host_device_open(_clientHdl, devAddr, &cand);
    if (err != ESP_OK || !cand) {
        Serial.printf("[USB] usb_host_device_open failed: 0x%x\n", err);
        appendUsbDebug("open_err");
        return;
    }

    const usb_device_desc_t *devDesc = nullptr;
    if (usb_host_get_device_descriptor(cand, &devDesc) != ESP_OK || !devDesc) {
        Serial.println("[USB] Failed to read device descriptor");
        usb_host_device_close(_clientHdl, cand);
        return;
    }

    uint16_t vid = devDesc->idVendor;
    uint16_t pid = devDesc->idProduct;

    const usb_config_desc_t *cfgDesc = nullptr;
    if (usb_host_get_active_config_descriptor(cand, &cfgDesc) != ESP_OK || !cfgDesc) {
        Serial.println("[USB] Failed to read active config descriptor");
        usb_host_device_close(_clientHdl, cand);
        return;
    }

    String summary;
    summary.reserve(512);
    char line[128];
    snprintf(line, sizeof(line), "VID=%04x PID=%04x bcdUSB=%04x bNumInterfaces=%u\n",
             vid, pid, devDesc->bcdUSB, cfgDesc->bNumInterfaces);
    summary += line;

    bool foundPrinter = false;
    int bestScore = -1;
    uint8_t chosenIface = 0;
    uint8_t chosenAlt = 0;
    uint8_t chosenProto = 0;
    uint8_t chosenEpOut = 0;
    uint8_t chosenEpIn = 0;
    uint16_t chosenOutMps = 64;
    uint16_t chosenInMps = 64;

    int offset = 0;
    const usb_standard_desc_t *cur = reinterpret_cast<const usb_standard_desc_t *>(cfgDesc);
    const usb_intf_desc_t *curIntf = nullptr;

    bool curIsPrinter = false;
    uint8_t candOut = 0, candIn = 0;
    uint16_t candOutMps = 64, candInMps = 64;

    auto commitCandidate = [&]() {
        if (curIntf && curIsPrinter && candOut != 0) {
            int score = 0;
            if (curIntf->bInterfaceProtocol == USB_PRINTER_PROTO_BIDIR && candIn != 0) {
                score = 40;
            } else if (curIntf->bInterfaceProtocol == USB_PRINTER_PROTO_IPP && candIn != 0) {
                score = 30;
            } else if (candIn != 0) {
                score = 20;
            } else {
                score = 10;
            }
            if (curIntf->bAlternateSetting == 0) {
                score += 5;
            }
            if (!foundPrinter || score > bestScore) {
                foundPrinter = true;
                bestScore = score;
                chosenIface = curIntf->bInterfaceNumber;
                chosenAlt = curIntf->bAlternateSetting;
                chosenProto = curIntf->bInterfaceProtocol;
                chosenEpOut = candOut;
                chosenEpIn = candIn;
                chosenOutMps = candOutMps;
                chosenInMps = candInMps;
            }
        }
    };

    while (cur != nullptr) {
        if (cur->bDescriptorType == USB_B_DESCRIPTOR_TYPE_INTERFACE) {
            commitCandidate();
            curIntf = reinterpret_cast<const usb_intf_desc_t *>(cur);
            curIsPrinter = (curIntf->bInterfaceClass == USB_CLASS_PRINTER);
            candOut = 0;
            candIn = 0;
            candOutMps = 64;
            candInMps = 64;
            snprintf(line, sizeof(line), "  IF#%u alt=%u class=0x%02x sub=0x%02x proto=0x%02x eps=%u\n",
                     curIntf->bInterfaceNumber, curIntf->bAlternateSetting,
                     curIntf->bInterfaceClass, curIntf->bInterfaceSubClass,
                     curIntf->bInterfaceProtocol, curIntf->bNumEndpoints);
            summary += line;
        } else if (cur->bDescriptorType == USB_B_DESCRIPTOR_TYPE_ENDPOINT && curIntf) {
            const usb_ep_desc_t *ep = reinterpret_cast<const usb_ep_desc_t *>(cur);
            usb_transfer_type_t xtype = USB_EP_DESC_GET_XFERTYPE(ep);
            int dirIn = USB_EP_DESC_GET_EP_DIR(ep);
            uint16_t mps = USB_EP_DESC_GET_MPS(ep);
            snprintf(line, sizeof(line), "    EP 0x%02x %s type=%d mps=%u\n",
                     ep->bEndpointAddress, dirIn ? "IN" : "OUT", (int)xtype, mps);
            summary += line;

            if (curIsPrinter && xtype == USB_BM_ATTRIBUTES_XFER_BULK) {
                if (dirIn && candIn == 0) {
                    candIn = ep->bEndpointAddress;
                    candInMps = mps > 0 ? mps : 64;
                } else if (!dirIn && candOut == 0) {
                    candOut = ep->bEndpointAddress;
                    candOutMps = mps > 0 ? mps : 64;
                }
            }
        }
        cur = usb_parse_next_descriptor(cur, cfgDesc->wTotalLength, &offset);
    }
    commitCandidate();

    if (!foundPrinter) {
        Serial.printf("[USB] Skipping non-printer %04x:%04x (class=0x%02x)\n", vid, pid, devDesc->bDeviceClass);
        Serial.print(summary);
        char note[40];
        snprintf(note, sizeof(note), "skip(%04x:%04x c=%02x)", vid, pid, devDesc->bDeviceClass);
        appendUsbDebug(note);
        usb_host_device_close(_clientHdl, cand);
        return;
    }

    _devHdl = cand;
    _vid = vid;
    _pid = pid;
    char vpBuf[16];
    snprintf(vpBuf, sizeof(vpBuf), "%04x:%04x", _vid, _pid);
    _vidPid = String(vpBuf);
    _descSummary = summary;
    Serial.println("[USB] Descriptor dump:");
    Serial.print(_descSummary);

    char prnNote[32];
    snprintf(prnNote, sizeof(prnNote), "prn(%04x:%04x)", _vid, _pid);
    appendUsbDebug(prnNote);

    _ifaceNum = chosenIface;
    _altSetting = chosenAlt;
    _ifaceProto = chosenProto;
    _epOutAddr = chosenEpOut;
    _epInAddr = chosenEpIn;
    _epOutMps = chosenOutMps;
    _epInMps = chosenInMps;

    err = usb_host_interface_claim(_clientHdl, _devHdl, _ifaceNum, _altSetting);
    if (err != ESP_OK) {
        Serial.printf("[USB] usb_host_interface_claim(if=%u, alt=%u) failed: 0x%x\n",
                      _ifaceNum, _altSetting, err);
        _closing = true;
        _pendingCleanup = true;
        return;
    }
    Serial.printf("[USB] Claimed Printer IF#%u alt=%u proto=%u OUT=0x%02x (mps=%u) IN=0x%02x (mps=%u)\n",
                  _ifaceNum, _altSetting, _ifaceProto, _epOutAddr, _epOutMps, _epInAddr, _epInMps);

    if (!_ctrlXfer && usb_host_transfer_alloc(1024, 0, &_ctrlXfer) != ESP_OK) {
        Serial.println("[USB] Control transfer allocation failed");
        _closing = true;
        _pendingCleanup = true;
        return;
    }
    for (int i = 0; i < BRIDGE_USB_OUT_SLOTS; i++) {
        if (!_outSlots[i].xfer && usb_host_transfer_alloc(BRIDGE_MAX_CHUNK_BYTES, 0, &_outSlots[i].xfer) != ESP_OK) {
            Serial.printf("[USB] Bulk OUT slot %d allocation failed\n", i);
            _closing = true;
            _pendingCleanup = true;
            return;
        }
    }
    if (_epInAddr != 0 && !_bulkInXfer) {
        if (usb_host_transfer_alloc(BRIDGE_BULK_IN_BUF_LEN, 0, &_bulkInXfer) != ESP_OK) {
            Serial.println("[USB] Bulk IN transfer allocation failed");
            _closing = true;
            _pendingCleanup = true;
            return;
        }
    }

    _closing = false;
    _pendingCleanup = false;
    _pendingDeviceInit = true;
}

void UsbPrinterHost::handleDeviceGone(usb_device_handle_t devHdl) {
    if (devHdl != _devHdl) return;
    Serial.println("[USB] Printer disconnected");
    _closing = true;
    _connected = false;
    _pendingDeviceInit = false;
    _pendingCleanup = true;

    if (_epOutAddr) {
        usb_host_endpoint_halt(_devHdl, _epOutAddr);
        usb_host_endpoint_flush(_devHdl, _epOutAddr);
    }
    if (_epInAddr) {
        usb_host_endpoint_halt(_devHdl, _epInAddr);
        usb_host_endpoint_flush(_devHdl, _epInAddr);
    }
    notifyStatus();
}

void UsbPrinterHost::finalizeCleanup() {
    _pendingCleanup = false;
    _closing = true;
    _connected = false;
    _pendingDeviceInit = false;

    if (_devHdl) {
        if (_epOutAddr || _epInAddr) {
            usb_host_interface_release(_clientHdl, _devHdl, _ifaceNum);
        }
        usb_host_device_close(_clientHdl, _devHdl);
        _devHdl = nullptr;
    }

    for (int i = 0; i < BRIDGE_USB_OUT_SLOTS; i++) {
        if (_outSlots[i].xfer && !_outSlots[i].inFlight) {
            usb_host_transfer_free(_outSlots[i].xfer);
            _outSlots[i].xfer = nullptr;
        }
        _outSlots[i].borrowed = false;
        _outSlots[i].aborted = false;
        _outSlots[i].inFlight = false;
        _outSlots[i].completed = false;
    }
    if (_bulkInXfer && !_bulkInInFlight) {
        usb_host_transfer_free(_bulkInXfer);
        _bulkInXfer = nullptr;
    }
    if (_ctrlXfer && !_ctrlInFlight) {
        usb_host_transfer_free(_ctrlXfer);
        _ctrlXfer = nullptr;
    }

    portENTER_CRITICAL(&_outMux);
    _outHead = 0;
    _outTail = 0;
    _outCount = 0;
    portEXIT_CRITICAL(&_outMux);

    _ifaceNum = 0;
    _altSetting = 0;
    _ifaceProto = 0;
    _epOutAddr = 0;
    _epInAddr = 0;
    _vid = 0;
    _pid = 0;
    _vidPid = "";
    _ieee1284 = "";
    _bulkInInFlight = false;
    _bulkInActive = false;
    _ctrlInFlight = false;
}

void UsbPrinterHost::ctrlCallback(usb_transfer_t *transfer) {
    UsbPrinterHost *self = static_cast<UsbPrinterHost *>(transfer->context);
    if (!self) return;
    self->_ctrlInFlight = false;
    xSemaphoreGive(self->_ctrlSem);
}

bool UsbPrinterHost::submitControlSync(uint8_t bmRequestType, uint8_t bRequest,
                                       uint16_t wValue, uint16_t wIndex,
                                       uint8_t *data, uint16_t wLength,
                                       uint16_t *actualLenOut, uint32_t timeoutMs) {
    if (!_devHdl || !_ctrlXfer || _closing) return false;
    if (USB_SETUP_PACKET_SIZE + wLength > _ctrlXfer->data_buffer_size) return false;

    while (xSemaphoreTake(_ctrlSem, 0) == pdTRUE) {}

    usb_setup_packet_t *setup = reinterpret_cast<usb_setup_packet_t *>(_ctrlXfer->data_buffer);
    setup->bmRequestType = bmRequestType;
    setup->bRequest = bRequest;
    setup->wValue = wValue;
    setup->wIndex = wIndex;
    setup->wLength = wLength;

    if ((bmRequestType & USB_BM_REQUEST_TYPE_DIR_IN) == 0 && data && wLength > 0) {
        memcpy(_ctrlXfer->data_buffer + USB_SETUP_PACKET_SIZE, data, wLength);
    }

    _ctrlXfer->device_handle = _devHdl;
    _ctrlXfer->bEndpointAddress = 0;
    _ctrlXfer->num_bytes = USB_SETUP_PACKET_SIZE + wLength;
    _ctrlXfer->callback = UsbPrinterHost::ctrlCallback;
    _ctrlXfer->context = this;
    _ctrlInFlight = true;

    esp_err_t err = usb_host_transfer_submit_control(_clientHdl, _ctrlXfer);
    if (err != ESP_OK) {
        _ctrlInFlight = false;
        return false;
    }

    if (xSemaphoreTake(_ctrlSem, pdMS_TO_TICKS(timeoutMs)) != pdTRUE) {
        return false;
    }
    if (_ctrlXfer->status != USB_TRANSFER_STATUS_COMPLETED) {
        return false;
    }

    uint16_t dataBytes = 0;
    if (_ctrlXfer->actual_num_bytes > USB_SETUP_PACKET_SIZE) {
        dataBytes = static_cast<uint16_t>(_ctrlXfer->actual_num_bytes - USB_SETUP_PACKET_SIZE);
        if ((bmRequestType & USB_BM_REQUEST_TYPE_DIR_IN) != 0 && data && dataBytes > 0) {
            uint16_t toCopy = dataBytes < wLength ? dataBytes : wLength;
            memcpy(data, _ctrlXfer->data_buffer + USB_SETUP_PACKET_SIZE, toCopy);
        }
    }
    if (actualLenOut) *actualLenOut = dataBytes;
    return true;
}

bool UsbPrinterHost::queryDeviceId() {
    uint8_t buf[512];
    memset(buf, 0, sizeof(buf));
    uint16_t got = 0;
    uint16_t wIndexSpec = (static_cast<uint16_t>(_ifaceNum) << 8) | _altSetting;
    bool ok = submitControlSync(0xA1, 0x00, 0x0000, wIndexSpec, buf, sizeof(buf) - 1, &got, 2000);
    if ((!ok || got <= 2) && _ifaceNum != 0) {
        memset(buf, 0, sizeof(buf));
        got = 0;
        ok = submitControlSync(0xA1, 0x00, 0x0000, _ifaceNum, buf, sizeof(buf) - 1, &got, 2000);
    }
    if (!ok || got <= 2) {
        Serial.println("[USB] GET_DEVICE_ID returned no data");
        _ieee1284 = "";
        return false;
    }
    uint16_t declLen = (static_cast<uint16_t>(buf[0]) << 8) | buf[1];
    size_t strLen = got > 2 ? got - 2 : 0;
    if (declLen > 2 && (declLen - 2) < strLen) {
        strLen = declLen - 2;
    }
    buf[2 + strLen] = '\0';
    _ieee1284 = String(reinterpret_cast<const char *>(&buf[2]));
    Serial.printf("[USB] IEEE-1284 ID: %s\n", _ieee1284.c_str());
    return true;
}

bool UsbPrinterHost::getPortStatus(uint8_t *statusOut) {
    uint8_t val = 0;
    uint16_t got = 0;
    if (!submitControlSync(0xA1, 0x01, 0x0000, _ifaceNum, &val, 1, &got, 2000) || got < 1) {
        return false;
    }
    if (statusOut) *statusOut = val;
    return true;
}

bool UsbPrinterHost::softReset() {
    if (!_connected || !_devHdl) return false;
    bool ok = submitControlSync(0x21, 0x02, 0x0000, _ifaceNum, nullptr, 0, nullptr, 2000);
    Serial.printf("[USB] SOFT_RESET -> %s\n", ok ? "OK" : "FAIL");
    return ok;
}

void UsbPrinterHost::bulkOutCallback(usb_transfer_t *transfer) {
    OutSlot *slot = static_cast<OutSlot *>(transfer->context);
    if (!slot || !slot->owner) return;
    portENTER_CRITICAL(&slot->owner->_outMux);
    slot->status = transfer->status;
    slot->actualLen = transfer->actual_num_bytes;
    slot->inFlight = false;
    slot->completed = true;
    portEXIT_CRITICAL(&slot->owner->_outMux);
}

int UsbPrinterHost::acquireOutSlot(uint8_t **bufOut, size_t *capOut) {
    if (!_connected || _closing || !_devHdl || !bufOut || !capOut) return -1;

    int chosen = -1;
    portENTER_CRITICAL(&_outMux);
    if (_outCount < BRIDGE_USB_OUT_SLOTS) {
        OutSlot *slot = &_outSlots[_outHead];
        if (slot->xfer && !slot->borrowed && !slot->inFlight && !slot->completed) {
            slot->borrowed = true;
            chosen = static_cast<int>(_outHead);
            _outHead = (_outHead + 1) % BRIDGE_USB_OUT_SLOTS;
            _outCount++;
        }
    }
    portEXIT_CRITICAL(&_outMux);

    if (chosen < 0) return -1;
    _outSlots[chosen].aborted = false;
    *bufOut = _outSlots[chosen].xfer->data_buffer;
    *capOut = _outSlots[chosen].xfer->data_buffer_size;
    return chosen;
}

void UsbPrinterHost::abortOutSlot(int slotIdx) {
    if (slotIdx < 0 || slotIdx >= BRIDGE_USB_OUT_SLOTS) return;
    portENTER_CRITICAL(&_outMux);
    OutSlot *slot = &_outSlots[slotIdx];
    if (slot->borrowed) {
        slot->borrowed = false;
        slot->aborted = true;
        slot->inFlight = false;
        slot->completed = true;
        slot->requestedLen = 0;
        slot->actualLen = 0;
        slot->status = USB_TRANSFER_STATUS_CANCELED;
    }
    portEXIT_CRITICAL(&_outMux);
}

bool UsbPrinterHost::submitOutSlot(int slotIdx, size_t len, uint32_t seq) {
    if (slotIdx < 0 || slotIdx >= BRIDGE_USB_OUT_SLOTS) return false;
    if (len == 0) {
        abortOutSlot(slotIdx);
        return true;
    }
    if (!_connected || _closing || !_devHdl || len > BRIDGE_MAX_CHUNK_BYTES) {
        abortOutSlot(slotIdx);
        return false;
    }

    OutSlot *slot = &_outSlots[slotIdx];
    portENTER_CRITICAL(&_outMux);
    if (!slot->borrowed || !slot->xfer) {
        portEXIT_CRITICAL(&_outMux);
        return false;
    }
    slot->borrowed = false;
    slot->inFlight = true;
    slot->completed = false;
    slot->seq = seq;
    slot->requestedLen = len;
    slot->actualLen = 0;
    portEXIT_CRITICAL(&_outMux);

    slot->xfer->device_handle = _devHdl;
    slot->xfer->bEndpointAddress = _epOutAddr;
    slot->xfer->num_bytes = static_cast<int>(len);
    slot->xfer->flags = 0;
    slot->xfer->callback = UsbPrinterHost::bulkOutCallback;
    slot->xfer->context = slot;

    esp_err_t err = usb_host_transfer_submit(slot->xfer);
    if (err != ESP_OK) {
        Serial.printf("[USB] Bulk OUT async submit failed: 0x%x\n", err);
        portENTER_CRITICAL(&_outMux);
        slot->inFlight = false;
        slot->completed = true;
        slot->status = USB_TRANSFER_STATUS_ERROR;
        slot->actualLen = 0;
        portEXIT_CRITICAL(&_outMux);
        return false;
    }
    return true;
}

bool UsbPrinterHost::queueBulkOut(const uint8_t *data, size_t len, uint32_t seq) {
    if (!data || len == 0) return true;
    if (len > BRIDGE_MAX_CHUNK_BYTES) return false;
    uint8_t *buf = nullptr;
    size_t cap = 0;
    int slotIdx = acquireOutSlot(&buf, &cap);
    if (slotIdx < 0 || cap < len) {
        if (slotIdx >= 0) abortOutSlot(slotIdx);
        return false;
    }
    memcpy(buf, data, len);
    return submitOutSlot(slotIdx, len, seq);
}

bool UsbPrinterHost::writeBulkOut(const uint8_t *data, size_t len, uint32_t timeoutMs) {
    if (!data || len == 0) return true;
    if (!_connected || _closing || !_devHdl) return false;

    size_t offset = 0;
    uint32_t seq = 0;
    uint32_t start = millis();
    while (offset < len) {
        poll();
        if (!_connected || _closing) return false;
        if (millis() - start > timeoutMs) return false;
        if (!canQueueBulkOut()) {
            delay(1);
            continue;
        }
        size_t chunk = len - offset;
        if (chunk > BRIDGE_MAX_CHUNK_BYTES) chunk = BRIDGE_MAX_CHUNK_BYTES;
        if (!queueBulkOut(data + offset, chunk, seq++)) {
            return false;
        }
        offset += chunk;
    }
    while (pendingOutCount() > 0) {
        poll();
        if (!_connected || _closing) return false;
        if (millis() - start > timeoutMs) return false;
        delay(1);
    }
    return true;
}

void UsbPrinterHost::setBulkInActive(bool active) {
    _bulkInActive = active;
    if (active && _connected && !_closing && _devHdl) {
        startBulkInLoop();
    }
}

void UsbPrinterHost::bulkInCallback(usb_transfer_t *transfer) {
    UsbPrinterHost *self = static_cast<UsbPrinterHost *>(transfer->context);
    if (!self) return;
    self->_bulkInInFlight = false;

    if (self->_closing || !self->_connected || !self->_devHdl) {
        return;
    }

    if (transfer->status == USB_TRANSFER_STATUS_COMPLETED && transfer->actual_num_bytes > 0) {
        self->pushInRing(transfer->data_buffer, static_cast<size_t>(transfer->actual_num_bytes));
    } else if (transfer->status == USB_TRANSFER_STATUS_STALL) {
        usb_host_endpoint_clear(self->_devHdl, self->_epInAddr);
    } else if (transfer->status == USB_TRANSFER_STATUS_NO_DEVICE || transfer->status == USB_TRANSFER_STATUS_CANCELED) {
        return;
    }

    if (self->_bulkInActive) {
        self->startBulkInLoop();
    }
}

void UsbPrinterHost::startBulkInLoop() {
    if (!_connected || _closing || !_devHdl || !_bulkInXfer || _epInAddr == 0 || _bulkInInFlight) {
        return;
    }
    uint16_t mps = _epInMps > 0 ? _epInMps : 64;
    size_t reqBytes = (_bulkInXfer->data_buffer_size / mps) * mps;
    if (reqBytes == 0) reqBytes = mps;

    _bulkInXfer->device_handle = _devHdl;
    _bulkInXfer->bEndpointAddress = _epInAddr;
    _bulkInXfer->num_bytes = static_cast<int>(reqBytes);
    _bulkInXfer->flags = 0;
    _bulkInXfer->callback = UsbPrinterHost::bulkInCallback;
    _bulkInXfer->context = this;
    _bulkInInFlight = true;

    esp_err_t err = usb_host_transfer_submit(_bulkInXfer);
    if (err != ESP_OK) {
        _bulkInInFlight = false;
    }
}

void UsbPrinterHost::pushInRing(const uint8_t *data, size_t len) {
    portENTER_CRITICAL(&_ringMux);
    for (size_t i = 0; i < len; i++) {
        size_t nextHead = (_inHead + 1) % BRIDGE_IN_RING_SIZE;
        if (nextHead == _inTail) {
            _inTail = (_inTail + 1) % BRIDGE_IN_RING_SIZE;
        }
        _inRing[_inHead] = data[i];
        _inHead = nextHead;
    }
    portEXIT_CRITICAL(&_ringMux);
}

size_t UsbPrinterHost::readBulkIn(uint8_t *outBuf, size_t maxLen) {
    if (!outBuf || maxLen == 0) return 0;
    size_t count = 0;
    portENTER_CRITICAL(&_ringMux);
    while (count < maxLen && _inTail != _inHead) {
        outBuf[count++] = _inRing[_inTail];
        _inTail = (_inTail + 1) % BRIDGE_IN_RING_SIZE;
    }
    portEXIT_CRITICAL(&_ringMux);
    return count;
}

void UsbPrinterHost::notifyStatus() {
    if (_statusCb) {
        _statusCb(_connected, _vidPid, _ieee1284, _cbCtx);
    }
}
