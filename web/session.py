import asyncio
import logging
import os
import shutil
import tempfile
import time
import uuid
from dataclasses import dataclass, field
from enum import Enum
from typing import Dict, Optional

log = logging.getLogger(__name__)


class TaskStatus(str, Enum):
    PENDING = "pending"
    PROCESSING = "processing"
    COMPLETED = "completed"
    FAILED = "failed"


@dataclass
class BulkTask:
    task_id: str
    status: TaskStatus = TaskStatus.PENDING
    total: int = 0
    completed: int = 0
    failed: int = 0
    errors: Dict[str, str] = field(default_factory=dict)
    current_file: Optional[str] = None
    temp_dir: Optional[str] = None
    zip_path: Optional[str] = None
    file_results: Dict[str, str] = field(default_factory=dict)
    created_at: float = field(default_factory=time.time)


class TaskStore:
    def __init__(self, ttl_minutes: int = 60):
        self._tasks: Dict[str, BulkTask] = {}
        self._ttl = ttl_minutes * 60
        self._access_counts: Dict[str, int] = {}
        self._access_limit = 100

    def create(self) -> BulkTask:
        task_id = uuid.uuid4().hex
        task_dir = tempfile.mkdtemp(prefix=f"bulk_{task_id}_")
        task = BulkTask(task_id=task_id, temp_dir=task_dir)
        self._tasks[task_id] = task
        return task

    def get(self, task_id: str, check_rate_limit: bool = False) -> Optional[BulkTask]:
        task = self._tasks.get(task_id)
        if task is None:
            # ID yang tidak dikenal tidak pernah dicatat — mencegah pertumbuhan
            # memori tak terbatas lewat tebakan ID acak.
            return None
        if check_rate_limit:
            count = self._access_counts.get(task_id, 0) + 1
            self._access_counts[task_id] = count
            if count > self._access_limit:
                return None
        return task

    def remove(self, task_id: str) -> None:
        """Hapus task beserta direktori sementaranya segera (tanpa menunggu TTL)."""
        task = self._tasks.pop(task_id, None)
        self._access_counts.pop(task_id, None)
        if task and task.temp_dir and os.path.isdir(task.temp_dir):
            shutil.rmtree(task.temp_dir, ignore_errors=True)

    def cleanup_expired(self) -> None:
        now = time.time()
        expired = [
            tid for tid, t in self._tasks.items()
            if now - t.created_at > self._ttl
        ]
        for tid in expired:
            self.remove(tid)
        # Buang penghitung akses yang sudah tidak punya task.
        for tid in list(self._access_counts):
            if tid not in self._tasks:
                self._access_counts.pop(tid, None)
        if expired:
            log.info("Cleaned up %d expired tasks", len(expired))

    async def periodic_cleanup(self, interval_minutes: int = 30) -> None:
        while True:
            await asyncio.sleep(interval_minutes * 60)
            self.cleanup_expired()


store = TaskStore()
