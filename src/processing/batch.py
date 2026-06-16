import logging
import os
import tempfile
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import List, Optional

from PIL import Image

from src.core.transparency import make_transparent
from src.processing.pipeline import process_pdf

log = logging.getLogger(__name__)


def collect_pdf_tasks(input_dir: str) -> List[str]:
    input_path = Path(input_dir)
    if not input_path.exists():
        raise FileNotFoundError(
            f"Folder input tidak ditemukan: {input_dir}"
        )

    pdfs = sorted(
        f for f in input_path.iterdir() if f.suffix.lower() == ".pdf"
    )
    return [str(p) for p in pdfs]


def process_directory(
    input_dir: str,
    output_dir: str,
    signer_name: str,
    signature_path: str,
    workers: int = 0,
) -> None:
    os.makedirs(output_dir, exist_ok=True)

    pdf_paths = collect_pdf_tasks(input_dir)

    if not pdf_paths:
        log.warning("Tidak ada file PDF di: %s", os.path.abspath(input_dir))
        return

    with Image.open(signature_path) as img:
        transparent_img = make_transparent(img)

    from src.core.transparency import image_to_png_bytes
    image_bytes = image_to_png_bytes(transparent_img)

    from src.core.models import MIN_LINE_WIDTH
    aspect_ratio = transparent_img.width / transparent_img.height if transparent_img.height else 1.0

    cpu_count = os.cpu_count() or 4
    max_workers = min(8, cpu_count)
    worker_count = min(
        workers if workers > 0 else max_workers,
        len(pdf_paths),
    )
    log.info("Memproses %d PDF dengan %d worker(s)...", len(pdf_paths), worker_count)

    with ThreadPoolExecutor(max_workers=worker_count) as executor:
        future_map = {}
        for pdf_path in pdf_paths:
            fut = executor.submit(
                _process_single,
                pdf_path, output_dir, signer_name, image_bytes, aspect_ratio,
            )
            future_map[fut] = pdf_path

        for future in as_completed(future_map):
            src_path = future_map[future]
            try:
                result = future.result()
                log.info("Done: %s", result)
            except Exception as exc:
                log.error(
                    "Gagal memproses %s: %s",
                    os.path.basename(src_path),
                    exc,
                    exc_info=True,
                )

    log.info("SELESAI")


def _process_single(
    pdf_path: str,
    output_dir: str,
    signer_name: str,
    image_bytes: bytes,
    aspect_ratio: float,
) -> str:
    filename = os.path.basename(pdf_path)
    log.info("Processing: %s", filename)

    with open(pdf_path, "rb") as f:
        pdf_bytes = f.read()

    result_bytes = process_pdf(pdf_bytes, signer_name, image_bytes, aspect_ratio)

    out_path = os.path.join(output_dir, filename)
    with open(out_path, "wb") as f:
        f.write(result_bytes)

    log.info("Saved -> %s", out_path)
    return filename
