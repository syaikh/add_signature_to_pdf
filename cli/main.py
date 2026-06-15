import argparse
import logging
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from src.processing.batch import process_directory

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
    datefmt="%H:%M:%S",
)
log = logging.getLogger(__name__)


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Sisipkan gambar tanda tangan ke file PDF secara otomatis.",
        formatter_class=argparse.ArgumentDefaultsHelpFormatter,
    )
    parser.add_argument(
        "--input", default="./input",
        help="Folder berisi file PDF sumber.",
    )
    parser.add_argument(
        "--output", default="./output",
        help="Folder tujuan untuk PDF hasil.",
    )
    parser.add_argument(
        "--name", required=True,
        help="Teks nama penandatangan di bawah placeholder.",
    )
    parser.add_argument(
        "--signature", required=True,
        help="Path ke gambar tanda tangan (PNG / JPG).",
    )
    parser.add_argument(
        "--workers", type=int, default=0,
        help=(
            "Jumlah worker thread. "
            "0 = otomatis (min(8, cpu_count))."
        ),
    )

    args = parser.parse_args()

    log.info("Input  folder : %s", os.path.abspath(args.input))
    log.info("Output folder : %s", os.path.abspath(args.output))

    process_directory(
        input_dir=args.input,
        output_dir=args.output,
        signer_name=args.name,
        signature_path=args.signature,
        workers=args.workers,
    )


if __name__ == "__main__":
    main()
