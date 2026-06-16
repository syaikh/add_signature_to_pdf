import logging

from fastapi import APIRouter, Depends, File, Form, UploadFile, HTTPException
from fastapi.responses import Response

from web.dependencies import verify_api_key
from web.security import MAX_SIGNER_NAME_LENGTH
from web.services import process_signing_request

log = logging.getLogger(__name__)
router = APIRouter(dependencies=[Depends(verify_api_key)])


@router.post("/api/sign")
async def sign_single(
    pdf: UploadFile = File(...),
    signature_image: UploadFile = File(...),
    signer_name: str = Form(...),
):
    if len(signer_name) > MAX_SIGNER_NAME_LENGTH:
        raise HTTPException(400, "Nama penandatangan terlalu panjang")

    result_bytes, output_filename = process_signing_request(
        pdf, signature_image, signer_name
    )

    return Response(
        content=result_bytes,
        media_type="application/pdf",
        headers={
            "Content-Disposition": f'attachment; filename="{output_filename}"',
        },
    )
