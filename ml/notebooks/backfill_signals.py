"""`suspicion`/`signals`/`bucket` 이 비어 있는 행을 채운다.

**왜 필요한가.** 자동 점수는 `extract_imessage.py` 에만 구현돼 있고,
`merge_collected.py`(팀원 업로드 xlsx/csv) 경로엔 없다. 그래서 통합본 5,441행 중
**172행이 신호 없이** 들어와 있었다 (김대연 80 · 노가언 79 · 국지호 13).

이 172행은 팀원이 라벨을 붙여서 올린 거라 **검수는 이미 끝난 상태**다.
문제는 검수 우선순위가 아니라 **룰 엔진 평가 커버리지**다 —
확정 피싱 80건 중 35건(44%)이 `signals` 없이 있어서
"단축URL이 양성 몇 건을 잡았나" 같은 집계에서 통째로 빠진다.

⚠️ **한계 — 이 경로엔 대화 이력도 발신번호도 없다.**
`양방향대화(-)`(−3)와 `개인번호발신+링크`(+1)는 판정 자체가 불가능해서 항상 미적용이다.
즉 iMessage 경로와 **점수가 동일 기준이 아니다.** 구별할 수 있도록
`signals` 끝에 `추정(대화이력없음)` 토큰을 붙인다. 신호별 정밀도를 낼 때는
이 토큰이 있는 행을 따로 집계할 것.

사용:
    # 제자리 백필 (id 안 바뀜, 손라벨 소실 없음)
    python ml/notebooks/backfill_signals.py --csv ml/data/collected/dataset_20260824.csv

    # 미리보기만
    python ml/notebooks/backfill_signals.py --csv ... --dry-run

`build_dataset.py` 가 재빌드 때 이 모듈을 호출하므로, 새 소스를 붙여도 자동으로 채워진다.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parent))
from extract_imessage import bucket_of, suspicion  # noqa: E402

# 추정 경로 표시. 이게 붙은 행은 대화 이력 기반 신호 2개가 빠져 있다.
ESTIMATED = "추정(대화이력없음)"

_STYPE = re.compile(r"sender=[0-9a-f]+/(\S+?)[;,\s]")


def sender_type(notes: str) -> str:
    """notes 에 발신자 유형이 남아 있으면 쓰고, 없으면 '기타'."""
    m = _STYPE.search(str(notes))
    return m.group(1) if m else "기타"


def backfill(df: pd.DataFrame, verbose: bool = True) -> int:
    """suspicion 이 빈 행을 제자리에서 채운다. 채운 행 수를 반환."""
    for c in ("suspicion", "signals", "bucket", "notes"):
        if c not in df.columns:
            df[c] = ""

    need = df.suspicion.isna() | df.suspicion.astype(str).str.strip().eq("")
    if not need.any():
        if verbose:
            print("   백필 대상 없음 (모든 행에 signals 있음)")
        return 0

    for idx in df.index[need]:
        text = str(df.at[idx, "text"])
        stype = sender_type(df.at[idx, "notes"])
        # replied 는 이 경로에서 알 수 없다 → False 고정 (위 한계 참고)
        score, why = suspicion(text, replied=False, stype=stype)
        why.append(ESTIMATED)
        df.at[idx, "suspicion"] = score
        df.at[idx, "signals"] = "|".join(why)
        df.at[idx, "bucket"] = bucket_of(text, replied=False, stype=stype)

    n = int(need.sum())
    if verbose:
        filled = df.loc[need]
        print(f"   신호 백필: {n}행  ({ESTIMATED} 표시)")
        print("     버킷:", filled.bucket.value_counts().sort_index().to_dict())
    return n


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--csv", required=True, help="제자리 백필할 통합본 CSV")
    ap.add_argument("--dry-run", action="store_true", help="저장하지 않고 결과만 출력")
    args = ap.parse_args()

    path = Path(args.csv).expanduser()
    df = pd.read_csv(path, dtype=str)

    n = backfill(df)
    if n == 0:
        return

    lab = pd.to_numeric(df.label, errors="coerce")
    est = df.signals.fillna("").str.contains(ESTIMATED, regex=False)
    print("\n" + "=" * 60)
    print(f"백필된 {n}행 중 확정 피싱 {int((lab[est] == 1).sum())} / 정상 {int((lab[est] == 0).sum())}")
    print("\n백필분 신호 빈도:")
    sig = (df.loc[est, "signals"].str.split("|").explode()
             .str.split(":").str[0].value_counts())
    print(sig[sig.index != ESTIMATED].to_string())

    if args.dry_run:
        print("\n(--dry-run — 저장 안 함)")
        return
    df.to_csv(path, index=False, encoding="utf-8-sig")
    print(f"\n저장: {path}")


if __name__ == "__main__":
    main()
