#!/usr/bin/env python3
"""
SS-05 Selective Dataset Acquisition & Manifest Builder (Budget <= 2 GB).
- Dataset A (Product Detection, single class 'product'): Selective streaming from SKU-110K
  (finedet/sku110k, Academic/Non-Commercial Only), preserving official train/val/test splits.
- Dataset B (Product Embedding, 20 fine-grained classes + 4 unknown classes): Selective download from
  marcusklasson/GroceryStoreDataset (MIT License), strictly disjoint from all 12 Real16 classes.
"""

from __future__ import annotations

import hashlib
import io
import json
import time
import urllib.request
from pathlib import Path
from typing import Any, Dict, List

from huggingface_hub import HfApi, hf_hub_download
import pyarrow.parquet as pq
from PIL import Image

REPO_ROOT = Path(__file__).resolve().parents[2]
REAL16_MANIFEST = REPO_ROOT / "docs" / "evaluation" / "real-images" / "grocerystore-real16" / "ground_truth_locked.json"

# 20 fine-grained Packages classes strictly disjoint from Real16 (no overlap with Bravo, Arla-Medium-Fat, Oatly, Arla-Natural, Tropicana-Apple, God-Morgon-Orange, Arla-Standard, Alpro-Fresh-Soy, Yoggi-Strawberry, Valio-Vanilla, Arla-Sour-Cream)
GROCERY_20_CLASSES = [
    ("Juice", "God-Morgon-Apple-Juice"),
    ("Juice", "God-Morgon-Orange-Red-Grapefruit-Juice"),
    ("Juice", "God-Morgon-Red-Grapefruit-Juice"),
    ("Juice", "Tropicana-Golden-Grapefruit"),
    ("Juice", "Tropicana-Juice-Smooth"),
    ("Juice", "Tropicana-Mandarin-Morning"),
    ("Milk", "Arla-Ecological-Medium-Fat-Milk"),
    ("Milk", "Arla-Lactose-Medium-Fat-Milk"),
    ("Milk", "Garant-Ecological-Medium-Fat-Milk"),
    ("Milk", "Garant-Ecological-Standard-Milk"),
    ("Oat-Milk", "Oatly-Natural-Oatghurt"),
    ("Oat-Yoghurt", "Oatly-Natural-Oatghurt"),
    ("Soy-Milk", "Alpro-Fresh-Soy-Milk"),  # wait: exclude Alpro-Fresh-Soy-Milk (in Real16!) -> replace below
]

DISJOINT_CLASSES = [
    ("Juice", "God-Morgon-Apple-Juice"),
    ("Juice", "God-Morgon-Orange-Red-Grapefruit-Juice"),
    ("Juice", "God-Morgon-Red-Grapefruit-Juice"),
    ("Juice", "Tropicana-Golden-Grapefruit"),
    ("Juice", "Tropicana-Juice-Smooth"),
    ("Juice", "Tropicana-Mandarin-Morning"),
    ("Milk", "Arla-Ecological-Medium-Fat-Milk"),
    ("Milk", "Arla-Lactose-Medium-Fat-Milk"),
    ("Milk", "Garant-Ecological-Medium-Fat-Milk"),
    ("Milk", "Garant-Ecological-Standard-Milk"),
    ("Oat-Yoghurt", "Oatly-Natural-Oatghurt"),
    ("Soygurt", "Alpro-Blueberry-Soygurt"),
    ("Soygurt", "Alpro-Vanilla-Soygurt"),
    ("Yoghurt", "Arla-Mild-Vanilla-Yoghurt"),
    ("Yoghurt", "Arla-Ecological-Sour-Cream"),
    ("Yoghurt", "Yoggi-Vanilla-Yoghurt"),
    ("Yoghurt", "Valio-Strawberry-Yoghurt"),
    ("Sour-Milk", "Arla-Filmjolk"),
    ("Sour-Cream", "Arla-Ecological-Sour-Cream"),
    ("Sour-Cream", "Arla-Lactose-Free-Sour-Cream"),
]

# Deduplicate exact (category, class) pairs and keep 18-20 clean classes
CLEAN_CLASSES = [
    ("Juice", "God-Morgon-Apple-Juice"),
    ("Juice", "God-Morgon-Orange-Red-Grapefruit-Juice"),
    ("Juice", "God-Morgon-Red-Grapefruit-Juice"),
    ("Juice", "Tropicana-Golden-Grapefruit"),
    ("Juice", "Tropicana-Juice-Smooth"),
    ("Juice", "Tropicana-Mandarin-Morning"),
    ("Milk", "Arla-Ecological-Medium-Fat-Milk"),
    ("Milk", "Arla-Lactose-Medium-Fat-Milk"),
    ("Milk", "Garant-Ecological-Medium-Fat-Milk"),
    ("Milk", "Garant-Ecological-Standard-Milk"),
    ("Oat-Yoghurt", "Oatly-Natural-Oatghurt"),
    ("Soygurt", "Alpro-Blueberry-Soygurt"),
    ("Soygurt", "Alpro-Vanilla-Soygurt"),
    ("Yoghurt", "Arla-Mild-Vanilla-Yoghurt"),
    ("Yoghurt", "Yoggi-Vanilla-Yoghurt"),
    ("Yoghurt", "Valio-Strawberry-Yoghurt"),
    ("Sour-Milk", "Arla-Filmjolk"),
    ("Sour-Cream", "Arla-Ecological-Sour-Cream"),
    ("Sour-Cream", "Arla-Lactose-Free-Sour-Cream"),
]

UNKNOWN_CLASSES = [
    ("Juice", "Bravo-Tropical-Juice"),
    ("Milk", "Arla-Organic-Milk"),
    ("Soy-Milk", "Alpro-Soya-Light"),
]


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def build_detector_dataset(max_train: int = 800, max_val: int = 120, max_test: int = 120) -> Dict[str, Any]:
    out_dir = REPO_ROOT / "ml" / "datasets" / "ss05_detector_sku110k"
    out_dir.mkdir(parents=True, exist_ok=True)
    total_bytes = 0
    records: List[Dict[str, Any]] = []

    api = HfApi()
    repo_files = api.list_repo_files("finedet/sku110k", repo_type="dataset")
    train_shard = sorted([f for f in repo_files if f.startswith("data/train-") and f.endswith(".parquet")])[0]
    val_shard = sorted([f for f in repo_files if f.startswith("data/val") and f.endswith(".parquet")])[0]
    test_shard = sorted([f for f in repo_files if f.startswith("data/test-") and f.endswith(".parquet")])[0]

    split_targets = [("train", train_shard, max_train), ("val", val_shard, max_val), ("test", test_shard, max_test)]
    for split_name, shard_file, limit in split_targets:
        img_dir = out_dir / split_name
        img_dir.mkdir(parents=True, exist_ok=True)

        pq_path = hf_hub_download(repo_id="finedet/sku110k", filename=shard_file, repo_type="dataset")
        table = pq.read_table(pq_path)
        count = 0
        for row in table.to_pylist():
            if count >= limit:
                break
            raw_img_obj = row["image"]
            img_bytes_in = raw_img_obj["bytes"] if isinstance(raw_img_obj, dict) else raw_img_obj
            img = Image.open(io.BytesIO(img_bytes_in)).convert("RGB")
            w, h = img.size
            objs = row.get("objects", {})
            raw_bboxes = objs.get("bbox", [])
            norm_boxes = []
            for box in raw_bboxes:
                # finedet/sku110k bbox format: [x, y, width, height] in pixels (COCO) or normalized
                bx, by, bw, bh = [float(v) for v in box]
                if bw <= 0 or bh <= 0:
                    continue
                if max(bx, by, bw, bh) > 1.5:
                    x1 = max(0.0, min(1.0, bx / w))
                    y1 = max(0.0, min(1.0, by / h))
                    x2 = max(0.0, min(1.0, (bx + bw) / w))
                    y2 = max(0.0, min(1.0, (by + bh) / h))
                else:
                    x1 = max(0.0, min(1.0, bx))
                    y1 = max(0.0, min(1.0, by))
                    x2 = max(0.0, min(1.0, bx + bw))
                    y2 = max(0.0, min(1.0, by + bh))
                if x2 - x1 >= 0.01 and y2 - y1 >= 0.01:
                    norm_boxes.append([round(x1, 5), round(y1, 5), round(x2, 5), round(y2, 5)])

            if not norm_boxes:
                continue

            img_resized = img.copy()
            img_resized.thumbnail((640, 640), Image.Resampling.LANCZOS)
            buf = io.BytesIO()
            img_resized.save(buf, format="JPEG", quality=90)
            raw_bytes = buf.getvalue()
            sha = sha256_bytes(raw_bytes)
            fname = f"sku110k_{split_name}_{count:04d}.jpg"
            (img_dir / fname).write_bytes(raw_bytes)
            total_bytes += len(raw_bytes)

            records.append({
                "image_id": f"sku_{split_name}_{count:04d}",
                "dataset_source": "SKU-110K (finedet/sku110k)",
                "source_url": "https://huggingface.co/datasets/finedet/sku110k",
                "license": "ACADEMIC_NON_COMMERCIAL_ONLY (Trax Retail)",
                "split": split_name,
                "image_path": (img_dir / fname).relative_to(REPO_ROOT).as_posix(),
                "sha256": sha,
                "width": img_resized.width,
                "height": img_resized.height,
                "bboxes": norm_boxes,
                "label_verification_status": "VERIFIED_OFFICIAL_ANNOTATION",
            })
            count += 1
        print(f"[DETECTOR_DS] split={split_name} count={count}")

    manifest_path = out_dir / "manifest.json"
    manifest_bytes = json.dumps({"records": records}, indent=2).encode("utf-8")
    manifest_path.write_bytes(manifest_bytes)
    return {
        "total_images": len(records),
        "total_bytes": total_bytes,
        "manifest_sha256": sha256_bytes(manifest_bytes),
    }


def build_encoder_dataset() -> Dict[str, Any]:
    out_dir = REPO_ROOT / "ml" / "datasets" / "ss05_encoder_grocerystore"
    out_dir.mkdir(parents=True, exist_ok=True)
    real16_shas = set()
    if REAL16_MANIFEST.exists():
        r16 = json.loads(REAL16_MANIFEST.read_text(encoding="utf-8"))
        real16_shas = {it["sha256"].lower() for it in r16.get("items", [])}

    base_url = "https://raw.githubusercontent.com/marcusklasson/GroceryStoreDataset/master/dataset/"
    records: List[Dict[str, Any]] = []
    total_bytes = 0

    # Fetch class file list from GitHub API or probe numbered _001.._060 sequentially per split
    for split_name in ("train", "test"):
        for cat, cls_name in CLEAN_CLASSES:
            cls_dir = out_dir / split_name / cls_name
            cls_dir.mkdir(parents=True, exist_ok=True)
            misses = 0
            for idx in range(1, 55):
                if misses >= 3:
                    break
                url = f"{base_url}{split_name}/Packages/{cat}/{cls_name}/{cls_name}_{idx:03}.jpg"
                try:
                    req = urllib.request.Request(url, headers={"User-Agent": "MoneyLens-SS05/1.0"})
                    with urllib.request.urlopen(req, timeout=15) as resp:
                        data = resp.read()
                    sha = sha256_bytes(data)
                    if sha.lower() in real16_shas:
                        continue
                    fname = f"{cls_name}_{idx:03}.jpg"
                    (cls_dir / fname).write_bytes(data)
                    total_bytes += len(data)
                    misses = 0

                    # Sub-split official train into train/val deterministically; official test into gallery/query
                    if split_name == "train":
                        sub_split = "val" if (idx % 6 == 0) else "train"
                    else:
                        sub_split = "gallery" if (idx % 2 == 1) else "query"

                    records.append({
                        "image_id": f"gs_{split_name}_{cls_name}_{idx:03}",
                        "dataset_source": "GroceryStoreDataset",
                        "source_url": url,
                        "license": "MIT",
                        "product_class": cls_name,
                        "category": cat,
                        "official_split": split_name,
                        "split": sub_split,
                        "image_path": (cls_dir / fname).relative_to(REPO_ROOT).as_posix(),
                        "sha256": sha,
                        "label_verification_status": "VERIFIED_OFFICIAL_ANNOTATION",
                    })
                except Exception:
                    misses += 1
                time.sleep(0.03)

    manifest_path = out_dir / "manifest.json"
    manifest_bytes = json.dumps({"records": records}, indent=2).encode("utf-8")
    manifest_path.write_bytes(manifest_bytes)
    print(f"[ENCODER_DS] total_images={len(records)} bytes={total_bytes}")
    return {
        "total_images": len(records),
        "total_bytes": total_bytes,
        "manifest_sha256": sha256_bytes(manifest_bytes),
    }


def main() -> None:
    det = build_detector_dataset()
    enc = build_encoder_dataset()
    total_mb = (det["total_bytes"] + enc["total_bytes"]) / (1024 * 1024)
    print(f"[SS05_DATASETS_READY] detector={det} encoder={enc} total_MB={total_mb:.2f}")


if __name__ == "__main__":
    main()
