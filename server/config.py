import os
import secrets
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, Tuple


def _parse_bool(val: str, default: bool = False) -> bool:
    if val is None:
        return default
    return val.strip().lower() in {"1", "true", "yes", "on"}


def _parse_csv(raw: str) -> Tuple[str, ...]:
    items = []
    for entry in (raw or "").split(","):
        cleaned = entry.strip().rstrip("/")
        if cleaned:
            items.append(cleaned)
    return tuple(items)


def _parse_device_tokens(raw: str) -> Dict[str, str]:
    tokens: Dict[str, str] = {}
    for entry in (raw or "").split(","):
        entry = entry.strip()
        if not entry or ":" not in entry:
            continue
        dev_id, token = entry.split(":", 1)
        dev_id = dev_id.strip()
        token = token.strip()
        if dev_id and token:
            tokens[dev_id] = token
    return tokens


@dataclass(frozen=True)
class Settings:
    host: str
    port: int
    socket_path: Path
    upload_dir: Path
    cups_printer_name: str
    print_mode: str  # "cups" or "direct_raw"
    web_username: str
    web_password: str
    session_secret: str
    https_cookies: bool
    api_bearer_token: str
    device_tokens: Dict[str, str]
    max_upload_bytes: int
    chunk_size: int
    window_size: int
    rate_limit_uploads_per_min: int
    rate_limit_login_per_min: int
    cors_allow_origins: Tuple[str, ...]
    upload_dir_ttl_seconds: int


def load_settings() -> Settings:
    tokens = _parse_device_tokens(os.environ.get("DEVICE_TOKENS", "device1:change-me-device-token"))
    return Settings(
        host=os.environ.get("BRIDGE_HOST", "0.0.0.0"),
        port=int(os.environ.get("BRIDGE_PORT", "8080")),
        socket_path=Path(os.environ.get("BRIDGE_SOCKET_PATH", "/tmp/canon-bridge.sock")),
        upload_dir=Path(os.environ.get("UPLOAD_DIR", "/tmp/canon-bridge-uploads")),
        cups_printer_name=os.environ.get("CUPS_PRINTER_NAME", "G2770"),
        print_mode=os.environ.get("BRIDGE_PRINT_MODE", "cups"),
        web_username=os.environ.get("WEB_USERNAME", "admin"),
        web_password=os.environ.get("WEB_PASSWORD", "changeme"),
        session_secret=os.environ.get("SESSION_SECRET") or secrets.token_hex(32),
        https_cookies=_parse_bool(os.environ.get("HTTPS_COOKIES", "false"), False),
        api_bearer_token=os.environ.get("API_BEARER_TOKEN", ""),
        device_tokens=tokens,
        max_upload_bytes=int(os.environ.get("MAX_UPLOAD_BYTES", str(25 * 1024 * 1024))),
        chunk_size=int(os.environ.get("BRIDGE_CHUNK_SIZE", "16384")),
        window_size=int(os.environ.get("BRIDGE_WINDOW_SIZE", "4")),
        rate_limit_uploads_per_min=int(os.environ.get("RATE_LIMIT_UPLOADS_PER_MIN", "20")),
        rate_limit_login_per_min=int(os.environ.get("RATE_LIMIT_LOGIN_PER_MIN", "15")),
        cors_allow_origins=_parse_csv(os.environ.get("CORS_ALLOW_ORIGINS", "")),
        upload_dir_ttl_seconds=max(60, int(os.environ.get("UPLOAD_DIR_TTL_SECONDS", "3600"))),
    )
