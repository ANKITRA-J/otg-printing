import os
import re
import shutil
import subprocess
from pathlib import Path
from typing import Dict, Tuple

from PIL import Image, ImageOps

OFFICE_TO_PDF_EXTENSIONS = {".docx", ".doc", ".odt", ".rtf", ".txt", ".md", ".csv"}

ALLOWED_PAGE_SIZES = {
    "A4",
    "A4.bl",
    "Letter",
    "Letter.bl",
    "A5",
    "B5",
    "legal",
    "legalindia",
    "4x6",
    "4x6.bl",
    "5x7in",
    "5x7in.bl",
}

ALLOWED_MEDIA_TYPES = {
    "plain",
    "glossygold",
    "glossypaper",
    "matte",
    "photopaper",
    "highres",
}

ALLOWED_COLOR_MODES = {"color", "bw"}
ALLOWED_PAGE_SETS = {"all", "odd", "even"}
ALLOWED_OUTPUT_ORDERS = {"normal", "reverse"}
_PAGE_RANGE_RE = re.compile(r"^\d+(?:-\d+)?(?:,\d+(?:-\d+)?)*$")
_CUPS_JOB_ID_RE = re.compile(r"^[A-Za-z0-9._-]+$")

# Max printable long edge in pixels at 600 dpi (matching canong2070.ppd CNSizeToPrintArea)
_MAX_LONG_EDGE_PX: Dict[str, int] = {
    "4x6": 3600,
    "4x6.bl": 3800,
    "5x7in": 4200,
    "5x7in.bl": 4400,
    "A5": 4960,
    "B5": 6070,
    "Letter": 6600,
    "Letter.bl": 6800,
    "A4": 7020,
    "A4.bl": 7200,
    "legal": 8400,
    "legalindia": 8200,
}


def optimize_image_for_print(file_path: Path, page_size: str) -> bool:
    """Fix phone EXIF rotation and cap oversized images to 600 dpi for the target paper.

    Returns True if the image file was rewritten.
    """
    max_edge = _MAX_LONG_EDGE_PX.get(page_size, 7200)
    with Image.open(file_path) as raw:
        exif = raw.getexif()
        orientation = exif.get(274, 1) if exif else 1
        needs_transpose = orientation != 1
        img = ImageOps.exif_transpose(raw) if needs_transpose else raw

        w, h = img.size
        long_edge = max(w, h)
        needs_resize = long_edge > max_edge
        if not needs_transpose and not needs_resize:
            return False

        if needs_resize:
            scale = max_edge / float(long_edge)
            new_size = (max(1, int(round(w * scale))), max(1, int(round(h * scale))))
            img = img.resize(new_size, Image.Resampling.LANCZOS)

        ext = file_path.suffix.lower()
        if ext in (".jpg", ".jpeg"):
            if img.mode not in ("RGB", "L"):
                img = img.convert("RGB")
            img.save(file_path, format="JPEG", quality=92, optimize=True)
        else:
            img.save(file_path, format="PNG", optimize=True)
        return True


def validate_print_options(
    page_size: str,
    media_type: str,
    color_mode: str,
    copies: int,
    page_set: str = "all",
    page_ranges: str = "",
    output_order: str = "normal",
    fit_to_page: bool = True,
) -> Tuple[str, str, str, int, str, str, str, bool]:
    if page_size not in ALLOWED_PAGE_SIZES:
        raise ValueError(f"Unsupported page_size: {page_size}")
    if media_type not in ALLOWED_MEDIA_TYPES:
        raise ValueError(f"Unsupported media_type: {media_type}")
    if color_mode not in ALLOWED_COLOR_MODES:
        raise ValueError(f"Unsupported color_mode: {color_mode}")
    if copies < 1 or copies > 20:
        raise ValueError("copies must be between 1 and 20")
    if page_set not in ALLOWED_PAGE_SETS:
        raise ValueError(f"Unsupported page_set: {page_set}")
    cleaned_ranges = re.sub(r"\s+", "", page_ranges or "")
    if cleaned_ranges:
        if len(cleaned_ranges) > 64 or not _PAGE_RANGE_RE.match(cleaned_ranges):
            raise ValueError("page_ranges must look like '1-5' or '1,3-6,9'")
    if output_order not in ALLOWED_OUTPUT_ORDERS:
        raise ValueError(f"Unsupported output_order: {output_order}")
    return (
        page_size,
        media_type,
        color_mode,
        copies,
        page_set,
        cleaned_ranges,
        output_order,
        bool(fit_to_page),
    )


def submit_cups_job(
    printer_name: str,
    file_path: Path,
    job_title: str,
    bridge_job_id: str,
    page_size: str,
    media_type: str,
    color_mode: str,
    copies: int,
    page_set: str = "all",
    page_ranges: str = "",
    output_order: str = "normal",
    fit_to_page: bool = True,
) -> str:
    """Submit a validated file to CUPS via `lp` without shell interpolation."""
    (
        page_size,
        media_type,
        color_mode,
        copies,
        page_set,
        cleaned_ranges,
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
    safe_title = re.sub(r"[^A-Za-z0-9._-]", "_", job_title)[:64] or "print_job"
    grayscale_val = "True" if color_mode == "bw" else "False"

    cmd = [
        "lp",
        "-d",
        printer_name,
        "-t",
        safe_title,
        "-n",
        str(copies),
        "-o",
        f"PageSize={page_size}",
        "-o",
        f"MediaType={media_type}",
        "-o",
        f"CNGrayscale={grayscale_val}",
        "-o",
        f"outputorder={output_order}",
        "-o",
        f"bridge_job_id={bridge_job_id}",
    ]
    if page_set != "all":
        cmd.extend(["-o", f"page-set={page_set}"])
    if cleaned_ranges:
        cmd.extend(["-o", f"page-ranges={cleaned_ranges}"])
    if fit_to_page:
        cmd.extend(["-o", "fit-to-page"])
    cmd.append(str(file_path))

    proc = subprocess.run(cmd, capture_output=True, text=True, check=False, timeout=30)
    if proc.returncode != 0:
        raise RuntimeError(proc.stderr.strip() or proc.stdout.strip() or "lp submission failed")

    m = re.search(r"request id is\s+(\S+)", proc.stdout)
    return m.group(1) if m else proc.stdout.strip()


def cancel_cups_job(cups_job_id: str) -> bool:
    if not cups_job_id or not _CUPS_JOB_ID_RE.match(cups_job_id):
        return False
    proc = subprocess.run(["cancel", cups_job_id], capture_output=True, text=True, check=False, timeout=10)
    return proc.returncode == 0


def convert_office_doc_to_pdf(input_path: Path, out_dir: Path) -> Path:
    """Convert Word/ODT/RTF/TXT documents to PDF cleanly using headless LibreOffice."""
    soffice = shutil.which("soffice") or shutil.which("libreoffice")
    if not soffice:
        raise RuntimeError("LibreOffice headless converter (soffice) is not installed on this server")

    out_dir.mkdir(parents=True, exist_ok=True)
    profile_dir = "/tmp/lo_canon_profile"
    cmd = [
        soffice,
        "--headless",
        "--norestore",
        "--nolockcheck",
        "--nodefault",
        "--nofirststartwizard",
        f"-env:UserInstallation=file://{profile_dir}",
        "--convert-to",
        "pdf",
        "--outdir",
        str(out_dir),
        str(input_path),
    ]
    env = os.environ.copy()
    env.setdefault("HOME", "/tmp")
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False, timeout=60, env=env)
    pdf_path = out_dir / f"{input_path.stem}.pdf"
    if proc.returncode != 0 or not pdf_path.is_file() or pdf_path.stat().st_size == 0:
        detail = proc.stderr.strip() or proc.stdout.strip() or f"exit {proc.returncode}"
        raise RuntimeError(f"Document conversion to PDF failed: {detail}")
    return pdf_path
