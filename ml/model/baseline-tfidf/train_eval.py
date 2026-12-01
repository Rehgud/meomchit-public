"""TF-IDF(char n-gram) + LogisticRegression 베이스라인.

ml/README.md 3절 — "베이스라인 먼저: TF-IDF(char n-gram) + LogReg. 대조군이자 폴백이다.
트랜스포머가 이걸 못 이기면 데이터 문제지 모델 문제가 아니다." 학습이 초 단위라 A/B 둘 다
매번 새로 돌려도 부담 없다. 지표 정의는 ../metrics.py (KcELECTRA 쪽과 동일).

사용:
    python train_eval.py --train-csv ../../data/_build/train.csv \
        --eval-csv ../../data/_build/eval.csv --out results/original_metrics.json
"""
from __future__ import annotations

import argparse
import csv
import json
import sys
from pathlib import Path

from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from metrics import fmt, report, scores_path_for, write_scores  # noqa: E402

csv.field_size_limit(10 ** 9)


def read_rows(path: str) -> list[dict]:
    with open(path, encoding="utf-8-sig", newline="") as f:
        return [r for r in csv.DictReader(f) if (r.get("label") or "").strip() in ("0", "1")]


def run(train_csv: str, eval_csv: str, out_path: str) -> dict:
    train_rows = read_rows(train_csv)
    eval_rows = read_rows(eval_csv)
    print(f"학습 {len(train_rows):,}행 ({train_csv})  평가 {len(eval_rows):,}행 ({eval_csv})")

    X_train_text = [r["text"] for r in train_rows]
    y_train = [int(r["label"]) for r in train_rows]
    X_eval_text = [r["text"] for r in eval_rows]
    y_eval = [int(r["label"]) for r in eval_rows]

    vec = TfidfVectorizer(analyzer="char_wb", ngram_range=(2, 4), min_df=2, max_features=50000)
    X_train = vec.fit_transform(X_train_text)
    X_eval = vec.transform(X_eval_text)

    clf = LogisticRegression(max_iter=1000, class_weight="balanced")
    clf.fit(X_train, y_train)
    scores = clf.predict_proba(X_eval)[:, 1].tolist()

    result = {"train_csv": train_csv, "eval_csv": eval_csv, "n_train": len(train_rows),
              **report(y_eval, scores)}

    Path(out_path).parent.mkdir(parents=True, exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)
    write_scores(scores_path_for(out_path), y_eval, scores)

    print(f"AP={result['ap']:.4f}")
    print(f"임계값 0.25  {fmt(result['at_threshold_0.25'])}")
    print(f"임계값 0.5   {fmt(result['at_threshold_0.5'])}")
    print(f"최적 임계값 {result['best']['threshold']}  {fmt(result['best'])}")
    print(f"저장: {out_path} · {scores_path_for(out_path)}")
    return result


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--train-csv", required=True)
    ap.add_argument("--eval-csv", required=True)
    ap.add_argument("--out", required=True)
    args = ap.parse_args()
    run(args.train_csv, args.eval_csv, args.out)


if __name__ == "__main__":
    main()
