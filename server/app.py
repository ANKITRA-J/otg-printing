import asyncio
import base64
from collections import defaultdict, deque
from contextlib import asynccontextmanager
from dataclasses import dataclass
import hashlib
import hmac
import logging
from pathlib import Path
import re
import secrets
import shutil
import time
from typing import Deque, Dict, Optional
import uuid

from fastapi import Depends, FastAPI, File, Form, HTTPException, Request, Response, UploadFile, WebSocket
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import HTMLResponse, JSONResponse
from pydantic import BaseModel

from .bridge_hub import BridgeHub, PrintJobRecord
from .config import load_settings
from .cups_client import (
    ALLOWED_COLOR_MODES,
    ALLOWED_MEDIA_TYPES,
    ALLOWED_OUTPUT_ORDERS,
    ALLOWED_PAGE_SETS,
    ALLOWED_PAGE_SIZES,
    OFFICE_TO_PDF_EXTENSIONS,
    cancel_cups_job,
    convert_office_doc_to_pdf,
    optimize_image_for_print,
    render_direct_bw_pwg_ivec,
    submit_cups_job,
    submit_cups_raw_job,
    validate_print_options,
)

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)s %(name)s: %(message)s",
)
logger = logging.getLogger("canon_bridge.app")

SETTINGS = load_settings()
HUB = BridgeHub(
    device_tokens=SETTINGS.device_tokens,
    socket_path=SETTINGS.socket_path,
    chunk_size=SETTINGS.chunk_size,
    window_size=SETTINGS.window_size,
)

STATIC_DIR = Path(__file__).resolve().parent / "static"
SESSION_COOKIE_NAME = "canon_bridge_session"

# In-memory sliding window rate limiters per client IP
_rate_buckets: Dict[str, Deque[float]] = defaultdict(deque)


def _check_rate_limit(key: str, limit_per_min: int) -> None:
    now = time.time()
    q = _rate_buckets[key]
    while q and (now - q[0]) > 60.0:
        q.popleft()
    if len(q) >= limit_per_min:
        raise HTTPException(status_code=429, detail="Rate limit exceeded; wait a minute")
    q.append(now)


def _hmac_sign_payload(payload: bytes) -> str:
    sig = hmac.new(SETTINGS.session_secret.encode("utf-8"), payload, hashlib.sha256).digest()
    return base64.urlsafe_b64encode(payload).decode("ascii") + "." + base64.urlsafe_b64encode(sig).decode("ascii")


def _hmac_verify_payload(token: str) -> Optional[str]:
    if not token or "." not in token:
        return None
    p_b64, s_b64 = token.split(".", 1)
    try:
        payload = base64.urlsafe_b64decode(p_b64.encode("ascii"))
        sig = base64.urlsafe_b64decode(s_b64.encode("ascii"))
    except Exception:
        return None
    expected_sig = hmac.new(SETTINGS.session_secret.encode("utf-8"), payload, hashlib.sha256).digest()
    if not hmac.compare_digest(sig, expected_sig):
        return None
    try:
        return payload.decode("utf-8")
    except Exception:
        return None


def _sign_session(username: str, ttl_seconds: int = 86400 * 7) -> str:
    exp = int(time.time()) + ttl_seconds
    safe_user = username.replace("|", "_")[:64]
    return _hmac_sign_payload(f"sess|{safe_user}|{exp}".encode("utf-8"))


def _verify_session(token: str) -> Optional[str]:
    text = _hmac_verify_payload(token)
    if not text:
        return None
    parts = text.split("|")
    try:
        if len(parts) == 3 and parts[0] == "sess":
            _, username, exp_str = parts
        elif len(parts) == 2:
            username, exp_str = parts
        else:
            return None
        if int(exp_str) < int(time.time()):
            return None
        return username
    except Exception:
        return None


def _sign_upload_ticket(subject: str, ttl_seconds: int = 120) -> str:
    exp = int(time.time()) + ttl_seconds
    safe_subject = subject.replace("|", "_")[:64] or "web"
    return _hmac_sign_payload(f"upload|{safe_subject}|{exp}".encode("utf-8"))


def _verify_upload_ticket(token: str) -> Optional[str]:
    text = _hmac_verify_payload(token)
    if not text:
        return None
    parts = text.split("|")
    if len(parts) != 3 or parts[0] != "upload":
        return None
    _, subject, exp_str = parts
    try:
        if int(exp_str) < int(time.time()):
            return None
        return subject
    except Exception:
        return None


def _resolve_standard_auth(request: Request) -> Optional[str]:
    # 1. Optional Bearer API token for mobile apps / CLI clients / Netlify proxy
    auth_hdr = request.headers.get("authorization", "")
    if SETTINGS.api_bearer_token and auth_hdr.startswith("Bearer "):
        token = auth_hdr[7:].strip()
        if hmac.compare_digest(token, SETTINGS.api_bearer_token):
            return "api-token"

    # 2. Signed HttpOnly cookie for browser UI
    cookie_val = request.cookies.get(SESSION_COOKIE_NAME, "")
    return _verify_session(cookie_val)


def require_auth(request: Request) -> str:
    user = _resolve_standard_auth(request)
    if not user:
        raise HTTPException(status_code=401, detail="Authentication required")
    return user


def require_print_auth(request: Request) -> str:
    user = _resolve_standard_auth(request)
    if user:
        return user
    ticket = request.query_params.get("ticket", "") or request.headers.get("x-upload-ticket", "")
    ticket_user = _verify_upload_ticket(ticket)
    if ticket_user:
        return ticket_user
    raise HTTPException(status_code=401, detail="Authentication required")


MAX_CACHED_DOCS = 4
_CACHED_DOC_ID_RE = re.compile(r"^doc-[A-Za-z0-9_-]{8,32}$")


@dataclass
class CachedPrintDoc:
    doc_id: str
    path: Path
    filename: str
    ext: str
    created_at: float


_CACHED_DOCS: Dict[str, CachedPrintDoc] = {}


def _cache_dir() -> Path:
    return SETTINGS.upload_dir.parent / f"{SETTINGS.upload_dir.name}-cache"


def _cleanup_stale_uploads(max_age_seconds: int) -> int:
    if not SETTINGS.upload_dir.exists():
        return 0
    cutoff = time.time() - max_age_seconds
    removed = 0
    for target_dir in (SETTINGS.upload_dir, _cache_dir()):
        if not target_dir.exists():
            continue
        for entry in target_dir.iterdir():
            try:
                if entry.is_file() and entry.stat().st_mtime < cutoff:
                    entry.unlink()
                    removed += 1
            except OSError:
                pass
    for doc_id in list(_CACHED_DOCS):
        entry = _CACHED_DOCS[doc_id]
        if entry.created_at < cutoff or not entry.path.is_file():
            _CACHED_DOCS.pop(doc_id, None)
    return removed


def _store_cached_doc(doc_id: str, ready_file: Path, orig_name: str) -> CachedPrintDoc:
    cdir = _cache_dir()
    cdir.mkdir(parents=True, exist_ok=True)
    ext = ready_file.suffix.lower() or ".bin"
    dest = cdir / f"{doc_id}{ext}"
    shutil.copyfile(ready_file, dest)
    record = CachedPrintDoc(
        doc_id=doc_id,
        path=dest,
        filename=orig_name[:80],
        ext=ext,
        created_at=time.time(),
    )
    _CACHED_DOCS[doc_id] = record
    while len(_CACHED_DOCS) > MAX_CACHED_DOCS:
        oldest_id = min(_CACHED_DOCS, key=lambda k: _CACHED_DOCS[k].created_at)
        old_entry = _CACHED_DOCS.pop(oldest_id, None)
        if old_entry and old_entry.path.is_file():
            try:
                old_entry.path.unlink()
            except OSError:
                pass
    return record


def _get_cached_doc(doc_id: str) -> CachedPrintDoc:
    if not _CACHED_DOC_ID_RE.match(doc_id):
        raise HTTPException(status_code=400, detail="Invalid cached doc_id")
    entry = _CACHED_DOCS.get(doc_id)
    if not entry or not entry.path.is_file() or (time.time() - entry.created_at) > SETTINGS.upload_dir_ttl_seconds:
        _CACHED_DOCS.pop(doc_id, None)
        raise HTTPException(status_code=404, detail="Cached document expired; re-upload file")
    return entry


def _validate_magic_bytes(filename: str, head: bytes) -> str:
    ext = Path(filename).suffix.lower()
    if head.startswith(b"\xff\xd8\xff") and ext in (".jpg", ".jpeg"):
        return ".jpg"
    if head.startswith(b"\x89PNG\r\n\x1a\n") and ext == ".png":
        return ".png"
    if head.startswith(b"%PDF-") and ext == ".pdf":
        return ".pdf"
    if ext in (".docx", ".odt") and head.startswith((b"PK\x03\x04", b"PK\x05\x06")):
        return ext
    if ext == ".doc" and (
        head.startswith((b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1", b"PK\x03\x04", b"PK\x05\x06"))
        or head.lstrip().startswith((b"{\\rtf", b"<", b"%PDF-"))
    ):
        return ".doc"
    if ext == ".rtf" and head.lstrip().startswith(b"{\\rtf"):
        return ".rtf"
    if ext in (".txt", ".md", ".csv") and b"\x00" not in head:
        return ext
    raise HTTPException(
        status_code=400,
        detail="Unsupported file type. Upload a PDF, Word/Text doc (.docx, .doc, .odt, .rtf, .txt), or JPG/PNG photo.",
    )


class LoginRequest(BaseModel):
    username: str
    password: str


@asynccontextmanager
async def lifespan(_app: FastAPI):
    SETTINGS.upload_dir.mkdir(parents=True, exist_ok=True)
    removed = _cleanup_stale_uploads(SETTINGS.upload_dir_ttl_seconds)
    if removed:
        logger.info("Cleaned %d stale temp upload(s)", removed)
    if SETTINGS.web_password == "changeme":
        logger.warning("WEB_PASSWORD is set to default 'changeme'; override it in production!")
    await HUB.start_unix_server()
    try:
        yield
    finally:
        await HUB.stop_unix_server()


app = FastAPI(title="Canon G2770 WiFi Print Bridge", lifespan=lifespan)
if SETTINGS.cors_allow_origins:
    app.add_middleware(
        CORSMiddleware,
        allow_origins=list(SETTINGS.cors_allow_origins),
        allow_methods=["GET", "POST", "OPTIONS"],
        allow_headers=["Authorization", "Content-Type", "X-Upload-Ticket"],
        allow_credentials=False,
    )


@app.get("/healthz")
async def healthz():
    return {"ok": True}


@app.get("/", response_class=HTMLResponse)
async def index():
    return (STATIC_DIR / "index.html").read_text(encoding="utf-8")


@app.post("/api/login")
async def api_login(body: LoginRequest, request: Request, response: Response):
    client_ip = request.client.host if request.client else "unknown"
    _check_rate_limit(f"login:{client_ip}", SETTINGS.rate_limit_login_per_min)

    user_ok = hmac.compare_digest(body.username, SETTINGS.web_username)
    pass_ok = hmac.compare_digest(body.password, SETTINGS.web_password)
    if not (user_ok and pass_ok):
        raise HTTPException(status_code=401, detail="Invalid username or password")

    token = _sign_session(body.username)
    response.set_cookie(
        key=SESSION_COOKIE_NAME,
        value=token,
        httponly=True,
        samesite="lax",
        secure=SETTINGS.https_cookies,
        max_age=86400 * 7,
    )
    return {"ok": True, "username": body.username}


@app.post("/api/logout")
async def api_logout(response: Response):
    response.delete_cookie(SESSION_COOKIE_NAME)
    return {"ok": True}


@app.get("/api/status")
async def api_status(probe: bool = False, user: str = Depends(require_auth)):
    if probe:
        if await HUB.request_status("device1"):
            await asyncio.sleep(0.2)
    return {
        "username": user,
        "print_mode": SETTINGS.print_mode,
        "printer": HUB.get_device_status("device1"),
        "jobs": HUB.list_jobs(),
        "options": {
            "page_sizes": sorted(ALLOWED_PAGE_SIZES),
            "media_types": sorted(ALLOWED_MEDIA_TYPES),
            "color_modes": sorted(ALLOWED_COLOR_MODES),
            "page_sets": sorted(ALLOWED_PAGE_SETS),
            "output_orders": sorted(ALLOWED_OUTPUT_ORDERS),
        },
    }


@app.get("/api/jobs")
async def api_jobs(_user: str = Depends(require_auth)):
    return {"jobs": HUB.list_jobs()}


class CachedPrintRequest(BaseModel):
    doc_id: str
    page_size: str = "A4"
    media_type: str = "plain"
    color_mode: str = "color"
    copies: int = 1
    page_set: str = "all"
    page_ranges: str = ""
    output_order: str = "normal"
    fit_to_page: bool = True


def _launch_print_job(
    *,
    job_id: str,
    orig_name: str,
    ext: str,
    src_path: Path,
    page_size: str,
    media_type: str,
    color_mode: str,
    copies: int,
    page_set: str,
    page_ranges: str,
    output_order: str,
    fit_to_page: bool,
    cached_doc_id: str,
    is_cached_source: bool,
) -> PrintJobRecord:
    rec = PrintJobRecord(
        job_id=job_id,
        filename=orig_name[:80],
        paper_size=page_size,
        media_type=media_type,
        color_mode=color_mode,
        copies=copies,
        page_set=page_set,
        page_ranges=page_ranges,
        output_order=output_order,
        fit_to_page=fit_to_page,
        status="queued",
        detail="Spooling cached PDF to CUPS" if is_cached_source else "Submitting to CUPS",
        cached_doc_id=cached_doc_id,
    )
    HUB.register_job(rec)

    if SETTINGS.print_mode == "direct_raw":
        async def _run_direct_raw(path: Path) -> None:
            async def file_iter():
                with path.open("rb") as f:
                    while True:
                        buf = f.read(SETTINGS.chunk_size)
                        if not buf:
                            break
                        yield buf

            try:
                if not is_cached_source and cached_doc_id:
                    await asyncio.to_thread(_store_cached_doc, cached_doc_id, path, orig_name)
                await HUB.stream_raw_bytes("device1", job_id, file_iter())
            except Exception as exc:
                logger.exception("direct_raw job %s failed: %s", job_id, exc)
                HUB.update_job(job_id, status="error", detail=str(exc))
            finally:
                if not is_cached_source:
                    try:
                        if path.exists():
                            path.unlink()
                    except OSError:
                        pass

        asyncio.create_task(_run_direct_raw(src_path))
    else:
        async def _run_cups_pipeline(path: Path) -> None:
            conv_pdf: Optional[Path] = None
            raw_ivec: Optional[Path] = None
            try:
                print_path = path
                if not is_cached_source:
                    if ext in (".jpg", ".png"):
                        HUB.update_job(job_id, detail="Optimizing image for 600 DPI")
                        await asyncio.to_thread(optimize_image_for_print, path, page_size)
                    elif ext in OFFICE_TO_PDF_EXTENSIONS:
                        HUB.update_job(job_id, detail="Converting document to PDF")
                        conv_pdf = await asyncio.to_thread(convert_office_doc_to_pdf, path, SETTINGS.upload_dir)
                        print_path = conv_pdf
                    if cached_doc_id:
                        await asyncio.to_thread(_store_cached_doc, cached_doc_id, print_path, orig_name)

                used_direct_bw = False
                if print_path.suffix.lower() == ".pdf" and color_mode == "bw":
                    candidate_ivec = SETTINGS.upload_dir / f"{job_id}.ivec"
                    HUB.update_job(job_id, detail="Rendering 8-bit 600 DPI grayscale PWG")
                    if await asyncio.to_thread(
                        render_direct_bw_pwg_ivec,
                        print_path,
                        candidate_ivec,
                        orig_name,
                        page_size,
                        media_type,
                        copies,
                        page_set,
                        page_ranges,
                        output_order,
                        fit_to_page,
                    ):
                        raw_ivec = candidate_ivec
                        HUB.update_job(job_id, detail="Spooling raw 600 DPI stream to CUPS")
                        cups_job_id = await asyncio.to_thread(
                            submit_cups_raw_job,
                            SETTINGS.cups_printer_name,
                            raw_ivec,
                            orig_name,
                            job_id,
                        )
                        used_direct_bw = True

                if not used_direct_bw:
                    HUB.update_job(job_id, detail="Spooling to CUPS")
                    cups_job_id = await asyncio.to_thread(
                        submit_cups_job,
                        SETTINGS.cups_printer_name,
                        print_path,
                        orig_name,
                        job_id,
                        page_size,
                        media_type,
                        color_mode,
                        copies,
                        page_set,
                        page_ranges,
                        output_order,
                        fit_to_page,
                    )
                HUB.update_job(job_id, cups_job_id=cups_job_id, detail=f"Queued in CUPS ({cups_job_id})")
            except Exception as exc:
                logger.exception("CUPS job %s failed: %s", job_id, exc)
                HUB.update_job(job_id, status="error", detail=str(exc))
            finally:
                leftovers = (conv_pdf, raw_ivec) if is_cached_source else (path, conv_pdf, raw_ivec)
                for leftover in leftovers:
                    if leftover and leftover.exists():
                        try:
                            leftover.unlink()
                        except OSError:
                            pass

        asyncio.create_task(_run_cups_pipeline(src_path))
    return rec


@app.post("/api/jobs/clear")
async def api_clear_jobs(_user: str = Depends(require_auth)):
    removed = HUB.clear_finished_jobs()
    return {"ok": True, "removed": removed, "jobs": HUB.list_jobs()}


@app.post("/api/jobs/{job_id}/cancel")
async def api_cancel_job(job_id: str, _user: str = Depends(require_auth)):
    rec = await HUB.cancel_job(job_id, device_id="device1")
    if not rec:
        raise HTTPException(status_code=404, detail="Job not found")
    if SETTINGS.print_mode == "cups" and rec.cups_job_id:
        await asyncio.to_thread(cancel_cups_job, rec.cups_job_id)
    return {"ok": True, "job": rec.to_dict()}


@app.post("/api/printer/reset")
async def api_printer_reset(_user: str = Depends(require_auth)):
    ok = await HUB.send_soft_reset("device1")
    if not ok:
        raise HTTPException(status_code=503, detail="Bridge device1 is offline")
    return {"ok": True}


@app.post("/api/printer/nozzle-check")
async def api_nozzle_check(_user: str = Depends(require_auth)):
    try:
        rec = HUB.start_nozzle_check_task("device1")
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    return {"ok": True, "job": rec.to_dict()}


@app.post("/api/upload-ticket")
async def api_upload_ticket(user: str = Depends(require_auth)):
    ttl = 120
    return {
        "ok": True,
        "ticket": _sign_upload_ticket(user, ttl_seconds=ttl),
        "expires_in": ttl,
        "max_upload_bytes": SETTINGS.max_upload_bytes,
    }


@app.post("/api/print")
async def api_print(
    request: Request,
    file: UploadFile = File(...),
    page_size: str = Form("A4"),
    media_type: str = Form("plain"),
    color_mode: str = Form("color"),
    copies: int = Form(1),
    page_set: str = Form("all"),
    page_ranges: str = Form(""),
    output_order: str = Form("normal"),
    fit_to_page: bool = Form(True),
    _user: str = Depends(require_print_auth),
):
    client_ip = request.client.host if request.client else "unknown"
    _check_rate_limit(f"upload:{client_ip}", SETTINGS.rate_limit_uploads_per_min)

    try:
        (
            page_size,
            media_type,
            color_mode,
            copies,
            page_set,
            page_ranges,
            output_order,
            fit_to_page,
        ) = validate_print_options(
            page_size,
            media_type,
            color_mode,
            copies,
            page_set,
            page_ranges,
            output_order,
            fit_to_page,
        )
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc

    orig_name = Path(file.filename or "upload").name
    job_id = f"job-{uuid.uuid4().hex[:10]}"
    temp_path: Optional[Path] = None
    background_owns_temp = False

    try:
        _cleanup_stale_uploads(SETTINGS.upload_dir_ttl_seconds)
        head = await file.read(16)
        if not head:
            raise HTTPException(status_code=400, detail="Uploaded file is empty")
        ext = _validate_magic_bytes(orig_name, head)

        SETTINGS.upload_dir.mkdir(parents=True, exist_ok=True)
        temp_path = SETTINGS.upload_dir / f"{job_id}{ext}"

        total_bytes = len(head)
        with temp_path.open("wb") as out:
            out.write(head)
            while True:
                chunk = await file.read(65536)
                if not chunk:
                    break
                total_bytes += len(chunk)
                if total_bytes > SETTINGS.max_upload_bytes:
                    raise HTTPException(
                        status_code=413,
                        detail=f"File exceeds max size of {SETTINGS.max_upload_bytes // (1024 * 1024)} MB",
                    )
                out.write(chunk)

        rec = _launch_print_job(
            job_id=job_id,
            orig_name=orig_name,
            ext=ext,
            src_path=temp_path,
            page_size=page_size,
            media_type=media_type,
            color_mode=color_mode,
            copies=copies,
            page_set=page_set,
            page_ranges=page_ranges,
            output_order=output_order,
            fit_to_page=fit_to_page,
            cached_doc_id=f"doc-{secrets.token_urlsafe(12)}",
            is_cached_source=False,
        )
        background_owns_temp = True

        return JSONResponse({"ok": True, "job": rec.to_dict()})
    except HTTPException:
        raise
    except Exception as exc:
        HUB.update_job(job_id, status="error", detail=str(exc))
        raise HTTPException(status_code=500, detail=str(exc)) from exc
    finally:
        await file.close()
        if not background_owns_temp and temp_path and temp_path.exists():
            try:
                temp_path.unlink()
            except OSError:
                pass


@app.post("/api/print/cached")
async def api_print_cached(
    request: Request,
    payload: CachedPrintRequest,
    _user: str = Depends(require_auth),
):
    client_ip = request.client.host if request.client else "unknown"
    _check_rate_limit(f"upload:{client_ip}", SETTINGS.rate_limit_uploads_per_min)
    _cleanup_stale_uploads(SETTINGS.upload_dir_ttl_seconds)

    cached = _get_cached_doc(payload.doc_id)
    try:
        (
            page_size,
            media_type,
            color_mode,
            copies,
            page_set,
            page_ranges,
            output_order,
            fit_to_page,
        ) = validate_print_options(
            payload.page_size,
            payload.media_type,
            payload.color_mode,
            payload.copies,
            payload.page_set,
            payload.page_ranges,
            payload.output_order,
            payload.fit_to_page,
        )
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc

    job_id = f"job-{uuid.uuid4().hex[:10]}"
    rec = _launch_print_job(
        job_id=job_id,
        orig_name=cached.filename,
        ext=cached.ext,
        src_path=cached.path,
        page_size=page_size,
        media_type=media_type,
        color_mode=color_mode,
        copies=copies,
        page_set=page_set,
        page_ranges=page_ranges,
        output_order=output_order,
        fit_to_page=fit_to_page,
        cached_doc_id=cached.doc_id,
        is_cached_source=True,
    )
    return JSONResponse({"ok": True, "job": rec.to_dict(), "reused_cache": True})


@app.websocket("/ws/device")
async def device_ws(websocket: WebSocket):
    await HUB.handle_device_websocket(websocket)
