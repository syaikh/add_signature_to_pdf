import asyncio
import logging
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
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
if os.path.isdir(static_dir):
    app.mount("/", StaticFiles(directory=static_dir, html=True), name="static")
