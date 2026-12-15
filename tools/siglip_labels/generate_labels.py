"""Precomputes SigLIP 2 text embeddings for the app's zero-shot labels.

The phone only runs SigLIP's *image* encoder (94.5 MB). The text side of every
label is computed here once and shipped as a small JSON asset, so the app needs
neither the 283 MB text encoder nor a tokenizer.

Usage (Python 3.10+):
    pip install onnxruntime tokenizers numpy
    python generate_labels.py --model-dir <dir with tokenizer.json and onnx/text_model_int8.onnx>

Model files: https://huggingface.co/onnx-community/siglip2-base-patch16-224-ONNX
(revision below). Must be the same checkpoint the app downloads.
"""

import argparse
import base64
import json
from pathlib import Path

import numpy as np
import onnxruntime as ort
from tokenizers import Tokenizer

MODEL_REPO = "onnx-community/siglip2-base-patch16-224-ONNX"
MODEL_REVISION = "ba1f3b0843f24bc5417d38e19c37b287d719b2f4"
# From google/siglip2-base-patch16-224 model.safetensors (logit_scale is stored as a log).
LOGIT_SCALE = float(np.exp(4.724453449249268))
LOGIT_BIAS = -16.771724700927734

# Each group is a softmax over its prompts; a kind's probability is the sum over its prompts.
GROUPS = {
    # What a photo shows. SCREENSHOT and DOCUMENT are suggested to be left out of albums.
    "content": {
        "SCREENSHOT": [
            "a screenshot of a phone screen",
            "a screenshot of a chat conversation in a messaging app",
            "a screenshot of an app or a website",
        ],
        "DOCUMENT": [
            "a photo of a receipt",
            "a photo of a document or a printed page with text",
            "a photo of a ticket, a timetable or a poster with text",
        ],
        "PEOPLE": [
            "a photo of people",
            "a selfie",
            "a photo of people dancing",
            "a group photo of friends",
        ],
        "PLACE": [
            "a photo of a city street or a building",
            "a photo of a landscape",
            "a photo of a room or a venue",
        ],
        "FOOD": ["a photo of food or drinks"],
        "OTHER": ["a photo of an animal", "a photo of an object", "a photo of a car"],
    },
    # Second opinion on sharpness, used together with the Laplacian score.
    "quality": {
        "BLURRY": ["a blurry photo", "an out of focus photo", "a photo with motion blur"],
        "SHARP": ["a sharp photo", "a photo in focus", "a high quality photo"],
    },
    # Photos taken only to remember something for a moment (proposal "temporary photos").
    "temporary": {
        "TEMPORARY": [
            "a photo of a parking space number or a parking garage level sign",
            "a photo of a price tag in a shop",
            "a photo of products on a shop shelf",
            "a photo of a departure board or a bus timetable",
            "a photo of a whiteboard with notes",
            "a photo of a computer screen taken with a phone",
            "a photo of a label or a serial number on a device",
        ],
        "KEEP": [
            "a photo of people",
            "a selfie",
            "a photo of people dancing",
            "a photo of a landscape",
            "a photo of a city street or a building",
            "a photo of food or drinks",
            "a photo of an animal",
            "a photo of a room or a venue",
            "a photo of a car",
        ],
    },
}


def encode(texts, tokenizer, session):
    ids = np.array([tokenizer.encode(t.lower()).ids for t in texts], dtype=np.int64)
    out = session.run(["pooler_output"], {"input_ids": ids})[0]
    return out / np.linalg.norm(out, axis=1, keepdims=True)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--model-dir", required=True, type=Path)
    p.add_argument("--out", type=Path, default=Path(__file__).resolve().parents[2] / "app/src/main/assets/ai/siglip2_labels.json")
    args = p.parse_args()

    tokenizer = Tokenizer.from_file(str(args.model_dir / "tokenizer.json"))
    tokenizer.enable_padding(length=64, pad_id=0, pad_token="<pad>")
    tokenizer.enable_truncation(max_length=64)
    session = ort.InferenceSession(str(args.model_dir / "onnx/text_model_int8.onnx"), providers=["CPUExecutionProvider"])

    groups = {}
    for group, kinds in GROUPS.items():
        prompts = [(kind, text) for kind, texts in kinds.items() for text in texts]
        emb = encode([t for _, t in prompts], tokenizer, session).astype("<f4")
        groups[group] = [
            {"kind": kind, "prompt": text, "embedding": base64.b64encode(emb[i].tobytes()).decode()}
            for i, (kind, text) in enumerate(prompts)
        ]

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps({
        "model": MODEL_REPO,
        "revision": MODEL_REVISION,
        "dimensions": int(emb.shape[1]),
        "logitScale": LOGIT_SCALE,
        "logitBias": LOGIT_BIAS,
        "groups": groups,
    }, indent=1))
    print(f"Wrote {sum(len(v) for v in groups.values())} label embeddings to {args.out}")


if __name__ == "__main__":
    main()
