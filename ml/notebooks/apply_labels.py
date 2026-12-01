"""손검수 라벨을 통합 데이터셋에 덮어씌운다.

왜 라벨을 CSV 본문이 아니라 별도 파일에 두는가:
    `build_dataset.py` 를 다시 돌리면 통합본이 새로 생성되면서 손으로 박은 라벨이
    날아간다. 그래서 라벨은 `ml/labels/` 에 따로 보관하고, 재빌드 후 이 스크립트로
    다시 입힌다. **손검수 결과는 데이터가 아니라 자산이다.**

왜 `id` 가 아니라 텍스트 해시로 키를 잡는가:
    `id`(d-00001…)는 재빌드할 때마다 재부여돼서 같은 문자를 가리키지 않는다.
    정규화(공백 정리)한 본문의 sha1 앞 10자리를 키로 쓴다.

라벨 파일 형식 (`ml/labels/*.csv`):
    key,label,category,reviewer,reviewed_at,note

사용:
    python ml/notebooks/apply_labels.py \\
        --dataset ml/data/collected/dataset_20260824.csv \\
        --labels ml/labels/manual_labels_20260808.csv
"""
from __future__ import annotations

import argparse
import hashlib
import sys
from pathlib import Path

import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parent))
from merge_collected import normalize  # noqa: E402


def key_of(text: str) -> str:
    return hashlib.sha1(normalize(str(text)).encode()).hexdigest()[:10]


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dataset", required=True)
    ap.add_argument("--labels", nargs="+", required=True)
    ap.add_argument("--out", help="생략 시 --dataset 에 덮어쓴다")
    args = ap.parse_args()

    ds_path = Path(args.dataset).expanduser()
    df = pd.read_csv(ds_path)
    df["_key"] = df.text.map(key_of)

    lab = pd.concat([pd.read_csv(Path(p).expanduser()) for p in args.labels],
                    ignore_index=True)
    dup = int(lab.key.duplicated().sum())
    if dup:
        print(f"⚠️ 라벨 파일 내 중복 키 {dup}건 — 마지막 것만 적용")
        lab = lab.drop_duplicates("key", keep="last")
    print(f"라벨 {len(lab)}건 로드 (피싱 {int((lab.label == 1).sum())} / "
          f"정상 {int((lab.label == 0).sum())})")

    m = lab.set_index("key")
    hit = df._key.isin(m.index)
    missing = set(m.index) - set(df._key)
    if missing:
        print(f"⚠️ 데이터셋에서 못 찾은 키 {len(missing)}건: {sorted(missing)[:5]}…")

    before = pd.to_numeric(df.label, errors="coerce").notna().sum()
    df.loc[hit, "label"] = df.loc[hit, "_key"].map(m.label).values
    df.loc[hit, "category"] = df.loc[hit, "_key"].map(m.category).fillna("").values
    # 검수자·검수일 흔적을 notes 뒤에 덧붙인다 (추적용).
    # 재실행해도 같은 스탬프가 두 번 붙지 않도록 이미 있으면 건너뛴다.
    stamp = df.loc[hit, "_key"].map(lambda k: f"[검수 {m.at[k, 'reviewer']} {m.at[k, 'reviewed_at']}] {m.at[k, 'note']}")
    notes = df.loc[hit, "notes"].fillna("").astype(str)
    need = [s not in n for n, s in zip(notes, stamp)]
    df.loc[hit, "notes"] = [
        (n + " | " + s).strip(" |") if add else n
        for n, s, add in zip(notes, stamp, need)
    ]

    df = df.drop(columns="_key")
    # 라벨을 0.0/1.0 대신 0/1 정수로 저장 (빈칸은 그대로 빈칸)
    df["label"] = pd.to_numeric(df.label, errors="coerce").astype("Int64")
    out = Path(args.out).expanduser() if args.out else ds_path
    df.to_csv(out, index=False, encoding="utf-8-sig")

    after = pd.to_numeric(df.label, errors="coerce").notna().sum()
    l = pd.to_numeric(df.label, errors="coerce")
    print("=" * 58)
    print(f"적용: {int(hit.sum())}행  |  라벨 완료 {before} → {after}")
    print(f"저장: {out}  (피싱 {int((l == 1).sum())} / 정상 {int((l == 0).sum())} / "
          f"검수대기 {int(l.isna().sum())})")
    cat = df[l == 1].category.replace("", pd.NA).dropna()
    if len(cat):
        print("\n피싱 유형 분포:")
        print(cat.value_counts().to_string())
    neg_cat = df[l == 0].category.replace("", pd.NA).dropna()
    if len(neg_cat):
        print("\n정상 소분류 분포 (광고/안내·알림/공지/기타):")
        print(neg_cat.value_counts().to_string())


if __name__ == "__main__":
    main()
