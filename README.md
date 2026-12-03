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
  - **Photos & Multi-Image Printing:** Native Android **Photos** picker (`PickMultipleVisualMedia`, up to 20 images at once) plus Share/Files import supporting JPG, PNG, WEBP, HEIC/HEIF, automatically normalized (EXIF rotation, safe memory decode) and converted into a standard printable multi-page PDF matching your selected paper size and `Scale to Fit` / Fill setting.
  - **Color & Layout:** Color & Black & White, Copies (`1–20`), Scale to Fit, Live-validated Page Ranges (`1-5, 8`), Page Order (`First to Last` / `Reverse`), **All / Odd / Even** with guided manual **2-pass duplex wizard**, official Canon firmware maintenance **Nozzle Check** (`TestPrint` `nozzle_check`) over USB-C and Shrike-Fi Wi-Fi with PWG fallback, and full Apple Light & Dark themes (`Auto` / `Light` / `Dark`).
- **Direct Phone → Shrike-Fi Wi-Fi Mode (Zero Mac / Zero Cloud):**
  - Automatically discovers Shrike-Fi on home Wi-Fi (`_canonbridge._tcp` mDNS + `:9101/healthz`) and streams phone-rendered PWG-Raster + Canon IVEC XML straight to Shrike-Fi (`:9102`) with no PC, cloud VM, or USB cable on your phone.
- **Background Foreground Print Service, Persistent Resume & Pre-Flight Health:** Runs active USB-C and Shrike-Fi Wi-Fi print jobs inside an Android Foreground Service (`DirectPrintService`) with a live progress notification + Stop button so switching apps, locking the screen, or swiping the UI from Recents does not interrupt streaming (note: Android Settings → Force Stop kills the whole app process). Checks printer & paper readiness (`GET /healthz`, `GET_PORT_STATUS`, auto `/api/reset` if busy/wedged) before rendering, aborts fast on Canon IVEC hardware errors (`paper_empty`, `cover_open`, `paper_jam`), serializes `:9102` streams across the app and System Print Service, includes a one-tap **Allow Unrestricted Background** setting against OEM Doze throttling, and persists job history + multi-page **Resume P.<range>** checkpoints across restarts.
- **Native Android Integration:**
  - Registers as an Android **System Print Service** (`Settings -> Printing -> Canon G2770 Print`) with live USB attach/permission state tracking so WhatsApp, Chrome, Files, Gallery, and PDF viewers can print directly from the Android Print sheet.
  - Registers as an Android **Share / Open With** target (`SEND`, `SEND_MULTIPLE`, `VIEW`) for PDFs (`application/pdf`, `application/x-pdf`, generic file manager/WhatsApp `*/*` shares) and images (`image/*`).
  - Streams large documents in **256-row banded strips** to avoid OutOfMemory crashes on multi-page PDFs.
- **Optional Android USB Wireless Bridge Mode:** Runs an Android Foreground Service connecting to `server/` over WebSocket (`ws://` / `wss://`) and a remote Cloud Print tab to upload files through the relay.

### Install APK / Build From Source

- Prebuilt Release APK: [CanonG2770Print-v1.0.11.apk](releases/CanonG2770Print-v1.0.11.apk) (built from `android/app/build/outputs/apk/release/app-release.apk`)
- Install to a phone connected over ADB:
  ```sh
  adb install -r releases/CanonG2770Print-v1.0.11.apk
  ```
- Build & run Android unit tests (`minSdk 26`, `targetSdk 34`, JDK 17):
  ```sh
  cd android
  ./gradlew testDebugUnitTest lintDebug assembleRelease
  ```

---

## 1. Shrike-Fi Hardware & VBUS Wiring (Standalone Wi-Fi Bridge)

Verified against Vicharak's official `shrike-fi_schematics.pdf` (v1_r0.3):
- **`J2` (`UART`, USB-C via CH9102X):** Plug into a 5V phone charger (to power Shrike-Fi standalone) or Mac/PC to flash firmware and use the Serial CLI (`115200` baud).
- **`J1` (`POWER`, USB-C native ESP32-S3 `GPIO19=D-`, `GPIO20=D+`):** Plug the Canon G2770 here (`usb_printer_host` claims `Class 7/1/2` Canon IVEC bidir by priority, falling back to `7/1/4` IPP).
- **VBUS & Powered Hub Note (`D3` Schottky diode on `J1`):** `J1`'s `VBUS` pin has diode `D3` (`B5817WS-TP`) pointing *into* the board's `VDD_5V` rail, and `CC1`/`CC2` have `5.1 kΩ` (`Rd`) sink resistors. Powering Shrike-Fi from `UART` (`J2`) cannot push `5V` out of `J1`, and Canon G2770 (`04a9:18f5`) ignores USB until `5V` `VBUS` is present.
  - **Recommended hardware setup:** Wall 5V charger → **Powered USB 2.0 Hub** (`5V IN`), Shrike-Fi `J1` (`POWER`) → Hub upstream port (via OTG adapter/cable), Canon G2770 → Hub downstream port. Avoid unpowered passive adapters and USB-C laptop PD docks.
- **Direct Wi-Fi Endpoints (`FW 1.1.4-shrike-fi`):**
  - HTTP discovery & status: `GET http://<ip>:9101/healthz`, `POST http://<ip>:9101/api/reset`
  - Framed raw USB stream: `TCP <ip>:9102` (zero-copy DMA into USB `Bulk OUT` + `Bulk IN` feedback)
  - mDNS service: `canon-g2770.local` / `_canonbridge._tcp` (`port 9101`)
  - Serial CLI: `server off` keeps Direct Phone → Wi-Fi mode enabled without legacy outbound `ws://` retries.
  - `1.1.4-shrike-fi` enables LwIP TCP keepalives (`10s / 5s × 3`), fixes disconnect detection during USB drain states, drains stale `Bulk IN` bytes and refreshes `GET_PORT_STATUS` on session start/end/reset, and keeps `1.1.3` auto `SOFT_RESET` recovery + `1.1.2` 6-slot USB OUT batching + `1.1.1` Arduino-ESP32 `3.3.12` USB Host enumeration (`enumFilterCallback`).
- **Status LED (`GPIO21`, blue LED `D13`):**
  - Fast blink (`180 ms`): connecting Wi-Fi
  - Medium blink (`450 ms`): Wi-Fi connected, waiting for Canon G2770 on `POWER` (`J1`)
  - Long-ON pulse (`1200 ms ON / 200 ms OFF`): G2770 detected, Wi-Fi still connecting
  - **Solid ON:** Wi-Fi connected AND Canon G2770 detected & ready
  - Rapid flicker (`80 ms`): printing active job

## 2. One-Command Flash & Wi-Fi Setup (Prebuilt `1.1.4-shrike-fi`)

No Arduino IDE or compiling required — ready-to-flash binaries live in [`firmware/prebuilt/`](firmware/prebuilt/). Plug Mac/PC into Shrike-Fi **`J2` (`UART`)** and run:

```sh
# First-time setup (flashes firmware + saves home 2.4 GHz Wi-Fi in NVS + sets Direct Wi-Fi mode):
./flash.sh --ssid YOUR_HOME_24G_WIFI --pass YOUR_WIFI_PASSWORD

# Interactive prompt (leave SSID blank to keep Wi-Fi already saved on the board):
./flash.sh

# Upgrade firmware only later (preserves home Wi-Fi already saved in ESP32 NVS):
./flash.sh --flash-only

# Optional: also install CanonG2770Print-v1.0.11.apk onto a USB-connected phone via adb:
./flash.sh --flash-only --install-apk
```

Run `./flash.sh --help` for all options (`--port`, `--wifi-only`, `--status`). Requires `esptool` (`pip install esptool`, `brew install esptool`, or Arduino IDE's ESP32 core).

<details>
<summary>Manual compile from source / WebSocket cloud server setup</summary>

Compile and flash from source (`arduino-cli` + ESP32 Arduino Core 3.3.12):

```sh
ls /dev/cu.*
python3 tools/build_flash.py --port /dev/cu.usbserialXXXX
```

Open a serial terminal at `115200` baud on `J2` to configure optional WebSocket relay mode instead of `server off`:

```text
wifi YOUR_WIFI_SSID YOUR_WIFI_PASSWORD
server ws://YOUR_MAC_LAN_IP:8080/ws/device
auth device1 replace-with-device1-secret-token
status
```

</details>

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
