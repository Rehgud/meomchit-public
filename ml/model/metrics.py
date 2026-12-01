"""평가 지표 공통 모듈 — base-KcELECTRA/evaluate.py 와 baseline-tfidf/train_eval.py 가 같이 쓴다.

정확도는 계산하지 않는다 (ml/README.md 1절). 임계값별 precision/recall/F1 에 더해
오탐률(FP/(FP+TN))·혼동행렬·AP(임계값과 무관한 점수 순위 품질)를 남기고, 행별 점수를
별도 CSV 로 저장해 임계값을 나중에 재추론 없이 다시 계산할 수 있게 한다.
"""
from __future__ import annotations

import csv
from pathlib import Path

from sklearn.metrics import average_precision_score

# 0.1 아래 구간을 넣은 이유: Base 모델은 놓친 스미싱 점수가 0.01 미만에 몰려 있어 0.1부터 시작하면
# 그 구간의 운영점을 못 본다 (2026-09-14 재검증 — CE 는 t=0.006 에서 F1 81.9→89.4).
THRESHOLDS = [0.001, 0.002, 0.005, 0.01, 0.02, 0.05,
              0.1, 0.2, 0.25, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9]


def at_threshold(labels: list[int], scores: list[float], t: float) -> dict:
    tp = fp = fn = tn = 0
    for y, s in zip(labels, scores):
        pred = 1 if s >= t else 0
        if pred and y:
            tp += 1
        elif pred:
            fp += 1
        elif y:
            fn += 1
        else:
            tn += 1
    precision = tp / (tp + fp) if tp + fp else 0.0
    recall = tp / (tp + fn) if tp + fn else 0.0
    f1 = 2 * precision * recall / (precision + recall) if precision + recall else 0.0
    fpr = fp / (fp + tn) if fp + tn else 0.0
    return {"threshold": t, "precision": precision, "recall": recall, "f1": f1,
            "fpr": fpr, "tp": tp, "fp": fp, "fn": fn, "tn": tn}


def report(labels: list[int], scores: list[float]) -> dict:
    curve = [at_threshold(labels, scores, t) for t in THRESHOLDS]
    return {
        "n_eval": len(labels),
        "n_positive": sum(labels),
        "ap": float(average_precision_score(labels, scores)),
        "at_threshold_0.25": next(c for c in curve if c["threshold"] == 0.25),
        "at_threshold_0.5": next(c for c in curve if c["threshold"] == 0.5),
        "best": max(curve, key=lambda c: c["f1"]),
        "curve": curve,
    }


def scores_path_for(metrics_path: str | Path) -> Path:
    p = Path(metrics_path)
    return p.with_name(p.stem.replace("_metrics", "") + "_scores.csv")


def write_scores(path: str | Path, labels: list[int], scores: list[float]) -> None:
    with open(path, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(["idx", "label", "score"])
        for i, (y, s) in enumerate(zip(labels, scores)):
            w.writerow([i, y, f"{s:.6f}"])


def fmt(m: dict) -> str:
    return (f"precision={m['precision']:.4f} recall={m['recall']:.4f} f1={m['f1']:.4f} "
            f"fpr={m['fpr']:.4f}  TP/FP/FN/TN={m['tp']}/{m['fp']}/{m['fn']}/{m['tn']}")
