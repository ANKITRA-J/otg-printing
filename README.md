# Canon PIXMA G2770 Print Bridge (Native Android USB-C OTG + Docker/Cloud Relay)

Direct printing & bridge suite for the USB-only **Canon PIXMA G2770** (`VID 0x04A9`, `PID 0x18F5`):
1. **Native Android App (`android/`, `Canon G2770 Print`):** Plug a Type-C phone directly into the G2770 using an ordinary passive USB-C to USB-B cable or USB-C OTG adapter + USB-A-to-USB-B cable — prints PDFs and images straight over USB Host with zero laptop or extra power hub required.
2. **Docker / Oracle Cloud Relay + Web UI (`server/`, `cups-backend/`):** Optional web print portal, IPP queue, and WebSocket bridge (`ws://` / `wss://`) if you also want your phone to act as a wireless receiver for remote printing.

---

## 0. Android App (`Canon G2770 Print` — Direct Type-C OTG)

No root, no paid app, and no PC needed: modern Android USB-C phones act as USB Host natively.

### Features
- **Dual USB Printer Engine:** Automatically speaks **IPP-over-USB** (`Class 7/1/4`, HTTP/1.1 + IPP/2.0 `application/pwg-raster`) with automatic fallback to **Canon IVEC XML + PWG-Raster** (`Class 7/1/2` bulk OUT/IN), plus USB `GET_DEVICE_ID`, `GET_PORT_STATUS`, and `SOFT_RESET` job cancel.
- **Full Native Print Controls:**
  - **Paper Sizes:** A4, A4 Borderless, 4" × 6", 4" × 6" Borderless, 5" × 7", 5" × 7" Borderless, Letter, A5, Legal (native Canon `cnijfilter2` `600 DPI` raster geometry).
  - **Media Types:** Plain Paper, Photo Paper Plus Glossy II, Glossy Photo Paper, Matte Photo Paper, Photo Paper, High Resolution Paper.
  - **Color & Layout:** Color & Black & White, Copies (`1–20`), Scale to Fit, Live-validated Page Ranges (`1-5, 8`), Page Order (`First to Last` / `Reverse`), **All / Odd / Even** with guided manual **2-pass duplex wizard**, official Canon firmware USB maintenance Nozzle Check (`TestPrint` `nozzle_check`) with PWG fallback, and full Apple Light & Dark themes (`Auto` / `Light` / `Dark`).
- **Native Android Integration:**
  - Registers as an Android **System Print Service** (`Settings -> Printing -> Canon G2770 Print`) with live USB attach/permission state tracking so WhatsApp, Chrome, Files, Gallery, and PDF viewers can print directly from the Android Print sheet.
  - Registers as an Android **Share / Open With** target (`SEND`, `SEND_MULTIPLE`, `VIEW`) for PDFs (`application/pdf`, `application/x-pdf`, generic file manager/WhatsApp `*/*` shares) and images (`image/*`).
  - Streams large documents in **256-row banded strips** to avoid OutOfMemory crashes on multi-page PDFs.
- **Optional Android USB Wireless Bridge Mode:** Runs an Android Foreground Service connecting to `server/` over WebSocket (`ws://` / `wss://`) and a remote Cloud Print tab to upload files through the relay.

### Install APK / Build From Source

- Prebuilt Release APK (generated locally under `releases/` or uploaded to GitHub Releases): `releases/CanonG2770Print-v1.0.5.apk` (built from `android/app/build/outputs/apk/release/app-release.apk`)
- Build & run Android unit tests (`minSdk 26`, `targetSdk 34`, JDK 17):
  ```sh
  cd android
  ./gradlew testDebugUnitTest lintDebug assembleRelease
  ```
- Install to a phone connected over ADB:
  ```sh
  adb install -r releases/CanonG2770Print-v1.0.5.apk
  ```

---

## 1. Shrike-Fi Hardware & VBUS Wiring (Optional ESP32-S3 Bridge)

Verified against Vicharak's official `shrike-fi_schematics.pdf` (v1_r0.3):
- **`J2` (USB-C via CH340/CH9102 UART):** Use this port to flash firmware and view/configure the Serial CLI (`115200` baud).
- **`J1` (USB-C native ESP32-S3 `GPIO19=D-`, `GPIO20=D+`):** Plug the Canon G2770 here.
- **VBUS Catch (`D3` Schottky blocking diode):** `J1`'s `VBUS` pin has diode `D3` (`B5817WS-7F`) pointing *into* the board's `VDD_5V` rail. Powering the Shrike-Fi from `J2` does **not** supply 5 V out of `J1`.
  - Use a **USB-C (male) to USB-A (female) OTG adapter** plugged into `J1`.
  - First test if the self-powered G2770 enumerates directly. If it expects VBUS detection, connect a **powered USB 2.0 hub** between `J1` and the printer (or inject 5 V from `VDD_5V` / an external 5 V supply onto the USB-A female `VBUS` pin with common `GND`).
- **Status LED (`GPIO21`):**
  - Slow blink: connecting WiFi / server
  - Medium blink: server connected, waiting for USB printer
  - Solid ON: server connected and G2770 ready
  - Fast blink: printing active job

## 2. Build & Flash Firmware (when Shrike-Fi is plugged into `J2`)

Find your serial port:

```sh
ls /dev/cu.*
```

Compile and flash (uses your installed `arduino-cli` + ESP32 Arduino Core 3.3.12):

```sh
python3 tools/build_flash.py --port /dev/cu.wchusbserialXXXX
```

Open a serial terminal at `115200` baud on `J2` and configure WiFi, server URL, and token (saved to flash NVS):

```text
wifi YOUR_WIFI_SSID YOUR_WIFI_PASSWORD
server ws://YOUR_MAC_LAN_IP:8080/ws/device
auth device1 replace-with-device1-secret-token
status
```

### Phase 3 USB Host Bench Check
Plug the G2770 into `J1` (via OTG adapter / powered hub) and run over `J2` Serial:
```text
usb_info
port_status
```
You should see Canon VID `04a9`, Printer Class `0x07`, Bulk OUT/IN endpoints, and the IEEE-1284 `MFG:Canon;...MDL:G2070 series;...` string.

## 3. Run Locally on Mac (Same Stack as Cloud)

### Option A: Full Linux + Canon Driver Container (Recommended, works on Apple Silicon & Cloud)
Canon's official `cnijfilter2-source-6.81-1` ships both `aarch64` (`arm64`) and `x86_64` libraries and includes `canong2070.ppd` (Ver. 6.60, covering G2770), so Docker/OrbStack runs natively on Apple Silicon without QEMU/Box64:

```sh
cp .env.example .env
# Edit .env with strong WEB_PASSWORD, SESSION_SECRET, and DEVICE_TOKENS
docker compose up --build
```

Open `http://localhost:8080` (or `http://YOUR_MAC_LAN_IP:8080` from your phone on the same WiFi).

### Option B: Local Python Simulation (No Docker or Hardware Required)
Terminal 1 — start server in `direct_raw` mode:
```sh
BRIDGE_PRINT_MODE=direct_raw .venv/bin/uvicorn server.app:app --host 127.0.0.1 --port 8080
```
Terminal 2 — connect the simulated ESP32-S3 + virtual G2770:
```sh
.venv/bin/python tools/sim_esp32.py --url ws://127.0.0.1:8080/ws/device --token change-me-device-token
```

## 4. Deploy to Cloud Linux VPS (Transfer Without Code Changes)

1. Copy this repo to any Debian/Ubuntu VPS (`arm64` like Oracle Cloud Free ARM, or `x86_64`).
2. Point your DNS `A` record (`print.yourdomain.com`) to the VPS IP and open ports `80` and `443`.
3. Update `.env`:
   - `HTTPS_COOKIES=true`
   - `BRIDGE_DOMAIN=print.yourdomain.com`
   - Strong `WEB_PASSWORD`, `SESSION_SECRET`, and `DEVICE_TOKENS`
4. Start with automatic HTTPS (`Caddy`):
   ```sh
   docker compose --profile cloud up -d --build
   ```
5. Point the Shrike-Fi over `J2` Serial CLI:
   ```text
   server wss://print.yourdomain.com/ws/device
   tls verify
   ```

## 5. Print Naturally From Mac, Windows, or Phone (IPP / AirPrint)

With **only the Shrike-Fi** plugged into the G2770, CUPS shares `G2770` over IPP so your devices can print like it's a native wireless printer:

- **Mac / Windows (local Docker):**
  Add printer by URL: `http://localhost:631/printers/G2770` (or `ipp://YOUR_MAC_LAN_IP:631/printers/G2770` from other devices on WiFi).
- **Mac / Windows (Oracle Cloud with Caddy HTTPS):**
  Set `CUPS_IPP_AUTH=true` in `.env`, then add `https://print.yourdomain.com/printers/G2770` once using your `WEB_USERNAME` and `WEB_PASSWORD`. `Cmd+P` / `Ctrl+P` in any app prints straight to the G2770.
- **iPhone / Android:**
  - When running the container on a Linux host on your home LAN with `network_mode: host`, `avahi-daemon` advertises the G2770 as AirPrint/IPP.
  - When running on macOS Docker, you can optionally advertise it on your WiFi with macOS's built-in Bonjour proxy (`dns-sd -P "Canon G2770" _ipp._tcp,_universal local 631 $(hostname).local rp=printers/G2770 pdl=application/pdf,image/jpeg,image/pwg-raster`), or simply use the Web Upload Page from any phone browser.

## 6. Run Automated Tests

```sh
.venv/bin/pytest -v
```
