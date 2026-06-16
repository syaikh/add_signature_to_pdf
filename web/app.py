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

from web.routers import sign, bulk, preview
from web.session import store

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
    datefmt="%H:%M:%S",
)
log = logging.getLogger(__name__)


@asynccontextmanager
async def lifespan(app: FastAPI):
    cleanup_interval = int(os.environ.get("CLEANUP_INTERVAL_MINUTES", "30"))
    task = asyncio.create_task(store.periodic_cleanup(cleanup_interval))
    log.info("Web server started (cleanup every %d min)", cleanup_interval)
    yield
    task.cancel()
    log.info("Web server shutdown")


app = FastAPI(
    title="PDF Signer",
    description="API untuk menyisipkan tanda tangan ke PDF",
    version="1.0.0",
    lifespan=lifespan,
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

app.include_router(sign.router)
app.include_router(bulk.router)
app.include_router(preview.router)

static_dir = os.path.join(os.path.dirname(__file__), "static")


@app.get("/api/health")
async def health():
    return {"status": "ok"}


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
