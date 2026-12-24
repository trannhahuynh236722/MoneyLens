"""Download 16 visually selected original grocery photos; no synthetic edits."""
from pathlib import Path
import csv
import hashlib
import time
import urllib.request
import zipfile

BASE = "https://raw.githubusercontent.com/marcusklasson/GroceryStoreDataset/master/dataset/"

# group, product id, split, category, class, image number, view note
ROWS = [
    ("reference", "PM01", "train", "Juice", "Bravo-Apple-Juice", 1, "tilted front"),
    ("reference", "PM02", "train", "Milk", "Arla-Medium-Fat-Milk", 1, "side and rear"),
    ("reference", "PM03", "train", "Oat-Milk", "Oatly-Oat-Milk", 1, "side text"),
    ("reference", "PM04", "train", "Yoghurt", "Arla-Natural-Yoghurt", 1, "front-oblique"),
    ("memory_test", "PM01", "test", "Juice", "Bravo-Apple-Juice", 5, "front"),
    ("memory_test", "PM02", "test", "Milk", "Arla-Medium-Fat-Milk", 5, "front-oblique"),
    ("memory_test", "PM03", "test", "Oat-Milk", "Oatly-Oat-Milk", 5, "front-oblique"),
    ("memory_test", "PM04", "test", "Yoghurt", "Arla-Natural-Yoghurt", 10, "top and side"),
    ("unseen_to_product_memory", "NEW01", "test", "Juice", "Bravo-Orange-Juice", 1, "tilted"),
    ("unseen_to_product_memory", "NEW02", "test", "Juice", "Tropicana-Apple-Juice", 1, "front"),
    ("unseen_to_product_memory", "NEW03", "test", "Juice", "God-Morgon-Orange-Juice", 1, "front"),
    ("unseen_to_product_memory", "NEW04", "test", "Milk", "Arla-Standard-Milk", 1, "tilted front"),
    ("unseen_to_product_memory", "NEW05", "test", "Soy-Milk", "Alpro-Fresh-Soy-Milk", 1, "front"),
    ("unseen_to_product_memory", "NEW06", "test", "Yoghurt", "Yoggi-Strawberry-Yoghurt", 1, "tilted front"),
    ("unseen_to_product_memory", "NEW07", "test", "Yoghurt", "Valio-Vanilla-Yoghurt", 1, "low light"),
    ("unseen_to_product_memory", "NEW08", "test", "Sour-Cream", "Arla-Sour-Cream", 1, "top and front"),
]


def main() -> None:
    repo_root = Path(__file__).resolve().parents[2]
    out_base = repo_root / "docs" / "evaluation" / "real-images" / "grocerystore-real16"
    out_base.mkdir(parents=True, exist_ok=True)
    root = out_base / "MoneyLens_Real16_Grocery"
    root.mkdir(exist_ok=True)

    manifest = []
    hashes = set()
    failures = []
    files = []

    for group, pid, split, category, name, num, note in ROWS:
        url = f"{BASE}{split}/Packages/{category}/{name}/{name}_{num:03}.jpg"
        rel = Path(group) / f"{pid}_{name}.jpg"
        path = root / rel
        path.parent.mkdir(exist_ok=True)
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "MoneyLens-academic-test/1.0"})
            with urllib.request.urlopen(req, timeout=25) as response:
                data = response.read()
            if not data.startswith(b"\xff\xd8") or not data.endswith(b"\xff\xd9"):
                raise ValueError("Not a complete JPEG")
            sha = hashlib.sha256(data).hexdigest()
            if sha in hashes:
                raise ValueError("Duplicate file")
            hashes.add(sha)
            path.write_bytes(data)
            files.append(path)
            manifest.append([group, pid, name, split, note, rel.as_posix(), sha, url])
            print("OK", rel, sha)
        except Exception as e:
            failures.append((url, str(e)))
            print("FAILED", rel, e)
        time.sleep(0.2)

    with (root / "manifest.csv").open("w", newline="", encoding="utf-8-sig") as f:
        w = csv.writer(f)
        w.writerow(["group", "product_id", "product_class", "source_split", "view_note", "file", "sha256", "source_url"])
        w.writerows(manifest)

    (root / "README.txt").write_text(
        "Source: https://github.com/marcusklasson/GroceryStoreDataset\n"
        "License: MIT License (https://github.com/marcusklasson/GroceryStoreDataset/blob/master/LICENSE)\n"
        "Citation: Marcus Klasson, Cheng Zhang, Hedvig Kjellstrom, "
        "\"A Hierarchical Grocery Store Image Dataset with Visual and Semantic Labels\", WACV 2019.\n"
        "Original smartphone photos, no synthetic edits. Swedish grocery products, supplementary benchmark only "
        "(NOT a Vietnamese SKU validation set; NOT for SS-05 training).\n"
        "Group 'unseen_to_product_memory' denotes products not seeded in Product Memory, NOT ML unseen classes.\n"
        "Pair splits: 'reference' from official train split; 'memory_test' from official test split.\n",
        encoding="utf-8",
    )

    if failures:
        print(f"{len(manifest)}/16 downloaded; ZIP not created. Fix errors and rerun.")
        raise SystemExit(1)

    zip_path = out_base / "MoneyLens_Real16_Grocery.zip"
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as z:
        for p in files + [root / "manifest.csv", root / "README.txt"]:
            z.write(p, Path(root.name) / p.relative_to(root))
    print("16/16 complete:", zip_path.resolve())


if __name__ == "__main__":
    main()
