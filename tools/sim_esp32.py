#!/usr/bin/env python3
"""Virtual ESP32-S3 + Canon G2770 printer simulator for local bridge testing."""
import argparse
import asyncio
import hashlib
import json
from pathlib import Path
import zlib
import websockets

DEFAULT_DEVICE_ID_STR = (
    "MFG:Canon;CMD:BJL,BJRaster3,BSCCe,NCCe,IVEC;"
    "MDL:G2070 series;CLS:PRINTER;DES:Canon G2070 series;"
)

IVEC_IDLE = b"<ivec><status>idle</status></ivec>"
IVEC_PRINTING = b"<ivec><status>processing</status></ivec>"


async def run_sim(url: str, device_id: str, token: str, out_dir: Path, once: bool = False) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    async with websockets.connect(url) as ws:
        await ws.send(
            json.dumps(
                {
                    "type": "hello",
                    "device_id": device_id,
                    "token": token,
                    "fw_version": "1.2.0-sim",
                    "zlib": True,
                }
            )
        )
        hello_ack = json.loads(await ws.recv())
        print("[SIM] Connected:", hello_ack)

        await ws.send(
            json.dumps(
                {
                    "type": "status",
                    "printer_connected": True,
                    "usb_vid_pid": "04a9:18d0",
                    "device_id_str": DEFAULT_DEVICE_ID_STR,
                }
            )
        )
        await ws.send(IVEC_IDLE)

        active_job = None
        seq = 0
        job_buf = bytearray()
        inflator = None

        async for msg in ws:
            if isinstance(msg, bytes):
                if not active_job:
                    await ws.send(json.dumps({"type": "error", "code": "no_active_job", "detail": "No job"}))
                    continue
                if inflator is not None:
                    job_buf.extend(inflator.decompress(msg))
                else:
                    job_buf.extend(msg)
                ack_seq = seq
                seq += 1
                await ws.send(json.dumps({"type": "ack", "job_id": active_job, "seq": ack_seq}))
            else:
                ctrl = json.loads(msg)
                mtype = ctrl.get("type")
                if mtype == "ping":
                    await ws.send(json.dumps({"type": "pong"}))
                elif mtype == "job_start":
                    active_job = ctrl["job_id"]
                    seq = int(ctrl.get("seq_start", 0))
                    job_buf.clear()
                    inflator = zlib.decompressobj() if ctrl.get("encoding") == "zlib" else None
                    print(f"[SIM] job_start {active_job} enc={ctrl.get('encoding', 'raw')}")
                    await ws.send(IVEC_PRINTING)
                elif mtype == "job_end":
                    jid = ctrl["job_id"]
                    if inflator is not None:
                        job_buf.extend(inflator.flush())
                        inflator = None
                    digest = hashlib.sha256(job_buf).hexdigest()[:16]
                    out_file = out_dir / f"{jid}.bin"
                    out_file.write_bytes(job_buf)
                    print(f"[SIM] job_end {jid} bytes={len(job_buf)} sha256={digest} -> {out_file}")
                    await ws.send(IVEC_IDLE)
                    await ws.send(json.dumps({"type": "job_done", "job_id": jid, "total_bytes": len(job_buf)}))
                    active_job = None
                    if once:
                        break
                elif mtype == "control":
                    print(f"[SIM] control action={ctrl.get('action')}")


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--url", default="ws://127.0.0.1:8080/ws/device")
    p.add_argument("--device-id", default="device1")
    p.add_argument("--token", default="change-me-device-token")
    p.add_argument("--out-dir", type=Path, default=Path("/tmp/canon-sim-jobs"))
    p.add_argument("--once", action="store_true")
    args = p.parse_args()
    asyncio.run(run_sim(args.url, args.device_id, args.token, args.out_dir, args.once))


if __name__ == "__main__":
    main()
