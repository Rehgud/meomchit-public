"""원본만 vs 원본+증강 두 변형을 학습·평가하고 비교표를 남긴다.

두 변형 모두 **같은** ml/data/_build/eval.csv(real-only, 사람 검수분만)로 채점한다 —
build_augmented_trainset.py 가 eval.csv 는 절대 건드리지 않으므로 공정 비교가 성립한다.

사용:
    python compare.py

전제 (없으면 안내 메시지 후 종료):
    python ml/notebooks/build_trainset.py
    python ml/notebooks/build_augmented_trainset.py --aug <증강본_csv_경로>
"""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from dataset import count_external, read_rows  # noqa: E402
from evaluate import evaluate as run_eval  # noqa: E402
from train import train as run_train  # noqa: E402

ROOT = Path(__file__).resolve().parents[3]
BUILD_DIR = ROOT / "ml" / "data" / "_build"
TRAIN_CSV = BUILD_DIR / "train.csv"
TRAIN_AUG_CSV = BUILD_DIR / "train_augmented.csv"
EVAL_CSV = BUILD_DIR / "eval.csv"

HERE = Path(__file__).resolve().parent
CKPT_DIR = HERE / "checkpoints"
RESULTS_DIR = HERE / "results"

VARIANTS = [
    ("original", TRAIN_CSV, "원본만"),
    ("augmented", TRAIN_AUG_CSV, "원본+증강"),
]


def fmt(m: dict) -> str:
    return f"precision={m['precision']:.3f} recall={m['recall']:.3f} f1={m['f1']:.3f}"


def main() -> None:
    if not TRAIN_CSV.exists() or not EVAL_CSV.exists():
        raise SystemExit(
            f"{TRAIN_CSV} / {EVAL_CSV} 없음.\n먼저 실행: python ml/notebooks/build_trainset.py"
        )
    if not TRAIN_AUG_CSV.exists():
        raise SystemExit(
            f"{TRAIN_AUG_CSV} 없음.\n"
            "먼저 실행: python ml/notebooks/build_augmented_trainset.py --aug <증강본_csv_경로>"
        )
    # ml/data/public/ 에 외부 CSV가 있으면 build_trainset.py 가 조용히 섞어 넣는다 — "원본만" 비교가 깨진다.
    for p in (TRAIN_CSV, TRAIN_AUG_CSV):
        n_ext = count_external(read_rows(p))
        if n_ext:
            raise SystemExit(
                f"{p.name}에 외부 공개셋 {n_ext:,}행이 섞여 있음 — 원본만 비교가 아님.\n"
                "다시 빌드: python ml/notebooks/build_trainset.py --no-external "
                "(그 다음 build_augmented_trainset.py 도 다시)"
            )

    results = {}
    for name, train_csv, label in VARIANTS:
        out_dir = CKPT_DIR / name
        print(f"\n{'=' * 60}\n[{label}] 학습 — {train_csv.name}\n{'=' * 60}")
        run_train(str(train_csv), str(out_dir))

        print(f"\n[{label}] 평가 — {EVAL_CSV.name} (두 변형 공통, real-only)")
        metrics = run_eval(str(out_dir), str(EVAL_CSV), str(RESULTS_DIR / f"{name}_metrics.json"))
        results[name] = metrics

    lines = [
        "# KcELECTRA-base 원본 vs 증강 비교",
        "",
        f"공통 평가셋: `{EVAL_CSV}` ({results['original']['n_eval']}행, "
        f"양성 {results['original']['n_positive']}건, real-only)",
        "",
        "| 변형 | 학습 데이터 | 임계값 0.5 | 최적 임계값 |",
        "|---|---|---|---|",
    ]
    for name, train_csv, label in VARIANTS:
        m = results[name]
        lines.append(
            f"| {label} | {train_csv.name} | {fmt(m['at_threshold_0.5'])} "
            f"| t={m['best']['threshold']} {fmt(m['best'])} |"
        )

    RESULTS_DIR.mkdir(parents=True, exist_ok=True)
    (RESULTS_DIR / "comparison.md").write_text("\n".join(lines) + "\n", encoding="utf-8")

    print("\n" + "\n".join(lines))
    print(f"\n저장: {RESULTS_DIR / 'comparison.md'}")


if __name__ == "__main__":
    main()
