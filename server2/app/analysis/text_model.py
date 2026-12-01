"""KcELECTRA text-classification adapter.

The model package is intentionally kept outside Git.  Set
``KCELECTRA_MODEL_DIR`` to an extracted Hugging Face checkpoint directory
containing ``model.safetensors`` and ``inference_config.json``.
"""
from __future__ import annotations

import json
import os
import re
import unicodedata
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any


class TextModelConfigurationError(RuntimeError):
    """The configured local checkpoint cannot be safely loaded."""


@dataclass(frozen=True)
class TextModelPrediction:
    model: str
    smishing_score: float
    threshold: float
    prediction: int

    def api_dict(self) -> dict[str, Any]:
        data = asdict(self)
        return {
            "model": data["model"],
            "smishingScore": round(data["smishing_score"], 6),
            "threshold": data["threshold"],
            "prediction": data["prediction"],
        }


def normalize_message(text: str) -> str:
    """Match the B0 release's documented message-normalisation contract."""
    return re.sub(r"\s+", " ", unicodedata.normalize("NFKC", text).replace("\ufffd", " ")).strip()


# NFKC 는 낱자 호환 자모(ㅋ U+314B)를 첫소리 자모(ᄏ U+110F)로 바꾼다. 앱은 링크 난독화를 풀려고 본문을 NFKC 로
# 보내는데, 원문으로 학습한 CB 는 그 글자를 처음 보고 'ㅋㅋㅋㅋ' 에 0.99 를 준다(원문이면 0.02). 낱자만 되돌린다 —
# 음절로 합쳐진 것('ㅋㅏ'→'카')은 NFKC 가 이미 합쳐 버려서 되돌릴 수 없다.
_UNDO_NFKC_JAMO = {
    ord(n): c
    for c in range(0x3131, 0x3164)
    if len(n := unicodedata.normalize("NFKC", chr(c))) == 1 and n != chr(c)
}


def undo_nfkc_jamo(text: str) -> str:
    # NFC 먼저 — NFD 로 풀린 음절(ᄋ+ᅥ+ᆷ)까지 낱자로 바꾸면 "엄마"가 "ㅇㅓㅁㅁㅏ"가 된다(리뷰 실측: CB 0.79).
    return unicodedata.normalize("NFC", text).translate(_UNDO_NFKC_JAMO)


class KcElectraTextModel:
    """One in-memory Hugging Face sequence-classification checkpoint."""

    def __init__(self, model_dir: Path) -> None:
        self.model_dir = model_dir
        if not model_dir.is_dir():
            raise TextModelConfigurationError(f"Model directory does not exist: {model_dir}")
        self.name = os.getenv("KCELECTRA_MODEL_NAME", "").strip() or model_dir.name
        if not (model_dir / "model.safetensors").is_file() and not (model_dir / "pytorch_model.bin").is_file():
            raise TextModelConfigurationError(
                "Model weights are missing. Extract the Release ZIP so model.safetensors is in the model directory."
            )
        # Small B0 ships this file. The Base CB Release documents the same
        # contract in RELEASE_NOTES.txt but does not include the JSON file.
        config_path = model_dir / "inference_config.json"
        # inference_config.json 이 있으면 B0 Small 계약(정규화·CLS/SEP 직접·앞뒤 자르기), 없으면 Base CB 학습 방식이다.
        self._b0_contract = config_path.is_file()
        if self._b0_contract:
            try:
                config = json.loads(config_path.read_text(encoding="utf-8"))
                self.threshold = float(config["threshold"])
                self.max_length = int(config["max_length"])
            except (KeyError, TypeError, ValueError, json.JSONDecodeError) as exc:
                raise TextModelConfigurationError("Invalid inference_config.json") from exc
        else:
            self.threshold = 0.5
            self.max_length = 256
        if self.max_length < 4:
            raise TextModelConfigurationError("max_length must allow CLS and SEP tokens")

        try:
            import torch
            from transformers import (
                AutoModelForSequenceClassification,
                AutoTokenizer,
                PreTrainedTokenizerFast,
            )
        except ImportError as exc:
            raise TextModelConfigurationError(
                "Install the optional model dependencies: pip install -r requirements.txt"
            ) from exc

        self._torch = torch
        try:
            self._tokenizer = AutoTokenizer.from_pretrained(model_dir, local_files_only=True)
        except ValueError as exc:
            # The Base CB Release was exported by a newer Transformers version
            # whose tokenizer_config calls the class TokenizersBackend.  Its
            # tokenizer.json and special-token IDs are still compatible with
            # the stable PreTrainedTokenizerFast implementation we pin here.
            if "TokenizersBackend" not in str(exc):
                raise
            self._tokenizer = PreTrainedTokenizerFast.from_pretrained(
                model_dir, local_files_only=True
            )
        self._model = AutoModelForSequenceClassification.from_pretrained(
            model_dir, local_files_only=True
        ).eval()

    @classmethod
    def from_env(cls) -> "KcElectraTextModel | None":
        configured = os.getenv("KCELECTRA_MODEL_DIR", "").strip()
        if not configured:
            return None
        return cls(Path(configured).expanduser().resolve())

    def predict(self, text: str) -> TextModelPrediction:
        if not text.strip():
            return TextModelPrediction(self.name, 0.0, self.threshold, 0)
        if self._b0_contract:
            normalized = normalize_message(text)
            token_limit = self.max_length - 2
            ids = self._tokenizer.encode(normalized, add_special_tokens=False, truncation=False, verbose=False)
            if len(ids) > token_limit:
                head = token_limit // 2
                ids = ids[:head] + ids[-(token_limit - head):]
            input_ids = self._torch.tensor([[self._tokenizer.cls_token_id, *ids, self._tokenizer.sep_token_id]])
            kwargs = {"input_ids": input_ids, "attention_mask": self._torch.ones_like(input_ids)}
            if "token_type_ids" in self._model.forward.__code__.co_varnames:
                kwargs["token_type_ids"] = self._torch.zeros_like(input_ids)
        else:
            # Base CB 는 학습·평가(ml/model/base-KcELECTRA dataset.py·evaluate.py)와 똑같이 넣는다: 원문 그대로,
            # 특수 토큰은 토크나이저에 맡기고, 앞에서 max_length 로 자른다. B0 방식을 씌우면 평가셋 326건에서
            # 스미싱 88건 중 33건만 잡았다(이 방식 68건, 오탐 둘 다 0~4건 — 2026-10-15 측정).
            kwargs = dict(self._tokenizer(
                undo_nfkc_jamo(text), truncation=True, max_length=self.max_length, return_tensors="pt",
            ))
        with self._torch.inference_mode():
            score = self._model(**kwargs).logits.softmax(-1)[0, 1].item()
        return TextModelPrediction(
            model=self.name,
            smishing_score=float(score),
            threshold=self.threshold,
            prediction=int(score >= self.threshold),
        )
