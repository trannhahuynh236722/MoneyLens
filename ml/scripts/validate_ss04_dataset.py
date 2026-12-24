#!/usr/bin/env python3
"""
SS-04 Dataset Validation, Duplicate/Leakage Check & Grouped Split Tool.
- Validates records against ml/configs/dataset_schema.json
- Detects duplicate image_sha256 entries
- Checks label consistency & class distribution
- Enforces zero leakage against SS-03 V2.3 independent benchmark manifest
- Groups train/val/test splits by (capture_session, derived_from_image_id)
"""

from __future__ import annotations

import argparse
import hashlib
import json
from collections import Counter, defaultdict
from pathlib import Path
from typing import Any, Dict, List, Set


def load_json(path: Path) -> Any:
    return json.loads(path.read_text(encoding="utf-8"))


def validate_dataset(records: List[Dict[str, Any]], schema: Dict[str, Any], ss03_hashes: Set[str]) -> Dict[str, Any]:
    required = schema["requiredFields"]
    allowed_statuses = set(schema["allowedVerificationStatuses"])
    errors: List[str] = []
    seen_shas: Dict[str, str] = {}
    class_counts: Counter = Counter()
    cohort_counts: Counter = Counter()
    leakage_hits: List[str] = []

    for idx, rec in enumerate(records):
        missing = [f for f in required if f not in rec]
        if missing:
            errors.append(f"row[{idx}] missing fields: {missing}")
            continue

        status = rec["label_verification_status"]
        if status not in allowed_statuses:
            errors.append(f"row[{idx}] invalid label_verification_status={status}")

        if rec.get("image_source") == "USER_SUBMISSION" and not rec.get("training_consent_verified"):
            errors.append(f"row[{idx}] USER_SUBMISSION missing training_consent_verified=true")

        sha = str(rec["image_sha256"]).lower()
        if sha in ss03_hashes:
            leakage_hits.append(f"row[{idx}] sha={sha} leaks SS-03 V2.3 benchmark")
        if sha in seen_shas:
            errors.append(f"row[{idx}] duplicate image_sha256={sha} (first seen at {seen_shas[sha]})")
        else:
            seen_shas[sha] = str(rec.get("image_path"))

        class_counts[rec["product_class"]] += 1
        cohort_counts[rec.get("eval_cohort", "seen_in_train")] += 1

    return {
        "totalRecords": len(records),
        "valid": len(errors) == 0 and len(leakage_hits) == 0,
        "errors": errors,
        "leakageHits": leakage_hits,
        "classDistribution": dict(class_counts),
        "cohortDistribution": dict(cohort_counts),
    }


def grouped_split(records: List[Dict[str, Any]], val_ratio: float = 0.15, test_ratio: float = 0.15) -> Dict[str, List[str]]:
    groups: Dict[str, List[Dict[str, Any]]] = defaultdict(list)
    for rec in records:
        if rec.get("label_verification_status") != "VERIFIED":
            continue
        group_key = f"{rec.get('capture_session', '')}::{rec.get('derived_from_image_id', rec.get('image_sha256', ''))}"
        groups[group_key].append(rec)

    splits: Dict[str, List[str]] = {"train": [], "val": [], "test": []}
    for gkey in sorted(groups.keys()):
        bucket_val = int(hashlib.sha256(gkey.encode("utf-8")).hexdigest()[:8], 16) / 0xFFFFFFFF
        target = "test" if bucket_val < test_ratio else ("val" if bucket_val < (test_ratio + val_ratio) else "train")
        for rec in groups[gkey]:
            splits[target].append(rec["image_path"])
    return splits


def main() -> None:
    parser = argparse.ArgumentParser(description="Validate SS-04 dataset and check leakage")
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--dataset", type=Path, default=None)
    args = parser.parse_args()

    schema = load_json(args.root / "ml" / "configs" / "dataset_schema.json")
    ss03_manifest = load_json(args.root / "docs" / "evaluation" / "ss03-v2-3-ground-truth-manifest.json")
    ss03_hashes = {str(h).lower() for h in ss03_manifest.get("approvedHashes", [])}
    for item in ss03_manifest.get("items", []):
        if item.get("sha256"):
            ss03_hashes.add(str(item["sha256"]).lower())

    ds_path = args.dataset or (args.root / "ml" / "datasets" / "dataset_manifest.json")
    if not ds_path.exists():
        print(f"[SS04_VALIDATE] No dataset manifest found at {ds_path} (0 records). Schema and leakage guard ready.")
        return

    records = load_json(ds_path)
    report = validate_dataset(records, schema, ss03_hashes)
    splits = grouped_split(records)
    print(json.dumps({"validation": report, "groupedSplitCounts": {k: len(v) for k, v in splits.items()}}, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
