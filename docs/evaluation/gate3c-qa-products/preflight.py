import argparse
import csv
import hashlib
import json
from pathlib import Path

from PIL import Image


def main():
    parser = argparse.ArgumentParser(description="Validate frozen QA crops and print a benchmark worksheet. Offline only.")
    parser.add_argument("--worksheet", type=Path, required=True)
    options = parser.parse_args()
    root = Path(__file__).resolve().parent
    manifest = json.loads((root / "manifest.json").read_text(encoding="utf-8"))
    cases = manifest["cases"]
    if manifest["dispatchApproved"] or not 0 < len(cases) <= 8:
        raise ValueError("The frozen candidate manifest must remain unapproved and contain at most eight crops")

    for case in cases:
        path = (root / case["crop"]).resolve()
        if not path.is_relative_to(root / "crops"):
            raise ValueError("Crop escaped the fixture directory")
        data = path.read_bytes()
        if len(data) > 900000 or hashlib.sha256(data).hexdigest() != case["sha256"]:
            raise ValueError(f"Crop size or hash mismatch for {case['id']}")
        with Image.open(path) as image:
            if (image.format != "JPEG" or max(image.size) > 1024 or image.getexif()
                    or any(key in image.info for key in ("xmp", "icc_profile", "comment"))):
                raise ValueError(f"Unexpected format, dimensions or metadata for {case['id']}")
            image.verify()

    with options.worksheet.open("x", encoding="utf-8-sig", newline="") as output:
        writer = csv.writer(output)
        writer.writerow(["case", "crop_sha256", "pipeline", "field", "expected", "actual",
                         "input_tokens", "output_tokens", "latency_ms", "request_count", "error"])
        for case in cases:
            for pipeline in ("quick_scan", "quick_scan_memory", "hybrid"):
                for field, expected in case["expected"].items():
                    writer.writerow([case["id"], case["sha256"], pipeline, field,
                                     json.dumps(expected, ensure_ascii=False), "", "", "", "", 0, ""])
    print(f"Validated {len(cases)} frozen QA candidates. Provider requests: 0.")


if __name__ == "__main__":
    main()
