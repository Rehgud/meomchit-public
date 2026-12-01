"""수집 소스를 하나의 학습용 데이터셋으로 통합한다.

입력:
  - merge_collected.py 산출물   (팀원 4명이 올린 xlsx/csv → 라벨 있음)
  - extract_imessage.py 산출물  (팀장 메시지 앱 → 라벨 비어있음, 검수 대기)

출력: 통합 CSV 1개. `label` 이 빈 행은 **검수 대기** 상태다.

사용:
    python ml/notebooks/build_dataset.py \
        --merged ml/data/merged_20260807.csv \
        --imessage ml/data/imessage_20260807.csv \
        --out ml/data/dataset_20260807.csv
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parent))
from backfill_signals import backfill  # noqa: E402
from merge_collected import normalize  # noqa: E402

COLUMNS = ["id", "text", "label", "category", "source", "synthetic",
           "collected_at", "bucket", "suspicion", "signals", "orig_file", "notes"]


def load(path: str | None, kind: str) -> pd.DataFrame:
    if not path:
        return pd.DataFrame(columns=COLUMNS)
    p = Path(path).expanduser()
    if not p.exists():
        print(f"⚠️  건너뜀 (파일 없음): {p}")
        return pd.DataFrame(columns=COLUMNS)

    df = pd.read_csv(p)
    if kind == "imessage":
        df = df.rename(columns={"received_at": "collected_at"})
    for c in COLUMNS:
        if c not in df.columns:
            df[c] = ""
    df = df[COLUMNS]
    n_lab = int(pd.to_numeric(df.label, errors="coerce").notna().sum())
    print(f"✔  {p.name:28s} {len(df):5d}행  (라벨 있음 {n_lab}, 검수대기 {len(df)-n_lab})")
    return df


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--merged")
    ap.add_argument("--imessage")
    ap.add_argument("--extra", nargs="*", default=[],
                    help="이미 스키마가 맞는 추가 소스 CSV (예: ingest_ui_scroll.py 산출물)")
    ap.add_argument("--out", required=True)
    ap.add_argument("--keep-synthetic", action="store_true",
                    help="합성 데이터도 포함. collected/ 로 낼 때는 절대 쓰지 말 것 "
                         "(held-out 평가셋 오염 — ml/data/README 3원칙)")
    args = ap.parse_args()

    parts = [load(args.merged, "merged"), load(args.imessage, "imessage")]
    parts += [load(p, "extra") for p in args.extra]
    df = pd.concat(parts, ignore_index=True)

    # 합성 제외 — 기본 동작. collected/ 는 리얼 전용이다.
    if not args.keep_synthetic:
        syn = pd.to_numeric(df.synthetic, errors="coerce").fillna(0).astype(int) == 1
        if syn.any():
            print(f"   합성 제외: {int(syn.sum())}행  (--keep-synthetic 로 포함)")
        df = df[~syn]
    elif "collected" in Path(args.out).parts:
        sys.exit("✋ collected/ 에는 합성을 넣을 수 없다 (ml/data/README 3원칙). "
                 "--keep-synthetic 를 빼거나 출력 경로를 바꿔라.")

    # 소스 간 중복 제거 (라벨 있는 행 우선 보존)
    df["_lab"] = pd.to_numeric(df.label, errors="coerce").notna().astype(int)
    df["_n"] = df.text.map(normalize)
    before = len(df)
    df = (df.sort_values("_lab", ascending=False)
            .drop_duplicates("_n", keep="first")
            .drop(columns=["_lab", "_n"]))
    print(f"   소스 간 중복 제거: {before - len(df)}")

    # 자동 신호 백필 — merge_collected.py 경로는 suspicion 을 계산하지 않는다.
    # 안 채우면 그 행들이 신호별 정밀도 집계에서 통째로 빠진다 (backfill_signals.py 참고).
    backfill(df)

    # ID 재부여
    df = df.reset_index(drop=True)
    df["id"] = [f"d-{i:05d}" for i in range(1, len(df) + 1)]

    out = Path(args.out).expanduser()
    out.parent.mkdir(parents=True, exist_ok=True)
    df.to_csv(out, index=False, encoding="utf-8-sig")

    lab = pd.to_numeric(df.label, errors="coerce")
    print("\n" + "=" * 62)
    print(f"저장: {out}  ({len(df)}행)")
    print(f"\n라벨 완료 {int(lab.notna().sum())}행 "
          f"(피싱 {int((lab == 1).sum())} / 정상 {int((lab == 0).sum())})")
    print(f"검수 대기 {int(lab.isna().sum())}행")
    print("\n출처별:")
    print(df.source.value_counts().to_string())
    print("\n검수 대기 버킷별 (검수 우선순위):")
    print(df[lab.isna()].bucket.value_counts().sort_index().to_string())


if __name__ == "__main__":
    main()
