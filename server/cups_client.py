from datetime import datetime
import os
import re
import shutil
import struct
import subprocess
import tempfile
from pathlib import Path
from typing import Dict, List, Tuple
from xml.sax.saxutils import escape as xml_escape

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


# Printable bounds at 600 DPI matching canong2070.ppd ImageableArea for non-borderless sizes
_CANON_DIRECT_PWG_PAPER: Dict[str, Tuple[int, int, float, float, int, int, str]] = {
    "A4": (595, 842, 9.64, 14.38, 4800, 6826, "iso_a4_210x297mm"),
    "Letter": (612, 792, 18.14, 14.18, 4800, 6411, "na_letter_8.5x11in"),
    "A5": (420, 595, 9.64, 13.98, 3335, 4771, "iso_a5_148x210mm"),
    "B5": (516, 729, 9.64, 14.78, 4138, 5881, "jis_b5_182x257mm"),
    "legal": (612, 1008, 18.14, 14.18, 4800, 8211, "na_legal_8.5x14in"),
    "legalindia": (609, 978, 16.72, 14.30, 4800, 7960, "om_legal-india_215x345mm"),
    "4x6": (288, 432, 9.64, 14.18, 2239, 3411, "na_index-4x6_4x6in"),
    "5x7in": (360, 504, 9.64, 14.18, 2839, 4011, "na_5x7_5x7in"),
}

_CANON_IVEC_MEDIA: Dict[str, str] = {
    "plain": "stationery",
    "glossygold": "custom-media-type-canon-3",
    "glossypaper": "custom-media-type-canon-14",
    "matte": "custom-media-type-canon-15",
    "photopaper": "photographic",
    "highres": "custom-media-type-canon-9",
}


def split_pwg_page_ranges(pwg_path: Path) -> List[Tuple[int, int]]:
    """Scan a multi-page PWG-Raster v2 file and return exact (start, end) byte offsets per page."""
    data = pwg_path.read_bytes()
    if len(data) < 4 or data[:4] != b"RaS2":
        raise ValueError("Invalid PWG-Raster stream (missing RaS2 magic)")
    pos = 4
    total = len(data)
    pages: List[Tuple[int, int]] = []
    while pos < total:
        if pos + 1796 > total:
            raise ValueError("Truncated PWG page header")
        _, h, _, _, bpp_px, bpl, _ = struct.unpack(">IIIIIII", data[pos + 372 : pos + 400])
        px_bytes = max(1, bpp_px // 8)
        if h <= 0 or bpl <= 0:
            raise ValueError(f"Invalid PWG page geometry h={h} bpl={bpl}")
        cur = pos + 1796
        rows = 0
        while rows < h:
            rep = data[cur] + 1
            cur += 1
            col_bytes = 0
            while col_bytes < bpl:
                ctrl = data[cur]
                cur += 1
                if ctrl < 128:
                    cur += px_bytes
                    col_bytes += (ctrl + 1) * px_bytes
                else:
                    lit_bytes = (257 - ctrl) * px_bytes
                    cur += lit_bytes
                    col_bytes += lit_bytes
            if col_bytes != bpl:
                raise ValueError(f"Corrupt PWG PackBits scanline ({col_bytes} != {bpl})")
            rows += rep
        pages.append((pos, cur))
        pos = cur
    return pages


def render_direct_bw_pwg_ivec(
    pdf_path: Path,
    out_ivec_path: Path,
    job_title: str,
    page_size: str,
    media_type: str,
    copies: int = 1,
    page_set: str = "all",
    page_ranges: str = "",
    output_order: str = "normal",
    fit_to_page: bool = True,
) -> bool:
    """Render PDF cleanly to 600 DPI 8-bit grayscale PWG-Raster wrapped in Canon IVEC XML.

    Returns True if out_ivec_path was created, or False to fall back to standard CUPS filters
    (e.g., borderless paper or when Linux CUPS filters aren't installed).
    """
    geom = _CANON_DIRECT_PWG_PAPER.get(page_size)
    pdftopdf_bin = Path("/usr/lib/cups/filter/pdftopdf")
    ppd_file = Path("/etc/cups/ppd/G2770.ppd")
    gs_bin = shutil.which("gs")
    if not geom or not pdftopdf_bin.is_file() or not ppd_file.is_file() or not gs_bin:
        return False

    _, _, x0, y0, w600, h600, pwg_media = geom
    safe_title = re.sub(r"[^A-Za-z0-9._-]", "_", job_title)[:40] or "print_job"
    cleaned_ranges = re.sub(r"\s+", "", page_ranges or "")
    ivec_media = _CANON_IVEC_MEDIA.get(media_type, "stationery")

    opts = [f"PageSize={page_size}", f"outputorder={output_order}", "number-up=1"]
    if page_set != "all":
        opts.append(f"page-set={page_set}")
    if cleaned_ranges:
        opts.append(f"page-ranges={cleaned_ranges}")
    if fit_to_page:
        opts.append("fit-to-page")

    env = os.environ.copy()
    env["PPD"] = str(ppd_file)

    with tempfile.TemporaryDirectory(prefix="directpwg_") as tmp_str:
        tmp_dir = Path(tmp_str)
        filtered_pdf = tmp_dir / "filtered.pdf"
        pwg_path = tmp_dir / "pages.pwg"

        with filtered_pdf.open("wb") as f_pdf:
            p_pdf = subprocess.run(
                [str(pdftopdf_bin), "1", "cups-bridge", safe_title, "1", " ".join(opts), str(pdf_path)],
                stdout=f_pdf,
                stderr=subprocess.PIPE,
                env=env,
                check=False,
                timeout=60,
            )
        if p_pdf.returncode != 0 or not filtered_pdf.is_file() or filtered_pdf.stat().st_size == 0:
            raise RuntimeError("No matching printable pages after page filter")

        ps_setup = f"<< /BeginPage {{ pop -{x0:.2f} -{y0:.2f} translate }} >> setpagedevice"
        p_gs = subprocess.run(
            [
                gs_bin,
                "-dQUIET",
                "-dSAFER",
                "-dNOPAUSE",
                "-dBATCH",
                "-dNOINTERPOLATE",
                "-dNOMEDIAATTRS",
                f"-sOutputFile={pwg_path}",
                "-sDEVICE=pwgraster",
                f"-sMediaType={media_type}",
                "-r600x600",
                f"-g{w600}x{h600}",
                "-dUseCropBox",
                "-dcupsBitsPerColor=8",
                "-dcupsColorOrder=0",
                "-dcupsColorSpace=18",
                "-scupsRenderingIntent=auto",
                f"-scupsPageSizeName={page_size}",
                "-c",
                ps_setup,
                "-f",
                str(filtered_pdf),
            ],
            capture_output=True,
            check=False,
            timeout=120,
        )
        if p_gs.returncode != 0 or not pwg_path.is_file() or pwg_path.stat().st_size < 1800:
            return False

        page_ranges_ofs = split_pwg_page_ranges(pwg_path)
        if not page_ranges_ofs:
            raise RuntimeError("No printable pages rendered")

        job_id = "00000002"
        ts = datetime.now().strftime("%Y%m%d%H%M%S")
        cdata_title = xml_escape(safe_title).replace("]]>", "]] ")
        total_copies = max(1, min(20, int(copies)))
        total_emitted = len(page_ranges_ofs) * total_copies

        with out_ivec_path.open("wb") as out, pwg_path.open("rb") as pwg_in:
            out.write(
                (
                    '<?xml version="1.0" encoding="utf-8" ?>'
                    '<cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/" '
                    'xmlns:vcn="http://www.canon.com/ns/cmd/2008/07/canon/">'
                    "<ivec:contents><ivec:operation>StartJob</ivec:operation>"
                    '<ivec:param_set servicetype="print">'
                    f"<ivec:jobID>{job_id}</ivec:jobID><ivec:bidi>0</ivec:bidi>"
                    "<vcn:forcepmdetection>OFF</vcn:forcepmdetection>"
                    "<ivec:jobname/><ivec:username/><ivec:computername/>"
                    f"<ivec:job_description><![CDATA[{cdata_title}]]></ivec:job_description>"
                    "<vcn:host_environment>linux</vcn:host_environment>"
                    "</ivec:param_set></ivec:contents></cmd>"
                    '<?xml version="1.0" encoding="utf-8"?>'
                    '<cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/">'
                    "<ivec:contents><ivec:operation>SetJobConfiguration</ivec:operation>"
                    '<ivec:param_set servicetype="print">'
                    f"<ivec:jobID>{job_id}</ivec:jobID>"
                    "<ivec:mismatch_mode>none</ivec:mismatch_mode>"
                    f"<ivec:datetime>{ts}</ivec:datetime>"
                    "</ivec:param_set></ivec:contents></cmd>"
                    '<?xml version="1.0" encoding="utf-8" ?>'
                    '<cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/">'
                    "<ivec:contents><ivec:operation>SetConfiguration</ivec:operation>"
                    '<ivec:param_set servicetype="print">'
                    f"<ivec:jobID>{job_id}</ivec:jobID>"
                    f"<ivec:papersize>{pwg_media}</ivec:papersize>"
                    f"<ivec:papertype>{ivec_media}</ivec:papertype>"
                    "<ivec:borderlessprint>OFF</ivec:borderlessprint>"
                    "<ivec:printcolormode>monochrome</ivec:printcolormode>"
                    "<ivec:duplexprint>OFF</ivec:duplexprint>"
                    "</ivec:param_set></ivec:contents></cmd>"
                ).encode("utf-8")
            )

            seq_idx = 0
            for _ in range(total_copies):
                for start_ofs, end_ofs in page_ranges_ofs:
                    seq_idx += 1
                    has_next = "ON" if seq_idx < total_emitted else "OFF"
                    datasize = 4 + (end_ofs - start_ofs)
                    out.write(
                        (
                            '<?xml version="1.0" encoding="utf-8" ?>'
                            '<cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/" '
                            'xmlns:vcn="http://www.canon.com/ns/cmd/2008/07/canon/">'
                            "<ivec:contents><ivec:operation>VendorCmd</ivec:operation>"
                            '<ivec:param_set servicetype="print">'
                            f"<ivec:jobID>{job_id}</ivec:jobID>"
                            "<vcn:ijoperation>SetPageConfiguration</vcn:ijoperation>"
                            f"<vcn:nextpage>{has_next}</vcn:nextpage>"
                            "</ivec:param_set></ivec:contents></cmd>"
                            '<?xml version="1.0" encoding="utf-8" ?>'
                            '<cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/">'
                            "<ivec:contents><ivec:operation>SendData</ivec:operation>"
                            '<ivec:param_set servicetype="print">'
                            f"<ivec:jobID>{job_id}</ivec:jobID>"
                            "<ivec:format>PWGRaster</ivec:format>"
                            f"<ivec:datasize>{datasize}</ivec:datasize>"
                            "</ivec:param_set></ivec:contents></cmd>"
                        ).encode("utf-8")
                    )
                    out.write(b"RaS2")
                    pwg_in.seek(start_ofs)
                    rem = end_ofs - start_ofs
                    while rem > 0:
                        chunk = pwg_in.read(min(65536, rem))
                        if not chunk:
                            break
                        out.write(chunk)
                        rem -= len(chunk)

            out.write(
                (
                    '<?xml version="1.0" encoding="utf-8" ?>'
                    '<cmd xmlns:ivec="http://www.canon.com/ns/cmd/2008/07/common/">'
                    "<ivec:contents><ivec:operation>EndJob</ivec:operation>"
                    '<ivec:param_set servicetype="print">'
                    f"<ivec:jobID>{job_id}</ivec:jobID>"
                    "</ivec:param_set></ivec:contents></cmd>"
                ).encode("utf-8")
            )
    return True


def submit_cups_raw_job(
    printer_name: str,
    raw_file: Path,
    job_title: str,
    bridge_job_id: str,
) -> str:
    """Queue a pre-built raw Canon IVEC+PWG file into CUPS without re-rasterizing."""
    safe_title = re.sub(r"[^A-Za-z0-9._-]", "_", job_title)[:64] or "print_job"
    cmd = [
        "lp",
        "-d",
        printer_name,
        "-t",
        safe_title,
        "-n",
        "1",
        "-o",
        "raw",
        "-o",
        f"bridge_job_id={bridge_job_id}",
        str(raw_file),
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False, timeout=30)
    if proc.returncode != 0:
        raise RuntimeError(proc.stderr.strip() or proc.stdout.strip() or "lp raw submission failed")
    m = re.search(r"request id is\s+(\S+)", proc.stdout)
    return m.group(1) if m else proc.stdout.strip()
