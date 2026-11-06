import asyncio
import logging
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from contextlib import asynccontextmanager

from fastapi import FastAPI, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, JSONResponse
from fastapi.staticfiles import StaticFiles

from web.dependencies import API_KEY, AUTH_REQUIRED
from web.auth import login_enabled
from web.routers import auth, sign, bulk, preview
from web.session import store

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
    datefmt="%H:%M:%S",
)
log = logging.getLogger(__name__)

APP_ENV = os.environ.get("APP_ENV", "development").lower()
IS_PRODUCTION = APP_ENV == "production"

# Header keamanan diset di aplikasi agar tetap berlaku tanpa reverse proxy.
SECURITY_HEADERS = {
    "X-Content-Type-Options": "nosniff",
    "X-Frame-Options": "DENY",
    "Referrer-Policy": "no-referrer",
    "Permissions-Policy": "camera=(), microphone=(), geolocation=()",
    "Content-Security-Policy": (
        "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
        "img-src 'self' data: blob:; font-src 'self'; connect-src 'self'; "
        "object-src 'none'; base-uri 'self'; frame-ancestors 'none'"
    ),
}


@asynccontextmanager
async def lifespan(app: FastAPI):
    cleanup_interval = int(os.environ.get("CLEANUP_INTERVAL_MINUTES", "30"))
    task = asyncio.create_task(store.periodic_cleanup(cleanup_interval))
    if IS_PRODUCTION and not login_enabled() and not (AUTH_REQUIRED and API_KEY):
        log.warning(
            "APP_ENV=production tetapi tidak ada LOGIN_USERNAME/LOGIN_PASSWORD "
            "atau API_KEY — endpoint data terbuka. Atur kredensial di .env."
        )
    log.info("Web server started (cleanup every %d min)", cleanup_interval)
    yield
    task.cancel()
    log.info("Web server shutdown")


app = FastAPI(
    title="PDF Signer",
    description="API untuk menyisipkan tanda tangan ke PDF",
    version="1.0.0",
    lifespan=lifespan,
    # Dokumentasi API publik hanya di lingkungan non-produksi.
    docs_url=None if IS_PRODUCTION else "/docs",
    redoc_url=None if IS_PRODUCTION else "/redoc",
    openapi_url=None if IS_PRODUCTION else "/openapi.json",
)

cors_origins = os.environ.get("CORS_ORIGINS", "")
if cors_origins:
    app.add_middleware(
        CORSMiddleware,
        allow_origins=[o.strip() for o in cors_origins.split(",") if o.strip()],
        allow_credentials=True,
        allow_methods=["GET", "POST"],
        allow_headers=["*"],
    )


@app.middleware("http")
async def add_security_headers(request: Request, call_next):
    response = await call_next(request)
    for header, value in SECURITY_HEADERS.items():
        response.headers.setdefault(header, value)
    return response


app.include_router(auth.router)
app.include_router(sign.router)
app.include_router(bulk.router)
app.include_router(preview.router)

static_dir = os.path.join(os.path.dirname(__file__), "static")

MAX_UPLOAD_BYTES = int(os.environ.get("MAX_UPLOAD_SIZE_MB", "50")) * 1024 * 1024
# Batas total body: dua file (PDF + tanda tangan) + overhead multipart.
_BODY_LIMIT = MAX_UPLOAD_BYTES * 2 + 1024 * 1024


@app.middleware("http")
async def reject_oversized_uploads(request: Request, call_next):
    """Tolak sebelum body diurai bila Content-Length sudah melewati batas."""
    if request.method in ("POST", "PUT", "PATCH"):
        raw_length = request.headers.get("content-length", "")
        try:
            length = int(raw_length)
        except ValueError:
            length = -1
        if length > _BODY_LIMIT:
            return JSONResponse(
                {"detail": f"Permintaan terlalu besar (maks {MAX_UPLOAD_BYTES // 1024 // 1024} MB per file)"},
                status_code=413,
            )
    return await call_next(request)


@app.get("/api/health")
async def health():
    return {"status": "ok"}


@app.get("/api/config")
async def config():
    """Konfigurasi publik untuk SPA — tidak pernah memuat rahasia."""
    return {
        "auth_required": AUTH_REQUIRED,
        "login_enabled": login_enabled(),
        "max_upload_size_mb": int(os.environ.get("MAX_UPLOAD_SIZE_MB", "50")),
    }


@app.exception_handler(404)
async def not_found_handler(request: Request, exc):
    if request.url.path.startswith("/api/"):
        return JSONResponse({"detail": "Not Found"}, status_code=404)
    index_path = os.path.join(static_dir, "index.html")
    if os.path.isdir(static_dir) and os.path.isfile(index_path):
        return FileResponse(index_path, media_type="text/html")
    return JSONResponse({"detail": "Not Found"}, status_code=404)


if os.path.isdir(static_dir):
    app.mount("/", StaticFiles(directory=static_dir, html=True), name="static")
