"""Package web.

Modul-modul di dalamnya membaca ``os.environ`` saat import (lihat
``web/dependencies.py``), jadi ``.env`` harus dimuat **sebelum** submodule
pertama diimpor — karenanya loader ada di sini, di package ``__init__``.

Aturan:
- Hanya mengisi variabel yang BELUM ada — nilai dari shell/compose/systemd
  tetap menang.
- Komentar inline (`` # ...) dan tanda kutip dipotong/dibuang, sama seperti
  parsing ``.env`` oleh docker/podman compose dan bash.
- ``PDF_SIGNER_NO_DOTENV=1`` melewati autoload (dipakai test, agar kredensial
  asli di ``.env`` developer tidak bocor ke test).
"""

from __future__ import annotations

import os
import re
from pathlib import Path

__all__ = ["dotenv_path", "read_dotenv", "apply_dotenv"]

_COMMENT = re.compile(r"\s+#")


def dotenv_path() -> Path:
    """Lokasi ``.env``: root proyek (satu tingkat di atas paket ``web``)."""
    return Path(__file__).resolve().parent.parent / ".env"


def read_dotenv(path: Path | str | None = None) -> dict[str, str]:
    """Parse file ``.env`` menjadi dict. Tidak membaca os.environ.

    Parser ringkas (stdlib saja): lewati baris kosong/komentar, split pada
    ``=`` pertama, potong komentar inline yang diawali whitespace, buang
    kutip ganda/satu pengapit nilai.
    """
    p = Path(path) if path is not None else dotenv_path()
    result: dict[str, str] = {}
    try:
        text = p.read_text(encoding="utf-8-sig")
    except (OSError, ValueError):
        return result

    for line in text.splitlines():
        stripped = line.strip()
        if not stripped or stripped.startswith("#") or "=" not in line:
            continue
        key, _, value = line.partition("=")
        key = key.strip()
        if not key:
            continue
        # Potong komentar inline: tanda # di luar kutipan yang didahului
        # whitespace (sejajar dengan aturan compose/bash).
        cut = None
        quote: str | None = None
        for i, ch in enumerate(value):
            if quote:
                if ch == quote:
                    quote = None
            elif ch in "\"'":
                quote = ch
            elif ch == "#" and (i == 0 or value[i - 1].isspace()):
                cut = i
                break
        if cut is not None:
            value = value[:cut]
        value = value.strip()
        if len(value) >= 2 and value[0] in "\"'" and value[-1] == value[0]:
            value = value[1:-1]
        result[key] = value
    return result


def apply_dotenv(path: Path | str | None = None, override: bool = False) -> dict[str, str]:
    """Isi ``os.environ`` dari file ``.env`` (default: jangan timpa yang ada).

    Mengembalikan pasangan yang benar-benar diterapkan.
    """
    applied: dict[str, str] = {}
    for key, value in read_dotenv(path).items():
        if override or key not in os.environ:
            os.environ[key] = value
            applied[key] = value
    return applied


def _autoload() -> None:
    if os.environ.get("PDF_SIGNER_NO_DOTENV"):
        return
    apply_dotenv()


_autoload()
