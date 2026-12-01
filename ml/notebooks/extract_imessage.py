"""macOS 메시지 앱(chat.db)에서 수신 문자를 추출한다.

- `text` 컬럼 + `attributedBody`(NSKeyedArchiver 바이너리) 양쪽 모두 디코딩
- 개인정보 마스킹 (merge_collected.mask_pii 재사용 + 발신번호는 해시로만 보관)
- 라벨은 **자동으로 박지 않는다.** 검수용 `bucket` 힌트만 부여.
  (자동 라벨링은 데이터 오염 — DATA_COLLECTION.md 3원칙)

사용:
    python ml/notebooks/extract_imessage.py --out ml/data/imessage_20260807.csv
"""
from __future__ import annotations

import argparse
import hashlib
import os
import re
import sqlite3
import sys
from pathlib import Path

import pandas as pd
import typedstream

sys.path.insert(0, str(Path(__file__).resolve().parent))
from merge_collected import mask_pii, normalize  # noqa: E402

DB_PATH = "~/Library/Messages/chat.db"

# Apple epoch(2001-01-01) → Unix epoch 보정
APPLE_EPOCH = 978307200


def decode_body(blob: bytes | None) -> str | None:
    """attributedBody(typedstream)에서 본문 문자열을 뽑는다."""
    if not blob:
        return None
    try:
        ts = typedstream.unarchive_from_data(blob)
    except Exception:
        return None
    for c in ts.contents:
        for v in getattr(c, "values", []):
            s = getattr(v, "value", None)
            if isinstance(s, str) and s.strip():
                return s
    return None


def sender_hash(sender: str | None) -> str:
    """발신번호 원문은 저장하지 않는다 (개인정보). 그룹핑용 해시만."""
    if not sender:
        return ""
    return hashlib.sha1(sender.encode()).hexdigest()[:8]


def sender_type(sender: str | None) -> str:
    s = (sender or "").replace("+", "").replace("-", "")
    if "@" in (sender or ""):
        return "AppleID"
    if len(s) <= 8:
        return "단축번호"
    if s.startswith("8210") or s.startswith("010"):
        return "휴대폰"
    return "기타"


# --- 스미싱 신호 ------------------------------------------------------------
# 단축 URL 서비스 (실제 스미싱이 압도적으로 많이 씀)
SHORTENERS = r"(me2\.kr|iii\.im|bit\.ly|buly\.kr|han\.gl|vvd\.bz|url\.kr|abit\.ly|c11\.kr|zrr\.kr|tinyurl|is\.gd|t\.me|open\.kakao)"
# 사기 유형별 키워드
SCAM_WORDS = [
    "급등", "상한가", "추천주", "리딩", "수익률", "종목", "무료체험방", "선착순 마감",
    "해외선물", "코인", "투자", "대출", "저금리", "한도조회", "당첨", "경품",
    "미납", "연체", "압류", "출석요구", "고소", "수사", "명의도용", "계정이 정지",
    "본인확인", "인증 실패", "해외에서 로그인", "택배 주소불명", "반송",
]
# 필터 회피용 난독화.
# 유사문자(수학기호·키릴·합자)는 정상 문자에 거의 안 나와서 그 자체로 신호다.
LOOKALIKE = r"[\U0001D400-\U0001D7FF]|[ḺŃІЕАОРСХԁ]"
# 구두점 삽입(급/등, 상.한.가)은 **그것만으로는 신호가 아니다.**
# 한국어는 '구매/취소', '주말/공휴일', '전혈·혈소판'처럼 슬래시·가운뎃점을
# 일상적으로 쓴다. 실제로 이 패턴만 보다가 정상 문자 566행(전체 17%)이
# 오탐됐다. → 구두점을 걷어냈을 때 **비로소 사기 키워드가 드러날 때만** 신호.
PUNCT_IN_WORD = re.compile(r"(?<=[가-힣])[./|·ㆍ](?=[가-힣])")

# 정상 발신이 거의 확실한 기관/브랜드 (공지·배송·인증)
KNOWN_SENDERS = [
    "CJ대한통운", "한진택배", "롯데택배", "우체국", "로젠택배",
    "KT", "SKT", "LG U+", "국민은행", "KB국민", "하나은행", "하나카드", "하나Pay",
    "신한", "우리은행", "농협", "삼성카드", "현대카드", "롯데카드", "토스", "카카오뱅크",
    "경기과학기술대학교", "쿠팡", "배달의민족", "컬리", "네이버", "카카오",
]


def suspicion(text: str, replied: bool, stype: str) -> tuple[int, list[str]]:
    """스미싱 의심 점수와 근거. 최종 라벨 아님 — 검수 우선순위용."""
    score, why = 0, []
    if re.search(SHORTENERS, text, re.I):
        score += 4; why.append("단축URL")
    if "국제발신" in text:
        score += 3; why.append("국제발신")
    if re.search(LOOKALIKE, text):
        score += 2; why.append("유사문자")
    # 구두점을 걷어내야 사기 키워드가 보이면 = 필터 회피 시도
    unpunct = PUNCT_IN_WORD.sub("", text)
    evaded = [w for w in SCAM_WORDS if w in unpunct and w not in text]
    if evaded:
        score += 2; why.append("난독화:" + ",".join(evaded[:2]))
    hits = [w for w in SCAM_WORDS if w in text]
    if hits:
        score += min(3, len(hits)); why.append("사기키워드:" + ",".join(hits[:3]))
    if re.search(r"https?://|www\.", text) and "수신거부" not in text:
        score += 1; why.append("링크+수신거부없음")
    if stype == "휴대폰" and not replied and re.search(r"https?://", text):
        score += 1; why.append("개인번호발신+링크")
    if any(b in text for b in KNOWN_SENDERS):
        score -= 3; why.append("기관명(-)")
    if replied and not re.search(r"https?://", text):
        score -= 3; why.append("양방향대화(-)")
    return max(0, score), why


def bucket_of(text: str, replied: bool, stype: str) -> str:
    """의심 점수 기반 검수 버킷."""
    s, _ = suspicion(text, replied, stype)
    if s >= 5:
        return "1_고위험"      # ★ 검수 1순위 — 피싱 유력
    if s >= 3:
        return "2_중위험"      # ★ 검수 2순위
    if s >= 1:
        return "3_저위험"
    if replied and not re.search(r"https?://|www\.", text):
        return "4_개인대화"    # 정상(0) 유력
    return "5_정상유력"


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", default=DB_PATH)
    ap.add_argument("--out", required=True)
    ap.add_argument("--since", default=None, help="YYYY-MM-DD 이후만")
    ap.add_argument("--keep-personal", action="store_true",
                    help="사적 대화도 포함 (기본: 내가 답장한 적 있는 상대의 메시지는 전부 제외)")
    args = ap.parse_args()

    db = os.path.expanduser(args.db)
    con = sqlite3.connect(f"file:{db}?mode=ro", uri=True)

    # 내가 답장한 적 있는 발신자 = 개인 대화 상대
    replied = {r[0] for r in con.execute("""
        SELECT DISTINCT h.id FROM message m JOIN handle h ON m.handle_id = h.ROWID
        WHERE m.is_from_me = 1""")}

    q = """
        SELECT h.id AS sender, m.text, m.attributedBody, m.service,
               datetime(m.date/1000000000 + ?, 'unixepoch', 'localtime') AS ts
        FROM message m LEFT JOIN handle h ON m.handle_id = h.ROWID
        WHERE m.is_from_me = 0
    """
    rows = con.execute(q, (APPLE_EPOCH,)).fetchall()
    con.close()

    recs = []
    decoded_from_blob = 0
    for sender, text, blob, service, ts in rows:
        body = text if (text and text.strip()) else None
        if body is None:
            body = decode_body(blob)
            if body:
                decoded_from_blob += 1
        if not body or not body.strip():
            continue
        if args.since and ts and ts[:10] < args.since:
            continue

        stype = sender_type(sender)
        recs.append({
            "text_raw": body,
            "sender_hash": sender_hash(sender),
            "sender_type": stype,
            "replied": int(sender in replied),
            "service": service,
            "received_at": (ts or "")[:10],
        })

    df = pd.DataFrame(recs)
    print(f"수신 메시지 {len(rows)}건 → 본문 있는 것 {len(df)}건 "
          f"(attributedBody에서 복원 {decoded_from_blob}건)")

    # 사적 대화 제외: 내가 답장한 적 있는 상대 = 친구·가족. 본인 데이터가 아니므로 기본 제외.
    if not args.keep_personal:
        before = len(df)
        df = df[df.replied == 0]
        print(f"사적 대화 제외: {before - len(df)}건 (양방향 대화 상대)")

    # 개인정보 마스킹
    df["text"] = df["text_raw"].map(mask_pii)
    print(f"마스킹 적용: {int((df.text_raw != df.text).sum())}행")
    df = df.drop(columns="text_raw")

    # 중복 제거
    df["_n"] = df.text.map(normalize)
    dup = int(df["_n"].duplicated().sum())
    df = df.drop_duplicates("_n", keep="first").drop(columns="_n")
    print(f"중복 제거: {dup}")

    # 검수 버킷 + 의심 점수
    scored = [suspicion(t, bool(r), s)
              for t, r, s in zip(df.text, df.replied, df.sender_type)]
    df["suspicion"] = [s for s, _ in scored]
    df["signals"] = ["|".join(w) for _, w in scored]
    df["bucket"] = [bucket_of(t, bool(r), s)
                    for t, r, s in zip(df.text, df.replied, df.sender_type)]

    df = df.sort_values(["bucket", "suspicion"], ascending=[True, False]).reset_index(drop=True)
    df.insert(0, "id", [f"msg-{i:04d}" for i in range(1, len(df) + 1)])
    df["label"] = ""        # ← 사람이 채울 것 (1=피싱, 0=정상)
    df["category"] = ""
    df["source"] = "팀장_메시지앱"
    df["synthetic"] = 0
    df = df[["id", "text", "label", "category", "bucket", "suspicion", "signals",
             "sender_type", "replied", "service", "received_at", "sender_hash",
             "source", "synthetic"]]

    out = Path(args.out).expanduser()
    out.parent.mkdir(parents=True, exist_ok=True)
    df.to_csv(out, index=False, encoding="utf-8-sig")

    print("\n" + "=" * 60)
    print(f"저장: {out}  ({len(df)}행)")
    print(df.bucket.value_counts().to_string())


if __name__ == "__main__":
    main()
