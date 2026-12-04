import asyncio
from collections import deque
from dataclasses import dataclass, field
import hmac
import json
import logging
import os
from pathlib import Path
import struct
import time
from typing import Any, Deque, Dict, List, Optional
import uuid
import zlib

from fastapi import WebSocket, WebSocketDisconnect

from .protocol import (
    CUPS_BACKEND_FAILED,
    CUPS_BACKEND_OK,
    CUPS_BACKEND_RETRY,
    ivec_maintenance_sequence,
    msg_control,
    msg_error,
    msg_hello_ack,
    msg_job_end,
    msg_job_start,
    msg_ping,
    msg_pong,
    parse_ivec_status,
)

CANCEL_MARKER = 0xFFFFFFFF
MAX_PRINTER_PAUSE_WAIT_S = 300.0
KEEPALIVE_SLICE_S = 15.0
IDLE_RECEIVE_TIMEOUT_S = 25.0
PONG_RECEIVE_TIMEOUT_S = 15.0
DEAD_LINK_TIMEOUT_S = 45.0


class _BackendCanceled(Exception):
    pass

logger = logging.getLogger("canon_bridge.hub")


@dataclass
class PrintJobRecord:
    job_id: str
    filename: str
    paper_size: str
    media_type: str
    color_mode: str
    copies: int
    page_set: str = "all"
    page_ranges: str = ""
    output_order: str = "normal"
    fit_to_page: bool = True
    status: str = "queued"  # queued, printing, done, error
    detail: str = ""
    cups_job_id: str = ""
    bytes_sent: int = 0
    cached_doc_id: str = ""
    created_at: float = field(default_factory=time.time)
    updated_at: float = field(default_factory=time.time)

    def to_dict(self) -> Dict[str, Any]:
        return {
            "job_id": self.job_id,
            "filename": self.filename,
            "paper_size": self.paper_size,
            "media_type": self.media_type,
            "color_mode": self.color_mode,
            "copies": self.copies,
            "page_set": self.page_set,
            "page_ranges": self.page_ranges,
            "output_order": self.output_order,
            "fit_to_page": self.fit_to_page,
            "status": self.status,
            "detail": self.detail,
            "cups_job_id": self.cups_job_id,
            "bytes_sent": self.bytes_sent,
            "cached_doc_id": self.cached_doc_id,
            "created_at": self.created_at,
            "updated_at": self.updated_at,
        }


@dataclass
class ActiveStream:
    job_id: str
    next_seq: int = 0
    highest_ack: int = -1
    bytes_sent: int = 0
    saw_processing: bool = False
    done_event: asyncio.Event = field(default_factory=asyncio.Event)
    ack_event: asyncio.Event = field(default_factory=asyncio.Event)
    error_code: Optional[str] = None
    error_detail: Optional[str] = None


class DeviceSession:
    def __init__(
        self,
        device_id: str,
        websocket: WebSocket,
        fw_version: str,
        supports_zlib: bool = False,
        zlib_chunk: int = 16384,
    ) -> None:
        self.device_id = device_id
        self.websocket = websocket
        self.fw_version = fw_version
        self.supports_zlib = supports_zlib
        self.zlib_chunk = zlib_chunk
        self.connected_at = time.time()
        self.last_seen = time.time()
        self.printer_connected = False
        self.paper_empty = False
        self.port_error = False
        self.usb_vid_pid = ""
        self.device_id_str = ""
        self.usb_debug = ""
        self.printer_state: Dict[str, Any] = {"state": "unknown", "detail": "", "support_code": ""}
        self.send_lock = asyncio.Lock()
        self.stream_lock = asyncio.Lock()
        self.active_stream: Optional[ActiveStream] = None
        self.idle_event = asyncio.Event()
        self.idle_event.set()
        self.printer_rx_history: Deque[bytes] = deque(maxlen=16)

    async def send_json(self, payload: Dict[str, Any]) -> None:
        async with self.send_lock:
            await self.websocket.send_text(json.dumps(payload))

    async def send_bytes(self, chunk: bytes) -> None:
        async with self.send_lock:
            await self.websocket.send_bytes(chunk)

    def snapshot(self) -> Dict[str, Any]:
        return {
            "device_id": self.device_id,
            "online": True,
            "fw_version": self.fw_version,
            "printer_connected": self.printer_connected,
            "paper_empty": self.paper_empty,
            "port_error": self.port_error,
            "usb_vid_pid": self.usb_vid_pid,
            "device_id_str": self.device_id_str,
            "usb_debug": self.usb_debug,
            "printer_state": self.printer_state,
            "busy": self.active_stream is not None,
            "supports_zlib": self.supports_zlib,
            "last_seen": self.last_seen,
        }


class BridgeHub:
    """Manages ESP32-S3 WebSocket sessions, Unix socket CUPS backend streaming, and job state."""

    def __init__(
        self,
        device_tokens: Dict[str, str],
        socket_path: Path,
        chunk_size: int = 8192,
        window_size: int = 2,
    ) -> None:
        self.device_tokens = device_tokens
        self.socket_path = socket_path
        self.chunk_size = chunk_size
        self.window_size = max(1, window_size)
        self.sessions: Dict[str, DeviceSession] = {}
        self.jobs: Deque[PrintJobRecord] = deque(maxlen=50)
        self._jobs_by_id: Dict[str, PrintJobRecord] = {}
        self._unix_server: Optional[asyncio.AbstractServer] = None

    def register_job(self, record: PrintJobRecord) -> None:
        if len(self.jobs) == self.jobs.maxlen:
            oldest = self.jobs[0]
            self._jobs_by_id.pop(oldest.job_id, None)
        self.jobs.append(record)
        self._jobs_by_id[record.job_id] = record

    def get_job(self, job_id: str) -> Optional[PrintJobRecord]:
        return self._jobs_by_id.get(job_id)

    def update_job(self, job_id: str, **fields: Any) -> None:
        rec = self._jobs_by_id.get(job_id)
        if not rec:
            return
        for k, v in fields.items():
            if hasattr(rec, k):
                setattr(rec, k, v)
        rec.updated_at = time.time()

    def get_device_status(self, device_id: str = "device1") -> Dict[str, Any]:
        sess = self.sessions.get(device_id)
        if not sess or (time.time() - sess.last_seen) > DEAD_LINK_TIMEOUT_S:
            return {
                "device_id": device_id,
                "online": False,
                "fw_version": "",
                "printer_connected": False,
                "usb_vid_pid": "",
                "device_id_str": "",
                "usb_debug": "",
                "printer_state": {"state": "offline", "detail": "", "support_code": ""},
                "busy": False,
                "last_seen": sess.last_seen if sess else None,
            }
        return sess.snapshot()

    def list_jobs(self) -> List[Dict[str, Any]]:
        return [j.to_dict() for j in reversed(self.jobs)]

    def clear_finished_jobs(self) -> int:
        """Drop finished/errored jobs while preserving queued and actively printing jobs."""
        kept = [j for j in self.jobs if j.status in ("queued", "printing")]
        removed = len(self.jobs) - len(kept)
        self.jobs = deque(kept, maxlen=self.jobs.maxlen)
        self._jobs_by_id = {j.job_id: j for j in self.jobs}
        return removed

    async def start_unix_server(self) -> None:
        self.socket_path.parent.mkdir(parents=True, exist_ok=True)
        if self.socket_path.exists():
            self.socket_path.unlink()
        self._unix_server = await asyncio.start_unix_server(
            self._handle_backend_conn, path=str(self.socket_path)
        )
        os.chmod(self.socket_path, 0o666)
        logger.info("Listening for CUPS backend on Unix socket %s", self.socket_path)

    async def stop_unix_server(self) -> None:
        if self._unix_server:
            self._unix_server.close()
            await self._unix_server.wait_closed()
            self._unix_server = None
        if self.socket_path.exists():
            self.socket_path.unlink()

    async def handle_device_websocket(self, websocket: WebSocket) -> None:
        await websocket.accept()
        session: Optional[DeviceSession] = None
        try:
            raw_hello = await asyncio.wait_for(websocket.receive_text(), timeout=10.0)
            hello = json.loads(raw_hello)
            if hello.get("type") != "hello":
                await websocket.send_text(json.dumps(msg_error("auth_required", "Expected hello frame")))
                await websocket.close(code=4001)
                return

            device_id = str(hello.get("device_id", "")).strip()
            token = str(hello.get("token", ""))
            fw_version = str(hello.get("fw_version", ""))
            supports_zlib = bool(hello.get("zlib", False))
            raw_zchunk = int(hello.get("zlib_chunk", 0) or 0)
            zlib_chunk = max(1024, min(self.chunk_size, raw_zchunk)) if raw_zchunk > 0 else self.chunk_size
            expected = self.device_tokens.get(device_id)
            if not expected or not hmac.compare_digest(token, expected):
                logger.warning("Rejected device auth for device_id=%s", device_id)
                await websocket.send_text(json.dumps(msg_error("auth_failed", "Invalid device credentials")))
                await websocket.close(code=4003)
                return

            old = self.sessions.get(device_id)
            if old is not None:
                if old.active_stream and not old.active_stream.done_event.is_set():
                    old.active_stream.error_code = "device_reconnected"
                    old.active_stream.error_detail = "Device reconnected with a new session"
                    old.active_stream.ack_event.set()
                    old.active_stream.done_event.set()
                try:
                    await old.websocket.close(code=4000)
                except Exception:
                    pass

            session = DeviceSession(
                device_id=device_id,
                websocket=websocket,
                fw_version=fw_version,
                supports_zlib=supports_zlib,
                zlib_chunk=zlib_chunk,
            )
            self.sessions[device_id] = session
            await session.send_json(msg_hello_ack(device_id))
            logger.info("Device %s connected (fw=%s)", device_id, fw_version)

            while True:
                try:
                    msg = await asyncio.wait_for(websocket.receive(), timeout=IDLE_RECEIVE_TIMEOUT_S)
                except asyncio.TimeoutError:
                    await session.send_json(msg_ping())
                    msg = await asyncio.wait_for(websocket.receive(), timeout=PONG_RECEIVE_TIMEOUT_S)
                session.last_seen = time.time()
                if msg["type"] == "websocket.disconnect":
                    break
                if "text" in msg and msg["text"] is not None:
                    await self._handle_device_text(session, msg["text"])
                elif "bytes" in msg and msg["bytes"] is not None:
                    self._handle_device_binary(session, msg["bytes"])

        except (WebSocketDisconnect, asyncio.TimeoutError):
            pass
        except Exception as exc:
            logger.exception("Device WebSocket error: %s", exc)
        finally:
            if session and self.sessions.get(session.device_id) is session:
                del self.sessions[session.device_id]
                if session.active_stream and not session.active_stream.done_event.is_set():
                    session.active_stream.error_code = "device_disconnected"
                    session.active_stream.error_detail = "ESP32 disconnected during print job"
                    session.active_stream.ack_event.set()
                    session.active_stream.done_event.set()
                logger.info("Device %s disconnected", session.device_id)

    async def _handle_device_text(self, session: DeviceSession, text: str) -> None:
        try:
            data = json.loads(text)
        except json.JSONDecodeError:
            return
        mtype = data.get("type")
        if mtype == "ping":
            await session.send_json(msg_pong())
        elif mtype == "pong":
            return
        elif mtype == "status":
            session.printer_connected = bool(data.get("printer_connected", False))
            session.paper_empty = bool(data.get("paper_empty", False))
            session.port_error = bool(data.get("port_error", False))
            session.usb_vid_pid = str(data.get("usb_vid_pid", ""))
            session.device_id_str = str(data.get("device_id_str", ""))
            session.usb_debug = str(data.get("usb_debug", ""))[:160]
            if not session.printer_connected:
                session.paper_empty = False
                session.port_error = False
                session.printer_state = {"state": "disconnected", "detail": "", "support_code": ""}
                if session.active_stream and not session.active_stream.done_event.is_set():
                    session.active_stream.error_code = "printer_disconnected"
                    session.active_stream.error_detail = "USB printer disconnected"
                    session.active_stream.ack_event.set()
                    session.active_stream.done_event.set()
                session.idle_event.set()
            elif session.paper_empty:
                session.printer_state = {"state": "stopped", "detail": "media_empty", "support_code": ""}
            elif session.printer_state.get("state") in ("offline", "disconnected") or (
                session.printer_state.get("detail") == "media_empty" and not session.paper_empty
            ):
                session.printer_state = {"state": "ready", "detail": "", "support_code": ""}
        elif mtype == "ack":
            stream = session.active_stream
            if stream and data.get("job_id") == stream.job_id:
                seq = int(data.get("seq", -1))
                if seq > stream.highest_ack:
                    stream.highest_ack = seq
                stream.ack_event.set()
        elif mtype == "job_done":
            stream = session.active_stream
            if stream and data.get("job_id") == stream.job_id:
                stream.done_event.set()
        elif mtype == "error":
            code = str(data.get("code", "device_error"))
            detail = str(data.get("detail", ""))
            logger.warning("Device %s error: %s (%s)", session.device_id, code, detail)
            stream = session.active_stream
            if stream and (not data.get("job_id") or data.get("job_id") == stream.job_id):
                stream.error_code = code
                stream.error_detail = detail
                stream.ack_event.set()
                stream.done_event.set()

    def _handle_device_binary(self, session: DeviceSession, payload: bytes) -> None:
        session.printer_rx_history.append(payload)
        parsed = parse_ivec_status(payload)
        if parsed["state"] != "unknown" or parsed["detail"] or parsed["support_code"]:
            session.printer_state = parsed
            state = parsed["state"]
            if state in ("processing", "busy", "printing"):
                session.idle_event.clear()
                if session.active_stream:
                    session.active_stream.saw_processing = True
            elif state == "idle":
                session.idle_event.set()

    async def request_status(self, device_id: str = "device1") -> bool:
        sess = self.sessions.get(device_id)
        if not sess:
            return False
        await sess.send_json(msg_control("status"))
        return True

    async def send_soft_reset(self, device_id: str = "device1") -> bool:
        sess = self.sessions.get(device_id)
        if not sess:
            return False
        await sess.send_json(msg_control("soft_reset"))
        sess.port_error = False
        sess.idle_event.set()
        if sess.printer_connected and not sess.paper_empty:
            sess.printer_state = {"state": "ready", "detail": "", "support_code": ""}
        await sess.send_json(msg_control("status"))
        return True

    def start_nozzle_check_task(self, device_id: str = "device1") -> PrintJobRecord:
        """Validate printer connectivity and schedule Canon IVEC maintenance nozzle check."""
        sess = self.sessions.get(device_id)
        if not sess:
            raise RuntimeError(f"Bridge {device_id} is offline")
        if not sess.printer_connected:
            raise RuntimeError("USB printer disconnected")

        job_id = f"nozzle-{uuid.uuid4().hex[:8]}"
        rec = PrintJobRecord(
            job_id=job_id,
            filename="Canon Nozzle Check",
            paper_size="A4",
            media_type="plain",
            color_mode="color",
            copies=1,
            status="queued",
            detail="Queuing Canon maintenance nozzle check",
        )
        self.register_job(rec)

        async def _run() -> None:
            async def maintenance_iter():
                packets = ivec_maintenance_sequence()
                for idx, pkt in enumerate(packets):
                    yield pkt
                    if idx < len(packets) - 1:
                        await asyncio.sleep(0.08)

            try:
                await self.stream_raw_bytes(device_id, job_id, maintenance_iter())
            except Exception as exc:
                logger.exception("Nozzle check job %s failed: %s", job_id, exc)
                self.update_job(job_id, status="error", detail=str(exc))

        asyncio.create_task(_run())
        return rec

    async def cancel_job(self, job_id: str, device_id: str = "device1") -> Optional[PrintJobRecord]:
        rec = self._jobs_by_id.get(job_id)
        if not rec:
            return None
        sess = self.sessions.get(device_id)
        if sess and sess.active_stream and sess.active_stream.job_id == job_id:
            sess.active_stream.error_code = "canceled"
            sess.active_stream.error_detail = "Canceled by user"
            sess.active_stream.ack_event.set()
            sess.active_stream.done_event.set()
            await self.send_soft_reset(device_id)
        self.update_job(job_id, status="error", detail="Canceled by user")
        return rec

    async def _wait_with_keepalive(
        self,
        sess: DeviceSession,
        event: asyncio.Event,
        stream: ActiveStream,
        max_wait_s: float = MAX_PRINTER_PAUSE_WAIT_S,
    ) -> None:
        """Wait for an async event while probing ESP32 keepalive so slow printer pauses don't abort."""
        deadline = time.monotonic() + max_wait_s
        while not event.is_set():
            if stream.error_code:
                raise RuntimeError(f"{stream.error_code}: {stream.error_detail}")
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise asyncio.TimeoutError("Timed out waiting on printer")
            try:
                await asyncio.wait_for(event.wait(), timeout=min(KEEPALIVE_SLICE_S, remaining))
                return
            except asyncio.TimeoutError:
                if (time.time() - sess.last_seen) > DEAD_LINK_TIMEOUT_S:
                    raise asyncio.TimeoutError("ESP32 WiFi link unresponsive")
                await sess.send_json(msg_ping())

    async def stream_raw_bytes(
        self,
        device_id: str,
        job_id: str,
        chunk_iter,
    ) -> Dict[str, Any]:
        """Stream an async iterator of raw byte chunks to a connected ESP32-S3 with ACK flow control."""
        sess = self.sessions.get(device_id)
        if not sess:
            return {"ok": False, "exit_code": CUPS_BACKEND_RETRY, "detail": f"Device {device_id} offline"}
        if not sess.printer_connected:
            return {"ok": False, "exit_code": CUPS_BACKEND_RETRY, "detail": "USB printer disconnected"}

        async with sess.stream_lock:
            stream = ActiveStream(job_id=job_id)
            sess.active_stream = stream
            use_zlib = sess.supports_zlib
            raw_bytes_total = 0
            detail_msg = "Streaming compressed to printer" if use_zlib else "Streaming to printer"
            self.update_job(job_id, status="printing", detail=detail_msg)
            try:
                await sess.send_json(msg_job_start(job_id, seq_start=0, encoding="zlib" if use_zlib else "raw"))

                async def _send_flow_piece(piece: bytes) -> None:
                    if stream.error_code:
                        raise RuntimeError(f"{stream.error_code}: {stream.error_detail}")
                    while (stream.next_seq - stream.highest_ack) > self.window_size:
                        stream.ack_event.clear()
                        if (stream.next_seq - stream.highest_ack) <= self.window_size:
                            break
                        await self._wait_with_keepalive(sess, stream.ack_event, stream)
                    await sess.send_bytes(piece)
                    stream.next_seq += 1
                    stream.bytes_sent += len(piece)
                    self.update_job(job_id, bytes_sent=stream.bytes_sent)

                if use_zlib:
                    z_chunk = min(self.chunk_size, getattr(sess, "zlib_chunk", self.chunk_size) or self.chunk_size)
                    comp = zlib.compressobj(level=3)
                    pending = bytearray()
                    async for raw_block in chunk_iter:
                        if not raw_block:
                            continue
                        raw_bytes_total += len(raw_block)
                        compressed = comp.compress(raw_block)
                        if compressed:
                            pending.extend(compressed)
                        while len(pending) >= z_chunk:
                            piece = bytes(pending[:z_chunk])
                            del pending[:z_chunk]
                            await _send_flow_piece(piece)
                    tail = comp.flush(zlib.Z_FINISH)
                    if tail:
                        pending.extend(tail)
                    pos = 0
                    while pos < len(pending):
                        await _send_flow_piece(bytes(pending[pos : pos + z_chunk]))
                        pos += z_chunk
                    if raw_bytes_total > 0 and stream.bytes_sent > 0:
                        logger.info(
                            "Job %s zlib stream: %d raw -> %d wire bytes (%.2fx)",
                            job_id,
                            raw_bytes_total,
                            stream.bytes_sent,
                            raw_bytes_total / stream.bytes_sent,
                        )
                else:
                    async for raw_block in chunk_iter:
                        raw_bytes_total += len(raw_block)
                        pos = 0
                        while pos < len(raw_block):
                            piece = raw_block[pos : pos + self.chunk_size]
                            pos += len(piece)
                            await _send_flow_piece(piece)

                # Wait for all sent chunks to be acknowledged before sending job_end
                while stream.highest_ack < (stream.next_seq - 1):
                    stream.ack_event.clear()
                    if stream.highest_ack >= (stream.next_seq - 1):
                        break
                    await self._wait_with_keepalive(sess, stream.ack_event, stream)

                await sess.send_json(msg_job_end(job_id))
                await self._wait_with_keepalive(sess, stream.done_event, stream, max_wait_s=60.0)
                if stream.error_code:
                    raise RuntimeError(f"{stream.error_code}: {stream.error_detail}")

                # Firmware disables Bulk IN on job_done, so an idle IVEC packet may never arrive.
                # Wait briefly (2s) in case one is already in flight, then complete cleanly.
                if stream.saw_processing and not sess.idle_event.is_set():
                    self.update_job(job_id, status="printing", detail="Finishing print job")
                    try:
                        await asyncio.wait_for(sess.idle_event.wait(), timeout=2.0)
                    except asyncio.TimeoutError:
                        pass

                cups_state = "+media-empty-error" if sess.paper_empty else "-media-empty-error"
                if sess.printer_state.get("state") in ("processing", "printing", "busy") and not sess.paper_empty:
                    sess.printer_state = {"state": "idle", "detail": "", "support_code": ""}
                sess.idle_event.set()
                try:
                    await sess.send_json(msg_control("status"))
                except Exception:
                    pass
                self.update_job(job_id, status="done", detail="Printed", bytes_sent=stream.bytes_sent)
                return {
                    "ok": True,
                    "exit_code": CUPS_BACKEND_OK,
                    "bytes_sent": stream.bytes_sent,
                    "cups_state": cups_state,
                    "detail": "Printed successfully",
                }
            except _BackendCanceled:
                await self.send_soft_reset(device_id)
                self.update_job(job_id, status="error", detail="Canceled by user")
                return {"ok": False, "exit_code": CUPS_BACKEND_OK, "detail": "Job canceled"}
            except asyncio.TimeoutError as exc:
                detail = str(exc) or "Timed out waiting for ESP32 acknowledgement"
                self.update_job(job_id, status="error", detail=detail)
                return {"ok": False, "exit_code": CUPS_BACKEND_RETRY, "detail": detail}
            except Exception as exc:
                detail = str(exc)
                code = CUPS_BACKEND_RETRY if "disconnect" in detail or "offline" in detail else CUPS_BACKEND_FAILED
                self.update_job(job_id, status="error", detail=detail)
                return {"ok": False, "exit_code": code, "detail": detail}
            finally:
                if sess.active_stream is stream:
                    sess.active_stream = None

    async def _handle_backend_conn(
        self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter
    ) -> None:
        job_id = ""
        try:
            header_line = await asyncio.wait_for(reader.readline(), timeout=10.0)
            if not header_line:
                return
            meta = json.loads(header_line.decode("utf-8"))
            device_id = str(meta.get("device_id", "device1"))
            cups_job_id = str(meta.get("cups_job_id", ""))

            # Reuse web-submitted job record if CUPS passed bridge_job_id in options, else create one.
            job_id = str(meta.get("bridge_job_id") or f"cups-{cups_job_id or uuid.uuid4().hex[:8]}")
            existing_job = self.get_job(job_id)
            if not existing_job:
                self.register_job(
                    PrintJobRecord(
                        job_id=job_id,
                        filename=str(meta.get("title", "CUPS Job")),
                        paper_size="A4",
                        media_type="plain",
                        color_mode="color",
                        copies=int(meta.get("copies", 1)),
                        cups_job_id=cups_job_id,
                    )
                )
            elif not existing_job.cups_job_id and cups_job_id:
                self.update_job(job_id, cups_job_id=cups_job_id)

            async def iter_unix_chunks():
                while True:
                    len_hdr = await reader.readexactly(4)
                    (chunk_len,) = struct.unpack(">I", len_hdr)
                    if chunk_len == 0:
                        break
                    if chunk_len == CANCEL_MARKER:
                        raise _BackendCanceled()
                    if chunk_len > 1024 * 1024:
                        raise ValueError(f"Oversized chunk from CUPS backend: {chunk_len}")
                    data = await reader.readexactly(chunk_len)
                    yield data

            result = await self.stream_raw_bytes(device_id, job_id, iter_unix_chunks())
            writer.write((json.dumps(result) + "\n").encode("utf-8"))
            await writer.drain()
        except asyncio.IncompleteReadError:
            if job_id:
                await self.send_soft_reset()
                self.update_job(job_id, status="error", detail="CUPS job canceled or stream truncated")
        except Exception as exc:
            logger.exception("Unix socket backend handler error: %s", exc)
            try:
                err_resp = {"ok": False, "exit_code": CUPS_BACKEND_FAILED, "detail": str(exc)}
                writer.write((json.dumps(err_resp) + "\n").encode("utf-8"))
                await writer.drain()
            except Exception:
                pass
        finally:
            writer.close()
            try:
                await writer.wait_closed()
            except Exception:
                pass
