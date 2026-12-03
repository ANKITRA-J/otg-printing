#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PREBUILT_DIR="$ROOT_DIR/firmware/prebuilt"
DEFAULT_APK="$(ls -1t "$ROOT_DIR"/releases/CanonG2770Print-v*.apk 2>/dev/null | grep -v -- '-debug\.apk$' | head -n 1 || true)"

PORT=""
WIFI_SSID=""
WIFI_PASS=""
SERVER_MODE="off"
BAUD="460800"
FLASH_ONLY=0
WIFI_ONLY=0
INSTALL_APK=0
APK_PATH="$DEFAULT_APK"
STATUS_ONLY=0

usage() {
  cat <<'EOF'
Usage: ./flash.sh [options]

Flashes prebuilt Shrike-Fi ESP32-S3 firmware (1.1.3-shrike-fi) from
firmware/prebuilt/ with zero compiling, and optionally configures Wi-Fi +
direct LAN mode over UART0 (J2 port).

Options:
  --port <device>     UART serial port on Shrike-Fi J2
                      (auto-detects /dev/cu.usbserial*, /dev/cu.wchusbserial*, /dev/ttyUSB*)
  --ssid <ssid>       Home 2.4 GHz Wi-Fi SSID (must not contain spaces)
  --pass <password>   Wi-Fi password
  --server <val>      Bridge mode: 'off' for Direct Phone->Wi-Fi (default), or ws(s)://...
  --baud <rate>       Flash baud rate (default: 460800)
  --flash-only        Flash firmware only; keep Wi-Fi credentials already saved in NVS
  --wifi-only         Skip flashing; only apply --ssid/--pass/--server over UART0
  --status            Print live UART 'status' output from connected Shrike-Fi
  --install-apk       Install releases/CanonG2770Print-v*.apk via adb after setup
  --apk <path>        Explicit APK path to install with --install-apk
  -h, --help          Show this help

Examples:
  # Interactive flash + Wi-Fi prompt (blank SSID keeps saved Wi-Fi in NVS):
  ./flash.sh

  # One-shot clean flash + Wi-Fi setup:
  ./flash.sh --ssid MyHome24G --pass MySecretPass

  # Upgrade firmware on an already-configured Shrike-Fi (keeps saved Wi-Fi):
  ./flash.sh --flash-only

  # Also install the Android APK onto a USB-connected phone:
  ./flash.sh --flash-only --install-apk
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --port) PORT="${2:-}"; shift 2 ;;
    --ssid) WIFI_SSID="${2:-}"; shift 2 ;;
    --pass) WIFI_PASS="${2:-}"; shift 2 ;;
    --server) SERVER_MODE="${2:-off}"; shift 2 ;;
    --baud) BAUD="${2:-460800}"; shift 2 ;;
    --flash-only) FLASH_ONLY=1; shift ;;
    --wifi-only) WIFI_ONLY=1; shift ;;
    --status) STATUS_ONLY=1; WIFI_ONLY=1; shift ;;
    --install-apk) INSTALL_APK=1; shift ;;
    --apk) APK_PATH="${2:-}"; INSTALL_APK=1; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown option: $1" >&2; usage >&2; exit 1 ;;
  esac
done

detect_port() {
  local candidates=()
  local pat
  shopt -s nullglob
  for pat in \
    /dev/cu.usbserial* \
    /dev/cu.wchusbserial* \
    /dev/cu.SLAB_USBtoUART* \
    /dev/ttyUSB* \
    /dev/ttyACM*; do
    [[ -e "$pat" ]] && candidates+=("$pat")
  done
  shopt -u nullglob

  if [[ ${#candidates[@]} -eq 0 ]]; then
    echo "Error: Could not find Shrike-Fi J2 UART port (/dev/cu.usbserial* / /dev/ttyUSB*)." >&2
    echo "Make sure the Mac/PC USB cable is plugged into Shrike-Fi J2 (UART), NOT J1 (POWER/USB-OTG)." >&2
    echo "If only /dev/cu.usbmodem* appears, check drivers/cable or pass --port <device> explicitly." >&2
    exit 1
  fi
  if [[ ${#candidates[@]} -gt 1 ]]; then
    echo "Multiple serial ports found:" >&2
    printf '  %s\n' "${candidates[@]}" >&2
    echo "Using first match: ${candidates[0]} (override with --port <device>)" >&2
  fi
  echo "${candidates[0]}"
}

ESPTOOL_CMD=()
find_esptool() {
  if command -v esptool >/dev/null 2>&1; then
    ESPTOOL_CMD=("$(command -v esptool)")
    return 0
  fi
  if command -v esptool.py >/dev/null 2>&1; then
    ESPTOOL_CMD=("$(command -v esptool.py)")
    return 0
  fi
  if [[ -x "$ROOT_DIR/.venv/bin/python" ]] && "$ROOT_DIR/.venv/bin/python" -m esptool version >/dev/null 2>&1; then
    ESPTOOL_CMD=("$ROOT_DIR/.venv/bin/python" -m esptool)
    return 0
  fi
  if command -v python3 >/dev/null 2>&1 && python3 -m esptool version >/dev/null 2>&1; then
    ESPTOOL_CMD=("python3" -m esptool)
    return 0
  fi

  local arduino_tools
  for arduino_tools in \
    "$HOME/Library/Arduino15/packages/esp32/tools/esptool_py" \
    "$HOME/.arduino15/packages/esp32/tools/esptool_py"; do
    if [[ -d "$arduino_tools" ]]; then
      local found
      found="$(ls -1dt "$arduino_tools"/*/esptool "$arduino_tools"/*/esptool.py 2>/dev/null | head -n 1 || true)"
      if [[ -n "$found" && -x "$found" ]]; then
        ESPTOOL_CMD=("$found")
        return 0
      fi
    fi
  done

  echo "Error: esptool not found." >&2
  echo "Install it once via:  pip install esptool   (or brew install esptool / Arduino ESP32 core)" >&2
  exit 1
}

configure_uart() {
  local port="$1"
  local ssid="$2"
  local pass="$3"
  local server_mode="$4"
  local status_only="$5"
  local boot_wait="$6"

  python3 - "$port" "$ssid" "$pass" "$server_mode" "$status_only" "$boot_wait" <<'PY'
import os, select, sys, termios, time

port, ssid, password, server_mode, status_only, boot_wait = sys.argv[1:7]
boot_wait_s = float(boot_wait)
fd = os.open(port, os.O_RDWR | os.O_NOCTTY | os.O_NONBLOCK)
try:
    attrs = termios.tcgetattr(fd)
    attrs[0] = 0
    attrs[1] = 0
    attrs[2] = termios.CS8 | termios.CREAD | termios.CLOCAL
    attrs[3] = 0
    attrs[4] = termios.B115200
    attrs[5] = termios.B115200
    attrs[6][termios.VMIN] = 0
    attrs[6][termios.VTIME] = 1
    termios.tcsetattr(fd, termios.TCSANOW, attrs)
    termios.tcflush(fd, termios.TCIOFLUSH)

    def read_until(timeout_s, stop_tokens=()):
        deadline = time.monotonic() + timeout_s
        buf = bytearray()
        while time.monotonic() < deadline:
            r, _, _ = select.select([fd], [], [], 0.15)
            if r:
                chunk = os.read(fd, 4096)
                if chunk:
                    sys.stdout.write(chunk.decode("utf-8", errors="replace"))
                    sys.stdout.flush()
                    buf.extend(chunk)
                    text = buf.decode("utf-8", errors="replace")
                    for tok in stop_tokens:
                        if tok in text and "\n" in text.split(tok, 1)[1]:
                            return text
        return buf.decode("utf-8", errors="replace")

    def send_cmd(line):
        os.write(fd, (line + "\n").encode("utf-8"))

    # Allow ESP32-S3 time to finish reboot after esptool RTS reset (or brief drain in --wifi-only)
    read_until(boot_wait_s, ("[BOOT] Shrike Bridge ready",))

    if status_only == "1":
        send_cmd("status")
        read_until(2.0, ("Printer:",))
        sys.exit(0)

    if server_mode:
        send_cmd(f"server {server_mode}")
        read_until(1.2, ("Disabled outbound WS relay", "Saved server URL="))

    if ssid:
        send_cmd(f"wifi {ssid} {password}")
        out = read_until(14.0, ("CONNECTED IP=", "[WiFi] Connected IP="))
        send_cmd("status")
        out += read_until(2.5, ("Printer:",))
        if "CONNECTED IP=" not in out and "[WiFi] Connected" not in out:
            print("\n[warn] Wi-Fi did not report CONNECTED within 14s; check 2.4 GHz SSID/password or run ./flash.sh --status", file=sys.stderr)
    else:
        send_cmd("status")
        read_until(2.5, ("Printer:",))
finally:
    os.close(fd)
PY
}

if [[ "$WIFI_ONLY" -eq 0 ]]; then
  for req in \
    "$PREBUILT_DIR/canon_bridge_s3.ino.bootloader.bin" \
    "$PREBUILT_DIR/canon_bridge_s3.ino.partitions.bin" \
    "$PREBUILT_DIR/boot_app0.bin" \
    "$PREBUILT_DIR/canon_bridge_s3.ino.bin"; do
    if [[ ! -f "$req" ]]; then
      echo "Error: Missing prebuilt firmware binary: $req" >&2
      exit 1
    fi
  done
fi

if [[ "$FLASH_ONLY" -eq 0 && "$STATUS_ONLY" -eq 0 && -z "$WIFI_SSID" && -t 0 ]]; then
  echo "Optional Wi-Fi setup (leave SSID blank to keep Wi-Fi credentials saved in NVS):"
  read -r -p "  2.4 GHz Wi-Fi SSID (no spaces): " WIFI_SSID || true
  if [[ -n "$WIFI_SSID" && -z "$WIFI_PASS" ]]; then
    read -r -s -p "  Wi-Fi password: " WIFI_PASS || true
    echo
  fi
fi

if [[ -n "$WIFI_SSID" && "$WIFI_SSID" == *" "* ]]; then
  echo "Error: Firmware 'wifi <ssid> <pass>' CLI splits on the first space in SSID." >&2
  echo "Please use an SSID without spaces or configure via a guest/2.4G SSID without spaces." >&2
  exit 1
fi

NEED_PORT=1
if [[ "$WIFI_ONLY" -eq 1 && "$STATUS_ONLY" -eq 0 && -z "$WIFI_SSID" && "$INSTALL_APK" -eq 1 ]]; then
  NEED_PORT=0
fi

if [[ "$NEED_PORT" -eq 1 ]]; then
  [[ -z "$PORT" ]] && PORT="$(detect_port)"
  echo "Using Shrike-Fi J2 UART port: $PORT"
fi

if [[ "$WIFI_ONLY" -eq 0 ]]; then
  find_esptool
  WRITE_CMD="write_flash"
  if "${ESPTOOL_CMD[@]}" version 2>/dev/null | grep -qE '^esptool v?5\.'; then
    WRITE_CMD="write-flash"
  fi
  echo "Flashing prebuilt 1.1.3-shrike-fi firmware to $PORT..."
  "${ESPTOOL_CMD[@]}" \
    --chip esp32s3 \
    --port "$PORT" \
    --baud "$BAUD" \
    "$WRITE_CMD" \
    --flash-mode dio \
    --flash-freq 80m \
    --flash-size 8MB \
    0x0 "$PREBUILT_DIR/canon_bridge_s3.ino.bootloader.bin" \
    0x8000 "$PREBUILT_DIR/canon_bridge_s3.ino.partitions.bin" \
    0xe000 "$PREBUILT_DIR/boot_app0.bin" \
    0x10000 "$PREBUILT_DIR/canon_bridge_s3.ino.bin"
  echo "Firmware flash verified."
fi

if [[ "$FLASH_ONLY" -eq 0 && "$NEED_PORT" -eq 1 ]]; then
  BOOT_WAIT="3.5"
  [[ "$WIFI_ONLY" -eq 1 ]] && BOOT_WAIT="0.5"
  if [[ "$STATUS_ONLY" -eq 1 ]]; then
    echo "Reading live Shrike-Fi status over UART..."
    configure_uart "$PORT" "" "" "" "1" "$BOOT_WAIT"
  elif [[ -n "$WIFI_SSID" ]]; then
    echo "Applying Wi-Fi ('$WIFI_SSID') + server '$SERVER_MODE' over UART..."
    configure_uart "$PORT" "$WIFI_SSID" "$WIFI_PASS" "$SERVER_MODE" "0" "$BOOT_WAIT"
  else
    echo "Checking Shrike-Fi boot status (keeping saved NVS Wi-Fi)..."
    configure_uart "$PORT" "" "" "$SERVER_MODE" "0" "$BOOT_WAIT"
  fi
fi

if [[ "$INSTALL_APK" -eq 1 ]]; then
  if [[ -z "$APK_PATH" || ! -f "$APK_PATH" ]]; then
    echo "Error: APK not found at '$APK_PATH'." >&2
    exit 1
  fi
  if ! command -v adb >/dev/null 2>&1; then
    echo "Warning: adb not found. Install APK manually from: $APK_PATH" >&2
  else
    echo "Installing Android APK via adb: $APK_PATH"
    adb install -r "$APK_PATH"
  fi
else
  if [[ -n "$APK_PATH" && -f "$APK_PATH" ]]; then
    echo
    echo "Android APK ready: $APK_PATH"
    echo "Tip: Re-run with --install-apk (or transfer APK to your phone) to install/update the app."
  fi
fi

echo
echo "Done! Wiring reminder for normal wireless printing:"
echo "  1. Wall USB-C charger -> Powered USB 2.0 Hub power input"
echo "  2. Shrike-Fi J1 (POWER) -> Hub upstream/host port (or OTG cable to Hub)"
echo "  3. Canon G2770 -> Powered USB 2.0 Hub downstream port"
echo "  (Unplug Mac/PC from J2 once setup completes.)"
