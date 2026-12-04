# Shrike-Print — ESP32 Wi-Fi & Android USB-C Printing Bridge for USB-Only Printers

Turn a **USB-only printer** into a full standalone **wireless + mobile printer** with zero PC, zero Raspberry Pi, and zero mandatory cloud VM — powered by an **ESP32-S3 (`Shrike-Fi`)** USB-Host Wi-Fi bridge and a native **Android (`USB-C OTG` + `Wi-Fi`)** app, plus an optional Docker / CUPS / AirPrint relay.

> [!NOTE]
> **Hardware Status — Tested on Canon PIXMA G2770 (`04a9:18f5`)**
> Every path (Android USB-C OTG, Shrike-Fi standalone Wi-Fi streaming, Fast Photo compression, hardware Nozzle Check, Manual Duplex, Word/ODT/RTF/TXT document conversion, and background Foreground Service printing) is hardware-verified on the **Canon PIXMA G2770** (`MFG:Canon;MDL:G2070 series`) using a **Vicharak Shrike-Fi (ESP32-S3)** board and a powered USB 2.0 hub. See [Extending to Other Printers & Adding Your Requirements](#6-extending-to-other-printers--contributing) below to request or add support for other USB-only printers.

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/shrike-wiring-setup.jpg" alt="Shrike-Fi ESP32-S3 wired to Canon PIXMA G2770 via powered USB hub" height="360" />
      <br /><sub><b>Hardware Setup:</b> Shrike-Fi (solid blue LED) + powered USB hub + Canon G2770</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/app-connected-dark.jpg" alt="Android app connected to Canon G2770 over Shrike-Fi Wi-Fi" height="360" />
      <br /><sub><b>Android App:</b> Connected to Canon G2770 over Shrike-Fi Wi-Fi (Dark Mode)</sub>
    </td>
  </tr>
</table>

### Three Printing Modes in One Repo
1. **Phone → Shrike-Fi (ESP32-S3) Over Home Wi-Fi (`firmware/`, `android/`):** Plug the ESP32-S3 into your USB-only printer once (with 5V VBUS via powered USB hub). Any Android phone on the same Wi-Fi discovers `canon-g2770.local` / `:9101` automatically, renders PDFs & photos on-device to `600 DPI` `PWG-Raster` + IVEC XML, and streams straight over TCP `:9102`.
2. **Phone → Printer Direct Over USB-C OTG (`android/`):** Plug a Type-C Android phone straight into the printer with a USB-C to USB-B cable or OTG adapter — zero Wi-Fi or router required.
3. **Docker / Linux CUPS + Cloud Relay + Optional Password-Gated Web Portal (`server/`, `cups-backend/`, `web-netlify/`):** Optional Docker CUPS queue (`cnijfilter2` + direct lossless `600 DPI` 8-bit grayscale PWG-Raster + headless LibreOffice `.docx`/`.doc`/`.odt`/`.rtf`/`.txt` -> PDF conversion), IPP/AirPrint queue (`:631`), `zlib`-compressed WebSocket device bridge (`ws://` / `wss://`), and an optional static Netlify + Serverless Function web UI (`web-netlify/`) protected by a server-verified `HttpOnly` password session with direct single-use HMAC upload tickets up to `25 MB` and cached zero-reupload Pass 2 duplex reuse.

---

## 0. Android App (`Canon G2770 Print` — Direct USB-C OTG & Shrike-Fi Wi-Fi)

No root, no paid app, and no PC needed: modern Android phones handle rendering and USB Host / Wi-Fi streaming natively.

### Features
- **Dual USB Printer Engine:** Automatically speaks **IPP-over-USB** (`Class 7/1/4`, HTTP/1.1 + IPP/2.0 `application/pwg-raster`) with automatic fallback to **Canon IVEC XML + PWG-Raster** (`Class 7/1/2` bulk OUT/IN), plus USB `GET_DEVICE_ID`, `GET_PORT_STATUS`, and `SOFT_RESET` job cancel.
- **Full Native Print Controls:**
  - **Paper Sizes:** A4, A4 Borderless, 4" × 6", 4" × 6" Borderless, 5" × 7", 5" × 7" Borderless, Letter, A5, Legal (native Canon `cnijfilter2` `600 DPI` raster geometry).
  - **Media Types:** Plain Paper, Photo Paper Plus Glossy II, Glossy Photo Paper, Matte Photo Paper, Photo Paper, High Resolution Paper.
  - **Word, ODT, RTF, TXT, PDF & Multi-Photo Printing:** Opens and converts `.docx`, `.odt`, `.rtf`, `.txt`, `.md`, and `.csv` natively offline into paginated PDFs (preserving headings, tables, bullets, and embedded images in `.docx` via a pure-Kotlin parser), includes a native Android **Photos** picker (`PickMultipleVisualMedia`, up to 20 images at once) + Share/Files import for JPG, PNG, WEBP, HEIC/HEIF, and combines/normalizes everything into a standard printable PDF matching your paper size and `Scale to Fit` / Fill setting.
  - **Color, Fast Photo & Canon Manual Duplex:** Color & Black & White, **Fast Photo Mode** (halves Wi-Fi photo payload size on plain/borderless transfers), Copies (`1–20`), Scale to Fit, Live-validated Page Ranges (`1-5, 8`), Page Order (`First to Last` / `Reverse`), **Canon Manual Duplex** (`Odd` prints `1 -> 3 -> 5` so flipping the stack left-to-right like a book page puts Page `1` in front of the rear tray with blank backs facing you, then `Even` prints `2 -> 4 -> 6`; flipping once at the end leaves `1..N` in exact order with odd trailing pages untouched at the back), official Canon firmware maintenance **Nozzle Check** (`TestPrint` `nozzle_check`), and Apple Light/Dark themes (`Auto` / `Light` / `Dark`).
- **Direct Phone → Shrike-Fi Wi-Fi Mode (Zero Mac / Zero Cloud):**
  - Automatically discovers Shrike-Fi on home Wi-Fi (`_canonbridge._tcp` mDNS + `:9101/healthz`) and streams phone-rendered PWG-Raster + Canon IVEC XML straight to Shrike-Fi (`:9102`) with no PC, cloud VM, or USB cable on your phone.
- **Background Foreground Print Service, Persistent Resume & Pre-Flight Health:** Runs active USB-C and Shrike-Fi Wi-Fi print jobs inside an Android Foreground Service (`DirectPrintService`) with a live progress notification + Stop button so switching apps, locking the screen, or swiping the UI from Recents does not interrupt streaming (note: Android Settings → Force Stop kills the whole app process). Checks printer & paper readiness (`GET /healthz`, `GET_PORT_STATUS`, auto `/api/reset` if busy/wedged) before rendering, aborts fast on Canon IVEC hardware errors (`paper_empty`, `cover_open`, `paper_jam`), serializes `:9102` streams across the app and System Print Service, includes a one-tap **Allow Unrestricted Background** setting against OEM Doze throttling, and persists job history + multi-page **Resume P.<range>** checkpoints across restarts.
- **Native Android Integration:**
  - Registers as an Android **System Print Service** (`Settings -> Printing -> Canon G2770 Print`) with live USB attach/permission state tracking so WhatsApp, Chrome, Files, Gallery, and PDF viewers can print directly from the Android Print sheet.
  - Registers as an Android **Share / Open With** target (`SEND`, `SEND_MULTIPLE`, `VIEW`) for PDFs (`application/pdf`, `application/x-pdf`), Word/text documents (`.docx`, `.doc`, `.odt`, `.rtf`, `.txt`, `.md`), images (`image/*`), and generic file manager/WhatsApp shares.
  - Streams large documents in **256-row banded strips** to avoid OutOfMemory crashes on multi-page PDFs.
- **Optional Android USB Wireless Bridge Mode:** Runs an Android Foreground Service connecting to `server/` over WebSocket (`ws://` / `wss://`) and a remote Cloud Print tab to upload files through the relay.

### Install APK / Build From Source

- Prebuilt Release APK: [CanonG2770Print-v1.0.13.apk](releases/CanonG2770Print-v1.0.13.apk) (built from `android/app/build/outputs/apk/release/app-release.apk`)
- Install to a phone connected over ADB:
  ```sh
  adb install -r releases/CanonG2770Print-v1.0.13.apk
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
- **Direct Wi-Fi & Cloud Relay Endpoints (`FW 1.2.0-shrike-fi`):**
  - HTTP discovery & status: `GET http://<ip>:9101/healthz`, `POST http://<ip>:9101/api/reset`
  - Framed raw USB stream: `TCP <ip>:9102` (zero-copy DMA into USB `Bulk OUT` + `Bulk IN` feedback)
  - Cloud WebSocket relay (`wss://.../ws/device`): negotiates lossless `zlib` compression (`hello.zlib = true`), inflates frames in hardware via ESP32-S3 ROM `miniz` (`tinfl_decompress`, `32 KB` wrapping ring dictionary + Adler-32 verification), and coalesces full `16 KB` USB DMA transfers — compressing `12.5 MB` of 600 DPI 8-bit grayscale raster down to **`~1.44 MB` (`~8.7x` smaller)** so Cloud WAN prints sustain full printer speed despite ESP32's `5,760`-byte lwIP `TCP_WND` limit.
  - mDNS service: `canon-g2770.local` / `_canonbridge._tcp` (`port 9101`)
  - Serial CLI: `server off` keeps Direct Phone → Wi-Fi mode enabled, or `server wss://<domain>/ws/device` + `tls verify` connects to the Cloud Relay.
  - `1.2.0-shrike-fi` adds lossless ROM `tinfl` `zlib` stream inflation, coalesced 16 KB USB OUT DMA writes, single-frame ACK TLS writes (`ws_client`), and keepalive pings during slow USB backpressure waits, alongside `1.1.4` LwIP TCP keepalives (`10s / 5s × 3`), `Bulk IN` drain cleanup, `1.1.3` auto `SOFT_RESET` recovery, `1.1.2` 6-slot USB OUT batching, and `1.1.1` USB Host enumeration (`enumFilterCallback`).
- **Status LED (`GPIO21`, blue LED `D13`):**
  - Fast blink (`180 ms`): connecting Wi-Fi
  - Medium blink (`450 ms`): Wi-Fi connected, waiting for Canon G2770 on `POWER` (`J1`)
  - Long-ON pulse (`1200 ms ON / 200 ms OFF`): G2770 detected, Wi-Fi still connecting
  - **Solid ON:** Wi-Fi connected AND Canon G2770 detected & ready
  - Rapid flicker (`80 ms`): printing active job

## 2. One-Command Flash & Wi-Fi Setup (Prebuilt `1.2.0-shrike-fi`)

No Arduino IDE or compiling required — ready-to-flash binaries live in [`firmware/prebuilt/`](firmware/prebuilt/). Plug Mac/PC into Shrike-Fi **`J2` (`UART`)** and run:

```sh
# First-time setup (flashes firmware + saves home 2.4 GHz Wi-Fi in NVS + sets Direct Wi-Fi mode):
./flash.sh --ssid YOUR_HOME_24G_WIFI --pass YOUR_WIFI_PASSWORD

# Interactive prompt (leave SSID blank to keep Wi-Fi already saved on the board):
./flash.sh

# Upgrade firmware only later (preserves home Wi-Fi already saved in ESP32 NVS):
./flash.sh --flash-only

# Optional: also install CanonG2770Print-v1.0.13.apk onto a USB-connected phone via adb:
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

## 4. Deploy to Cloud Linux VPS + Netlify Web Portal (`server/`, `web-netlify/`)

1. Copy this repo to any Debian/Ubuntu VPS (`arm64` like Oracle Cloud Always-Free ARM, or `x86_64` like `VM.Standard.E2.1.Micro` with a `2 GB` swapfile for LibreOffice/Ghostscript).
2. Point your DNS `A` record (`print.yourdomain.com`, or `<prefix>.<ip>.sslip.io` for zero-cost TLS) to the VPS IP and open ports `80` and `443`.
3. Update `.env`:
   - `HTTPS_COOKIES=true`
   - `BRIDGE_DOMAIN=print.yourdomain.com`
   - Strong `WEB_PASSWORD`, `API_BEARER_TOKEN`, `SESSION_SECRET`, `DEVICE_TOKENS`, and `CORS_ALLOW_ORIGINS=https://your-portal.netlify.app`
4. Start with automatic HTTPS (`Caddy`):
   ```sh
   docker compose --profile cloud up -d --build
   ```
5. Point Shrike-Fi over `J2` Serial CLI:
   ```text
   server wss://print.yourdomain.com/ws/device
   tls verify
   ```
6. **Optional Serverless Web Portal (`web-netlify/`):** Deploy `web-netlify/` to Netlify (free tier) with secret environment variables `PORTAL_PASSWORD`, `PORTAL_COOKIE_SECRET`, `RELAY_URL`, and `RELAY_API_TOKEN` so your password never appears in browser DevTools or Git.
   - **Small uploads (`<= 4 MB`):** Proxied server-to-server through Netlify Functions using `RELAY_API_TOKEN`.
   - **Large PDF/DOCX/photo batches (`> 4 MB`, up to `25 MB`):** Browser requests a short-lived HMAC ticket from `/api/upload-ticket` and POSTs directly to your HTTPS relay, bypassing Netlify's `6 MB` proxy body limit.
   - **Client previews & zero-reupload Pass 2:** Renders PDFs (`pdfjs-dist`), photos, multi-image combined PDFs (`pdf-lib`), and DOCX (`jszip`) client-side before printing, and caches converted PDFs on the relay (`cached_doc_id`, `POST /api/print/cached`) so Pass 2 starts immediately with zero re-upload or second LibreOffice conversion.
   - **Fast 600 DPI 8-bit Grayscale + `zlib` Acceleration:** Non-borderless B&W PDF/DOCX jobs bypass Canon's 24-bit `rastertocanonij` path (`pdftopdf | gs -sDEVICE=pwgraster -r600x600 -dcupsColorSpace=18` wrapped into Canon IVEC XML and spooled with `lp -o raw`), then `BridgeHub` compresses streams via `zlib` (`level 3`) for `1.2.0-shrike-fi` devices.

## 5. Print Naturally From Mac, Windows, or Phone (IPP / AirPrint)

With **only the Shrike-Fi** plugged into the G2770, CUPS shares `G2770` over IPP so your devices can print like it's a native wireless printer:

- **Mac / Windows (local Docker):**
  Add printer by URL: `http://localhost:631/printers/G2770` (or `ipp://YOUR_MAC_LAN_IP:631/printers/G2770` from other devices on WiFi).
- **Mac / Windows (Oracle Cloud with Caddy HTTPS):**
  Set `CUPS_IPP_AUTH=true` in `.env`, then add `https://print.yourdomain.com/printers/G2770` once using your `WEB_USERNAME` and `WEB_PASSWORD`. `Cmd+P` / `Ctrl+P` in any app prints straight to the G2770.
- **iPhone / Android:**
  - When running the container on a Linux host on your home LAN with `network_mode: host`, `avahi-daemon` advertises the G2770 as AirPrint/IPP.
  - When running on macOS Docker, you can optionally advertise it on your WiFi with macOS's built-in Bonjour proxy (`dns-sd -P "Canon G2770" _ipp._tcp,_universal local 631 $(hostname).local rp=printers/G2770 pdl=application/pdf,image/jpeg,image/pwg-raster`), or simply use the Web Upload Page from any phone browser.

## 6. Extending to Other Printers & Contributing

This bridge is currently verified on:
- **Canon PIXMA G2770** (`VID 0x04A9`, `PID 0x18F5` — reports `MDL:G2070 series`, supports **Canon IVEC XML + PWG-Raster** on USB `Class 7/1/2` and **IPP-over-USB** on `Class 7/1/4`).
- **ESP32 Hardware:** **Vicharak Shrike-Fi (ESP32-S3)** over `GPIO19`/`GPIO20` native USB Host + a powered USB 2.0 hub (`VBUS 5V`). Any ESP32-S3 board with native USB OTG pins and 8 MB flash can be targeted by adjusting `BOARD`/`SHRIKE_MCU_LED_PIN` in [`config.h`](firmware/canon_bridge_s3/config.h).

### What Might Work Out of the Box vs Needs Customization
- **USB printers with IPP-over-USB (`Class 7/1/4`, `image/pwg-raster`):** The Shrike-Fi firmware forwards arbitrary raw USB Printer Class (`0x07`) streams transparently (selecting `7/1/4` when `7/1/2` isn't restricted or adjustable in `usb_printer_host.cpp`). Standard `PWG-Raster` jobs from the Android app/IPP path should be close to plug-and-play once VID/PID filters in [`device_filter.xml`](android/app/src/main/res/xml/device_filter.xml) & [`usb_printer_host.cpp`](firmware/canon_bridge_s3/usb_printer_host.cpp) include your printer.
- **Canon PIXMA G-series / PIXMA inkjets (`G2070`, `G3070`, `G1730`, etc.):** Likely share Canon IVEC XML framing + `600 DPI` `PWG-Raster`, requiring only VID/PID checks and paper/media table verification.
- **ESC/POS thermal printers, PCL laser printers, Epson ESC/P-R, or URF/CUPS-only models:** Require adding a protocol/raster encoder backend in Android (`engine/`) or plugging their Linux CUPS filter into the [`cups-backend/`](cups-backend/) Docker image.

### Want Support for Your USB Printer? Open an Issue or PR!
Contributors and users are encouraged to open a GitHub Issue or Pull Request with their printer requirements. Include:
1. **Printer Model & USB ID:** From `./flash.sh --status` / `usb_info` (`J2` UART CLI) or `lsusb -v` (`VID:PID`, interface `Class/SubClass/Protocol`).
2. **IEEE-1284 Device ID String:** Shown by `usb_info` (`MFG:...;MDL:...;CMD:...;`).
3. **Protocol / Driver Support:** Whether your printer supports IPP-over-USB / AirPrint-over-USB, vendor command set (PCL, PostScript, ESC/POS, ESC/P-R, Canon IVEC), or has a Linux CUPS PPD/filter.
4. **Requirements:** Needed paper sizes, borderless, duplex direction, ink/paper status polling, or maintenance commands.

## 7. Run Automated Tests

```sh
# Python backend & CUPS relay E2E tests
.venv/bin/pytest -v

# Android JVM unit tests, lint, and APKs
cd android && ./gradlew testDebugUnitTest lintDebug assembleRelease
```
