#!/usr/bin/env bash
set -euo pipefail

mkdir -p /run/canon-bridge /tmp/canon-bridge-uploads /run/dbus
chmod 0777 /run/canon-bridge

# Configure CUPS for network IPP & AirPrint sharing (with optional Basic auth for cloud)
CUPS_AUTH_BLOCK=""
if [ "${CUPS_IPP_AUTH:-false}" = "true" ] && [ -n "${WEB_USERNAME:-}" ] && [ -n "${WEB_PASSWORD:-}" ]; then
  if ! id -u "${WEB_USERNAME}" >/dev/null 2>&1; then
    useradd -M -s /usr/sbin/nologin "${WEB_USERNAME}"
  fi
  echo "${WEB_USERNAME}:${WEB_PASSWORD}" | chpasswd
  CUPS_AUTH_BLOCK="AuthType Basic
  Require user ${WEB_USERNAME}"
fi

cat >/etc/cups/cupsd.conf <<EOF
LogLevel warn
MaxLogSize 1048576
MaxJobs 25
PreserveJobHistory Off
PreserveJobFiles Off
Port 631
Listen /run/cups/cups.sock
ServerAlias *
DefaultEncryption Never
Browsing Yes
BrowseLocalProtocols dnssd
DefaultAuthType Basic
WebInterface Yes

<Location />
  Order allow,deny
  Allow all
</Location>

<Location /printers>
  Order allow,deny
  Allow all
  ${CUPS_AUTH_BLOCK}
</Location>

<Location /ipp>
  Order allow,deny
  Allow all
  ${CUPS_AUTH_BLOCK}
</Location>

<Location /admin>
  Order allow,deny
  Allow local
  AuthType Basic
  Require user @SYSTEM
</Location>
EOF

# Start D-Bus & Avahi for local mDNS / AirPrint discovery (best-effort inside container)
dbus-daemon --system --fork >/dev/null 2>&1 || true
avahi-daemon -D --no-drop-root >/dev/null 2>&1 || true

# Start CUPS daemon and wait for it to become ready
cupsd
for _ in $(seq 1 20); do
  if lpstat -r >/dev/null 2>&1; then
    break
  fi
  sleep 0.5
done

# Register Canon G2770 queue backed by our custom esp32bridge backend
PRINTER_NAME="${CUPS_PRINTER_NAME:-G2770}"
DEVICE_URI="${CUPS_DEVICE_URI:-esp32bridge://device1}"
PPD_PATH="/usr/share/ppd/canong2070.ppd"

if [ -f "${PPD_PATH}" ]; then
  lpadmin -p "${PRINTER_NAME}" -E -v "${DEVICE_URI}" -P "${PPD_PATH}" \
    -D "Canon PIXMA G2770 (WiFi Bridge)" \
    -o printer-is-shared=true \
    -o printer-error-policy=retry-job
  cupsenable "${PRINTER_NAME}"
  cupsaccept "${PRINTER_NAME}"
  lpoptions -d "${PRINTER_NAME}"
  echo "Configured shared CUPS printer ${PRINTER_NAME} -> ${DEVICE_URI}"
else
  echo "WARNING: PPD not found at ${PPD_PATH}" >&2
fi

exec uvicorn server.app:app --host "${BRIDGE_HOST:-0.0.0.0}" --port "${BRIDGE_PORT:-8080}"
