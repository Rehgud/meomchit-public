"""저장된 체크포인트로 eval.csv 평가. precision/recall/F1/오탐률(양성=피싱) + AP + 임계값 스윕.

**정확도는 출력하지 않는다** — 평가셋이 불균형(피싱 소수)이라 전부 0으로 찍어도 정확도가
높게 나온다 (ml/README.md 1절 "평가 지표는 F1/재현율. 정확도 금지").
행별 점수는 `<out>` 옆 `*_scores.csv` 에 남긴다 — 임계값을 바꿔 다시 계산할 때 재추론 불필요.

사용:
    python evaluate.py --model-dir checkpoints/original \
        --eval-csv ../../data/_build/eval.csv --out results/original_metrics.json
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import torch
import torch.nn.functional as F
from transformers import AutoModelForSequenceClassification, AutoTokenizer

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from dataset import read_rows  # noqa: E402
from metrics import fmt, report, scores_path_for, write_scores  # noqa: E402


@torch.no_grad()
def predict_scores(model_dir: str, rows: list[dict], batch_size: int = 32) -> tuple[list[int], list[float]]:
    tokenizer = AutoTokenizer.from_pretrained(model_dir)
    model = AutoModelForSequenceClassification.from_pretrained(model_dir)
    device = "cuda" if torch.cuda.is_available() else "cpu"
    model.to(device).eval()

    labels = [int(r["label"]) for r in rows]
    texts = [r["text"] for r in rows]
    scores: list[float] = []
    for i in range(0, len(texts), batch_size):
        batch = texts[i:i + batch_size]
        enc = tokenizer(batch, truncation=True, max_length=256, padding=True, return_tensors="pt").to(device)
        logits = model(**enc).logits
        probs = F.softmax(logits, dim=-1)[:, 1]  # 피싱(label=1) 확률
        scores.extend(probs.cpu().tolist())

    del model
    if torch.cuda.is_available():
        torch.cuda.empty_cache()
    return labels, scores


def evaluate(model_dir: str, eval_csv: str, out_path: str) -> dict:
    rows = read_rows(eval_csv)
    print(f"평가 데이터: {len(rows):,}행 ({eval_csv})")
    labels, scores = predict_scores(model_dir, rows)

    result = {"model_dir": model_dir, "eval_csv": eval_csv, **report(labels, scores)}

    Path(out_path).parent.mkdir(parents=True, exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)
    write_scores(scores_path_for(out_path), labels, scores)

    print(f"AP={result['ap']:.4f}")
    print(f"임계값 0.25  {fmt(result['at_threshold_0.25'])}")
    print(f"임계값 0.5   {fmt(result['at_threshold_0.5'])}")
    print(f"최적 임계값 {result['best']['threshold']}  {fmt(result['best'])}")
    print(f"저장: {out_path} · {scores_path_for(out_path)}")
    return result


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model-dir", required=True)
    ap.add_argument("--eval-csv", required=True)
    ap.add_argument("--out", required=True)
    args = ap.parse_args()
    evaluate(args.model_dir, args.eval_csv, args.out)


if __name__ == "__main__":
    main()
