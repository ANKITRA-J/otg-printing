#!/usr/bin/env python3
"""Compile and optionally flash the Shrike-Fi ESP32-S3 Canon Print Bridge firmware."""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
SKETCH = ROOT / "firmware" / "canon_bridge_s3"
# USBMode=hwcdc + CDCOnBoot=default frees GPIO19/20 native USB for USB Host on J1,
# while keeping Serial logs & CLI on UART0 via J2 (CH340/CH9102).
FQBN = "esp32:esp32:esp32s3:USBMode=hwcdc,CDCOnBoot=default,FlashSize=8M,PartitionScheme=default_8MB"


def default_arduino_cli() -> str:
    installed = shutil.which("arduino-cli")
    if installed:
        return installed
    bundled = Path("/Applications/Arduino IDE.app/Contents/Resources/app/lib/backend/resources/arduino-cli")
    if sys.platform == "darwin" and bundled.is_file():
        return str(bundled)
    return "arduino-cli"


def default_esp32_tools() -> Path:
    if sys.platform == "darwin":
        data = Path.home() / "Library/Arduino15"
    elif sys.platform == "win32":
        data = Path(os.environ.get("LOCALAPPDATA", str(Path.home() / "AppData/Local"))) / "Arduino15"
    else:
        data = Path.home() / ".arduino15"
    return data / "packages/esp32/tools"


def find_tool(root: Path, name: str) -> Path:
    filename = name + (".exe" if sys.platform == "win32" else "")
    choices = [path for path in root.glob(f"*/{filename}") if path.is_file()]
    if not choices:
        raise SystemExit(f"Cannot find {name} under {root}; install ESP32 Arduino core 3.3.12")
    return max(choices, key=lambda p: tuple(int(n) for n in re.findall(r"\d+", p.parent.name)))


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--arduino-cli", default=default_arduino_cli())
    p.add_argument("--esp32-tools", type=Path, default=default_esp32_tools())
    p.add_argument("--build-dir", type=Path, default=ROOT / "build" / "firmware")
    p.add_argument("--port", help="Serial port on J2 (e.g. /dev/cu.usbserial-* or /dev/cu.wchusbserial*) to flash")
    a = p.parse_args()

    build_dir = a.build_dir.resolve()
    build_dir.mkdir(parents=True, exist_ok=True)

    cmd = [a.arduino_cli, "compile", "--fqbn", FQBN, "--build-path", str(build_dir), str(SKETCH)]
    print("Running:", " ".join(cmd))
    subprocess.run(cmd, check=True)
    print(f"Build succeeded -> {build_dir}")

    if a.port:
        esptool = find_tool(a.esp32_tools / "esptool_py", "esptool")
        flash_cmd = [
            str(esptool),
            "--chip", "esp32s3",
            "--port", a.port,
            "--baud", "460800",
            "write-flash",
            "0x0", str(build_dir / "canon_bridge_s3.ino.bootloader.bin"),
            "0x8000", str(build_dir / "canon_bridge_s3.ino.partitions.bin"),
            "0xe000", str(build_dir / "boot_app0.bin"),
            "0x10000", str(build_dir / "canon_bridge_s3.ino.bin"),
        ]
        print("Flashing:", " ".join(flash_cmd))
        subprocess.run(flash_cmd, check=True)


if __name__ == "__main__":
    main()
