import csv
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont


def main() -> None:
    repo = Path(__file__).resolve().parents[2]
    root = repo / "docs" / "evaluation" / "real-images" / "grocerystore-real16" / "MoneyLens_Real16_Grocery"
    out_path = repo / "docs" / "evaluation" / "real-images" / "grocerystore-real16" / "contact_sheet_real16.png"

    with (root / "manifest.csv").open("r", encoding="utf-8-sig") as f:
        rows = list(csv.DictReader(f))

    cols, r_cnt = 4, 4
    cell_w, cell_h = 440, 450
    sheet = Image.new("RGB", (cols * cell_w, r_cnt * cell_h), (248, 250, 252))
    draw = ImageDraw.Draw(sheet)
    try:
        font_b = ImageFont.truetype("C:/Windows/Fonts/arialbd.ttf", 16)
        font_r = ImageFont.truetype("C:/Windows/Fonts/arial.ttf", 14)
    except Exception:
        font_b = font_r = ImageFont.load_default()

    for idx, row in enumerate(rows):
        c, r = idx % cols, idx // cols
        x0, y0 = c * cell_w, r * cell_h
        draw.rectangle(
            [x0 + 6, y0 + 6, x0 + cell_w - 6, y0 + cell_h - 6],
            outline=(203, 213, 225),
            fill=(255, 255, 255),
            width=2,
        )
        img_path = root / row["file"]
        with Image.open(img_path) as im:
            im_rgb = im.convert("RGB")
            im_rgb.thumbnail((cell_w - 28, 300), Image.Resampling.LANCZOS)
            px = x0 + (cell_w - im_rgb.width) // 2
            py = y0 + 16 + (300 - im_rgb.height) // 2
            sheet.paste(im_rgb, (px, py))

        grp = row["group"]
        grp_short = "REF" if grp == "reference" else ("MEM_TEST" if grp == "memory_test" else "UNSEEN_MEM")
        pid = row["product_id"]
        split = row["source_split"]
        pclass = row["product_class"]
        vnote = row["view_note"]
        sha_short = row["sha256"][:14]

        draw.text((x0 + 14, y0 + 328), f"#{idx + 1} {pid} [{grp_short}] ({split})", fill=(15, 23, 42), font=font_b)
        draw.text((x0 + 14, y0 + 354), f"Class: {pclass}", fill=(30, 41, 59), font=font_r)
        draw.text((x0 + 14, y0 + 378), f"View: {vnote}", fill=(71, 85, 105), font=font_r)
        draw.text((x0 + 14, y0 + 402), f"SHA: {sha_short}...", fill=(100, 116, 139), font=font_r)

    sheet.save(out_path, format="PNG", optimize=True)
    print("SAVED:", out_path.resolve(), sheet.size)


if __name__ == "__main__":
    main()
