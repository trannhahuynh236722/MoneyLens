#!/usr/bin/env python3
"""
SS-05 Model A: MoneyLens Product Detector V1 (Apache 2.0).
- Backbone: MobileNetV2 (alpha=0.5, ImageNet weights) + FPN-Lite 20x20 anchor-free grid head.
- Input: [1, 320, 320, 3] FLOAT32 RGB in [0.0, 1.0].
- Output: [1, 20, 20, 5] FLOAT32 [obj_logit, sig_tx, sig_ty, sig_w, sig_h].
- 100% Builtin TFLite ops (no Select TF Ops), compatible with LiteRT 1.4.0.
"""

from __future__ import annotations

import hashlib
import json
import random
from pathlib import Path
from typing import Dict, List, Tuple

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np
import tensorflow as tf
from PIL import Image

SEED = 42
random.seed(SEED)
np.random.seed(SEED)
tf.random.set_seed(SEED)

REPO_ROOT = Path(__file__).resolve().parents[2]
DS_DIR = REPO_ROOT / "ml" / "datasets" / "ss05_detector_sku110k"
OUT_DIR = REPO_ROOT / "ml" / "models" / "product-detector-v1"
EVAL_DIR = REPO_ROOT / "ml" / "evaluation"
IMG_SIZE = 320
GRID = 20


def encode_targets(bboxes: List[List[float]]) -> np.ndarray:
    y = np.zeros((GRID, GRID, 5), dtype=np.float32)
    for x1, y1, x2, y2 in bboxes:
        cx = 0.5 * (x1 + x2)
        cy = 0.5 * (y1 + y2)
        bw = max(0.01, min(1.0, x2 - x1))
        bh = max(0.01, min(1.0, y2 - y1))
        gx = min(GRID - 1, max(0, int(cx * GRID)))
        gy = min(GRID - 1, max(0, int(cy * GRID)))
        tx = cx * GRID - gx
        ty = cy * GRID - gy
        if y[gy, gx, 0] == 0.0 or (bw * bh) > (y[gy, gx, 3] * y[gy, gx, 4]):
            y[gy, gx] = [1.0, tx, ty, bw, bh]
    return y


def load_split(records: List[dict], split: str) -> Tuple[np.ndarray, np.ndarray, List[List[List[float]]]]:
    sub = [r for r in records if r["split"] == split]
    xs, ys, raw_boxes = [], [], []
    for r in sub:
        img = Image.open(REPO_ROOT / r["image_path"]).convert("RGB").resize((IMG_SIZE, IMG_SIZE), Image.Resampling.BILINEAR)
        arr = np.asarray(img, dtype=np.float32) / 255.0
        xs.append(arr)
        ys.append(encode_targets(r["bboxes"]))
        raw_boxes.append(r["bboxes"])
    return np.stack(xs), np.stack(ys), raw_boxes


def detector_loss(y_true: tf.Tensor, y_pred: tf.Tensor) -> tf.Tensor:
    obj_true = y_true[..., 0]
    obj_logit = y_pred[..., 0]
    box_true = y_true[..., 1:5]
    box_pred = tf.sigmoid(y_pred[..., 1:5])

    # Focal-weighted binary cross-entropy for dense shelf imbalance
    bce = tf.nn.sigmoid_cross_entropy_with_logits(labels=obj_true, logits=obj_logit)
    p = tf.sigmoid(obj_logit)
    pt = obj_true * p + (1.0 - obj_true) * (1.0 - p)
    focal_w = tf.pow(1.0 - pt, 2.0) * (obj_true * 3.0 + (1.0 - obj_true) * 0.5)
    obj_loss = tf.reduce_mean(focal_w * bce)

    pos_mask = tf.expand_dims(obj_true, -1)
    box_l1 = tf.reduce_sum(pos_mask * tf.abs(box_true - box_pred)) / (tf.reduce_sum(pos_mask) + 1e-5)
    return obj_loss + 4.0 * box_l1


def build_model() -> Tuple[tf.keras.Model, tf.keras.Model]:
    inp = tf.keras.Input(shape=(IMG_SIZE, IMG_SIZE, 3), name="image_rgb")
    backbone = tf.keras.applications.MobileNetV2(
        input_tensor=inp, include_top=False, weights="imagenet", alpha=0.5
    )
    # 20x20 feature map (block_13_expand_relu) & 10x10 top feature map (out_relu)
    c4 = backbone.get_layer("block_13_expand_relu").output
    c5 = backbone.output
    p5 = tf.keras.layers.Conv2D(96, 1, padding="same", activation="relu")(c5)
    p5_up = tf.keras.layers.UpSampling2D(size=(2, 2), interpolation="bilinear")(p5)
    p4 = tf.keras.layers.Conv2D(96, 1, padding="same", activation="relu")(c4)
    fused = tf.keras.layers.Add()([p4, p5_up])
    x = tf.keras.layers.SeparableConv2D(96, 3, padding="same", use_bias=False)(fused)
    x = tf.keras.layers.BatchNormalization()(x)
    x = tf.keras.layers.ReLU()(x)
    x = tf.keras.layers.SeparableConv2D(64, 3, padding="same", activation="relu")(x)
    out = tf.keras.layers.Conv2D(5, 1, padding="same", name="grid_pred")(x)
    return tf.keras.Model(inp, out, name="moneylens_product_detector_v1"), backbone


def decode_predictions(pred_grid: np.ndarray, score_thresh: float = 0.35, iou_thresh: float = 0.45) -> List[Tuple[List[float], float]]:
    # pred_grid: (GRID, GRID, 5)
    obj_prob = 1.0 / (1.0 + np.exp(-np.clip(pred_grid[..., 0], -20, 20)))
    sig_box = 1.0 / (1.0 + np.exp(-np.clip(pred_grid[..., 1:5], -20, 20)))
    cands = []
    for gy in range(GRID):
        for gx in range(GRID):
            sc = float(obj_prob[gy, gx])
            if sc < score_thresh:
                continue
            tx, ty, bw, bh = sig_box[gy, gx]
            cx = (gx + float(tx)) / GRID
            cy = (gy + float(ty)) / GRID
            x1 = max(0.0, cx - 0.5 * float(bw))
            y1 = max(0.0, cy - 0.5 * float(bh))
            x2 = min(1.0, cx + 0.5 * float(bw))
            y2 = min(1.0, cy + 0.5 * float(bh))
            if x2 > x1 and y2 > y1:
                cands.append(([x1, y1, x2, y2], sc))
    cands.sort(key=lambda z: z[1], reverse=True)
    kept = []
    for box, sc in cands:
        if all(iou(box, kb) < iou_thresh for kb, _ in kept):
            kept.append((box, sc))
        if len(kept) >= 40:
            break
    return kept


def iou(a: List[float], b: List[float]) -> float:
    ix1, iy1 = max(a[0], b[0]), max(a[1], b[1])
    ix2, iy2 = min(a[2], b[2]), min(a[3], b[3])
    inter = max(0.0, ix2 - ix1) * max(0.0, iy2 - iy1)
    if inter <= 0.0:
        return 0.0
    ua = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter
    return inter / (ua + 1e-8)


def evaluate_predictions(preds_list: List[np.ndarray], gt_boxes_list: List[List[List[float]]], score_thresh: float) -> Dict[str, float]:
    tp, fp, fn = 0, 0, 0
    count_abs_err = []
    for pred_grid, gt_boxes in zip(preds_list, gt_boxes_list):
        dets = decode_predictions(pred_grid, score_thresh=score_thresh)
        count_abs_err.append(abs(len(dets) - len(gt_boxes)))
        matched_gt = set()
        for pbox, _ in dets:
            best_i, best_iou = -1, 0.0
            for gi, gbox in enumerate(gt_boxes):
                if gi in matched_gt:
                    continue
                v = iou(pbox, gbox)
                if v > best_iou:
                    best_iou, best_i = v, gi
            if best_iou >= 0.50 and best_i >= 0:
                tp += 1
                matched_gt.add(best_i)
            else:
                fp += 1
        fn += len(gt_boxes) - len(matched_gt)
    prec = tp / (tp + fp + 1e-8)
    rec = tp / (tp + fn + 1e-8)
    f1 = 2 * prec * rec / (prec + rec + 1e-8)
    return {
        "score_threshold": score_thresh,
        "precision_iou50": round(prec, 4),
        "recall_iou50": round(rec, 4),
        "f1_iou50": round(f1, 4),
        "mean_counting_mae": round(float(np.mean(count_abs_err)), 2),
        "tp": tp,
        "fp": fp,
        "fn": fn,
    }


def main() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    EVAL_DIR.mkdir(parents=True, exist_ok=True)

    manifest_path = DS_DIR / "manifest.json"
    manifest_bytes = manifest_path.read_bytes()
    manifest_sha = hashlib.sha256(manifest_bytes).hexdigest()
    records = json.loads(manifest_bytes)["records"]

    x_train, y_train, _ = load_split(records, "train")
    x_val, y_val, gt_val = load_split(records, "val")
    x_test, y_test, gt_test = load_split(records, "test")

    model, backbone = build_model()
    ckpt_path = OUT_DIR / "best_detector.keras"
    ckpt = tf.keras.callbacks.ModelCheckpoint(str(ckpt_path), monitor="val_loss", save_best_only=True)

    backbone.trainable = False
    model.compile(optimizer=tf.keras.optimizers.Adam(1e-3), loss=detector_loss)
    h1 = model.fit(x_train, y_train, validation_data=(x_val, y_val), epochs=4, batch_size=16, callbacks=[ckpt], verbose=2)

    backbone.trainable = True
    for layer in backbone.layers[:-30]:
        layer.trainable = False
    model.compile(optimizer=tf.keras.optimizers.Adam(3e-4), loss=detector_loss)
    h2 = model.fit(x_train, y_train, validation_data=(x_val, y_val), epochs=6, batch_size=16, callbacks=[ckpt], verbose=2)

    best_model = tf.keras.models.load_model(str(ckpt_path), custom_objects={"detector_loss": detector_loss})

    # Tune threshold on val ONLY
    val_preds = best_model.predict(x_val, batch_size=16, verbose=0)
    best_th = 0.35
    best_val_f1 = -1.0
    for th in (0.25, 0.30, 0.35, 0.40, 0.45):
        m = evaluate_predictions(val_preds, gt_val, th)
        if m["f1_iou50"] > best_val_f1:
            best_val_f1 = m["f1_iou50"]
            best_th = th
    val_metrics = evaluate_predictions(val_preds, gt_val, best_th)

    # Evaluate on held-out test split
    test_preds = best_model.predict(x_test, batch_size=16, verbose=0)
    test_metrics = evaluate_predictions(test_preds, gt_test, best_th)

    # Export float32 & dynamic-range quantized TFLite (100% builtin ops)
    conv_fp32 = tf.lite.TFLiteConverter.from_keras_model(best_model)
    tflite_fp32 = conv_fp32.convert()
    fp32_path = OUT_DIR / "moneylens_product_detector_v1_fp32.tflite"
    fp32_path.write_bytes(tflite_fp32)

    conv_opt = tf.lite.TFLiteConverter.from_keras_model(best_model)
    conv_opt.optimizations = [tf.lite.Optimize.DEFAULT]
    tflite_opt = conv_opt.convert()
    opt_path = OUT_DIR / "moneylens_product_detector_v1.tflite"
    opt_path.write_bytes(tflite_opt)

    # Verify TFLite interpreter on Windows CPU
    interp = tf.lite.Interpreter(model_path=str(opt_path))
    interp.allocate_tensors()
    in_det = interp.get_input_details()[0]
    out_det = interp.get_output_details()[0]
    interp.set_tensor(in_det["index"], x_test[:1])
    interp.invoke()
    out_sample = interp.get_tensor(out_det["index"])
    assert np.isfinite(out_sample).all()

    # Plot training curve
    tr_loss = h1.history["loss"] + h2.history["loss"]
    va_loss = h1.history["val_loss"] + h2.history["val_loss"]
    plt.figure(figsize=(7, 4))
    plt.plot(range(1, len(tr_loss) + 1), tr_loss, label="Train Loss", marker="o")
    plt.plot(range(1, len(va_loss) + 1), va_loss, label="Val Loss", marker="s")
    plt.axvline(4.5, color="gray", linestyle="--", label="Unfreeze top-30")
    plt.title("MoneyLens Product Detector V1 Training Loss (SKU-110K Subset)")
    plt.xlabel("Epoch")
    plt.ylabel("Focal + Box L1 Loss")
    plt.legend()
    plt.grid(True, alpha=0.3)
    plt.tight_layout()
    plt.savefig(EVAL_DIR / "detector_v1_training_curve.png", dpi=150)
    plt.close()

    card = {
        "modelName": "moneylens-product-detector-v1",
        "architecture": "MobileNetV2(alpha=0.5)+FPNLite-Grid20x20",
        "license": "Apache-2.0 (model & weights); trained on Academic/Non-Commercial SKU-110K subset",
        "framework": f"tensorflow-cpu=={tf.__version__}",
        "seed": SEED,
        "datasetManifestSha256": manifest_sha,
        "counts": {"train": len(x_train), "val": len(x_val), "test": len(x_test)},
        "inputSpec": {"shape": in_det["shape"].tolist(), "dtype": str(in_det["dtype"]), "norm": "[0.0, 1.0] RGB"},
        "outputSpec": {"shape": out_det["shape"].tolist(), "dtype": str(out_det["dtype"])},
        "artifacts": {
            "quantized_tflite": {"file": opt_path.name, "bytes": len(tflite_opt), "sha256": hashlib.sha256(tflite_opt).hexdigest()},
            "fp32_tflite": {"file": fp32_path.name, "bytes": len(tflite_fp32), "sha256": hashlib.sha256(tflite_fp32).hexdigest()},
        },
        "valMetrics": val_metrics,
        "testMetrics": test_metrics,
        "trainLossHistory": [round(float(v), 4) for v in tr_loss],
        "valLossHistory": [round(float(v), 4) for v in va_loss],
    }
    (OUT_DIR / "model_card.json").write_text(json.dumps(card, indent=2), encoding="utf-8")
    print("[DETECTOR_TRAIN_DONE]", json.dumps({"val": val_metrics, "test": test_metrics, "bytes": len(tflite_opt)}))


if __name__ == "__main__":
    main()
