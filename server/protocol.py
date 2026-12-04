from datetime import datetime
import re
import xml.etree.ElementTree as ET
from typing import Any, Dict, List, Optional

# Standard CUPS backend exit codes (from CUPS <cups/backend.h>)
CUPS_BACKEND_OK = 0
CUPS_BACKEND_FAILED = 1
CUPS_BACKEND_AUTH_REQUIRED = 2  # Note: in CUPS, 2 = CUPS_BACKEND_HOLD or RETRY?
# Wait: verify CUPS backend exit codes!
# 0 = CUPS_BACKEND_OK
# 1 = CUPS_BACKEND_FAILED
# 2 = CUPS_BACKEND_AUTH_REQUIRED (or CUPS_BACKEND_HOLD on older docs; actually CUPS standard:
#     0=OK, 1=FAILED, 2=AUTH_REQUIRED, 3=HOLD, 4=STOP, 5=CANCEL, 6=RETRY, 7=RETRY_CURRENT!)
# Let's check exact CUPS backend.h values when we verify in tests/Dockerfile, or use exact enum names below!
CUPS_BACKEND_HOLD = 3
CUPS_BACKEND_STOP = 4
CUPS_BACKEND_CANCEL = 5
CUPS_BACKEND_RETRY = 6
CUPS_BACKEND_RETRY_CURRENT = 7


def msg_hello_ack(device_id: str) -> Dict[str, Any]:
    return {"type": "hello_ack", "device_id": device_id}


def msg_job_start(job_id: str, seq_start: int = 0, encoding: str = "raw") -> Dict[str, Any]:
    msg: Dict[str, Any] = {"type": "job_start", "job_id": job_id, "seq_start": seq_start}
    if encoding and encoding != "raw":
        msg["encoding"] = encoding
    return msg


def msg_job_end(job_id: str) -> Dict[str, Any]:
    return {"type": "job_end", "job_id": job_id}


def msg_control(action: str) -> Dict[str, Any]:
    return {"type": "control", "action": action}


def msg_error(code: str, detail: str, job_id: Optional[str] = None) -> Dict[str, Any]:
    out: Dict[str, Any] = {"type": "error", "code": code, "detail": detail}
    if job_id:
        out["job_id"] = job_id
    return out


def msg_ping() -> Dict[str, Any]:
    return {"type": "ping"}


def msg_pong() -> Dict[str, Any]:
    return {"type": "pong"}


def _extract_tag(text: str, tag: str) -> Optional[str]:
    m = re.search(rf"<(?:\w+:)?{tag}[^>]*>(.*?)</(?:\w+:)?{tag}>", text, re.IGNORECASE | re.DOTALL)
    return m.group(1).strip() if m else None


def parse_ivec_status(raw_bytes: bytes) -> Dict[str, Any]:
    """Parse Canon IVEC XML status payload read from printer Bulk IN endpoint."""
    text = raw_bytes.decode("utf-8", errors="replace").strip()
    result: Dict[str, Any] = {
        "state": "unknown",
        "detail": "",
        "support_code": "",
        "raw_length": len(raw_bytes),
    }
    if not text:
        return result

    # Try full XML first, fall back to tag regex for partial Bulk IN reads.
    status_val = None
    detail_val = None
    support_val = None
    try:
        root = ET.fromstring(text)
        for elem in root.iter():
            local = elem.tag.split("}")[-1].lower()
            if local == "status" and elem.text:
                status_val = elem.text.strip()
            elif local in ("statusdetail", "detail") and elem.text:
                detail_val = elem.text.strip()
            elif local in ("supportcode", "errorcode") and elem.text:
                support_val = elem.text.strip()
    except ET.ParseError:
        status_val = _extract_tag(text, "status")
        detail_val = _extract_tag(text, "statusDetail") or _extract_tag(text, "detail")
        support_val = _extract_tag(text, "supportCode") or _extract_tag(text, "errorCode")

    if status_val:
        result["state"] = status_val.lower()
    if detail_val:
        result["detail"] = detail_val.lower()
    if support_val:
        result["support_code"] = support_val

    return result


def ivec_maintenance_sequence(now: Optional[datetime] = None, job_id: str = "00000002") -> List[bytes]:
    """Return the official Canon IVEC XML maintenance packets for hardware nozzle_check."""
    ts = (now or datetime.now()).strftime("%Y%m%d%H%M%S")
    start_xml = (
        '<?xml version="1.0" encoding="utf-8" ?>'
        '<cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/" '
        'xmlns:vcn="http://www.canon.com/ns/cmd/2008/07/canon/">'
        "<ivec:contents><ivec:operation>StartJob</ivec:operation>"
        '<ivec:param_set servicetype="maintenance">'
        f"<ivec:jobID>{job_id}</ivec:jobID>"
        "<ivec:bidi>0</ivec:bidi>"
        "<vcn:host_environment>linux</vcn:host_environment>"
        "</ivec:param_set></ivec:contents></cmd>"
    )
    cfg_xml = (
        '<?xml version="1.0" encoding="utf-8" ?>'
        '<cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/" '
        'xmlns:vcn="http://www.canon.com/ns/cmd/2008/07/canon/">'
        "<ivec:contents><ivec:operation>SetJobConfiguration</ivec:operation>"
        '<ivec:param_set servicetype="maintenance">'
        f"<ivec:jobID>{job_id}</ivec:jobID>"
        f"<ivec:datetime>{ts}</ivec:datetime>"
        "</ivec:param_set></ivec:contents></cmd>"
    )
    test_xml = (
        '<?xml version="1.0" encoding="utf-8"?>'
        '<cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/">'
        "<ivec:contents><ivec:operation>TestPrint</ivec:operation>"
        '<ivec:param_set servicetype="maintenance">'
        "<ivec:type>nozzle_check</ivec:type>"
        f"<ivec:jobID>{job_id}</ivec:jobID>"
        "</ivec:param_set></ivec:contents></cmd>"
    )
    end_xml = (
        '<?xml version="1.0" encoding="utf-8" ?>'
        '<cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/">'
        "<ivec:contents><ivec:operation>EndJob</ivec:operation>"
        '<ivec:param_set servicetype="maintenance">'
        f"<ivec:jobID>{job_id}</ivec:jobID>"
        "</ivec:param_set></ivec:contents></cmd>"
    )
    return [p.encode("utf-8") for p in (start_xml, cfg_xml, test_xml, end_xml)]
