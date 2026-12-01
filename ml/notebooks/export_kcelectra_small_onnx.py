"""Export the released KcELECTRA-small B0 checkpoint to an Android-ready ONNX model.

The export intentionally stays FP32: this is a format conversion, not an INT8
quantisation step.  It writes a manifest and checks the ONNX logits against the
original PyTorch checkpoint before reporting success.

Example (from repository root)::

    server\\.venv\\Scripts\\python.exe ml\\notebooks\\export_kcelectra_small_onnx.py ^
      --model-dir ml\\models\\kcelectra_small\\B0 ^
      --output ml\\models\\kcelectra_small\\B0\\kcelectra_small_fp32.onnx
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import unicodedata
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
import torch
from transformers import AutoModelForSequenceClassification, AutoTokenizer


def normalize_message(text: str) -> str:
    return re.sub(r"\s+", " ", unicodedata.normalize("NFKC", text).replace("\ufffd", " ")).strip()


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


class LogitsOnly(torch.nn.Module):
    def __init__(self, model: torch.nn.Module) -> None:
        super().__init__()
        self.model = model

    def forward(
        self,
        input_ids: torch.Tensor,
        attention_mask: torch.Tensor,
        token_type_ids: torch.Tensor,
    ) -> torch.Tensor:
        return self.model(
            input_ids=input_ids,
            attention_mask=attention_mask,
            token_type_ids=token_type_ids,
        ).logits


def make_inputs(tokenizer, text: str, max_length: int) -> dict[str, torch.Tensor]:
    token_ids = tokenizer.encode(normalize_message(text), add_special_tokens=False, truncation=False, verbose=False)
    usable = max_length - 2
    if len(token_ids) > usable:
        head = usable // 2
        token_ids = token_ids[:head] + token_ids[-(usable - head):]
    ids = [tokenizer.cls_token_id, *token_ids, tokenizer.sep_token_id]
    padding = max_length - len(ids)
    ids.extend([tokenizer.pad_token_id] * padding)
    attention = [1] * (max_length - padding) + [0] * padding
    return {
        "input_ids": torch.tensor([ids], dtype=torch.long),
        "attention_mask": torch.tensor([attention], dtype=torch.long),
        "token_type_ids": torch.zeros((1, max_length), dtype=torch.long),
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--model-dir", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--max-length", type=int, default=256)
    args = parser.parse_args()

    if args.max_length < 4:
        raise ValueError("--max-length must be at least 4")
    model_dir = args.model_dir.resolve()
    if not (model_dir / "model.safetensors").is_file():
        raise FileNotFoundError(model_dir / "model.safetensors")

    tokenizer = AutoTokenizer.from_pretrained(model_dir, local_files_only=True)
    model = AutoModelForSequenceClassification.from_pretrained(model_dir, local_files_only=True).eval()
    wrapper = LogitsOnly(model).eval()
    inputs = make_inputs(tokenizer, "[국제발신] 계정이 정지될 예정입니다. 아래 링크에서 확인하세요", args.max_length)

    args.output.parent.mkdir(parents=True, exist_ok=True)
    with torch.inference_mode():
        expected = wrapper(**inputs).detach().cpu().numpy()
    torch.onnx.export(
        wrapper,
        (inputs["input_ids"], inputs["attention_mask"], inputs["token_type_ids"]),
        args.output,
        input_names=["input_ids", "attention_mask", "token_type_ids"],
        output_names=["logits"],
        dynamic_axes={
            "input_ids": {0: "batch", 1: "sequence"},
            "attention_mask": {0: "batch", 1: "sequence"},
            "token_type_ids": {0: "batch", 1: "sequence"},
            "logits": {0: "batch"},
        },
        opset_version=17,
        dynamo=False,
    )
    onnx_model = onnx.load(args.output)
    onnx.checker.check_model(onnx_model)
    session = ort.InferenceSession(str(args.output), providers=["CPUExecutionProvider"])
    actual = session.run(
        ["logits"], {key: value.detach().cpu().numpy() for key, value in inputs.items()}
    )[0]
    maximum_difference = float(np.max(np.abs(expected - actual)))
    if not np.allclose(expected, actual, rtol=1e-4, atol=1e-5):
        raise RuntimeError(f"PyTorch/ONNX logits differ too much (max_abs_diff={maximum_difference})")

    manifest = {
        "format": "ONNX FP32",
        "source_model": "KcELECTRA-small B0",
        "source_safetensors_sha256": sha256(model_dir / "model.safetensors"),
        "onnx_sha256": sha256(args.output),
        "opset": 17,
        "inputs": ["input_ids", "attention_mask", "token_type_ids"],
        "output": "logits",
        "max_length": args.max_length,
        "preprocessing": "NFKC; replacement character to space; collapse whitespace; head127_tail127",
        "max_abs_logit_difference": maximum_difference,
    }
    manifest_path = args.output.with_suffix(".manifest.json")
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(manifest, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
