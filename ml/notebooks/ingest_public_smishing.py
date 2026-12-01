"""공개 스미싱 데이터셋(Ez-Sy01 KOR_phishing_Detect-Dataset)에서 **쓸 수 있는 양성만** 뽑는다.

원본: `origin/ml/jiho/data` 브랜치의 `ml/data/collected/kor_smishing/smishing_dataset.csv`
      (43,209행 = 스미싱 615 + 정상 42,594)
      ↑ 지호가 올린 것. **브랜치를 통째로 머지하면 안 된다** —
        공개셋을 `collected/`(팀 직접수집·held-out 원천)에 넣은 상태라 규칙 위반.

원본에서 꺼내는 법:
    git show origin/ml/jiho/data:ml/data/collected/kor_smishing/smishing_dataset.csv > /tmp/jiho.csv

═══ 왜 615건을 다 안 쓰는가 (608건 전수 검토 결과) ═══

정상 42,594건: **문자가 아니라 인터넷 댓글.** URL 0%, [Web발신] 0%.
    → 전량 폐기. 우리 정상 대조군은 실수집분이 분포상 정확하다.

스미싱 615건(중복 제거 608)은 세 덩어리로 갈린다:
    A 링크형 사칭 피싱  207건 — 택배·건강검진·경찰청·질병관리청·코인원·가짜결제승인  → 채택
    B 메신저피싱        89건 — "엄마 나 폰 고장나서…" 계좌·상품권·원격제어앱 유도    → 채택
    C 링크 없는 스팸   312건 — 불법 대부광고·작업대출·구인(대포통장) 유인            → **학습 제외**

    C를 label=1로 넣으면 안 되는 이유(실측):
                     C(피싱라벨)   실제 정상광고   A(진짜 피싱)
        (광고) 표기       77%          70%          3%
        무료거부          75%          70%          5%
        평균 길이        465자        443자        90자
        URL 포함          0%          83%        100%
    → C와 진짜 정상 광고는 표면상 구별이 안 되고, 유일한 차이인 URL이 **방향이 반대**다.
      그대로 학습하면 모델이 "URL 있으면 정상, 없으면 피싱"을 배운다.
      C는 버리지 않고 별도 파일로 보관한다(대출사기 유형을 다룰 때 재사용).

사용:
    python ml/notebooks/ingest_public_smishing.py \\
        --src /tmp/jiho.csv \\
        --out-phishing ml/data/public/ezsy01_phishing_20260808.csv \\
        --out-loanspam ml/data/public/ezsy01_loanspam_20260808.csv
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parent))
from extract_imessage import bucket_of, suspicion  # noqa: E402
from merge_collected import mask_pii, normalize  # noqa: E402

# 링크(스킴 없는 맨 도메인 포함 — 스미싱은 'aec.dutr.cool' 처럼 대놓고 쓴다)
URL = (r'https?://|www\.|[a-z0-9\-]{2,}\.'
       r'(?:com|kr|net|xyz|top|info|me|gl|ly|cc|link|club|guru|tech|shop|site|live|pro|'
       r'host|wiki|mba|today|zone|buzz|space|fund|market|cloud|sale|video|vin|website|'
       r'mobi|kim|show|su|in|to|gg|id|la|do|cn|vu|monster|red|be|is|im|es)(?:[/?]|\b)')
# 메신저피싱(가족·지인 사칭) — 링크가 없어도 우리가 잡아야 하는 유형
FAMILY = (r'엄마|아빠|누나|언니|오빠|장모|숙모|삼촌|형수|'
          r'폰이? ?(?:고장|망가|액정)|문자나라|카톡추가|기프트카드|문화상품권')

# 전수 검토에서 나온 오라벨 의심 — 라벨을 비워 검수 대기로 돌린다
SUSPECT_MISLABEL = {
    "남동구자원봉사센터": "공공기관 백신 안내로 보임(구체적 대상·일정·Google Forms)",
    "암호 화폐 거래소 빗썸": "링크가 진짜 www.bithumb.com + 무료수신거부 번호 있음",
    "prerin.com": "청첩장 — 사칭인지 실제인지 불명",
}


def classify(text: str) -> str:
    import re
    if re.search(FAMILY, text):
        return "B_메신저피싱"
    if re.search(URL, text, re.I):
        return "A_링크형피싱"
    return "C_대출구인스팸"


def to_schema(df: pd.DataFrame, label, source: str, src_name: str,
              collected_at: str, prefix: str) -> pd.DataFrame:
    scored = [suspicion(t, replied=False, stype="기타") for t in df.text]
    out = pd.DataFrame({
        "text": df.text.values,
        "label": label,
        "category": df.seg.values,
        "source": source,
        "synthetic": 0,
        "collected_at": collected_at,
        "bucket": [bucket_of(t, False, "기타") for t in df.text],
        "suspicion": [s for s, _ in scored],
        "signals": ["|".join(w) for _, w in scored],
        "orig_file": src_name,
        "notes": df.note.values,
    })
    out.insert(0, "id", [f"{prefix}-{i:04d}" for i in range(1, len(out) + 1)])
    return out


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", required=True, help="smishing_dataset.csv 경로")
    ap.add_argument("--out-phishing", required=True, help="A+B 학습용 출력")
    ap.add_argument("--out-loanspam", help="C 보관용 출력 (생략 시 저장 안 함)")
    ap.add_argument("--collected-at", default="2026-08-08")
    args = ap.parse_args()

    raw = pd.read_csv(Path(args.src).expanduser())
    src_name = Path(args.src).name
    print(f"원본 {len(raw)}행  (스미싱 {int((raw['class']==1).sum())} / "
          f"정상 {int((raw['class']==0).sum())})")
    print("  정상 42,594건은 문자가 아니라 인터넷 댓글 → 전량 폐기")

    df = raw[raw["class"] == 1][["content"]].copy()
    df["text"] = df.content.astype(str).map(mask_pii)
    df["_n"] = df.text.map(normalize)
    dup = int(df["_n"].duplicated().sum())
    df = df.drop_duplicates("_n").drop(columns=["_n", "content"]).reset_index(drop=True)
    print(f"  양성 중복 제거: {dup} → {len(df)}행")

    df["seg"] = df.text.map(classify)
    df["note"] = ""
    for key, why in SUSPECT_MISLABEL.items():
        hit = df.text.str.contains(key, regex=False)
        df.loc[hit, "note"] = f"⚠️검수필요: {why}"
        print(f"  오라벨 의심 표시: {key!r} {int(hit.sum())}건")

    print()
    for seg, n in df.seg.value_counts().sort_index().items():
        print(f"  {seg:16s} {n:4d}")

    ab = df[df.seg != "C_대출구인스팸"].reset_index(drop=True)
    c = df[df.seg == "C_대출구인스팸"].reset_index(drop=True)

    # 오라벨 의심 행만 label을 비워 검수 대기로
    lab = pd.Series([1] * len(ab), dtype="Int64")
    lab[ab.note.ne("").values] = pd.NA

    out_ab = to_schema(ab, lab, "공개셋_EzSy01", src_name, args.collected_at, "e")
    p = Path(args.out_phishing).expanduser(); p.parent.mkdir(parents=True, exist_ok=True)
    out_ab.to_csv(p, index=False, encoding="utf-8-sig")
    print("\n" + "=" * 66)
    print(f"학습용 양성 : {p}  ({len(out_ab)}행, 그중 검수대기 {int(lab.isna().sum())})")

    if args.out_loanspam:
        out_c = to_schema(c, pd.NA, "공개셋_EzSy01_대출스팸", src_name,
                          args.collected_at, "s")
        out_c["notes"] = "학습 제외 — 정상 광고와 표면 구별 불가, URL 신호가 반대"
        q = Path(args.out_loanspam).expanduser(); q.parent.mkdir(parents=True, exist_ok=True)
        out_c.to_csv(q, index=False, encoding="utf-8-sig")
        print(f"보관(학습X): {q}  ({len(out_c)}행)")

    print("\n⚠️ 둘 다 ml/data/collected/ 에 넣지 말 것 — 공개셋이라 팀 held-out 원천이 아니다.")


if __name__ == "__main__":
    main()
