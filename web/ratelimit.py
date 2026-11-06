"""Rate limit in-memory per-IP (sliding window) untuk endpoint mahal.

Catatan keamanan: kunci diambil dari ``request.client.host``. Saat berjalan di
belakang proxy, jalankan uvicorn dengan ``--proxy-headers`` agar IP asli klien
diisi oleh proxy tepercaya — jangan pernah membaca ``X-Forwarded-For`` secara
langsung dari klien karena bisa dipalsukan.
"""

import threading
import time

from fastapi import HTTPException, Request

DEFAULT_PERIOD = 60.0
MAX_BUCKETS = 5_000


class SlidingWindowLimiter:
    def __init__(
        self,
        max_calls: int,
        period: float = DEFAULT_PERIOD,
        max_buckets: int = MAX_BUCKETS,
    ):
        self.max_calls = max_calls
        self.period = period
        self.max_buckets = max_buckets
        self._lock = threading.Lock()
        self._hits: dict[str, list[float]] = {}

    def _prune(self, now: float) -> None:
        cutoff = now - self.period
        stale = [key for key, hits in self._hits.items() if not hits or hits[-1] <= cutoff]
        for key in stale:
            self._hits.pop(key, None)
        if len(self._hits) > self.max_buckets:
            self._hits.clear()

    def allow(self, key: str, now: float | None = None) -> bool:
        now = time.monotonic() if now is None else now
        with self._lock:
            if len(self._hits) >= self.max_buckets:
                self._prune(now)
            hits = self._hits.setdefault(key, [])
            cutoff = now - self.period
            keep_from = 0
            while keep_from < len(hits) and hits[keep_from] <= cutoff:
                keep_from += 1
            if keep_from:
                del hits[:keep_from]
            if len(hits) >= self.max_calls:
                return False
            hits.append(now)
            return True


def client_key(request: Request) -> str:
    return request.client.host if request.client else "unknown"


def rate_limit(max_calls: int, period: float = DEFAULT_PERIOD):
    """Factory dependensi FastAPI: 429 bila IP melewati batas dalam ``period``."""
    limiter = SlidingWindowLimiter(max_calls, period)

    async def dependency(request: Request) -> None:
        if not limiter.allow(client_key(request)):
            raise HTTPException(
                status_code=429,
                detail="Terlalu banyak permintaan. Coba lagi dalam satu menit.",
            )

    return dependency
