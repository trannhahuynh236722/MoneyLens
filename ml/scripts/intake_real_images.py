#!/usr/bin/env python3
"""
Automated Real-Image Intake & Ground-Truth Manifest Builder (MoneyLens SS-03 V2.3).
- Detects new images in docs/evaluation/real-images/incoming/
- Validates format & decodability, reads EXIF orientation, strips ALL metadata
- Preserves originals in docs/evaluation/real-images/originals/
- Generates opaque normalized JPEGs (no product name in filename) & thumbnails
- Detects duplicates via SHA-256
- Never auto-approves cloud upload and never treats OCR/Gemini output as ground truth.
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import shutil
from pathlib import Path
from typing import Dict, List

from PIL import Image, ImageOps, UnidentifiedImageError

SUPPORTED_FORMATS = {"JPEG", "PNG", "WEBP"}
MAX_EDGE_PX = 1600
THUMB_SIZE = (320, 320)

CSV_FIELDS = [
    "image_id",
    "original_filename",
    "original_sha256",
    "normalized_sha256",
    "normalized_path",
    "thumbnail_path",
    "width",
    "height",
    "original_format",
    "exif_orientation",
    "source_provenance",
    "group",
    "product_identity",
    "product_name",
    "brand",
    "variant",
    "package_size",
    "package_unit",
    "barcode",
    "category",
    "image_difficulty",
    "label_status",
    "privacy_approved",
]


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def load_existing_csv(csv_path: Path) -> Dict[str, Dict[str, str]]:
    if not csv_path.exists():
        return {}
    rows: Dict[str, Dict[str, str]] = {}
    with csv_path.open("r", encoding="utf-8-sig", newline="") as f:
        for row in csv.DictReader(f):
            key = row.get("original_sha256") or row.get("image_id")
            if key:
                rows[key] = row
    return rows


def write_csv(csv_path: Path, rows: List[Dict[str, str]]) -> None:
    csv_path.parent.mkdir(parents=True, exist_ok=True)
    with csv_path.open("w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=CSV_FIELDS)
        writer.writeheader()
        writer.writerows(rows)


def intake_incoming(root: Path) -> Dict[str, int]:
    base = root / "docs" / "evaluation" / "real-images"
    incoming_dir = base / "incoming"
    originals_dir = base / "originals"
    normalized_dir = base / "normalized"
    thumbs_dir = base / "thumbnails"
    labels_csv = base / "labels-draft.csv"

    for d in (incoming_dir, originals_dir, normalized_dir, thumbs_dir):
        d.mkdir(parents=True, exist_ok=True)

    existing_by_orig_sha = load_existing_csv(labels_csv)
    seen_norm_shas = {
        r["normalized_sha256"]: r["image_id"]
        for r in existing_by_orig_sha.values()
        if r.get("normalized_sha256")
    }

    stats = {"scanned": 0, "ingested": 0, "duplicates": 0, "invalid": 0}

    for src in sorted(incoming_dir.iterdir()):
        if not src.is_file() or src.name.startswith("."):
            continue
        stats["scanned"] += 1
        orig_sha = sha256_file(src)
        if orig_sha in existing_by_orig_sha:
            stats["duplicates"] += 1
            continue

        try:
            with Image.open(src) as probe:
                probe.verify()
            with Image.open(src) as img:
                fmt = (img.format or "").upper()
                if fmt not in SUPPORTED_FORMATS:
                    print(f"[SKIP] Unsupported format {fmt}: {src.name}")
                    stats["invalid"] += 1
                    continue
                exif = img.getexif()
                orientation = str(exif.get(274, 1)) if exif else "1"
                transposed = ImageOps.exif_transpose(img).convert("RGB")
        except (UnidentifiedImageError, OSError, ValueError) as exc:
            print(f"[SKIP] Unreadable image {src.name}: {exc}")
            stats["invalid"] += 1
            continue

        image_id = f"img_{orig_sha[:12]}"
        orig_copy = originals_dir / f"{image_id}{src.suffix.lower()}"
        if not orig_copy.exists():
            shutil.copy2(src, orig_copy)

        if max(transposed.size) > MAX_EDGE_PX:
            transposed.thumbnail((MAX_EDGE_PX, MAX_EDGE_PX), Image.Resampling.LANCZOS)

        norm_path = normalized_dir / f"{image_id}.jpg"
        # Save clean JPEG without EXIF/ICC/XMP metadata
        clean_img = Image.new("RGB", transposed.size)
        clean_img.paste(transposed)
        clean_img.save(norm_path, format="JPEG", quality=92, optimize=True)
        norm_sha = sha256_file(norm_path)

        if norm_sha in seen_norm_shas:
            print(f"[DUP] Normalized pixel duplicate of {seen_norm_shas[norm_sha]}: {src.name}")
            norm_path.unlink(missing_ok=True)
            stats["duplicates"] += 1
            continue
        seen_norm_shas[norm_sha] = image_id

        thumb_path = thumbs_dir / f"{image_id}_thumb.jpg"
        thumb = clean_img.copy()
        thumb.thumbnail(THUMB_SIZE, Image.Resampling.LANCZOS)
        thumb.save(thumb_path, format="JPEG", quality=85)

        existing_by_orig_sha[orig_sha] = {
            "image_id": image_id,
            "original_filename": src.name,
            "original_sha256": orig_sha,
            "normalized_sha256": norm_sha,
            "normalized_path": norm_path.relative_to(root).as_posix(),
            "thumbnail_path": thumb_path.relative_to(root).as_posix(),
            "width": str(clean_img.width),
            "height": str(clean_img.height),
            "original_format": fmt,
            "exif_orientation": orientation,
            "source_provenance": "OWNER_PHONE_CAMERA",
            "group": "unseen_test",
            "product_identity": "",
            "product_name": "",
            "brand": "",
            "variant": "",
            "package_size": "",
            "package_unit": "",
            "barcode": "",
            "category": "",
            "image_difficulty": "medium",
            "label_status": "NEEDS_LABEL_REVIEW",
            "privacy_approved": "false",
        }
        stats["ingested"] += 1

    write_csv(labels_csv, list(existing_by_orig_sha.values()))
    return stats


def apply_verified_labels(root: Path) -> Dict[str, int]:
    base = root / "docs" / "evaluation" / "real-images"
    labels_csv = base / "labels-draft.csv"
    manifest_path = root / "docs" / "evaluation" / "ss03-v2-3-ground-truth-manifest.json"

    rows = load_existing_csv(labels_csv)
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

    group_dir_map = {
        "memory_reference": base / "memory-reference",
        "known_test": base / "known-test",
        "unseen_test": base / "unseen-test",
    }

    approved_hashes: List[str] = []
    manifest_items: List[dict] = []
    counts = {"memory_reference": 0, "known_test": 0, "unseen_test": 0, "skipped_unverified": 0}

    for row in rows.values():
        is_verified = row.get("label_status", "").strip().upper() == "VERIFIED"
        is_private_ok = row.get("privacy_approved", "").strip().lower() == "true"
        group = row.get("group", "").strip()
        if not (is_verified and is_private_ok and group in group_dir_map):
            counts["skipped_unverified"] += 1
            continue

        norm_src = root / row["normalized_path"]
        if not norm_src.exists():
            counts["skipped_unverified"] += 1
            continue

        dest = group_dir_map[group] / f"{row['image_id']}.jpg"
        shutil.copy2(norm_src, dest)
        counts[group] += 1

        if group in ("known_test", "unseen_test"):
            approved_hashes.append(row["normalized_sha256"])

        manifest_items.append({
            "imageId": row["image_id"],
            "imagePath": dest.relative_to(root).as_posix(),
            "sha256": row["normalized_sha256"],
            "sourceProvenance": row["source_provenance"],
            "productIdentity": row["product_identity"],
            "productName": row["product_name"],
            "brand": row["brand"],
            "variant": row["variant"] or None,
            "packageSize": row["package_size"] or None,
            "packageUnit": row["package_unit"] or None,
            "barcode": row["barcode"] or None,
            "category": row["category"] or None,
            "group": group.upper(),
            "imageDifficulty": row["image_difficulty"],
            "privacyApprovalStatus": "APPROVED_NO_PII",
        })

    manifest["approvedHashes"] = sorted(set(approved_hashes))
    manifest["items"] = manifest_items
    total_eval = counts["known_test"] + counts["unseen_test"]
    manifest["targetRealImageBenchmark"]["actualValidRealImages"] = total_eval
    manifest["targetRealImageBenchmark"]["missingRealImages"] = max(0, 12 - total_eval)
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return counts


def main() -> None:
    parser = argparse.ArgumentParser(description="MoneyLens SS-03 V2.3 Real Image Intake Tool")
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--apply-labels", action="store_true", help="Apply VERIFIED & privacy-approved rows to manifest")
    args = parser.parse_args()

    stats = intake_incoming(args.root)
    print(f"[INTAKE] scanned={stats['scanned']} ingested={stats['ingested']} duplicates={stats['duplicates']} invalid={stats['invalid']}")
    if args.apply_labels:
        applied = apply_verified_labels(args.root)
        print(f"[APPLY] memory_reference={applied['memory_reference']} known_test={applied['known_test']} unseen_test={applied['unseen_test']} skipped={applied['skipped_unverified']}")


if __name__ == "__main__":
    main()
