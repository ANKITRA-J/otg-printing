FROM ubuntu:24.04

ENV DEBIAN_FRONTEND=noninteractive
ENV PYTHONUNBUFFERED=1

RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates \
    curl \
    build-essential \
    autoconf \
    automake \
    libtool \
    libtool-bin \
    pkg-config \
    libcups2-dev \
    libxml2-dev \
    libusb-1.0-0-dev \
    cups \
    cups-filters \
    ghostscript \
    avahi-daemon \
    dbus \
    python3 \
    python3-pip \
    python3-venv \
    && rm -rf /var/lib/apt/lists/*

COPY docker/build-cnijfilter2.sh /tmp/build-cnijfilter2.sh
RUN chmod +x /tmp/build-cnijfilter2.sh && /tmp/build-cnijfilter2.sh && rm /tmp/build-cnijfilter2.sh

RUN apt-get update && apt-get install -y --no-install-recommends \
    libreoffice-writer-nogui \
    fonts-dejavu-core \
    fonts-liberation \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY server/requirements.txt /app/server/requirements.txt
RUN python3 -m venv /opt/venv && /opt/venv/bin/pip install --no-cache-dir -r /app/server/requirements.txt

COPY server /app/server
COPY cups-backend/esp32bridge /usr/lib/cups/backend/esp32bridge
RUN chmod 0755 /usr/lib/cups/backend/esp32bridge

COPY docker/entrypoint.sh /entrypoint.sh
RUN chmod +x /entrypoint.sh

ENV PATH="/opt/venv/bin:${PATH}"
ENV BRIDGE_SOCKET_PATH=/run/canon-bridge/bridge.sock
ENV UPLOAD_DIR=/tmp/canon-bridge-uploads
ENV CUPS_PRINTER_NAME=G2770
ENV BRIDGE_PRINT_MODE=cups

EXPOSE 8080 631
ENTRYPOINT ["/entrypoint.sh"]
