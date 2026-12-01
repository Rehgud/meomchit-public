"""Phone Link(휴대폰과 연결)로 뽑은 분류 완료 문자 CSV를 수집 스키마로 변환한다.

입력: `phone_link_messages_classified.csv`  (context, category, class)

⚠️ **라벨 규약이 우리와 다르다.**
   원본:  class=1 → "광고 / 스팸",  class=0 → "정상"
   우리:  label=1 → **피싱/스미싱**, label=0 → 정상
   → 원본 class=1(광고)을 그대로 가져오면 SKT 특가·헌혈 안내·쿠팡이츠 이벤트가
     전부 '피싱 양성'이 된다. **원본 class는 폐기하고 전 행 label=0**,
     원본 광고/스팸 구분은 `category` 로만 보존한다.
   (전 39행 육안 확인 결과 실제 피싱 0건. 새 파일을 넣을 땐 반드시 다시 확인할 것 —
    `--assume-benign` 없이 돌리면 라벨을 비워 검수 대기로 둔다.)

이 데이터의 값어치: **URL 달린 진짜 정상 광고 문자**다. 공개셋(Ez-Sy01)은
정상에 URL이 0%라 "URL=스미싱"을 학습시키는데, 그 편향을 상쇄하는 대조군이다.

사용:
    python ml/notebooks/ingest_phone_link.py \
        --src ~/Downloads/phone_link_messages_classified.csv \
        --source 노가언 --assume-benign \
        --out ml/data/phone_link_20260808.csv
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parent))
from extract_imessage import bucket_of, suspicion  # noqa: E402
from merge_collected import mask_pii, normalize  # noqa: E402

# 원본 category → 우리 category (라벨은 둘 다 0)
CATEGORY_MAP = {"광고 / 스팸": "광고", "광고/스팸": "광고", "정상": ""}


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", required=True)
    ap.add_argument("--source", default="노가언")
    ap.add_argument("--out", required=True)
    ap.add_argument("--collected-at", default="2026-08-08")
    ap.add_argument("--assume-benign", action="store_true",
                    help="전 행을 정상(0)으로 확정. 육안 확인을 끝낸 파일에만 쓸 것. "
                         "없으면 라벨을 비워 검수 대기로 둔다.")
    args = ap.parse_args()

    src = Path(args.src).expanduser()
    df = pd.read_csv(src)
    print(f"원본 {len(df)}행  |  원본 class 분포(=광고/스팸 여부): "
          f"{df['class'].value_counts().to_dict()}")

    df["text"] = df.context.astype(str).map(mask_pii)
    df["category"] = df.category.map(lambda c: CATEGORY_MAP.get(str(c).strip(), ""))
    # ← 원본 class는 여기서 버린다 (광고 ≠ 피싱)
    df["label"] = 0 if args.assume_benign else pd.NA

    scored = [suspicion(t, replied=False, stype="기타") for t in df.text]
    df["suspicion"] = [s for s, _ in scored]
    df["signals"] = ["|".join(w) for _, w in scored]
    df["bucket"] = [bucket_of(t, False, "기타") for t in df.text]
    df["source"] = args.source
    df["synthetic"] = 0
    df["collected_at"] = args.collected_at
    df["orig_file"] = src.name
    df["notes"] = "원본 class(광고/스팸)는 피싱 라벨이 아니라 폐기함"

    before = len(df)
    df["_n"] = df.text.map(normalize)
    df = df.drop_duplicates("_n", keep="first").drop(columns=["_n", "context", "class"])
    df = df.reset_index(drop=True)
    df.insert(0, "id", [f"p-{i:04d}" for i in range(1, len(df) + 1)])
    df = df[["id", "text", "label", "category", "source", "synthetic",
             "collected_at", "bucket", "suspicion", "signals", "orig_file", "notes"]]

    out = Path(args.out).expanduser()
    out.parent.mkdir(parents=True, exist_ok=True)
    df.to_csv(out, index=False, encoding="utf-8-sig")

    print(f"   중복 제거: {before - len(df)}")
    print("=" * 56)
    print(f"저장: {out}  ({len(df)}행, 전부 label="
          + ("0 정상 확정)" if args.assume_benign else "비움 → 검수 대기)"))
    print(df.category.replace("", "정상").value_counts().to_string())
    # 우리 룰이 이 '정상'들을 어떻게 보는지 = 오탐 점검
    fp = df[df.bucket.isin(["1_고위험", "2_중위험"])]
    if len(fp):
        print(f"\n⚠️  정상인데 우리 룰이 중·고위험으로 본 행: {len(fp)}건 (룰 오탐 케이스)")
        for _, r in fp.head(8).iterrows():
            print(f"   [{r.suspicion}] {r.signals[:44]:46s} {str(r.text)[:60]}")


if __name__ == "__main__":
    main()
