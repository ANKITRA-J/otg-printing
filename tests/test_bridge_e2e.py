import asyncio
import hashlib
import io
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import threading
import time

from PIL import Image
import pytest
import uvicorn
import websockets

ROOT = Path(__file__).resolve().parents[1]
BACKEND_BIN = ROOT / "cups-backend" / "esp32bridge"


def _free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


@pytest.fixture()
def bridge_server(tmp_path, monkeypatch):
    # macOS AF_UNIX paths are limited to 104 bytes, so keep the socket under /tmp.
    sock_dir = tempfile.TemporaryDirectory(dir="/tmp", prefix="cb_")
    sock_path = Path(sock_dir.name) / "b.sock"
    upload_dir = tmp_path / "uploads"
    port = _free_port()

    monkeypatch.setenv("BRIDGE_HOST", "127.0.0.1")
    monkeypatch.setenv("BRIDGE_PORT", str(port))
    monkeypatch.setenv("BRIDGE_SOCKET_PATH", str(sock_path))
    monkeypatch.setenv("UPLOAD_DIR", str(upload_dir))
    monkeypatch.setenv("BRIDGE_PRINT_MODE", "direct_raw")
    monkeypatch.setenv("WEB_USERNAME", "admin")
    monkeypatch.setenv("WEB_PASSWORD", "test-secret-pw")
    monkeypatch.setenv("SESSION_SECRET", "0123456789abcdef" * 4)
    monkeypatch.setenv("DEVICE_TOKENS", "device1:dev-secret-123")
    monkeypatch.setenv("API_BEARER_TOKEN", "api-bearer-xyz")
    monkeypatch.setenv("CORS_ALLOW_ORIGINS", "https://print-portal.example")
    monkeypatch.setenv("MAX_UPLOAD_BYTES", str(512 * 1024))
    monkeypatch.setenv("BRIDGE_CHUNK_SIZE", "16384")
    monkeypatch.setenv("BRIDGE_WINDOW_SIZE", "4")

    # Reload server modules cleanly with test environment
    for mod in list(sys.modules):
        if mod == "server" or mod.startswith("server."):
            del sys.modules[mod]

    from server.app import app  # noqa: WPS433

    config = uvicorn.Config(app, host="127.0.0.1", port=port, log_level="warning")
    server = uvicorn.Server(config)
    thread = threading.Thread(target=server.run, daemon=True)
    thread.start()

    # Wait until HTTP & Unix socket are up
    deadline = time.time() + 10.0
    while time.time() < deadline:
        if not thread.is_alive():
            raise RuntimeError("Test server thread exited unexpectedly")
        if sock_path.exists():
            try:
                with socket.create_connection(("127.0.0.1", port), timeout=0.2):
                    break
            except OSError:
                pass
        time.sleep(0.05)
    else:
        raise RuntimeError("Test server failed to start")

    try:
        yield {
            "base_url": f"http://127.0.0.1:{port}",
            "ws_url": f"ws://127.0.0.1:{port}/ws/device",
            "sock_path": sock_path,
            "upload_dir": upload_dir,
        }
    finally:
        server.should_exit = True
        thread.join(timeout=5.0)
        sock_dir.cleanup()


def _make_test_jpeg() -> bytes:
    img = Image.new("RGB", (120, 80), color=(20, 140, 220))
    buf = io.BytesIO()
    img.save(buf, format="JPEG")
    return buf.getvalue()


def test_duplex_and_page_range_validation():
    from server.cups_client import validate_print_options

    opts = validate_print_options(
        "A4", "plain", "bw", 2, page_set="odd", page_ranges=" 1-5, 8 ", output_order="reverse", fit_to_page=True
    )
    assert opts == ("A4", "plain", "bw", 2, "odd", "1-5,8", "reverse", True)

    with pytest.raises(ValueError):
        validate_print_options("A4", "plain", "color", 1, page_set="invalid")
    with pytest.raises(ValueError):
        validate_print_options("A4", "plain", "color", 1, page_ranges="1-5;rm -rf")
    with pytest.raises(ValueError):
        validate_print_options("A4", "plain", "color", 1, output_order="sideways")


def test_optimize_image_for_print(tmp_path):
    from server.cups_client import optimize_image_for_print

    # Small image stays untouched
    small = tmp_path / "small.jpg"
    Image.new("RGB", (800, 600), color=(10, 20, 30)).save(small, format="JPEG")
    assert optimize_image_for_print(small, "4x6") is False

    # Oversized 5000x3750 image for 4x6 gets downscaled to <= 3600px long edge
    large = tmp_path / "large.jpg"
    Image.new("RGB", (5000, 3750), color=(200, 100, 50)).save(large, format="JPEG")
    assert optimize_image_for_print(large, "4x6") is True
    with Image.open(large) as resized:
        assert max(resized.size) == 3600
        assert resized.size == (3600, 2700)

    # EXIF orientation tag (6 = 90 deg CW rotate) gets transposed upright
    rotated = tmp_path / "exif.jpg"
    img = Image.new("RGB", (1000, 500), color=(1, 2, 3))
    exif = img.getexif()
    exif[274] = 6
    img.save(rotated, format="JPEG", exif=exif)
    assert optimize_image_for_print(rotated, "A4") is True
    with Image.open(rotated) as fixed:
        assert fixed.size == (500, 1000)


def test_ivec_xml_parser():
    from server.protocol import parse_ivec_status

    sample = (
        b"<cmd xmlns:ivec='http://www.canon.com/ns/cmd/2008/07/common/'>"
        b"<contents><status>stopped</status><statusDetail>media_empty</statusDetail>"
        b"<supportCode>1000</supportCode></contents></cmd>"
    )
    parsed = parse_ivec_status(sample)
    assert parsed["state"] == "stopped"
    assert parsed["detail"] == "media_empty"
    assert parsed["support_code"] == "1000"


def test_cups_backend_discovery_and_offline_retry(tmp_path):
    # 0 args -> discovery output
    disc = subprocess.run([str(BACKEND_BIN)], capture_output=True, text=True, check=False)
    assert disc.returncode == 0
    assert "esp32bridge://device1" in disc.stdout

    # Offline daemon -> CUPS_BACKEND_RETRY (6)
    env = os.environ.copy()
    env["BRIDGE_SOCKET_PATH"] = str(tmp_path / "missing.sock")
    env["DEVICE_URI"] = "esp32bridge://device1"
    job = subprocess.run(
        [str(BACKEND_BIN), "42", "lp", "test.pdf", "1", ""],
        input=b"dummy",
        capture_output=True,
        env=env,
        check=False,
    )
    assert job.returncode == 6


def test_auth_validation_and_cleanup(bridge_server):
    import httpx

    base = bridge_server["base_url"]
    with httpx.Client(base_url=base) as client:
        assert client.get("/healthz").json() == {"ok": True}
        assert client.get("/api/status").status_code == 401

        bad_login = client.post("/api/login", json={"username": "admin", "password": "wrong"})
        assert bad_login.status_code == 401

        good_login = client.post("/api/login", json={"username": "admin", "password": "test-secret-pw"})
        assert good_login.status_code == 200
        assert client.get("/api/status").status_code == 200

        # Reject spoofed extension / bad magic bytes
        bad_file = client.post(
            "/api/print",
            files={"file": ("evil.jpg", b"not-a-jpeg-header", "image/jpeg")},
        )
        assert bad_file.status_code == 400

        # Reject oversized file (> 512 KB in test env)
        big_pdf = b"%PDF-1.4\n" + (b"0" * (600 * 1024))
        too_big = client.post(
            "/api/print",
            files={"file": ("big.pdf", big_pdf, "application/pdf")},
        )
        assert too_big.status_code == 413

    # Bearer token auth check
    with httpx.Client(base_url=base, headers={"Authorization": "Bearer api-bearer-xyz"}) as api_client:
        assert api_client.get("/api/status").status_code == 200


def test_ws_bad_device_token_rejected(bridge_server):
    async def run():
        async with websockets.connect(bridge_server["ws_url"]) as ws:
            await ws.send(json.dumps({"type": "hello", "device_id": "device1", "token": "wrong"}))
            err = json.loads(await ws.recv())
            assert err["type"] == "error"
            assert err["code"] == "auth_failed"

    asyncio.run(run())


def test_end_to_end_cups_backend_and_flow_control(bridge_server, tmp_path):
    import httpx

    payload = os.urandom(128 * 1024) + b"CANON_END_MARKER"
    expected_sha = hashlib.sha256(payload).hexdigest()
    sample_file = tmp_path / "captured_job.bin"
    sample_file.write_bytes(payload)

    received_chunks = []
    max_unacked_observed = 0

    async def run_test():
        nonlocal max_unacked_observed
        async with websockets.connect(bridge_server["ws_url"]) as ws:
            await ws.send(
                json.dumps(
                    {
                        "type": "hello",
                        "device_id": "device1",
                        "token": "dev-secret-123",
                        "fw_version": "1.0.0-test",
                    }
                )
            )
            hello_ack = json.loads(await ws.recv())
            assert hello_ack == {"type": "hello_ack", "device_id": "device1"}

            await ws.send(
                json.dumps(
                    {
                        "type": "status",
                        "printer_connected": True,
                        "usb_vid_pid": "04a9:18d0",
                        "device_id_str": "MFG:Canon;MDL:G2070 series;",
                    }
                )
            )
            await ws.send(b"<ivec><status>idle</status></ivec>")

            # Run real CUPS backend executable in subprocess streaming sample_file via Unix socket
            env = os.environ.copy()
            env["BRIDGE_SOCKET_PATH"] = str(bridge_server["sock_path"])
            env["DEVICE_URI"] = "esp32bridge://device1"

            proc = await asyncio.create_subprocess_exec(
                str(BACKEND_BIN),
                "99",
                "aayush",
                "photo.jpg",
                "1",
                "PageSize=A4",
                str(sample_file),
                env=env,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.PIPE,
            )

            seq = 0
            active_job = None
            pending_acks = []
            while True:
                msg = await asyncio.wait_for(ws.recv(), timeout=10.0)
                if isinstance(msg, bytes):
                    assert active_job is not None
                    assert len(msg) <= 16384
                    received_chunks.append(msg)
                    pending_acks.append(seq)
                    seq += 1
                    # Simulate pipelining: allow up to 3 chunks in flight before acking
                    if len(pending_acks) >= 3:
                        await ws.send(json.dumps({"type": "ack", "job_id": active_job, "seq": pending_acks.pop(0)}))
                    if seq == 4:
                        await ws.send(b"<ivec><status>processing</status></ivec>")
                else:
                    ctrl = json.loads(msg)
                    if ctrl["type"] == "job_start":
                        active_job = ctrl["job_id"]
                        seq = 0
                        pending_acks.clear()
                    elif ctrl["type"] == "job_end":
                        assert ctrl["job_id"] == active_job
                        await ws.send(b"<ivec><status>idle</status></ivec>")
                        await ws.send(
                            json.dumps(
                                {
                                    "type": "job_done",
                                    "job_id": active_job,
                                    "total_bytes": sum(len(c) for c in received_chunks),
                                }
                            )
                        )
                        break

                # Flush remaining buffered acks when ws queue drains briefly so window advances
                while pending_acks and len(received_chunks) >= 8:
                    await ws.send(json.dumps({"type": "ack", "job_id": active_job, "seq": pending_acks.pop(0)}))

            stdout, stderr = await asyncio.wait_for(proc.communicate(), timeout=5.0)
            assert proc.returncode == 0, f"stderr={stderr.decode()}"

            # Also verify /api/print direct_raw roundtrip + upload file deletion
            jpeg_bytes = _make_test_jpeg()
            async with httpx.AsyncClient(
                base_url=bridge_server["base_url"],
                headers={"Authorization": "Bearer api-bearer-xyz"},
            ) as api_client:
                resp = await api_client.post(
                    "/api/print",
                    files={"file": ("test.jpg", jpeg_bytes, "image/jpeg")},
                    data={"page_size": "4x6", "media_type": "glossygold", "color_mode": "color", "copies": "1"},
                )
                assert resp.status_code == 200
                web_job_id = resp.json()["job"]["job_id"]

                web_chunks = []
                wseq = 0
                while True:
                    msg = await asyncio.wait_for(ws.recv(), timeout=10.0)
                    if isinstance(msg, bytes):
                        web_chunks.append(msg)
                        await ws.send(json.dumps({"type": "ack", "job_id": web_job_id, "seq": wseq}))
                        wseq += 1
                    else:
                        ctrl = json.loads(msg)
                        if ctrl["type"] == "job_end" and ctrl["job_id"] == web_job_id:
                            await ws.send(json.dumps({"type": "job_done", "job_id": web_job_id, "total_bytes": len(jpeg_bytes)}))
                            break

                assert b"".join(web_chunks) == jpeg_bytes

                # Ensure temp upload file was deleted
                await asyncio.sleep(0.1)
                assert list(bridge_server["upload_dir"].glob("*")) == []

                st = (await api_client.get("/api/status")).json()
                assert st["printer"]["online"] is True
                assert st["printer"]["printer_connected"] is True
                assert any(j["job_id"] == web_job_id and j["status"] == "done" for j in st["jobs"])

    asyncio.run(run_test())

    received_all = b"".join(received_chunks)
    assert hashlib.sha256(received_all).hexdigest() == expected_sha


def test_midjob_printer_disconnect_returns_retry(bridge_server, tmp_path):
    sample_file = tmp_path / "disconnect_job.bin"
    sample_file.write_bytes(os.urandom(32 * 1024))

    async def run_test():
        async with websockets.connect(bridge_server["ws_url"]) as ws:
            await ws.send(
                json.dumps(
                    {
                        "type": "hello",
                        "device_id": "device1",
                        "token": "dev-secret-123",
                        "fw_version": "1.0.0-test",
                    }
                )
            )
            await ws.recv()
            await ws.send(
                json.dumps(
                    {
                        "type": "status",
                        "printer_connected": True,
                        "usb_vid_pid": "04a9:18d0",
                    }
                )
            )

            env = os.environ.copy()
            env["BRIDGE_SOCKET_PATH"] = str(bridge_server["sock_path"])
            env["DEVICE_URI"] = "esp32bridge://device1"
            proc = await asyncio.create_subprocess_exec(
                str(BACKEND_BIN),
                "101",
                "aayush",
                "fail.pdf",
                "1",
                "PageSize=A4",
                str(sample_file),
                env=env,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.PIPE,
            )

            # Receive job_start and 1 chunk, then simulate USB printer disconnect
            while True:
                msg = await asyncio.wait_for(ws.recv(), timeout=10.0)
                if isinstance(msg, bytes):
                    await ws.send(
                        json.dumps(
                            {
                                "type": "status",
                                "printer_connected": False,
                                "usb_vid_pid": "",
                            }
                        )
                    )
                    break

            _, stderr = await asyncio.wait_for(proc.communicate(), timeout=5.0)
            assert proc.returncode == 6, f"Expected CUPS_BACKEND_RETRY(6), got {proc.returncode}: {stderr.decode()}"

    asyncio.run(run_test())


def test_port_status_and_sigterm_cancel(bridge_server, tmp_path):
    import httpx
    import signal

    async def run_test():
        async with websockets.connect(bridge_server["ws_url"]) as ws:
            await ws.send(
                json.dumps(
                    {
                        "type": "hello",
                        "device_id": "device1",
                        "token": "dev-secret-123",
                        "fw_version": "1.0.0-test",
                    }
                )
            )
            await ws.recv()
            await ws.send(
                json.dumps(
                    {
                        "type": "status",
                        "printer_connected": True,
                        "usb_vid_pid": "04a9:18d0",
                        "port_status": 0x38,  # bit5=1 -> paper empty
                        "paper_empty": True,
                        "selected": True,
                        "port_error": False,
                    }
                )
            )
            await asyncio.sleep(0.05)

            async with httpx.AsyncClient(
                base_url=bridge_server["base_url"],
                headers={"Authorization": "Bearer api-bearer-xyz"},
            ) as api_client:
                st = (await api_client.get("/api/status")).json()
                assert st["printer"]["paper_empty"] is True
                assert st["printer"]["printer_state"]["detail"] == "media_empty"

            # Now test SIGTERM cancel on esp32bridge reading from stdin pipe triggers soft_reset
            env = os.environ.copy()
            env["BRIDGE_SOCKET_PATH"] = str(bridge_server["sock_path"])
            env["DEVICE_URI"] = "esp32bridge://device1"
            proc = await asyncio.create_subprocess_exec(
                str(BACKEND_BIN),
                "102",
                "aayush",
                "cancel.pdf",
                "1",
                "PageSize=A4",
                stdin=asyncio.subprocess.PIPE,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.PIPE,
                env=env,
            )
            assert proc.stdin is not None
            proc.stdin.write(os.urandom(16384))
            await proc.stdin.drain()

            # Wait for job_start + chunk, then send SIGTERM like CUPS cancel
            while True:
                msg = await asyncio.wait_for(ws.recv(), timeout=10.0)
                if isinstance(msg, bytes):
                    await ws.send(json.dumps({"type": "ack", "job_id": "cups-102", "seq": 0}))
                    break

            proc.send_signal(signal.SIGTERM)
            proc.stdin.close()

            saw_soft_reset = False
            deadline = time.time() + 5.0
            while time.time() < deadline:
                msg = await asyncio.wait_for(ws.recv(), timeout=5.0)
                if isinstance(msg, str):
                    ctrl = json.loads(msg)
                    if ctrl.get("type") == "control" and ctrl.get("action") == "soft_reset":
                        saw_soft_reset = True
                        break
            assert saw_soft_reset is True
            await asyncio.wait_for(proc.communicate(), timeout=5.0)

            # Also verify web API job cancel + duplex metadata on /api/print
            async with httpx.AsyncClient(
                base_url=bridge_server["base_url"],
                headers={"Authorization": "Bearer api-bearer-xyz"},
            ) as api_client:
                resp = await api_client.post(
                    "/api/print",
                    files={"file": ("doc.pdf", b"%PDF-1.4\n" + (b"x" * 32768), "application/pdf")},
                    data={
                        "page_size": "A4",
                        "media_type": "plain",
                        "color_mode": "bw",
                        "copies": "1",
                        "page_set": "even",
                        "page_ranges": "2-10",
                        "output_order": "reverse",
                        "fit_to_page": "true",
                    },
                )
                assert resp.status_code == 200
                job = resp.json()["job"]
                assert job["page_set"] == "even"
                assert job["page_ranges"] == "2-10"
                assert job["output_order"] == "reverse"

                cancel_resp = await api_client.post(f"/api/jobs/{job['job_id']}/cancel")
                assert cancel_resp.status_code == 200
                assert cancel_resp.json()["job"]["status"] == "error"

    asyncio.run(run_test())


def test_stale_device_heartbeat_timeout(bridge_server, monkeypatch):
    import httpx
    import server.bridge_hub as hub_mod

    monkeypatch.setattr(hub_mod, "IDLE_RECEIVE_TIMEOUT_S", 0.2)
    monkeypatch.setattr(hub_mod, "PONG_RECEIVE_TIMEOUT_S", 0.2)
    monkeypatch.setattr(hub_mod, "DEAD_LINK_TIMEOUT_S", 0.4)

    async def run_test():
        async with websockets.connect(bridge_server["ws_url"], ping_interval=None) as ws:
            await ws.send(
                json.dumps({"type": "hello", "device_id": "device1", "token": "dev-secret-123", "fw_version": "1.0"})
            )
            await ws.recv()
            await ws.send(
                json.dumps(
                    {
                        "type": "status",
                        "printer_connected": False,
                        "usb_debug": "skip(0bda:0151 c=00)",
                    }
                )
            )
            await asyncio.sleep(0.05)

            async with httpx.AsyncClient(
                base_url=bridge_server["base_url"],
                headers={"Authorization": "Bearer api-bearer-xyz"},
            ) as client:
                st = (await client.get("/api/status")).json()
                assert st["printer"]["online"] is True
                assert st["printer"]["usb_debug"] == "skip(0bda:0151 c=00)"

                # Wait silently without sending pong: server must ping & drop dead session
                msg = await asyncio.wait_for(ws.recv(), timeout=2.0)
                assert json.loads(msg)["type"] == "ping"
                await asyncio.sleep(0.35)

                st_after = (await client.get("/api/status")).json()
                assert st_after["printer"]["online"] is False

    asyncio.run(run_test())


def test_upload_ticket_cors_and_nozzle_check(bridge_server):
    import httpx

    base = bridge_server["base_url"]
    with httpx.Client(base_url=base) as anon:
        # Offline nozzle check should fail fast cleanly when Bearer authenticated
        headers = {"Authorization": "Bearer api-bearer-xyz"}
        assert anon.post("/api/printer/nozzle-check", headers=headers).status_code == 503

        # Mint short-lived upload ticket via Bearer auth
        tk_resp = anon.post("/api/upload-ticket", headers=headers)
        assert tk_resp.status_code == 200
        ticket = tk_resp.json()["ticket"]

        # Upload ticket is least-privilege: must NOT authorize status, reset, or minting new tickets
        assert anon.get(f"/api/status?ticket={ticket}").status_code == 401
        assert anon.post(f"/api/upload-ticket?ticket={ticket}").status_code == 401
        assert anon.post(f"/api/printer/reset?ticket={ticket}").status_code == 401

        # Scoped CORS check for allowed vs disallowed origins
        pre_ok = anon.options(
            "/api/print",
            headers={
                "Origin": "https://print-portal.example",
                "Access-Control-Request-Method": "POST",
            },
        )
        assert pre_ok.headers.get("access-control-allow-origin") == "https://print-portal.example"

        pre_bad = anon.options(
            "/api/print",
            headers={
                "Origin": "https://evil.example",
                "Access-Control-Request-Method": "POST",
            },
        )
        assert pre_bad.headers.get("access-control-allow-origin") is None

    async def run_ws_nozzle_and_ticket_print():
        async with websockets.connect(bridge_server["ws_url"]) as ws:
            await ws.send(
                json.dumps({"type": "hello", "device_id": "device1", "token": "dev-secret-123", "fw_version": "1.1.4"})
            )
            await ws.recv()
            await ws.send(json.dumps({"type": "status", "printer_connected": True, "usb_vid_pid": "04a9:18f5"}))
            await asyncio.sleep(0.05)

            async with httpx.AsyncClient(base_url=base) as client:
                # Ticket-authorized print upload from browser origin
                resp = await client.post(
                    f"/api/print?ticket={ticket}",
                    headers={"Origin": "https://print-portal.example"},
                    files={"file": ("photo.jpg", _make_test_jpeg(), "image/jpeg")},
                    data={"page_size": "A4", "media_type": "plain", "color_mode": "color", "copies": "1"},
                )
                assert resp.status_code == 200
                assert resp.headers.get("access-control-allow-origin") == "https://print-portal.example"
                pjob_id = resp.json()["job"]["job_id"]

                seq = 0
                while True:
                    msg = await asyncio.wait_for(ws.recv(), timeout=5.0)
                    if isinstance(msg, bytes):
                        await ws.send(json.dumps({"type": "ack", "job_id": pjob_id, "seq": seq}))
                        seq += 1
                    else:
                        ctrl = json.loads(msg)
                        if ctrl["type"] == "job_end" and ctrl["job_id"] == pjob_id:
                            await ws.send(json.dumps({"type": "job_done", "job_id": pjob_id, "total_bytes": 1}))
                            break

                # Canon IVEC maintenance nozzle check sequence
                nc_resp = await client.post(
                    "/api/printer/nozzle-check",
                    headers={"Authorization": "Bearer api-bearer-xyz"},
                )
                assert nc_resp.status_code == 200
                nc_id = nc_resp.json()["job"]["job_id"]
                packets = []
                seq = 0
                while True:
                    msg = await asyncio.wait_for(ws.recv(), timeout=5.0)
                    if isinstance(msg, bytes):
                        packets.append(msg.decode("utf-8"))
                        await ws.send(json.dumps({"type": "ack", "job_id": nc_id, "seq": seq}))
                        seq += 1
                    else:
                        ctrl = json.loads(msg)
                        if ctrl["type"] == "job_end" and ctrl["job_id"] == nc_id:
                            await ws.send(json.dumps({"type": "job_done", "job_id": nc_id, "total_bytes": 1}))
                            break

                combined = "\n".join(packets)
                assert len(packets) == 4
                assert 'servicetype="maintenance"' in combined
                assert "<ivec:operation>TestPrint</ivec:operation>" in combined
                assert "<ivec:type>nozzle_check</ivec:type>" in combined

                # Verify live probe status request sends control status message
                st_probe = await client.get("/api/status?probe=1", headers={"Authorization": "Bearer api-bearer-xyz"})
                assert st_probe.status_code == 200
                saw_status_ctrl = False
                for _ in range(4):
                    m = await asyncio.wait_for(ws.recv(), timeout=2.0)
                    if isinstance(m, str) and json.loads(m).get("action") == "status":
                        saw_status_ctrl = True
                        break
                assert saw_status_ctrl is True

    asyncio.run(run_ws_nozzle_and_ticket_print())


def test_office_document_validation_and_conversion(bridge_server, tmp_path, monkeypatch):
    import httpx
    import server.app as app_mod
    import server.cups_client as cups_mod

    # Direct validation check for Word/ODT/RTF/TXT magic signatures
    assert app_mod._validate_magic_bytes("notes.docx", b"PK\x03\x04dummy") == ".docx"
    assert app_mod._validate_magic_bytes("legacy.doc", b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1") == ".doc"
    assert app_mod._validate_magic_bytes("draft.odt", b"PK\x03\x04dummy") == ".odt"
    assert app_mod._validate_magic_bytes("memo.rtf", b"{\\rtf1\\ansi hello}") == ".rtf"
    assert app_mod._validate_magic_bytes("readme.txt", b"Hello Canon G2770") == ".txt"

    base = bridge_server["base_url"]
    headers = {"Authorization": "Bearer api-bearer-xyz"}
    with httpx.Client(base_url=base, headers=headers) as client:
        # Binary EXE disguised as .docx must still be rejected
        bad = client.post(
            "/api/print",
            files={"file": ("evil.docx", b"MZ\x90\x00notzip", "application/octet-stream")},
        )
        assert bad.status_code == 400

        # Valid .txt rejected only if binary NUL present
        bad_txt = client.post(
            "/api/print",
            files={"file": ("bin.txt", b"\x00\x01\x02", "text/plain")},
        )
        assert bad_txt.status_code == 400

    # Verify convert_office_doc_to_pdf invokes soffice cleanly and validates output PDF
    src_docx = tmp_path / "sample.docx"
    src_docx.write_bytes(b"PK\x03\x04fake")

    def fake_run(cmd, **_kwargs):
        out_idx = cmd.index("--outdir") + 1
        out_dir = Path(cmd[out_idx])
        (out_dir / "sample.pdf").write_bytes(b"%PDF-1.4\n%%EOF\n")
        return subprocess.CompletedProcess(cmd, 0, stdout="", stderr="")

    monkeypatch.setattr(cups_mod.shutil, "which", lambda name: "/usr/bin/soffice" if name == "soffice" else None)
    monkeypatch.setattr(cups_mod.subprocess, "run", fake_run)
    converted = cups_mod.convert_office_doc_to_pdf(src_docx, tmp_path / "out")
    assert converted.name == "sample.pdf"
    assert converted.read_bytes().startswith(b"%PDF-")


def test_post_job_done_completes_without_idle_hang_and_cached_reprint(bridge_server):
    import httpx

    async def run_flow():
        async with websockets.connect(bridge_server["ws_url"]) as ws:
            await ws.send(
                json.dumps(
                    {
                        "type": "hello",
                        "device_id": "device1",
                        "token": "dev-secret-123",
                        "fw_version": "1.1.4-shrike-fi",
                    }
                )
            )
            hello_ack = json.loads(await asyncio.wait_for(ws.recv(), timeout=5.0))
            assert hello_ack["type"] == "hello_ack"
            await ws.send(json.dumps({"type": "status", "printer_connected": True, "usb_vid_pid": "04a9:18f5"}))

            async with httpx.AsyncClient(
                base_url=bridge_server["base_url"],
                headers={"Authorization": "Bearer api-bearer-xyz"},
            ) as client:
                payload_bytes = b"%PDF-1.4\n%Mock two-pass payload\n%%EOF\n"
                r1 = await client.post(
                    "/api/print",
                    files={"file": ("notes.pdf", payload_bytes, "application/pdf")},
                    data={"page_size": "A4", "page_set": "odd"},
                )
                assert r1.status_code == 200
                j1 = r1.json()["job"]
                doc_id = j1["cached_doc_id"]
                assert doc_id.startswith("doc-")

                # Stream Pass 1 and emit IVEC processing status WITHOUT ever emitting idle
                saw_bytes = bytearray()
                seq = 0
                while True:
                    msg = await asyncio.wait_for(ws.recv(), timeout=5.0)
                    if isinstance(msg, bytes):
                        saw_bytes.extend(msg)
                        await ws.send(
                            b"<ivec:status><ivec:state>processing</ivec:state></ivec:status>"
                        )
                        await ws.send(json.dumps({"type": "ack", "job_id": j1["job_id"], "seq": seq}))
                        seq += 1
                    else:
                        ctrl = json.loads(msg)
                        if ctrl["type"] == "job_end" and ctrl["job_id"] == j1["job_id"]:
                            await ws.send(
                                json.dumps(
                                    {"type": "job_done", "job_id": j1["job_id"], "total_bytes": len(saw_bytes)}
                                )
                            )
                            break

                # Must settle to 'done' quickly (< 4s), never hanging 180s
                t0 = time.monotonic()
                while time.monotonic() - t0 < 4.5:
                    st = await client.get("/api/status")
                    rec1 = next(j for j in st.json()["jobs"] if j["job_id"] == j1["job_id"])
                    if rec1["status"] == "done":
                        break
                    await asyncio.sleep(0.1)
                else:
                    raise AssertionError(f"Pass 1 failed to settle cleanly: {rec1}")
                assert bytes(saw_bytes) == payload_bytes

                # Pass 2 reuses cached_doc_id with zero upload
                r2 = await client.post(
                    "/api/print/cached",
                    json={"doc_id": doc_id, "page_size": "A4", "page_set": "even"},
                )
                assert r2.status_code == 200
                body2 = r2.json()
                assert body2["reused_cache"] is True
                j2_id = body2["job"]["job_id"]

                saw_bytes2 = bytearray()
                seq2 = 0
                while True:
                    msg = await asyncio.wait_for(ws.recv(), timeout=5.0)
                    if isinstance(msg, bytes):
                        saw_bytes2.extend(msg)
                        await ws.send(json.dumps({"type": "ack", "job_id": j2_id, "seq": seq2}))
                        seq2 += 1
                    else:
                        ctrl = json.loads(msg)
                        if ctrl["type"] == "job_end" and ctrl["job_id"] == j2_id:
                            await ws.send(
                                json.dumps(
                                    {"type": "job_done", "job_id": j2_id, "total_bytes": len(saw_bytes2)}
                                )
                            )
                            break

                assert bytes(saw_bytes2) == payload_bytes

                # Wait briefly for Pass 2 done status, then clear finished jobs
                t1 = time.monotonic()
                while time.monotonic() - t1 < 3.0:
                    st2 = await client.get("/api/status")
                    rec2 = next(j for j in st2.json()["jobs"] if j["job_id"] == j2_id)
                    if rec2["status"] == "done":
                        break
                    await asyncio.sleep(0.05)

                clr = await client.post("/api/jobs/clear")
                assert clr.status_code == 200
                assert clr.json()["removed"] >= 2
                assert clr.json()["jobs"] == []

                # Missing or malformed cached doc_id returns 404 / 400
                bad_fmt = await client.post("/api/print/cached", json={"doc_id": "../evil"})
                assert bad_fmt.status_code == 400
                missing = await client.post("/api/print/cached", json={"doc_id": "doc-doesNotExist123"})
                assert missing.status_code == 404

    asyncio.run(run_flow())


def test_zlib_compressed_ws_streaming_lossless(bridge_server, tmp_path):
    import zlib

    # Build a 256 KB semi-repetitive payload resembling PWG scanline bursts + noise
    pattern_page = (b"\xff" * 400 + b"\x00\x80\x40\x20" * 20) * 500
    payload = pattern_page + os.urandom(8192) + pattern_page[:32768]
    expected_sha = hashlib.sha256(payload).hexdigest()
    sample_file = tmp_path / "pwg_like.bin"
    sample_file.write_bytes(payload)

    async def run_zlib_test():
        async with websockets.connect(bridge_server["ws_url"]) as ws:
            await ws.send(
                json.dumps(
                    {
                        "type": "hello",
                        "device_id": "device1",
                        "token": "dev-secret-123",
                        "fw_version": "1.2.0-shrike-fi",
                        "zlib": True,
                    }
                )
            )
            hello_ack = json.loads(await asyncio.wait_for(ws.recv(), timeout=5.0))
            assert hello_ack == {"type": "hello_ack", "device_id": "device1"}
            await ws.send(json.dumps({"type": "status", "printer_connected": True, "usb_vid_pid": "04a9:18f5"}))

            env = os.environ.copy()
            env["BRIDGE_SOCKET_PATH"] = str(bridge_server["sock_path"])
            env["DEVICE_URI"] = "esp32bridge://device1"
            proc = await asyncio.create_subprocess_exec(
                str(BACKEND_BIN),
                "201",
                "aayush",
                "bw_doc.ivec",
                "1",
                "PageSize=A4",
                str(sample_file),
                env=env,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.PIPE,
            )

            inflator = zlib.decompressobj()
            wire_bytes = 0
            out_buf = bytearray()
            seq = 0
            active_job = None
            while True:
                msg = await asyncio.wait_for(ws.recv(), timeout=10.0)
                if isinstance(msg, bytes):
                    assert active_job is not None
                    wire_bytes += len(msg)
                    out_buf.extend(inflator.decompress(msg))
                    await ws.send(json.dumps({"type": "ack", "job_id": active_job, "seq": seq}))
                    seq += 1
                else:
                    ctrl = json.loads(msg)
                    if ctrl["type"] == "job_start":
                        active_job = ctrl["job_id"]
                        assert ctrl.get("encoding") == "zlib"
                    elif ctrl["type"] == "job_end":
                        out_buf.extend(inflator.flush())
                        await ws.send(
                            json.dumps({"type": "job_done", "job_id": active_job, "total_bytes": len(out_buf)})
                        )
                        break

            _, stderr = await asyncio.wait_for(proc.communicate(), timeout=5.0)
            assert proc.returncode == 0, stderr.decode()
            assert wire_bytes < len(payload) // 2
            assert hashlib.sha256(out_buf).hexdigest() == expected_sha

    asyncio.run(run_zlib_test())


def test_pwg_page_splitter_and_direct_bw_ivec_wrapper(tmp_path, monkeypatch):
    import struct
    import server.cups_client as cups_mod

    def _make_pwg_page(width: int, height: int, fill_byte: int, mixed: bool = False) -> bytes:
        hdr = bytearray(1796)
        hdr[:9] = b"PwgRaster"
        struct.pack_into(">IIIIIII", hdr, 372, width, height, 0, 8, 8, width, 0)
        struct.pack_into(">I", hdr, 400, 18)  # CUPS_CSPACE_SW
        body = bytearray()
        if not mixed:
            # 1 repeat line-pair encoding fill_byte repeated width times
            row_pkt = bytes([width - 1, fill_byte])
            body.append(height - 1)  # repeat = height rows
            body.extend(row_pkt)
        else:
            # Test literal run (>=128) + RLE run across rows
            for _ in range(height):
                body.append(0)  # repeat = 1
                lit = bytes([i & 0xFF for i in range(width)])
                body.append((257 - width) & 0xFF)
                body.extend(lit)
        return bytes(hdr) + bytes(body)

    p1 = _make_pwg_page(40, 10, 0xFF, mixed=False)
    p2 = _make_pwg_page(24, 3, 0x00, mixed=True)
    multi = tmp_path / "multi.pwg"
    multi.write_bytes(b"RaS2" + p1 + p2)

    ranges = cups_mod.split_pwg_page_ranges(multi)
    assert len(ranges) == 2
    raw = multi.read_bytes()
    assert raw[ranges[0][0] : ranges[0][1]] == p1
    assert raw[ranges[1][0] : ranges[1][1]] == p2

    # Mock pdftopdf + gs + PPD presence to verify Canon IVEC XML wrapping & multi-page flags
    fake_pdf = tmp_path / "doc.pdf"
    fake_pdf.write_bytes(b"%PDF-1.4\n%%EOF\n")
    out_ivec = tmp_path / "doc.ivec"

    orig_is_file = Path.is_file

    def fake_is_file(self_p):
        if str(self_p) in ("/usr/lib/cups/filter/pdftopdf", "/etc/cups/ppd/G2770.ppd"):
            return True
        return orig_is_file(self_p)

    def fake_run(cmd, stdout=None, **_kwargs):
        exe = os.path.basename(cmd[0])
        if exe == "pdftopdf" and stdout is not None:
            stdout.write(b"%PDF-filtered")
            return subprocess.CompletedProcess(cmd, 0)
        if exe == "gs":
            out_arg = next(a for a in cmd if a.startswith("-sOutputFile="))
            out_path = Path(out_arg.split("=", 1)[1])
            out_path.write_bytes(b"RaS2" + p1 + p2)
            return subprocess.CompletedProcess(cmd, 0)
        return subprocess.CompletedProcess(cmd, 1)

    monkeypatch.setattr(Path, "is_file", fake_is_file)
    monkeypatch.setattr(cups_mod.shutil, "which", lambda n: "/usr/bin/gs" if n == "gs" else None)
    monkeypatch.setattr(cups_mod.subprocess, "run", fake_run)

    ok = cups_mod.render_direct_bw_pwg_ivec(
        pdf_path=fake_pdf,
        out_ivec_path=out_ivec,
        job_title="UnitTest",
        page_size="A4",
        media_type="plain",
        copies=1,
        page_set="all",
        output_order="normal",
        fit_to_page=True,
    )
    assert ok is True
    ivec_bytes = out_ivec.read_bytes()
    assert b"<ivec:printcolormode>monochrome</ivec:printcolormode>" in ivec_bytes
    assert b"<vcn:nextpage>ON</vcn:nextpage>" in ivec_bytes
    assert b"<vcn:nextpage>OFF</vcn:nextpage>" in ivec_bytes
    assert b"<ivec:datasize>" + str(4 + len(p1)).encode() in ivec_bytes
    assert b"<ivec:datasize>" + str(4 + len(p2)).encode() in ivec_bytes
    assert b"<ivec:operation>EndJob</ivec:operation>" in ivec_bytes





