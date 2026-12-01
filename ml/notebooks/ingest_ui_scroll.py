"""메시지 앱 UI 스크롤로 긁은 JSON을 수집 데이터셋 스키마로 변환한다.

⚠️ **폐기 예정 — 같은 폰의 chat.db 전량 추출본이 있으면 그걸 써라**
   (`ingest_imessage_export.py`). UI 프리뷰는 본문이 잘린다: 실측 대조 결과
   431건 중 198건 완전일치 + 131건이 "잘린 같은 문자"였다. 둘을 병행하면
   잘린 중복이 데이터셋에 섞인다. chat.db에 접근할 수 없는 폰에만 쓸 것.


입력: `messages_ui_scroll_first_pass.json` 형태
      (대화목록 프리뷰 = 스레드당 최신 1건. 전체 이력 아님)

이 스크립트가 원본 JSON에 하는 일:
  1) `text`가 `발신자, Unread, 본문, 타임스탬프` 로 글루된 UI 문자열이라 **본문만 파싱**
  2) 사적 대화 제외 (DATA_COLLECTION 개인정보 방침 — 본인 데이터가 아님)
  3) 발신번호는 원문 미저장, sha1 해시만
  4) ⚠️ **원본의 자동 라벨(class/risk_score)은 버린다.** 규칙 기반 자동 라벨이라
     모델이 그 규칙을 그대로 외운다. 실제로 원본 label=1 9건 중 대부분이
     정상 2FA(Apple·Revolut·Activision)를 '국제발신'만 보고 오라벨한 것.
     참고용으로 `notes`에만 남기고 `label`은 비운다(검수 대기).

사용:
    python ml/notebooks/ingest_ui_scroll.py \
        --src ~/Downloads/messages_ui_scroll_first_pass.json \
        --source 이미르 \
        --out ml/data/ui_scroll_20260807.csv
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path

import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parent))
from extract_imessage import bucket_of, suspicion  # noqa: E402
from merge_collected import mask_pii, normalize  # noqa: E402

# UI가 본문 앞뒤에 끼워넣는 상태 라벨 / 자동응답
UI_NOISE = [
    "Unread", "Summary", "Read", "Delivered", "Draft",
    "Sorry, I can't talk right now.",
]
# 끝에 붙는 타임스탬프: "1:47 PM" | "7/31/26" | "Monday" | "Yesterday"
TAIL_TIME = re.compile(
    r",\s*(\d{1,2}:\d{2}\s*[AP]M|\d{1,2}/\d{1,2}/\d{2,4}|"
    r"Mon|Tue|Wed|Thu|Fri|Sat|Sun)[a-z]*day?\s*$|"
    r",\s*(\d{1,2}:\d{2}\s*[AP]M|\d{1,2}/\d{1,2}/\d{2,4}|Yesterday|Today)\s*$",
    re.I,
)

# 발신자가 저장된 이름이어도 기관/브랜드면 사적 대화가 아니다.
ORG_NAME = re.compile(
    r"카드|은행|택배|통운|우체국|보험|증권|병원|약국|대학|학교|교육|"
    r"통신|텔레콤|KT|SKT|LG|쿠팡|배민|배달|네이버|카카오|토스|"
    r"botplatform|service|noreply|알림|고객|센터|공지",
    re.I,
)
# 문서/광고 문자임을 드러내는 표지 — 이게 있으면 사적 대화가 아니다.
BULK_MARK = re.compile(r"\[Web발신\]|\[국제발신\]|\(광고\)|수신거부|무료거부")
# 택배기사·배달기사 안내. 개인 휴대폰 번호로 오지만 사적 대화가 아니고,
# **택배 사칭 스미싱의 정상 대조군**이라 우리한테 제일 값진 정상 데이터다.
DELIVERY_NOTICE = re.compile(
    r"택배|배송|배달|운송장|문\s*앞|문앞|부재중이신|위탁장소|수령|반품|"
    r"주문하신|두고\s*갑니다|두고갑니다|배송완료|배송지"
)
# 파싱 후 본문이 UI 부스러기만 남은 행 (요일·첨부표시 등)
JUNK_BODY = re.compile(
    r"^(\[제목없음\]|Message:?|Attachments?:.*|"
    r"(Mon|Tues|Wednes|Thurs|Fri|Satur|Sun)day|Yesterday|Today)$", re.I)


def parse_body(raw: str, sender: str) -> str:
    """UI 문자열에서 본문만 뽑는다."""
    t = raw.strip()
    if t.startswith(sender):
        t = t[len(sender):].lstrip(", ").strip()
    for _ in range(3):  # "Unread, Summary, " 처럼 겹칠 수 있음
        for noise in UI_NOISE:
            if t.startswith(noise):
                t = t[len(noise):].lstrip(", ").strip()
    prev = None
    while prev != t:  # 타임스탬프가 두 번 붙은 행 대비
        prev = t
        t = TAIL_TIME.sub("", t).strip()
    return t.strip(" ,")


def sender_kind(sender: str) -> str:
    s = re.sub(r"[^0-9]", "", sender or "")
    if "@" in (sender or ""):
        return "AppleID"
    if not s or not re.fullmatch(r"[+0-9()\-. ]+", (sender or "").strip()):
        return "이름저장"
    if s.startswith("8210") or s.startswith("010"):
        return "휴대폰"
    if len(s) <= 8:
        return "단축번호"
    return "기타"


def is_personal(sender: str, body: str, kind: str) -> bool:
    """사적 대화 판정. 애매하면 제외 쪽으로 (본인 데이터가 아니므로 보수적으로)."""
    if BULK_MARK.search(body):
        return False
    if kind == "이름저장" and not ORG_NAME.search(sender):
        return True
    if kind == "휴대폰" and DELIVERY_NOTICE.search(body):
        return False   # 택배/배달 안내는 보존 (사칭 스미싱의 대조군)
    # 링크도 없고 대량발송 표지도 없는 짧은 구어체 = 개인 문자
    if not re.search(r"https?://|www\.", body) and len(body) < 60:
        if kind in ("휴대폰", "이름저장", "AppleID"):
            return True
    return False


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", required=True)
    ap.add_argument("--source", default="이미르", help="수집자 태그")
    ap.add_argument("--out", required=True)
    ap.add_argument("--collected-at", default="2026-08-07")
    ap.add_argument("--keep-personal", action="store_true",
                    help="사적 대화도 포함 (기본: 제외)")
    args = ap.parse_args()

    data = json.loads(Path(args.src).expanduser().read_text(encoding="utf-8"))
    rows = data["conversations"]
    print(f"원본 {len(rows)}행  ({data['metadata']['method']})")

    recs, dropped_personal, dropped_empty = [], 0, 0
    for x in rows:
        sender = x.get("sender", "") or ""
        body = parse_body(x.get("text", "") or "", sender)
        if not body or JUNK_BODY.match(body):
            dropped_empty += 1
            continue
        kind = sender_kind(sender)
        if is_personal(sender, body, kind) and not args.keep_personal:
            dropped_personal += 1
            continue

        body = mask_pii(body)
        s, why = suspicion(body, replied=False, stype=kind)
        recs.append({
            "text": body,
            "label": pd.NA,                      # ← 자동 라벨 안 박음. 검수 대기.
            "category": "",
            "source": args.source,
            "synthetic": 0,
            "collected_at": args.collected_at,
            "bucket": bucket_of(body, False, kind),
            "suspicion": s,
            "signals": "|".join(why),
            "orig_file": Path(args.src).name,
            "notes": f"sender={hashlib.sha1(sender.encode()).hexdigest()[:8]}"
                     f"/{kind}; ui_hint={x.get('classification_detail','')}"
                     f"({x.get('class','')})",
        })

    df = pd.DataFrame(recs)
    df["_n"] = df.text.map(normalize)
    dup = int(df["_n"].duplicated().sum())
    df = df.drop_duplicates("_n", keep="first").drop(columns="_n").reset_index(drop=True)
    df.insert(0, "id", [f"u-{i:04d}" for i in range(1, len(df) + 1)])
    df = df[["id", "text", "label", "category", "source", "synthetic",
             "collected_at", "bucket", "suspicion", "signals", "orig_file", "notes"]]

    out = Path(args.out).expanduser()
    out.parent.mkdir(parents=True, exist_ok=True)
    df.to_csv(out, index=False, encoding="utf-8-sig")

    print(f"  빈 본문 제거   : {dropped_empty}")
    print(f"  사적 대화 제외 : {dropped_personal}"
          + ("  (--keep-personal 로 복원)" if not args.keep_personal else ""))
    print(f"  중복 제거      : {dup}")
    print("=" * 56)
    print(f"저장: {out}  ({len(df)}행, 전부 검수 대기)")
    print(df.bucket.value_counts().sort_index().to_string())


if __name__ == "__main__":
    main()
