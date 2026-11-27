#!/usr/bin/env bash
set -euo pipefail

CNIJ_VER="6.81-1"
CNIJ_URL="https://gdlp01.c-wss.com/gds/4/0100012534/01/cnijfilter2-source-${CNIJ_VER}.tar.gz"
CNIJ_SHA256="a75716fc9b2823ed61bda09bd720e188f0cb309c012e975a89815738ae71bb1b"

ARCH="$(uname -m)"
case "${ARCH}" in
  x86_64|amd64) _arc="_x86_64" ;;
  aarch64|arm64) _arc="_aarch64" ;;
  *)
    echo "Unsupported architecture for Canon cnijfilter2: ${ARCH}" >&2
    exit 1
    ;;
esac

WORKDIR="/tmp/cnij-build"
mkdir -p "${WORKDIR}"
cd "${WORKDIR}"

curl -fsSL "${CNIJ_URL}" -o cnijfilter2.tar.gz
echo "${CNIJ_SHA256}  cnijfilter2.tar.gz" | sha256sum -c -
tar -xzf cnijfilter2.tar.gz
cd "cnijfilter2-source-${CNIJ_VER}"

# Apply compatibility fixes for modern gcc/libxml2/automake
sed -i '1i #include <stdlib.h>' lgmon3/src/keytext.c || true
sed -i 's/xml2-config --cflags/pkg-config libxml-2.0 --cflags/g' lgmon3/configure.in tocnpwg/configure.in || true
sed -i 's/AM_CONFIG_HEADER/AC_CONFIG_HEADERS/g' */configure.in */autogen.sh || true
python3 - <<'PY'
from pathlib import Path
p = Path("lgmon3/src/common/libcnnet2_type.h")
if p.exists():
    txt = p.read_text()
    txt = txt.replace("#ifndef __cplusplus\ntypedef char bool;\n#endif\n", "")
    p.write_text(txt)
PY

# Install Canon's prebuilt shared libraries for this CPU architecture
mkdir -p /usr/lib/bjlib2 /usr/lib/cups/filter /usr/lib/cups/backend \
         /usr/share/ppd /usr/share/cups/model /usr/share/cmdtocanonij2 /usr/share/cmdtocanonij3 /usr/share/cnijlgmon3
install -m 644 com/ini/cnnet.ini /usr/lib/bjlib2/
cp -a com/libs_bin"${_arc}"/*.so* /usr/lib/
ldconfig

for comp in cmdtocanonij2 cmdtocanonij3 tocanonij tocnpwg rastertocanonij; do
  echo "=== Building ${comp} (${_arc}) ==="
  pushd "${comp}"
  case "${comp}" in
    cmdtocanonij2|cmdtocanonij3)
      ./autogen.sh --prefix=/usr --libdir=/usr/lib --datadir=/usr/share LDFLAGS="-L../../com/libs_bin${_arc}"
      ;;
    *)
      ./autogen.sh --prefix=/usr --libdir=/usr/lib --enable-progpath=/usr/bin
      ;;
  esac
  make -j"$(nproc)"
  make install
  popd
done

install -m 644 ppd/canong2070.ppd /usr/share/ppd/
install -m 644 ppd/canong2070.ppd /usr/share/cups/model/
rm -rf "${WORKDIR}"
