#!/usr/bin/env python3
"""
SS-05 Model B: MoneyLens Product Encoder V1 (Apache 2.0).
- Baseline: MobileNetV3-Small pretrained ImageNet.
- Fine-tuned on 19 GroceryStoreDataset classes strictly disjoint from Real16.
- Output: [1, 256] FLOAT32 L2-normalized embedding (100% Builtin TFLite ops).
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
from sklearn.metrics import f1_score

SEED = 42
random.seed(SEED)
np.random.seed(SEED)
tf.random.set_seed(SEED)

REPO_ROOT = Path(__file__).resolve().parents[2]
DS_DIR = REPO_ROOT / "ml" / "datasets" / "ss05_encoder_grocerystore"
OUT_DIR = REPO_ROOT / "ml" / "models" / "product-encoder-v1"
EVAL_DIR = REPO_ROOT / "ml" / "evaluation"
IMG_SIZE = 224
EMB_DIM = 256


def load_images(records: List[dict], split: str, class_to_idx: Dict[str, int]) -> Tuple[np.ndarray, np.ndarray]:
    sub = [r for r in records if r["split"] == split]
    xs, ys = [], []
    for r in sub:
        img = Image.open(REPO_ROOT / r["image_path"]).convert("RGB").resize((IMG_SIZE, IMG_SIZE), Image.Resampling.BILINEAR)
        xs.append(np.asarray(img, dtype=np.float32) / 255.0)
        ys.append(class_to_idx[r["product_class"]])
    return np.stack(xs), np.asarray(ys, dtype=np.int32)


def eval_retrieval(gal_emb: np.ndarray, gal_y: np.ndarray, qry_emb: np.ndarray, qry_y: np.ndarray) -> Dict[str, float]:
    sim = qry_emb @ gal_emb.T  # already L2-normalized
    top1_ok = 0
    top3_ok = 0
    same_sims, diff_sims = [], []
    for i in range(len(qry_y)):
        order = np.argsort(-sim[i])
        top_classes = [int(gal_y[j]) for j in order[:3]]
        if top_classes[0] == int(qry_y[i]):
            top1_ok += 1
        if int(qry_y[i]) in top_classes:
            top3_ok += 1
        for j in range(len(gal_y)):
            if int(gal_y[j]) == int(qry_y[i]):
                same_sims.append(float(sim[i, j]))
            else:
                diff_sims.append(float(sim[i, j]))
    n = len(qry_y)
    return {
        "queries": n,
        "top1_retrieval": round(top1_ok / n, 4),
        "top3_retrieval": round(top3_ok / n, 4),
        "same_class_mean_sim": round(float(np.mean(same_sims)), 4),
        "diff_class_mean_sim": round(float(np.mean(diff_sims)), 4),
        "separation_margin": round(float(np.mean(same_sims) - np.mean(diff_sims)), 4),
    }


def main() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    EVAL_DIR.mkdir(parents=True, exist_ok=True)

    manifest_bytes = (DS_DIR / "manifest.json").read_bytes()
    manifest_sha = hashlib.sha256(manifest_bytes).hexdigest()
    records = json.loads(manifest_bytes)["records"]

    classes = sorted({r["product_class"] for r in records})
    class_to_idx = {c: i for i, c in enumerate(classes)}
    (OUT_DIR / "labels.json").write_text(json.dumps(classes, indent=2), encoding="utf-8")

    x_train, y_train = load_images(records, "train", class_to_idx)
    x_val, y_val = load_images(records, "val", class_to_idx)
    x_gal, y_gal = load_images(records, "gallery", class_to_idx)
    x_qry, y_qry = load_images(records, "query", class_to_idx)

    # Pretrained MobileNetV3-Small baseline (0-to-1 -> *255 for Keras MobileNetV3 built-in rescaling)
    base_inp = tf.keras.Input(shape=(IMG_SIZE, IMG_SIZE, 3))
    base_scaled = tf.keras.layers.Rescaling(255.0)(base_inp)
    base_net = tf.keras.applications.MobileNetV3Small(
        input_tensor=base_scaled, include_top=False, pooling="avg", weights="imagenet"
    )
    base_emb_model = tf.keras.Model(base_inp, tf.keras.layers.UnitNormalization(axis=-1)(base_net.output))
    gal_base = base_emb_model.predict(x_gal, batch_size=32, verbose=0)
    qry_base = base_emb_model.predict(x_qry, batch_size=32, verbose=0)
    baseline_ret = eval_retrieval(gal_base, y_gal, qry_base, y_qry)

    # Fine-tuned MoneyLens Product Encoder V1
    inp = tf.keras.Input(shape=(IMG_SIZE, IMG_SIZE, 3), name="image_rgb")
    scaled = tf.keras.layers.Rescaling(255.0)(inp)
    backbone = tf.keras.applications.MobileNetV3Small(
        input_tensor=scaled, include_top=False, pooling="avg", weights="imagenet"
    )
    proj = tf.keras.layers.Dense(EMB_DIM, use_bias=False, name="embedding_proj")(backbone.output)
    emb_out = tf.keras.layers.UnitNormalization(axis=-1, name="embedding_l2")(proj)
    logits = tf.keras.layers.Dense(len(classes), activation="softmax", name="cls_head")(
        tf.keras.layers.Dropout(0.2)(emb_out)
    )
    train_model = tf.keras.Model(inp, logits)
    encoder_model = tf.keras.Model(inp, emb_out, name="moneylens_product_encoder_v1")

    ckpt_path = OUT_DIR / "best_cls_model.keras"
    ckpt = tf.keras.callbacks.ModelCheckpoint(str(ckpt_path), monitor="val_accuracy", save_best_only=True)

    backbone.trainable = False
    train_model.compile(
        optimizer=tf.keras.optimizers.Adam(1e-3),
        loss="sparse_categorical_crossentropy",
        metrics=["accuracy"],
    )
    h1 = train_model.fit(x_train, y_train, validation_data=(x_val, y_val), epochs=6, batch_size=32, callbacks=[ckpt], verbose=2)

    backbone.trainable = True
    for layer in backbone.layers[:-25]:
        layer.trainable = False
    train_model.compile(
        optimizer=tf.keras.optimizers.Adam(2e-4),
        loss="sparse_categorical_crossentropy",
        metrics=["accuracy"],
    )
    h2 = train_model.fit(x_train, y_train, validation_data=(x_val, y_val), epochs=6, batch_size=32, callbacks=[ckpt], verbose=2)

    best_cls = tf.keras.models.load_model(str(ckpt_path))
    val_probs = best_cls.predict(x_val, batch_size=32, verbose=0)
    val_preds = np.argmax(val_probs, axis=1)
    val_acc = float(np.mean(val_preds == y_val))
    val_f1 = float(f1_score(y_val, val_preds, average="macro"))

    # Copy weights into clean encoder_model (without cls_head)
    clean_encoder = tf.keras.Model(best_cls.input, best_cls.get_layer("embedding_l2").output)
    gal_ft = clean_encoder.predict(x_gal, batch_size=32, verbose=0)
    qry_ft = clean_encoder.predict(x_qry, batch_size=32, verbose=0)
    ft_ret = eval_retrieval(gal_ft, y_gal, qry_ft, y_qry)

    # Export to LiteRT-compatible TFLite
    conv = tf.lite.TFLiteConverter.from_keras_model(clean_encoder)
    conv.optimizations = [tf.lite.Optimize.DEFAULT]
    tflite_bytes = conv.convert()
    tflite_path = OUT_DIR / "moneylens_product_encoder_v1.tflite"
    tflite_path.write_bytes(tflite_bytes)

    interp = tf.lite.Interpreter(model_path=str(tflite_path))
    interp.allocate_tensors()
    in_det = interp.get_input_details()[0]
    out_det = interp.get_output_details()[0]
    interp.set_tensor(in_det["index"], x_qry[:1])
    interp.invoke()
    out_sample = interp.get_tensor(out_det["index"])
    assert np.isfinite(out_sample).all()

    tr_acc = h1.history["accuracy"] + h2.history["accuracy"]
    va_acc = h1.history["val_accuracy"] + h2.history["val_accuracy"]
    plt.figure(figsize=(7, 4))
    plt.plot(range(1, len(tr_acc) + 1), tr_acc, label="Train Acc", marker="o")
    plt.plot(range(1, len(va_acc) + 1), va_acc, label="Val Acc", marker="s")
    plt.axvline(6.5, color="gray", linestyle="--", label="Unfreeze top-25")
    plt.title("MoneyLens Product Encoder V1 Accuracy (19 GroceryStore Classes)")
    plt.xlabel("Epoch")
    plt.ylabel("Accuracy")
    plt.legend()
    plt.grid(True, alpha=0.3)
    plt.tight_layout()
    plt.savefig(EVAL_DIR / "encoder_v1_training_curve.png", dpi=150)
    plt.close()

    card = {
        "modelName": "moneylens-product-encoder-v1",
        "architecture": "MobileNetV3Small + Dense(256) + L2Normalize",
        "license": "Apache-2.0 (model & weights); trained on MIT GroceryStoreDataset (disjoint from Real16)",
        "framework": f"tensorflow-cpu=={tf.__version__}",
        "seed": SEED,
        "datasetManifestSha256": manifest_sha,
        "counts": {"classes": len(classes), "train": len(x_train), "val": len(x_val), "gallery": len(x_gal), "query": len(x_qry)},
        "inputSpec": {"shape": in_det["shape"].tolist(), "dtype": str(in_det["dtype"]), "norm": "[0.0, 1.0] RGB"},
        "outputSpec": {"shape": out_det["shape"].tolist(), "dtype": str(out_det["dtype"]), "l2Normalized": True},
        "artifact": {"file": tflite_path.name, "bytes": len(tflite_bytes), "sha256": hashlib.sha256(tflite_bytes).hexdigest()},
        "valMetrics": {"accuracy": round(val_acc, 4), "macroF1": round(val_f1, 4)},
        "independentTestRetrievalBaseline": baseline_ret,
        "independentTestRetrievalFinetuned": ft_ret,
    }
    (OUT_DIR / "model_card.json").write_text(json.dumps(card, indent=2), encoding="utf-8")
    print("[ENCODER_TRAIN_DONE]", json.dumps({"baseline": baseline_ret, "finetuned": ft_ret, "bytes": len(tflite_bytes)}))


if __name__ == "__main__":
    main()
