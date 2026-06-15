import io
import logging
import zipfile
from typing import List

from fastapi import APIRouter, Depends, File, Form, UploadFile, HTTPException
from fastapi.responses import Response
from PIL import Image

from src.core.transparency import make_transparent
from src.processing.pipeline import process_pdf
from web.dependencies import verify_api_key
from web.session import store, TaskStatus

log = logging.getLogger(__name__)
router = APIRouter(dependencies=[Depends(verify_api_key)])


@router.post("/api/bulk/sign")
async def sign_bulk(
    pdfs: List[UploadFile] = File(...),
    signature_image: UploadFile = File(...),
    signer_name: str = Form(...),
):
    if not pdfs:
        raise HTTPException(400, "Tidak ada file PDF yang diunggah")

    task = store.create()
    task.total = len(pdfs)
    task.status = TaskStatus.PROCESSING

    sig_bytes = await signature_image.read()
    try:
        pil_image = Image.open(io.BytesIO(sig_bytes))
        transparent = make_transparent(pil_image)
    except Exception:
        raise HTTPException(400, "Gambar tanda tangan tidak valid")

    aspect_ratio = transparent.width / transparent.height if transparent.height else 1.0

    for pdf in pdfs:
        task.current_file = pdf.filename or "unknown"
        try:
            if not pdf.filename or not pdf.filename.lower().endswith(".pdf"):
                raise ValueError("Bukan file PDF")

            pdf_bytes = await pdf.read()
            result_bytes = process_pdf(pdf_bytes, signer_name, transparent, aspect_ratio)
            task.results[pdf.filename] = result_bytes
            task.completed += 1
        except Exception as exc:
            log.exception("Gagal memproses %s", pdf.filename)
            task.errors[pdf.filename or "unknown"] = str(exc)
            task.failed += 1

    task.status = TaskStatus.COMPLETED
    task.current_file = None

    return {"task_id": task.task_id}


@router.get("/api/bulk/tasks/{task_id}/status")
async def bulk_status(task_id: str):
    task = store.get(task_id)
    if not task:
        raise HTTPException(404, "Task tidak ditemukan")
    return {
        "task_id": task.task_id,
        "status": task.status.value,
        "total": task.total,
        "completed": task.completed,
        "failed": task.failed,
        "errors": task.errors,
        "current_file": task.current_file,
    }


@router.get("/api/bulk/tasks/{task_id}/download")
async def bulk_download(task_id: str):
    task = store.get(task_id)
    if not task:
        raise HTTPException(404, "Task tidak ditemukan")
    if task.status != TaskStatus.COMPLETED:
        raise HTTPException(400, "Task belum selesai")

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        for filename, content in task.results.items():
            name = filename.replace(".pdf", "") + "_signed.pdf"
            zf.writestr(name, content)

    buf.seek(0)
    return Response(
        content=buf.getvalue(),
        media_type="application/zip",
        headers={
            "Content-Disposition": 'attachment; filename="signed_pdfs.zip"',
        },
    )


@router.get("/api/bulk/tasks/{task_id}/download/{filename:path}")
async def bulk_download_file(task_id: str, filename: str):
    task = store.get(task_id)
    if not task:
        raise HTTPException(404, "Task tidak ditemukan")
    if task.status != TaskStatus.COMPLETED:
        raise HTTPException(400, "Task belum selesai")

    content = task.results.get(filename)
    if content is None:
        raise HTTPException(404, "File tidak ditemukan")

    signed_name = filename.replace(".pdf", "") + "_signed.pdf"
    return Response(
        content=content,
        media_type="application/pdf",
        headers={
            "Content-Disposition": f'attachment; filename="{signed_name}"',
        },
    )
