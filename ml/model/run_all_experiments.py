"""추가 실험 일괄 실행 — 무인(3시간 방치) 전제.

순서:
  1) TF-IDF+LogReg 베이스라인 (원본/증강, 초 단위)
  2) KcELECTRA 시드 재현성 + heavy-cap 스윕 (base-KcELECTRA/experiments.py)

하나가 실패해도 나머지는 계속 진행. 각 단계 결과는 각 폴더의 results/*.json·*.md 에 남고,
이 스크립트는 그걸 모아 ml/model/experiments_run.log 요약만 콘솔에 추가로 찍는다.

사용:
    python run_all_experiments.py
"""
from __future__ import annotations

import sys
import traceback
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
BUILD_DIR = ROOT / "ml" / "data" / "_build"

BASELINE_DIR = HERE / "baseline-tfidf"
KCELECTRA_DIR = HERE / "base-KcELECTRA"

sys.path.insert(0, str(BASELINE_DIR))
sys.path.insert(0, str(KCELECTRA_DIR))


def run_baseline() -> None:
    from train_eval import run as run_tfidf  # baseline-tfidf/train_eval.py

    print(f"\n{'#' * 60}\n# 1) TF-IDF+LogReg 베이스라인\n{'#' * 60}")
    eval_csv = str(BUILD_DIR / "eval.csv")
    run_tfidf(str(BUILD_DIR / "train.csv"), eval_csv,
              str(BASELINE_DIR / "results" / "original_metrics.json"))
    run_tfidf(str(BUILD_DIR / "train_augmented.csv"), eval_csv,
              str(BASELINE_DIR / "results" / "augmented_metrics.json"))


def run_kcelectra_experiments() -> None:
    print(f"\n{'#' * 60}\n# 2) KcELECTRA 시드 재현성 + heavy-cap 스윕\n{'#' * 60}")
    import experiments as kc_experiments  # base-KcELECTRA/experiments.py

    kc_experiments.main()


def main() -> None:
    for name, fn in (("TF-IDF 베이스라인", run_baseline),
                      ("KcELECTRA 추가 실험", run_kcelectra_experiments)):
        try:
            fn()
        except Exception:
            print(f"\n!!! 단계 실패: {name}\n{traceback.format_exc()}")

    print(f"\n{'#' * 60}\n완료. 결과 위치:\n"
          f"  {BASELINE_DIR / 'results'}\n"
          f"  {KCELECTRA_DIR / 'results'}\n{'#' * 60}")


if __name__ == "__main__":
    main()
