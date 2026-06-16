import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import MagicMock

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

# Mock fitz before any module imports it (for CLI test)
sys.modules.setdefault("fitz", MagicMock())

from src.core.models import PLACEHOLDER
from src.core.transparency import make_transparent
from web.security import (
    MAX_IMAGE_PIXELS,
    sanitize_filename,
    validate_pdf_extension,
    validate_pdf_header,
    validate_pdf_size,
)


class SmokeTestCore(unittest.TestCase):
    def test_make_transparent(self):
        image = Image.new("RGB", (120, 80), color=(255, 255, 255))
        for x in range(20, 100):
            for y in range(20, 60):
                image.putpixel((x, y), (0, 0, 0))

        result = make_transparent(image, white_threshold=250, alpha_softness=15)
        self.assertEqual(result.mode, "RGBA")
        alpha_channel = np.array(result.getchannel("A"))
        self.assertEqual(alpha_channel.shape, (80, 120))
        self.assertTrue((alpha_channel == 0).any())

    def test_placeholder_constant(self):
        self.assertEqual(PLACEHOLDER, "{{SIGNATURE}}")

    def test_cli_no_pdfs_exits_gracefully(self):
        from cli.main import main

        with tempfile.TemporaryDirectory() as tmpdir:
            input_dir = Path(tmpdir) / "input"
            output_dir = Path(tmpdir) / "output"
            input_dir.mkdir()
            output_dir.mkdir()

            signature_path = Path(tmpdir) / "sig.png"
            Image.new("RGB", (10, 10), color=(0, 0, 0)).save(signature_path)

            argv_backup = sys.argv
            try:
                sys.argv = [
                    "cli/main.py",
                    "--input", str(input_dir),
                    "--output", str(output_dir),
                    "--name", "Jane Doe",
                    "--signature", str(signature_path),
                    "--workers", "1",
                ]
                main()
            finally:
                sys.argv = argv_backup

            self.assertTrue(output_dir.exists())
            self.assertFalse(any(output_dir.iterdir()))


class TestSecurity(unittest.TestCase):
    def test_sanitize_filename_preserves_dot(self):
        self.assertEqual(sanitize_filename("doc_1.pdf"), "doc_1.pdf")

    def test_sanitize_filename_strips_path(self):
        self.assertNotIn("/", sanitize_filename("../etc/passwd.pdf"))

    def test_sanitize_filename_fallback(self):
        self.assertEqual(sanitize_filename(None, "fallback"), "fallback")

    def test_validate_pdf_extension_valid(self):
        validate_pdf_extension("test.pdf")  # should not raise

    def test_validate_pdf_extension_invalid(self):
        with self.assertRaises(ValueError):
            validate_pdf_extension("test.txt")

    def test_validate_pdf_extension_none(self):
        with self.assertRaises(ValueError):
            validate_pdf_extension(None)

    def test_validate_pdf_header_valid(self):
        validate_pdf_header(b"%PDF-1.7")  # should not raise

    def test_validate_pdf_header_invalid(self):
        with self.assertRaises(ValueError):
            validate_pdf_header(b"not a pdf")

    def test_validate_pdf_header_too_short(self):
        with self.assertRaises(ValueError):
            validate_pdf_header(b"abcd")

    def test_validate_pdf_size_ok(self):
        validate_pdf_size(b"small file")  # should not raise

    def test_validate_pdf_size_too_large(self):
        import web.security
        orig = web.security.MAX_UPLOAD_BYTES
        web.security.MAX_UPLOAD_BYTES = 10
        try:
            with self.assertRaises(ValueError):
                validate_pdf_size(b"x" * 20)
        finally:
            web.security.MAX_UPLOAD_BYTES = orig

    def test_validate_image_decompression_bomb(self):
        import web.security as sec
        orig = sec.MAX_IMAGE_PIXELS
        sec.MAX_IMAGE_PIXELS = 100
        try:
            from PIL import Image
            import io
            img = Image.new("RGB", (10, 10))
            buf = io.BytesIO()
            img.save(buf, format="PNG")
            buf.seek(0)
            sec.validate_image(buf.read())
        finally:
            sec.MAX_IMAGE_PIXELS = orig


if __name__ == "__main__":
    unittest.main()
