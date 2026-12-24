#!/usr/bin/env python3
"""
SS-05A: Sparse Product Benchmark & Targeted Detector V2 Training (Apache 2.0).

1. Builds a clean sparse evaluation benchmark (60 scenes: 1..10 items + 10 negative scenes)
   from GroceryStoreDataset official_split=='test' ONLY (no train or Real16 overlap).
   Clearly labeled SYNTHETIC_COMPOSITION_FROM_MIT_GROCERYSTORE.
2. Evaluates Detector V1 on sparse eval and SKU-110K test.
3. Trains Detector V2 (keeping V1 untouched) on mixed sparse scenes (from official_split=='train')
   + SKU-110K train subset with focal + L1 + GIoU loss.
4. Evaluates Detector V2 vs V1, exports TFLite, writes model_card.json and comparison report.
"""

from __future__ import annotations

import hashlib
import json
import random
import time
from pathlib import Path
from typing import Dict, List, Tuple

import numpy as np
import tensorflow as tf
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter

SEED = 2026
random.seed(SEED)
np.random.seed(SEED)
tf.random.set_seed(SEED)

REPO_ROOT = Path(__file__).resolve().parents[2]
ENC_MANIFEST = REPO_ROOT / "ml" / "datasets" / "ss05_encoder_grocerystore" / "manifest.json"
SKU_MANIFEST = REPO_ROOT / "ml" / "datasets" / "ss05_detector_sku110k" / "manifest.json"
REAL16_DIR = REPO_ROOT / "docs" / "evaluation" / "real-images" / "grocerystore-real16"

SPARSE_EVAL_DIR = REPO_ROOT / "ml" / "datasets" / "ss05a_sparse_eval"
V1_TFLITE = REPO_ROOT / "ml" / "models" / "product-detector-v1" / "moneylens_product_detector_v1.tflite"
V2_DIR = REPO_ROOT / "ml" / "models" / "product-detector-v2"
EVAL_OUT = REPO_ROOT / "ml" / "evaluation" / "ss05a_detector_v1_vs_v2.json"

IMG_SIZE = 320
GRID = 20


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def make_background(rng: random.Random, np_rng: np.random.Generator, size: int = IMG_SIZE) -> Image.Image:
    base_colors = [
        (245, 240, 232),  # cream tabletop
        (230, 224, 214),  # warm stone
        (210, 195, 175),  # light wood
        (165, 138, 108),  # medium wood
        (225, 230, 235),  # cool counter
        (242, 242, 242),  # white counter
        (190, 195, 200),  # slate
    ]
    c1 = np.array(rng.choice(base_colors), dtype=np.float32)
    c2 = np.clip(c1 + np_rng.uniform(-25, 25, size=3), 40, 250)
    grad_y = np.linspace(0.0, 1.0, size, dtype=np.float32)[:, None, None]
    arr = c1 * (1.0 - grad_y) + c2 * grad_y
    noise = np_rng.normal(0.0, rng.uniform(2.0, 7.0), size=(size, size, 3)).astype(np.float32)
    arr = np.clip(arr + noise, 0, 255).astype(np.uint8)
    img = Image.fromarray(arr, mode="RGB")
    draw = ImageDraw.Draw(img)
    # Add subtle tabletop lines or distractors (helpful for negative scenes)
    if rng.random() < 0.6:
        for _ in range(rng.randint(2, 6)):
            y = rng.randint(0, size - 1)
            col = tuple(int(np.clip(c1[k] + rng.randint(-18, 18), 20, 245)) for k in range(3))
            draw.line([(0, y), (size, y + rng.randint(-8, 8))], fill=col, width=rng.randint(1, 3))
    if rng.random() < 0.35:
        # Receipt/paper-like rectangle distractor on background
        rx1, ry1 = rng.randint(10, size // 2), rng.randint(10, size // 2)
        rx2, ry2 = min(size - 5, rx1 + rng.randint(40, 110)), min(size - 5, ry1 + rng.randint(60, 140))
        draw.rectangle([rx1, ry1, rx2, ry2], fill=(248, 248, 246), outline=(210, 210, 210))
        for ly in range(ry1 + 8, ry2 - 6, 8):
            draw.line([(rx1 + 6, ly), (rx2 - rng.randint(8, 24), ly)], fill=(150, 150, 155), width=1)
    return img


def compose_scene(
    crops: List[Path],
    num_items: int,
    rng: random.Random,
    np_rng: np.random.Generator,
    is_train: bool = False,
) -> Tuple[Image.Image, List[List[float]]]:
    canvas = make_background(rng, np_rng, IMG_SIZE)
    boxes: List[List[float]] = []
    if num_items == 0:
        return canvas, boxes

    placed: List[Tuple[float, float, float, float]] = []
    if num_items == 1:
        scale_range = (0.30, 0.68)
    elif num_items <= 3:
        scale_range = (0.22, 0.44)
    elif num_items <= 6:
        scale_range = (0.16, 0.32)
    else:
        scale_range = (0.13, 0.24)

    for _ in range(num_items):
        crop_path = rng.choice(crops)
        with Image.open(crop_path) as im:
            im = im.convert("RGB")
            if is_train and rng.random() < 0.5:
                im = ImageEnhance.Brightness(im).enhance(rng.uniform(0.85, 1.15))
                im = ImageEnhance.Contrast(im).enhance(rng.uniform(0.88, 1.12))
            aspect = im.width / max(1, im.height)
            target_h = int(IMG_SIZE * rng.uniform(*scale_range))
            target_w = int(np.clip(target_h * aspect, 28, int(IMG_SIZE * 0.72)))
            target_h = int(np.clip(target_h, 28, int(IMG_SIZE * 0.72)))
            im = im.resize((target_w, target_h), Image.Resampling.BILINEAR)

        best_pos = None
        best_iou = 999.0
        for _attempt in range(25):
            x1 = rng.randint(6, max(7, IMG_SIZE - target_w - 6))
            y1 = rng.randint(6, max(7, IMG_SIZE - target_h - 6))
            x2 = x1 + target_w
            y2 = y1 + target_h
            cand = (x1 / IMG_SIZE, y1 / IMG_SIZE, x2 / IMG_SIZE, y2 / IMG_SIZE)
            max_ov = 0.0
            for pb in placed:
                ix1, iy1 = max(cand[0], pb[0]), max(cand[1], pb[1])
                ix2, iy2 = min(cand[2], pb[2]), min(cand[3], pb[3])
                inter = max(0.0, ix2 - ix1) * max(0.0, iy2 - iy1)
                area_c = (cand[2] - cand[0]) * (cand[3] - cand[1])
                area_p = (pb[2] - pb[0]) * (pb[3] - pb[1])
                iou = inter / max(1e-6, area_c + area_p - inter)
                max_ov = max(max_ov, iou)
            if max_ov < best_iou:
                best_iou = max_ov
                best_pos = (x1, y1, x2, y2, cand)
            if max_ov < 0.08:
                break

        if best_pos is not None:
            x1, y1, x2, y2, cand = best_pos
            canvas.paste(im, (x1, y1))
            placed.append(cand)
            boxes.append([round(cand[0], 5), round(cand[1], 5), round(cand[2], 5), round(cand[3], 5)])

    if is_train and rng.random() < 0.15:
        canvas = canvas.filter(ImageFilter.GaussianBlur(radius=0.7))
    return canvas, boxes


def encode_targets(bboxes: List[List[float]]) -> np.ndarray:
    y = np.zeros((GRID, GRID, 5), dtype=np.float32)
    for x1, y1, x2, y2 in bboxes:
        cx = 0.5 * (x1 + x2)
        cy = 0.5 * (y1 + y2)
        bw = max(0.02, min(1.0, x2 - x1))
        bh = max(0.02, min(1.0, y2 - y1))
        gx = min(GRID - 1, max(0, int(cx * GRID)))
        gy = min(GRID - 1, max(0, int(cy * GRID)))
        tx = cx * GRID - gx
        ty = cy * GRID - gy
        if y[gy, gx, 0] == 0.0 or (bw * bh) > (y[gy, gx, 3] * y[gy, gx, 4]):
            y[gy, gx] = [1.0, tx, ty, bw, bh]
    return y


def compute_iou_matrix(pred_boxes: np.ndarray, gt_boxes: np.ndarray) -> np.ndarray:
    if len(pred_boxes) == 0 or len(gt_boxes) == 0:
        return np.zeros((len(pred_boxes), len(gt_boxes)), dtype=np.float32)
    px1, py1, px2, py2 = pred_boxes[:, 0:1], pred_boxes[:, 1:2], pred_boxes[:, 2:3], pred_boxes[:, 3:4]
    gx1, gy1, gx2, gy2 = gt_boxes[None, :, 0], gt_boxes[None, :, 1], gt_boxes[None, :, 2], gt_boxes[None, :, 3]
    ix1 = np.maximum(px1, gx1)
    iy1 = np.maximum(py1, gy1)
    ix2 = np.minimum(px2, gx2)
    iy2 = np.minimum(py2, gy2)
    inter = np.maximum(0.0, ix2 - ix1) * np.maximum(0.0, iy2 - iy1)
    p_area = np.maximum(0.0, px2 - px1) * np.maximum(0.0, py2 - py1)
    g_area = np.maximum(0.0, gx2 - gx1) * np.maximum(0.0, gy2 - gy1)
    return inter / np.maximum(1e-6, p_area + g_area - inter)


def nms(boxes: np.ndarray, scores: np.ndarray, iou_thresh: float = 0.45, max_det: int = 30) -> List[int]:
    order = np.argsort(-scores)
    keep: List[int] = []
    while len(order) > 0 and len(keep) < max_det:
        i = int(order[0])
        keep.append(i)
        if len(order) == 1:
            break
        rest = order[1:]
        ious = compute_iou_matrix(boxes[i : i + 1], boxes[rest])[0]
        order = rest[ious < iou_thresh]
    return keep


def decode_grid(grid_out: np.ndarray, score_thresh: float = 0.30) -> Tuple[np.ndarray, np.ndarray]:
    # grid_out: [GRID, GRID, 5]
    obj_prob = 1.0 / (1.0 + np.exp(-np.clip(grid_out[..., 0], -20, 20)))
    sig_box = 1.0 / (1.0 + np.exp(-np.clip(grid_out[..., 1:5], -20, 20)))
    gy, gx = np.meshgrid(np.arange(GRID), np.arange(GRID), indexing="ij")
    mask = obj_prob >= score_thresh
    if not np.any(mask):
        return np.zeros((0, 4), dtype=np.float32), np.zeros((0,), dtype=np.float32)
    scores = obj_prob[mask]
    tx = sig_box[mask, 0]
    ty = sig_box[mask, 1]
    bw = sig_box[mask, 2]
    bh = sig_box[mask, 3]
    cx = (gx[mask] + tx) / GRID
    cy = (gy[mask] + ty) / GRID
    x1 = np.clip(cx - 0.5 * bw, 0.0, 1.0)
    y1 = np.clip(cy - 0.5 * bh, 0.0, 1.0)
    x2 = np.clip(cx + 0.5 * bw, 0.0, 1.0)
    y2 = np.clip(cy + 0.5 * bh, 0.0, 1.0)
    boxes = np.stack([x1, y1, x2, y2], axis=-1).astype(np.float32)
    keep = nms(boxes, scores, iou_thresh=0.45, max_det=30)
    return boxes[keep], scores[keep]


def evaluate_tflite(tflite_path: Path, scenes: List[Tuple[np.ndarray, List[List[float]], str]], score_thresh: float = 0.30) -> Dict:
    interp = tf.lite.Interpreter(model_path=str(tflite_path))
    interp.allocate_tensors()
    in_det = interp.get_input_details()[0]
    out_det = interp.get_output_details()[0]

    tp = fp = fn = 0
    neg_fp = 0
    neg_count = 0
    count_errors = []
    latencies_ms = []
    bucket_stats: Dict[str, Dict[str, int]] = {}

    for arr, gt_list, bucket in scenes:
        inp = arr[None, ...].astype(np.float32)
        t0 = time.perf_counter()
        interp.set_tensor(in_det["index"], inp)
        interp.invoke()
        out = interp.get_tensor(out_det["index"])[0]
        latencies_ms.append((time.perf_counter() - t0) * 1000.0)

        p_boxes, p_scores = decode_grid(out, score_thresh=score_thresh)
        gt_boxes = np.array(gt_list, dtype=np.float32) if gt_list else np.zeros((0, 4), dtype=np.float32)
        count_errors.append(abs(len(p_boxes) - len(gt_boxes)))

        b = bucket_stats.setdefault(bucket, {"tp": 0, "fp": 0, "fn": 0, "scenes": 0})
        b["scenes"] += 1

        if len(gt_boxes) == 0:
            neg_count += 1
            neg_fp += len(p_boxes)
            fp += len(p_boxes)
            b["fp"] += len(p_boxes)
            continue

        if len(p_boxes) == 0:
            fn += len(gt_boxes)
            b["fn"] += len(gt_boxes)
            continue

        iou_mat = compute_iou_matrix(p_boxes, gt_boxes)
        matched_gt = set()
        order = np.argsort(-p_scores)
        local_tp = 0
        for pi in order:
            best_g = int(np.argmax(iou_mat[pi]))
            if best_g not in matched_gt and iou_mat[pi, best_g] >= 0.50:
                matched_gt.add(best_g)
                local_tp += 1
        local_fp = len(p_boxes) - local_tp
        local_fn = len(gt_boxes) - local_tp
        tp += local_tp
        fp += local_fp
        fn += local_fn
        b["tp"] += local_tp
        b["fp"] += local_fp
        b["fn"] += local_fn

    prec = tp / max(1, tp + fp)
    rec = tp / max(1, tp + fn)
    f1 = 2 * prec * rec / max(1e-6, prec + rec)
    return {
        "score_threshold": score_thresh,
        "scenes": len(scenes),
        "tp": tp,
        "fp": fp,
        "fn": fn,
        "precision_iou50": round(prec, 4),
        "recall_iou50": round(rec, 4),
        "f1_iou50": round(f1, 4),
        "counting_mae": round(float(np.mean(count_errors)), 3),
        "negative_scenes": neg_count,
        "negative_false_detections": neg_fp,
        "mean_latency_ms": round(float(np.mean(latencies_ms)), 2),
        "buckets": bucket_stats,
    }


def detector_v2_loss(y_true: tf.Tensor, y_pred: tf.Tensor) -> tf.Tensor:
    obj_true = y_true[..., 0]
    obj_logit = y_pred[..., 0]
    box_true = y_true[..., 1:5]
    box_pred = tf.sigmoid(y_pred[..., 1:5])

    # Focal BCE with strong negative suppression to eliminate empty-scene false alarms
    bce = tf.nn.sigmoid_cross_entropy_with_logits(labels=obj_true, logits=obj_logit)
    p = tf.sigmoid(obj_logit)
    pt = obj_true * p + (1.0 - obj_true) * (1.0 - p)
    focal_w = tf.pow(1.0 - pt, 2.0) * (obj_true * 4.5 + (1.0 - obj_true) * 0.75)
    obj_loss = tf.reduce_mean(focal_w * bce)

    pos_mask = tf.expand_dims(obj_true, -1)
    pos_count = tf.reduce_sum(pos_mask) + 1e-5
    box_l1 = tf.reduce_sum(pos_mask * tf.abs(box_true - box_pred)) / pos_count

    # GIoU loss on decoded grid-relative boxes
    tx_t, ty_t, w_t, h_t = box_true[..., 0], box_true[..., 1], box_true[..., 2], box_true[..., 3]
    tx_p, ty_p, w_p, h_p = box_pred[..., 0], box_pred[..., 1], box_pred[..., 2], box_pred[..., 3]
    cx_t, cy_t = tx_t / GRID, ty_t / GRID
    cx_p, cy_p = tx_p / GRID, ty_p / GRID
    x1_t, y1_t, x2_t, y2_t = cx_t - 0.5 * w_t, cy_t - 0.5 * h_t, cx_t + 0.5 * w_t, cy_t + 0.5 * h_t
    x1_p, y1_p, x2_p, y2_p = cx_p - 0.5 * w_p, cy_p - 0.5 * h_p, cx_p + 0.5 * w_p, cy_p + 0.5 * h_p

    ix1, iy1 = tf.maximum(x1_t, x1_p), tf.maximum(y1_t, y1_p)
    ix2, iy2 = tf.minimum(x2_t, x2_p), tf.minimum(y2_t, y2_p)
    inter = tf.maximum(0.0, ix2 - ix1) * tf.maximum(0.0, iy2 - iy1)
    area_t = tf.maximum(1e-6, w_t * h_t)
    area_p = tf.maximum(1e-6, w_p * h_p)
    union = area_t + area_p - inter + 1e-6
    iou = inter / union

    cx1, cy1 = tf.minimum(x1_t, x1_p), tf.minimum(y1_t, y1_p)
    cx2, cy2 = tf.maximum(x2_t, x2_p), tf.maximum(y2_t, y2_p)
    c_area = tf.maximum(1e-6, (cx2 - cx1) * (cy2 - cy1))
    giou = iou - (c_area - union) / c_area
    giou_loss = tf.reduce_sum(obj_true * (1.0 - giou)) / (tf.reduce_sum(obj_true) + 1e-5)

    return obj_loss + 4.5 * box_l1 + 2.0 * giou_loss


def build_v2_model() -> tf.keras.Model:
    inp = tf.keras.Input(shape=(IMG_SIZE, IMG_SIZE, 3), name="image_rgb")
    backbone = tf.keras.applications.MobileNetV2(
        input_tensor=inp, include_top=False, weights="imagenet", alpha=0.5
    )
    c4 = backbone.get_layer("block_13_expand_relu").output  # 20x20
    c5 = backbone.output  # 10x10
    p5 = tf.keras.layers.Conv2D(112, 1, padding="same", activation="relu")(c5)
    p5_up = tf.keras.layers.UpSampling2D(size=(2, 2), interpolation="bilinear")(p5)
    p4 = tf.keras.layers.Conv2D(112, 1, padding="same", activation="relu")(c4)
    fused = tf.keras.layers.Add()([p4, p5_up])
    x = tf.keras.layers.SeparableConv2D(112, 3, padding="same", use_bias=False)(fused)
    x = tf.keras.layers.BatchNormalization()(x)
    x = tf.keras.layers.ReLU()(x)
    x = tf.keras.layers.SeparableConv2D(80, 3, padding="same", use_bias=False)(x)
    x = tf.keras.layers.BatchNormalization()(x)
    x = tf.keras.layers.ReLU()(x)
    out = tf.keras.layers.Conv2D(5, 1, padding="same", name="grid_pred")(x)
    return tf.keras.Model(inputs=inp, outputs=out, name="moneylens_product_detector_v2")


def main() -> None:
    enc_records = json.loads(ENC_MANIFEST.read_text(encoding="utf-8"))["records"]
    sku_records = json.loads(SKU_MANIFEST.read_text(encoding="utf-8"))["records"]

    real16_hashes = set()
    if REAL16_DIR.exists():
        for p in REAL16_DIR.rglob("*.jpg"):
            real16_hashes.add(sha256_file(p))

    train_crops = [
        REPO_ROOT / r["image_path"]
        for r in enc_records
        if r["official_split"] == "train" and r["sha256"] not in real16_hashes
    ]
    test_crops = [
        REPO_ROOT / r["image_path"]
        for r in enc_records
        if r["official_split"] == "test" and r["sha256"] not in real16_hashes
    ]
    print(f"Crops: train={len(train_crops)}, test={len(test_crops)}, real16_excluded={len(real16_hashes)}")

    # 1. Build Sparse Eval Benchmark (60 scenes from test_crops ONLY)
    SPARSE_EVAL_DIR.mkdir(parents=True, exist_ok=True)
    eval_img_dir = SPARSE_EVAL_DIR / "images"
    eval_img_dir.mkdir(exist_ok=True)
    eval_rng = random.Random(9001)
    eval_np_rng = np.random.default_rng(9001)

    eval_plan = (
        [("negative_0", 0)] * 10
        + [("single_1", 1)] * 10
        + [("sparse_2_3", lambda r: r.randint(2, 3))] * 15
        + [("basket_4_6", lambda r: r.randint(4, 6))] * 15
        + [("crowded_7_10", lambda r: r.randint(7, 10))] * 10
    )

    sparse_eval_scenes: List[Tuple[np.ndarray, List[List[float]], str]] = []
    sparse_manifest = []
    for idx, (bucket, count_spec) in enumerate(eval_plan):
        n_items = count_spec(eval_rng) if callable(count_spec) else count_spec
        img, boxes = compose_scene(test_crops, n_items, eval_rng, eval_np_rng, is_train=False)
        out_path = eval_img_dir / f"sparse_{idx:03d}_{bucket}.jpg"
        img.save(out_path, quality=92)
        arr = np.asarray(img, dtype=np.float32) / 255.0
        sparse_eval_scenes.append((arr, boxes, bucket))
        sparse_manifest.append({
            "scene_id": f"sparse_{idx:03d}",
            "bucket": bucket,
            "num_items": len(boxes),
            "image_path": str(out_path.relative_to(REPO_ROOT)).replace("\\", "/"),
            "bboxes": boxes,
            "data_origin": "SYNTHETIC_COMPOSITION_FROM_MIT_GROCERYSTORE_TEST",
        })

    (SPARSE_EVAL_DIR / "manifest.json").write_text(
        json.dumps({
            "benchmark_name": "ss05a_sparse_eval",
            "data_origin": "SYNTHETIC_COMPOSITION_FROM_MIT_GROCERYSTORE_TEST",
            "disclaimer": "Synthetic tabletop compositions from MIT GroceryStoreDataset test split; not real-world camera scenes.",
            "scenes": sparse_manifest,
        }, indent=2),
        encoding="utf-8",
    )

    # Load SKU-110K test scenes
    sku_test_scenes: List[Tuple[np.ndarray, List[List[float]], str]] = []
    for r in [x for x in sku_records if x["split"] == "test"]:
        img = Image.open(REPO_ROOT / r["image_path"]).convert("RGB").resize((IMG_SIZE, IMG_SIZE), Image.Resampling.BILINEAR)
        sku_test_scenes.append((np.asarray(img, dtype=np.float32) / 255.0, r["bboxes"], "sku110k_test"))

    # 2. Evaluate Detector V1
    print("Evaluating Detector V1...")
    v1_sparse = evaluate_tflite(V1_TFLITE, sparse_eval_scenes, score_thresh=0.25)
    v1_sku = evaluate_tflite(V1_TFLITE, sku_test_scenes, score_thresh=0.25)
    print("V1 Sparse:", v1_sparse["precision_iou50"], v1_sparse["recall_iou50"], v1_sparse["f1_iou50"], "neg_fp:", v1_sparse["negative_false_detections"])
    print("V1 SKU110K:", v1_sku["precision_iou50"], v1_sku["recall_iou50"], v1_sku["f1_iou50"])

    # 3. Build Detector V2 Training Set (420 synthetic sparse from train_crops + 180 SKU-110K train)
    tr_rng = random.Random(4242)
    tr_np_rng = np.random.default_rng(4242)
    x_train, y_train = [], []

    train_plan = [0] * 60 + [1] * 90 + [2] * 60 + [3] * 60 + [4] * 50 + [5] * 40 + [6] * 30 + [8] * 30
    for n_items in train_plan:
        img, boxes = compose_scene(train_crops, n_items, tr_rng, tr_np_rng, is_train=True)
        x_train.append(np.asarray(img, dtype=np.float32) / 255.0)
        y_train.append(encode_targets(boxes))

    sku_train = [r for r in sku_records if r["split"] == "train"]
    tr_rng.shuffle(sku_train)
    for r in sku_train[:180]:
        img = Image.open(REPO_ROOT / r["image_path"]).convert("RGB").resize((IMG_SIZE, IMG_SIZE), Image.Resampling.BILINEAR)
        x_train.append(np.asarray(img, dtype=np.float32) / 255.0)
        y_train.append(encode_targets(r["bboxes"]))

    x_train_arr = np.stack(x_train)
    y_train_arr = np.stack(y_train)
    perm = tr_np_rng.permutation(len(x_train_arr))
    x_train_arr, y_train_arr = x_train_arr[perm], y_train_arr[perm]

    # Small val set (sparse + sku val)
    x_val, y_val = [], []
    for n_items in [0, 0, 1, 1, 2, 3, 4, 5, 6, 8] * 3:
        img, boxes = compose_scene(train_crops, n_items, tr_rng, tr_np_rng, is_train=False)
        x_val.append(np.asarray(img, dtype=np.float32) / 255.0)
        y_val.append(encode_targets(boxes))
    for r in [x for x in sku_records if x["split"] == "val"][:30]:
        img = Image.open(REPO_ROOT / r["image_path"]).convert("RGB").resize((IMG_SIZE, IMG_SIZE), Image.Resampling.BILINEAR)
        x_val.append(np.asarray(img, dtype=np.float32) / 255.0)
        y_val.append(encode_targets(r["bboxes"]))
    x_val_arr, y_val_arr = np.stack(x_val), np.stack(y_val)

    print(f"Training Detector V2 on {len(x_train_arr)} images (val={len(x_val_arr)})...")
    model = build_v2_model()
    lr_sched = tf.keras.optimizers.schedules.CosineDecay(initial_learning_rate=8e-4, decay_steps=18 * (len(x_train_arr) // 16 + 1), alpha=0.05)
    model.compile(optimizer=tf.keras.optimizers.Adam(learning_rate=lr_sched), loss=detector_v2_loss)
    history = model.fit(
        x_train_arr, y_train_arr,
        validation_data=(x_val_arr, y_val_arr),
        epochs=18,
        batch_size=16,
        verbose=2,
    )

    V2_DIR.mkdir(parents=True, exist_ok=True)
    v2_tflite_path = V2_DIR / "moneylens_product_detector_v2.tflite"
    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    tflite_bytes = converter.convert()
    v2_tflite_path.write_bytes(tflite_bytes)
    v2_sha = sha256_file(v2_tflite_path)

    # 4. Evaluate Detector V2
    print("Evaluating Detector V2...")
    v2_sparse = evaluate_tflite(v2_tflite_path, sparse_eval_scenes, score_thresh=0.35)
    v2_sku = evaluate_tflite(v2_tflite_path, sku_test_scenes, score_thresh=0.35)
    print("V2 Sparse:", v2_sparse["precision_iou50"], v2_sparse["recall_iou50"], v2_sparse["f1_iou50"], "neg_fp:", v2_sparse["negative_false_detections"])
    print("V2 SKU110K:", v2_sku["precision_iou50"], v2_sku["recall_iou50"], v2_sku["f1_iou50"])

    report = {
        "sparse_benchmark_origin": "SYNTHETIC_COMPOSITION_FROM_MIT_GROCERYSTORE_TEST",
        "v1_model": str(V1_TFLITE.relative_to(REPO_ROOT)).replace("\\", "/"),
        "v2_model": str(v2_tflite_path.relative_to(REPO_ROOT)).replace("\\", "/"),
        "v2_size_bytes": len(tflite_bytes),
        "v2_sha256": v2_sha,
        "v1_sparse": v1_sparse,
        "v2_sparse": v2_sparse,
        "v1_sku110k_test": v1_sku,
        "v2_sku110k_test": v2_sku,
        "train_epochs": 18,
        "final_val_loss": round(float(history.history["val_loss"][-1]), 5),
    }
    EVAL_OUT.parent.mkdir(parents=True, exist_ok=True)
    EVAL_OUT.write_text(json.dumps(report, indent=2), encoding="utf-8")
    (V2_DIR / "model_card.json").write_text(json.dumps({
        "modelName": "moneylens-product-detector-v2",
        "version": "moneylens-product-detector-v2-grid20-sparse-v1",
        "license": "Apache-2.0",
        "inputShape": [1, 320, 320, 3],
        "outputShape": [1, 20, 20, 5],
        "sizeBytes": len(tflite_bytes),
        "sha256": v2_sha,
        "sparseEvalMetrics": v2_sparse,
        "sku110kTestMetrics": v2_sku,
    }, indent=2), encoding="utf-8")
    print("Saved report to", EVAL_OUT)


if __name__ == "__main__":
    main()
