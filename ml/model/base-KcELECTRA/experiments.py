"""추가 실험:
  (1) 시드 분산 — 원본(CA)/증강(CB) 각각 seed 42·7·123 으로 결정론 모드 학습, F1·AP 의 평균±표준편차
  (2) 증강 heavy-cap 스윕 — build_augmented_trainset.py --max-heavy-per-source 를
      1/5/10으로 바꿔가며 증강 강도별 효과 비교 (seed=42 고정)

무인 실행 전제 — 실험 하나가 실패해도 나머지는 계속 진행하고 실패만 요약에 남긴다.
체크포인트(config.json)가 이미 있는 실행은 학습을 건너뛰고 평가만 다시 한다.

사용:
    python experiments.py [--aug <증강본_csv_경로>]
"""
from __future__ import annotations

import argparse
import csv
import statistics
import subprocess
import sys
import traceback
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from dataset import count_external, read_rows  # noqa: E402
from evaluate import evaluate as run_eval  # noqa: E402
from train import train as run_train  # noqa: E402

csv.field_size_limit(10 ** 9)

ROOT = Path(__file__).resolve().parents[3]
BUILD_DIR = ROOT / "ml" / "data" / "_build"
TRAIN_CSV = BUILD_DIR / "train.csv"
TRAIN_AUG_CSV = BUILD_DIR / "train_augmented.csv"
EVAL_CSV = BUILD_DIR / "eval.csv"
DEFAULT_AUG_SOURCE = r"C:\Users\user\Downloads\meomchit_augmented_handover\smishing_training_fully_labeled_20260823.csv"

HERE = Path(__file__).resolve().parent
CKPT_DIR = HERE / "checkpoints"
RESULTS_DIR = HERE / "results"

SEEDS = [42, 7, 123]
VARIANTS = (("original", TRAIN_CSV), ("augmented", TRAIN_AUG_CSV))
HEAVY_CAPS = [1, 5, 10]


def row_count(csv_path: Path) -> int:
    with csv_path.open(encoding="utf-8-sig", newline="") as f:
        return sum(1 for r in csv.DictReader(f) if (r.get("label") or "").strip() in ("0", "1"))


def run_variant(label: str, train_csv: Path, seed: int, out_dir: Path, result_path: Path) -> dict:
    if (out_dir / "config.json").exists():
        print(f"\n{'=' * 60}\n[{label}] 체크포인트 있음 → 학습 생략, 평가만\n{'=' * 60}")
    else:
        print(f"\n{'=' * 60}\n[{label}] train={train_csv.name} seed={seed}\n{'=' * 60}")
        run_train(str(train_csv), str(out_dir), seed=seed)
    print(f"\n[{label}] 평가 — {EVAL_CSV.name}")
    return run_eval(str(out_dir), str(EVAL_CSV), str(result_path))


def build_heavy_variant(cap: int, aug_source: str) -> Path:
    out = BUILD_DIR / f"train_augmented_heavy{cap}.csv"
    if out.exists():
        return out
    print(f"\n{'=' * 60}\nbuild_augmented_trainset.py --max-heavy-per-source {cap}\n{'=' * 60}")
    subprocess.run(
        [sys.executable, str(ROOT / "ml/notebooks/build_augmented_trainset.py"),
         "--aug", aug_source, "--max-heavy-per-source", str(cap)],
        check=True, cwd=str(ROOT),
    )
    # build_augmented_trainset.py는 항상 train_augmented.csv에 쓴다 — 이름 바꿔 보존하고 원본 복구
    (BUILD_DIR / "train_augmented.csv").replace(out)
    subprocess.run(
        [sys.executable, str(ROOT / "ml/notebooks/build_augmented_trainset.py"), "--aug", aug_source],
        check=True, cwd=str(ROOT),
    )
    return out


def cell(m: dict) -> str:
    return (f"{m['precision']:.4f} | {m['recall']:.4f} | {m['f1']:.4f} | "
            f"{m['tp']}/{m['fp']}/{m['fn']}/{m['tn']}")


def mean_std(xs: list[float]) -> str:
    if len(xs) < 2:
        return f"{xs[0]:.4f}" if xs else "-"
    return f"{statistics.mean(xs):.4f} ± {statistics.stdev(xs):.4f}"


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--aug", default=DEFAULT_AUG_SOURCE, help="증강본 원본 CSV (heavy-cap 스윕용)")
    ap.add_argument("--skip-heavy", action="store_true", help="heavy-cap 스윕 생략")
    args = ap.parse_args()

    if not TRAIN_CSV.exists() or not TRAIN_AUG_CSV.exists() or not EVAL_CSV.exists():
        raise SystemExit(
            "train.csv/train_augmented.csv/eval.csv 가 없습니다.\n"
            "먼저 실행: python ml/notebooks/build_trainset.py --no-external 그리고 "
            "python ml/notebooks/build_augmented_trainset.py --aug <경로>"
        )
    for p in (TRAIN_CSV, TRAIN_AUG_CSV):
        n_ext = count_external(read_rows(p))
        if n_ext:
            raise SystemExit(
                f"{p.name}에 외부 공개셋 {n_ext:,}행이 섞여 있음 — 원본만/증강 비교가 아님.\n"
                "다시 빌드: python ml/notebooks/build_trainset.py --no-external"
            )

    results: dict[str, dict] = {}
    failures: list[str] = []

    # ── 1) 시드 분산 ──
    for name, train_csv in VARIANTS:
        for seed in SEEDS:
            key = f"{name}_seed{seed}"
            try:
                results[key] = run_variant(key, train_csv, seed, CKPT_DIR / key,
                                           RESULTS_DIR / f"{key}_metrics.json")
            except Exception:
                print(f"\n!!! 실패: {key}\n{traceback.format_exc()}")
                failures.append(key)

    # ── 2) heavy-cap 스윕 ──
    if not args.skip_heavy:
        for cap in HEAVY_CAPS:
            key = f"augmented_heavy{cap}"
            try:
                aug_csv = build_heavy_variant(cap, args.aug)
                m = run_variant(key, aug_csv, 42, CKPT_DIR / key, RESULTS_DIR / f"{key}_metrics.json")
                m["n_train"] = row_count(aug_csv)
                results[key] = m
            except Exception:
                print(f"\n!!! 실패: {key}\n{traceback.format_exc()}")
                failures.append(key)

    # ── 요약 ──
    lines = ["# base-KcELECTRA 추가 실험 결과 (결정론 모드, 임계값 0.5)", ""]
    lines += ["## 1) 시드 분산 — 원본(CA) vs 증강(CB), seed 42·7·123", "",
              "| 변형 | seed | AP | precision | recall | f1 | TP/FP/FN/TN |", "|---|---|---|---|---|---|---|"]
    for name, _ in VARIANTS:
        for seed in SEEDS:
            key = f"{name}_seed{seed}"
            if key in results:
                d = results[key]
                lines.append(f"| {name} | {seed} | {d['ap']:.4f} | {cell(d['at_threshold_0.5'])} |")
            else:
                lines.append(f"| {name} | {seed} | 실패 | | | | |")
    lines += ["", "| 변형 | F1 평균 ± 표준편차 | AP 평균 ± 표준편차 | n |", "|---|---|---|---|"]
    for name, _ in VARIANTS:
        ds = [results[f"{name}_seed{s}"] for s in SEEDS if f"{name}_seed{s}" in results]
        lines.append(f"| {name} | {mean_std([d['at_threshold_0.5']['f1'] for d in ds])} | "
                     f"{mean_std([d['ap'] for d in ds])} | {len(ds)} |")

    if not args.skip_heavy:
        lines += ["", "## 2) 증강 heavy-cap 스윕 (원문당 접두어변형 최대개수, seed=42)", "",
                  "| heavy-cap | 학습행수 | AP | precision | recall | f1 | TP/FP/FN/TN |", "|---|---|---|---|---|---|---|"]
        for cap in HEAVY_CAPS:
            key = f"augmented_heavy{cap}"
            if key in results:
                d = results[key]
                lines.append(f"| {cap} | {d.get('n_train', '?'):,} | {d['ap']:.4f} | {cell(d['at_threshold_0.5'])} |")
            else:
                lines.append(f"| {cap} | - | 실패 | | | | |")
        aug42 = results.get("augmented_seed42")
        if aug42:
            lines.append(f"| 3 (기준, augmented_seed42) | {row_count(TRAIN_AUG_CSV):,} | {aug42['ap']:.4f} | "
                         f"{cell(aug42['at_threshold_0.5'])} |")

    if failures:
        lines += ["", f"⚠️ 실패한 실험: {', '.join(failures)} — 로그 확인 필요"]

    RESULTS_DIR.mkdir(parents=True, exist_ok=True)
    (RESULTS_DIR / "experiments_summary.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n" + "\n".join(lines))
    print(f"\n저장: {RESULTS_DIR / 'experiments_summary.md'}")


if __name__ == "__main__":
    main()
