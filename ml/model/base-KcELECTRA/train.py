"""KcELECTRA-base 파인튜닝.

사용:
    python train.py --train-csv ../../data/_build/train.csv --out-dir checkpoints/original
    python train.py --train-csv ../../data/_build/train_augmented.csv --out-dir checkpoints/augmented
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

import torch
import torch.nn as nn
from transformers import (
    AutoModelForSequenceClassification,
    AutoTokenizer,
    DataCollatorWithPadding,
    Trainer,
    TrainingArguments,
    enable_full_determinism,
    set_seed,
)

sys.path.insert(0, str(Path(__file__).resolve().parent))
from dataset import SmishingDataset, class_weights, read_rows  # noqa: E402

MODEL_NAME = "beomi/KcELECTRA-base"


class WeightedTrainer(Trainer):
    """CrossEntropy에 class_weights를 적용 — 피싱이 소수 클래스라 그냥 두면 다수 쪽으로 쏠린다."""

    def __init__(self, *args, class_weights: torch.Tensor | None = None, **kwargs):
        super().__init__(*args, **kwargs)
        self._class_weights = class_weights

    def compute_loss(self, model, inputs, return_outputs=False, **kwargs):
        labels = inputs.pop("labels")
        outputs = model(**inputs)
        logits = outputs.logits
        weight = self._class_weights.to(logits.device) if self._class_weights is not None else None
        loss = nn.functional.cross_entropy(logits, labels, weight=weight)
        return (loss, outputs) if return_outputs else loss


def train(train_csv: str, out_dir: str, epochs: int = 4, seed: int = 42, batch_size: int = 16,
          deterministic: bool = True) -> None:
    rows = read_rows(train_csv)
    print(f"학습 데이터: {len(rows):,}행 ({train_csv})")

    # 모델 로드 전에 시드를 고정해야 분류 헤드(classifier.*) 초기화가 재현된다 — Trainer 의 set_seed 는 그 뒤다.
    # 시드만으로는 fp16 CUDA 커널 비결정성이 수천 스텝 누적돼 다른 모델이 된다(같은 seed 2회: F1 0.846/0.842).
    if deterministic:
        enable_full_determinism(seed)
    else:
        set_seed(seed)
    print(f"seed={seed}  결정론 모드={'on' if deterministic else 'off'}")
    tokenizer = AutoTokenizer.from_pretrained(MODEL_NAME)
    model = AutoModelForSequenceClassification.from_pretrained(MODEL_NAME, num_labels=2)

    train_ds = SmishingDataset(rows, tokenizer)
    weights = class_weights(rows)
    print(f"클래스 가중치 (정상, 피싱): {weights.tolist()}")

    args = TrainingArguments(
        output_dir=out_dir,
        num_train_epochs=epochs,
        per_device_train_batch_size=batch_size,
        learning_rate=2e-5,
        weight_decay=0.01,
        warmup_steps=100,
        logging_steps=50,
        save_strategy="no",  # 최종 모델만 아래에서 저장
        seed=seed,
        report_to=[],
        fp16=torch.cuda.is_available(),
    )

    trainer = WeightedTrainer(
        model=model,
        args=args,
        train_dataset=train_ds,
        data_collator=DataCollatorWithPadding(tokenizer),
        class_weights=weights,
    )
    trainer.train()

    Path(out_dir).mkdir(parents=True, exist_ok=True)
    trainer.save_model(out_dir)
    tokenizer.save_pretrained(out_dir)
    print(f"저장 완료: {out_dir}")

    del model, trainer
    if torch.cuda.is_available():
        torch.cuda.empty_cache()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--train-csv", required=True)
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--epochs", type=int, default=4)
    ap.add_argument("--seed", type=int, default=42)
    ap.add_argument("--batch-size", type=int, default=16)
    ap.add_argument("--no-deterministic", action="store_true",
                    help="결정론 모드 끄기 — 빠르지만 같은 seed 로도 재실행 결과가 달라진다")
    args = ap.parse_args()
    train(args.train_csv, args.out_dir, args.epochs, args.seed, args.batch_size,
          deterministic=not args.no_deterministic)


if __name__ == "__main__":
    main()
