import asyncio
import logging
import os
import zipfile
from typing import List

from fastapi import APIRouter, Depends, File, Form, UploadFile, HTTPException
from fastapi.responses import FileResponse

from src.processing.pipeline import process_pdf
from web.dependencies import require_login
from web.ratelimit import rate_limit
from web.security import (
    MAX_BULK_FILES,
    MAX_SIGNER_NAME_LENGTH,
    MAX_UPLOAD_BYTES,
    secure_filename_for_download,
    sanitize_filename,
)
from web.services import (
    PROCESSING_SEMAPHORE,
    prepare_signature_image,
    read_upload,
    validate_and_read_pdf,
)
from web.session import store, TaskStatus

log = logging.getLogger(__name__)
router = APIRouter(dependencies=[Depends(require_login)])

# Batas per-IP, dipisah per endpoint agar polling tidak menguras kuota sign.
_SIGN_PER_MINUTE = 3
_STATUS_PER_MINUTE = 60
_DOWNLOAD_PER_MINUTE = 30


@router.post("/api/bulk/sign", dependencies=[Depends(rate_limit(_SIGN_PER_MINUTE))])
async def sign_bulk(
    pdfs: List[UploadFile] = File(...),
    signature_image: UploadFile = File(...),
    signer_name: str = Form(...),
):
    if not pdfs:
        raise HTTPException(400, "Tidak ada file PDF yang diunggah")

    if len(pdfs) > MAX_BULK_FILES:
        raise HTTPException(400, f"Maksimal {MAX_BULK_FILES} file per batch")

    if len(signer_name) > MAX_SIGNER_NAME_LENGTH:
        raise HTTPException(400, "Nama penandatangan terlalu panjang")

    task = store.create()
    task.total = len(pdfs)
    task.status = TaskStatus.PROCESSING

    try:
        sig_bytes = await read_upload(signature_image, MAX_UPLOAD_BYTES)
        image_bytes, aspect_ratio = await asyncio.to_thread(
            prepare_signature_image, sig_bytes
        )
    except ValueError as exc:
        store.remove(task.task_id)
        raise HTTPException(400, str(exc))

    _CONCURRENCY_LIMIT = 5
    sem = asyncio.Semaphore(_CONCURRENCY_LIMIT)

    async def process_one(pdf: UploadFile) -> None:
        safe_filename = sanitize_filename(pdf.filename, "unknown")
        task.current_file = safe_filename
        async with sem:
            try:
                pdf_bytes = await validate_and_read_pdf(pdf)
                async with PROCESSING_SEMAPHORE:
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


@router.get(
    "/api/bulk/tasks/{task_id}/status",
    dependencies=[Depends(rate_limit(_STATUS_PER_MINUTE))],
)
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


@router.get(
    "/api/bulk/tasks/{task_id}/download",
    dependencies=[Depends(rate_limit(_DOWNLOAD_PER_MINUTE))],
)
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


@router.get(
    "/api/bulk/tasks/{task_id}/download/{filename:path}",
    dependencies=[Depends(rate_limit(_DOWNLOAD_PER_MINUTE))],
)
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
