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


if __name__ == "__main__":
    unittest.main()
