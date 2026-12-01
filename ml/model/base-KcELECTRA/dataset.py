"""CSV(text,label,category,source) -> 토큰화 입력. 클래스 불균형 대응용 class_weights() 포함."""
from __future__ import annotations

import csv
from pathlib import Path

import torch
from torch.utils.data import Dataset

csv.field_size_limit(10 ** 9)

MAX_LENGTH = 256

# build_trainset.py 는 외부 공개셋 행에 source=파일명(stem) 을 붙인다.
EXTERNAL_SOURCE_PREFIXES = ("hf_kor_smishing", "ezsy01_")


def read_rows(csv_path: str | Path) -> list[dict]:
    with open(csv_path, encoding="utf-8-sig", newline="") as f:
        return [r for r in csv.DictReader(f) if (r.get("label") or "").strip() in ("0", "1")]


def count_external(rows: list[dict]) -> int:
    return sum(1 for r in rows if (r.get("source") or "").startswith(EXTERNAL_SOURCE_PREFIXES))


class SmishingDataset(Dataset):
    def __init__(self, rows: list[dict], tokenizer, max_length: int = MAX_LENGTH):
        self.texts = [r["text"] for r in rows]
        self.labels = [int(r["label"]) for r in rows]
        self.tokenizer = tokenizer
        self.max_length = max_length

    def __len__(self) -> int:
        return len(self.texts)

    def __getitem__(self, idx: int) -> dict:
        enc = self.tokenizer(self.texts[idx], truncation=True, max_length=self.max_length)
        enc["labels"] = self.labels[idx]
        return enc


def class_weights(rows: list[dict]) -> torch.Tensor:
    """label 0/1 빈도 역수 기반 가중치. ml/README.md 3절 — 불균형(피싱 소수) 대응, class-weight 방식 채택."""
    n = len(rows)
    n1 = sum(1 for r in rows if (r.get("label") or "").strip() == "1")
    n0 = n - n1
    w0 = n / (2 * n0) if n0 else 1.0
    w1 = n / (2 * n1) if n1 else 1.0
    return torch.tensor([w0, w1], dtype=torch.float)
