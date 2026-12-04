# Shrike-Print — ESP32 Wi-Fi & Android USB-C Printing Bridge for USB-Only Printers

Turn a **USB-only printer** into a standalone **wireless + mobile printer** with zero PC and zero Raspberry Pi — powered by an **ESP32-S3 (`Shrike-Fi`)** USB-Host bridge and a native **Android (`USB-C OTG` + `Wi-Fi`)** app, plus an optional Docker / CUPS / Cloud Web portal.

> [!NOTE]
> **Hardware Status — Tested on Canon PIXMA G2770 (`04a9:18f5`)**
> Verified end-to-end (Android USB-C OTG, Shrike-Fi LAN Wi-Fi `:9102`, Cloud `wss://` `zlib` streaming, Fast Photo, Nozzle Check, Manual Duplex, `.docx`/`.odt`/`.rtf`/`.txt` conversion, and background Foreground Service printing) on a **Canon PIXMA G2770** (`MFG:Canon;MDL:G2070 series`) using a **Vicharak Shrike-Fi (ESP32-S3)** and a powered USB 2.0 hub.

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

---

## 1. Quick Start: Flash Your Board & Start Printing

### Step 1 — Flash Shrike-Fi (`1.2.0-shrike-fi`)

No Arduino IDE or compiling needed — prebuilt binaries live in [`firmware/prebuilt/`](firmware/prebuilt/). Plug your Mac/PC into Shrike-Fi **`J2` (`UART`)** and run:

```sh
# First-time setup (flashes firmware + saves your 2.4 GHz Wi-Fi + sets Direct Wi-Fi mode):
./flash.sh --ssid YOUR_HOME_24G_WIFI --pass YOUR_WIFI_PASSWORD

# Interactive setup (leave SSID blank to keep Wi-Fi already saved on the board):
./flash.sh

# Later firmware upgrades (preserves saved Wi-Fi & server settings in NVS):
./flash.sh --flash-only

# Optional: also install the Android APK onto a USB-connected phone via adb:
./flash.sh --flash-only --install-apk
```

Requires `esptool` (`pip install esptool`, `brew install esptool`, or Arduino IDE's ESP32 core). Run `./flash.sh --status` over `J2` to confirm Wi-Fi IP and firmware version, or `./flash.sh --help` for all flags.

<details>
<summary>Compile from source or point Shrike-Fi to a Cloud/Mac relay (`wss://`)</summary>

Build and flash directly from source (`arduino-cli` + ESP32 Arduino Core 3.3.12):

```sh
ls /dev/cu.*
python3 tools/build_flash.py --port /dev/cu.usbserialXXXX
```

Open a `115200`-baud serial monitor on `J2` if you want optional WebSocket relay mode instead of `server off`:

```text
wifi YOUR_WIFI_SSID YOUR_WIFI_PASSWORD
server wss://print.yourdomain.com/ws/device
auth device1 replace-with-device1-secret-token
tls verify
status
```

Once wired to your printer hub, check `GET http://<board-ip>:9101/healthz` or run `usb_info` / `port_status` over `J2` serial to confirm VID `04a9` (`0x07` Printer Class) and the IEEE-1284 printer string.

</details>

### Step 2 — Wire Shrike-Fi to Your Printer (Powered USB Hub Required)

Unplug `J2` (`UART`) from your computer and wire it as shown above:

1. **5V Wall Charger** → **Powered USB 2.0 Hub** (`5V IN`)
2. **Shrike-Fi `J1` (`POWER`)** → Hub **upstream/host** port (via USB-C/OTG cable)
3. **Canon G2770** → Hub **downstream** port

> [!IMPORTANT]
> Powering Shrike-Fi via `J2` (`UART`) alone will not power the printer's USB port (`J1` has an input Schottky diode `D3` and `5.1 kΩ` `Rd` sink resistors per `shrike-fi_schematics.pdf` `v1_r0.3`). Avoid passive unpowered hubs and laptop USB-C PD docks.

Wait for the blue **LED (`GPIO21`)** to turn **solid ON** (Wi-Fi connected + Canon G2770 ready).

### Step 3 — Install the Android App & Print

Download [CanonG2770Print-v1.0.13.apk](releases/CanonG2770Print-v1.0.13.apk) (or install via USB debugging):

```sh
adb install -r releases/CanonG2770Print-v1.0.13.apk
```

Open **Canon G2770 Print**:
- **Over Home Wi-Fi:** The app auto-discovers `canon-g2770.local` / `:9101` (`_canonbridge._tcp`) and prints directly to your printer with zero PC or cloud needed.
- **Over USB-C OTG:** Plug your phone straight into the printer with a USB-C to USB-B cable/OTG adapter to print even without Wi-Fi.

---

## 2. How Every Part Works

The repository contains three independent modules that can be used standalone or together:

### A. Shrike-Fi ESP32-S3 Firmware ([`firmware/canon_bridge_s3/`](firmware/canon_bridge_s3/))

Runs FreeRTOS + native ESP32 USB Host (`GPIO19=D-`, `GPIO20=D+`), claiming `Class 7/1/2` (Canon IVEC bidirectional) by priority with `Class 7/1/4` (IPP-over-USB) fallback.

| Surface | Endpoint / Mechanism | Purpose |
| :--- | :--- | :--- |
| **LAN Discovery & Control** | `GET http://<ip>:9101/healthz`, `POST :9101/api/reset` | mDNS (`canon-g2770.local`), paper/port status, free heap, soft reset |
| **LAN Raw Print Stream** | `TCP <ip>:9102` | Direct `16 KB` double-buffered zero-copy USB DMA (`Bulk OUT` + `IN`) |
| **Cloud WebSocket Relay** | `ws://` / `wss://.../ws/device` (`hello.zlib = true`) | Cooperative non-blocking ROM `miniz` `zlib` inflation (`8 KB` input chunks), `2 × 16 KB` USB DMA, idle `Bulk IN` throttling, single-frame TLS ACKs |

**Status LED (`GPIO21`, blue `D13`):**
- **Fast blink (`180 ms`):** Connecting to Wi-Fi
- **Medium blink (`450 ms`):** Wi-Fi connected, waiting for printer on `J1`
- **Long pulse (`1200 ms` ON / `200 ms` OFF):** Printer detected, Wi-Fi connecting
- **Solid ON:** Wi-Fi + printer ready
- **Rapid flicker (`80 ms`):** Printing active job

### B. Native Android App ([`android/`](android/))

- **Dual Print Transport:** Speaks both **IPP-over-USB** (`Class 7/1/4`) and **Canon IVEC XML + PWG-Raster** (`Class 7/1/2`), over either direct **USB-C OTG** or **Shrike-Fi Wi-Fi (`:9102`)**.
- **On-Device Rendering (`600 DPI`):** Converts PDFs, Gallery multi-photos (up to 20 images), and `.docx` / `.doc` / `.odt` / `.rtf` / `.txt` / `.md` / `.csv` offline via a pure-Kotlin parser — rendered in 256-row banded strips to prevent OutOfMemory errors.
- **Full Print Options:** A4, 4×6, 5×7, A5, Letter, Legal (normal + borderless), Plain/Glossy/Matte/Photo media types, Color & Grayscale, **Fast Photo Mode**, live-validated page ranges, reverse order, **Canon Manual Duplex** (`Odd` `1 → 3 → 5` then flip like a book and print `Even` `2 → 4 → 6`), and Canon **Nozzle Check**.
- **Reliable Background Printing:** Uses `DirectPrintService` (Foreground Service with live notification + Stop action), pre-flight paper/reset checks, saved per-page **Resume** checkpoints, and registers as an Android **System Print Service** (`Settings → Printing`) + **Share / Open With** target.

```sh
# Build & test Android locally (JDK 17, minSdk 26, targetSdk 34):
cd android && ./gradlew testDebugUnitTest lintDebug assembleRelease
```

### C. Optional Docker / CUPS Relay & Netlify Web Portal ([`server/`](server/), [`cups-backend/`](cups-backend/), [`web-netlify/`](web-netlify/))

Use this only if you also want **remote Web printing over the internet**, **AirPrint / IPP (`Cmd+P` / `Ctrl+P`)**, or **server-side LibreOffice + Canon `cnijfilter2` (`canong2070.ppd`)** rendering:

- **Fast B&W + Color Driver Pipeline:** Non-borderless B&W PDF/DOCX jobs render directly via `pdftopdf | gs -sDEVICE=pwgraster` wrapped in Canon IVEC XML (`600 DPI` grayscale, `lp -o raw`), while **Color printing uses Canon's official 24-bit `cnijfilter2` pipeline**. Both compress via **`zlib` (`level 3`)** over `wss://` (`5x–9x` smaller).
- **Local Docker (Apple Silicon / x86_64):**
  ```sh
  cp .env.example .env   # Set strong WEB_PASSWORD, SESSION_SECRET, DEVICE_TOKENS
  docker compose up --build
  ```
  Prints from browser at `http://localhost:8080` or IPP at `http://localhost:631/printers/G2770` (or `https://print.yourdomain.com/printers/G2770` with `CUPS_IPP_AUTH=true`).
- **Cloud VPS with Automatic HTTPS (`Caddy`):**
  Point DNS `A` record (`print.yourdomain.com` or `<name>.<ip>.sslip.io`) to your Linux VPS (open `80`/`443`), configure `HTTPS_COOKIES=true` & `BRIDGE_DOMAIN` in `.env`, then run:
  ```sh
  docker compose --profile cloud up -d --build
  ```
- **Netlify Serverless Portal (`web-netlify/`):**
  Password-protected `HttpOnly` cookie session (`PORTAL_PASSWORD`, `PORTAL_COOKIE_SECRET`, `RELAY_URL`, `RELAY_API_TOKEN`), client-side PDF/DOCX/photo previews, direct signed HMAC upload tickets up to `25 MB` (bypassing Netlify's `6 MB` function body limit), and cached server PDFs (`POST /api/print/cached`) for instant zero-reupload Pass 2 duplex printing.
- **No-Hardware Local Simulation:**
  ```sh
  BRIDGE_PRINT_MODE=direct_raw .venv/bin/uvicorn server.app:app --host 127.0.0.1 --port 8080
  .venv/bin/python tools/sim_esp32.py --url ws://127.0.0.1:8080/ws/device --token change-me-device-token
  ```

---

## 3. Extending to Other Printers & Contributing

- **IPP-over-USB printers (`Class 7/1/4`):** Often close to plug-and-play after adding your printer's `VID:PID` in [`device_filter.xml`](android/app/src/main/res/xml/device_filter.xml) and [`usb_printer_host.cpp`](firmware/canon_bridge_s3/usb_printer_host.cpp).
- **Canon PIXMA G-series (`G2070`, `G3070`, `G1730`, etc.):** Share Canon IVEC + `600 DPI` PWG-Raster framing.
- **ESC/POS, PCL, Epson ESC/P-R, URF:** Add a raster/command encoder under `android/.../engine/` or plug the Linux CUPS filter into [`cups-backend/`](cups-backend/).
- **Want your printer supported?** Open an Issue or PR with your `usb_info` / `lsusb -v` output (`VID:PID`, Class/SubClass/Protocol, IEEE-1284 `MFG;MDL;CMD`), paper sizes, and driver details.

---

## 4. Tests

```sh
# Python backend & CUPS relay E2E suite
.venv/bin/pytest -v

# Android JVM tests, lint, and release APK
cd android && ./gradlew testDebugUnitTest lintDebug assembleRelease
```
