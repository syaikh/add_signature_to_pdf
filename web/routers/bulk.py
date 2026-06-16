import asyncio
import io
import logging
import os
import zipfile
from typing import List

from fastapi import APIRouter, Depends, File, Form, UploadFile, HTTPException
from fastapi.responses import FileResponse, Response
from PIL import Image

from src.core.transparency import image_to_png_bytes, make_transparent
from src.processing.pipeline import process_pdf
from web.dependencies import verify_api_key
from web.security import (
    MAX_BULK_FILES,
    validate_image,
    validate_pdf_extension,
    validate_pdf_header,
    validate_pdf_size,
    sanitize_filename,
    secure_filename_for_download,
)
from web.session import store, TaskStatus

log = logging.getLogger(__name__)
router = APIRouter(dependencies=[Depends(verify_api_key)])

_CONCURRENCY_LIMIT = 5


@router.post("/api/bulk/sign")
async def sign_bulk(
    pdfs: List[UploadFile] = File(...),
    signature_image: UploadFile = File(...),
    signer_name: str = Form(...),
):
    if not pdfs:
        raise HTTPException(400, "Tidak ada file PDF yang diunggah")

    if len(pdfs) > MAX_BULK_FILES:
        raise HTTPException(400, f"Maksimal {MAX_BULK_FILES} file per batch")

    if len(signer_name) > 200:
        raise HTTPException(400, "Nama penandatangan terlalu panjang")

    task = store.create()
    task.total = len(pdfs)
    task.status = TaskStatus.PROCESSING

    sig_bytes = await signature_image.read()
    try:
        validate_image(sig_bytes)
        pil_image = Image.open(io.BytesIO(sig_bytes))
        transparent = make_transparent(pil_image)
    except ValueError as exc:
        task.status = TaskStatus.FAILED
        raise HTTPException(400, str(exc))

    image_bytes = image_to_png_bytes(transparent)
    aspect_ratio = transparent.width / transparent.height if transparent.height else 1.0

    sem = asyncio.Semaphore(_CONCURRENCY_LIMIT)

    async def process_one(pdf: UploadFile) -> None:
        safe_filename = sanitize_filename(pdf.filename, "unknown")
        task.current_file = safe_filename
        async with sem:
            try:
                validate_pdf_extension(pdf.filename)
                header = await pdf.read(5)
                validate_pdf_header(header)
                pdf_bytes = header + await pdf.read()
                validate_pdf_size(pdf_bytes)

                result_bytes = await asyncio.to_thread(
                    process_pdf, pdf_bytes, signer_name, image_bytes, aspect_ratio
                )

                out_path = os.path.join(task.temp_dir, safe_filename)
                with open(out_path, "wb") as f:
                    f.write(result_bytes)

                task.file_results[safe_filename] = out_path
                task.completed += 1
            except Exception:
                log.exception("Gagal memproses %s", pdf.filename)
                task.errors[safe_filename] = "Gagal memproses file"
                task.failed += 1

    tasks = [process_one(pdf) for pdf in pdfs]
    await asyncio.gather(*tasks)

    zip_path = os.path.join(task.temp_dir, "signed_pdfs.zip")
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as zf:
        for fname in task.file_results:
            safe_name = secure_filename_for_download(
                fname.replace(".pdf", "") + "_signed.pdf"
            )
            zf.write(task.file_results[fname], arcname=safe_name)
    task.zip_path = zip_path

    task.status = TaskStatus.COMPLETED
    task.current_file = None

    return {"task_id": task.task_id}


@router.get("/api/bulk/tasks/{task_id}/status")
async def bulk_status(task_id: str):
    task = store.get(task_id, check_rate_limit=True)
    if not task:
        raise HTTPException(404, "Task tidak ditemukan")
    return {
        "task_id": task.task_id,
        "status": task.status.value,
        "total": task.total,
        "completed": task.completed,
        "failed": task.failed,
        "current_file": task.current_file,
    }


@router.get("/api/bulk/tasks/{task_id}/download")
async def bulk_download(task_id: str):
    task = store.get(task_id, check_rate_limit=True)
    if not task:
        raise HTTPException(404, "Task tidak ditemukan")
    if task.status != TaskStatus.COMPLETED:
        raise HTTPException(400, "Task belum selesai")
    if not task.zip_path or not os.path.isfile(task.zip_path):
        raise HTTPException(500, "File ZIP tidak tersedia")

    return FileResponse(
        path=task.zip_path,
        media_type="application/zip",
        filename="signed_pdfs.zip",
    )


@router.get("/api/bulk/tasks/{task_id}/download/{filename:path}")
async def bulk_download_file(task_id: str, filename: str):
    task = store.get(task_id)
    if not task:
        raise HTTPException(404, "Task tidak ditemukan")
    if task.status != TaskStatus.COMPLETED:
        raise HTTPException(400, "Task belum selesai")

    file_path = task.file_results.get(filename)
    if not file_path:
        raise HTTPException(404, "File tidak ditemukan")

    resolved = os.path.realpath(file_path)
    expected_dir = os.path.realpath(task.temp_dir)
    if not resolved.startswith(expected_dir + os.sep) and resolved != expected_dir:
        raise HTTPException(403, "Akses ditolak")

    if not os.path.isfile(resolved):
        raise HTTPException(404, "File tidak ditemukan")

    signed_name = secure_filename_for_download(
        filename.replace(".pdf", "") + "_signed.pdf"
    )
    return FileResponse(
        path=resolved,
        media_type="application/pdf",
        filename=signed_name,
    )
