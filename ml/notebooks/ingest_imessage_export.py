"""다른 사람 맥에서 뽑은 **chat.db 전량 추출본(xlsx)**을 수집 스키마로 변환한다.

입력: `messages_full_classified.xlsx` 의 `상세정보` 시트
      (message_id·datetime_kst·direction·sender_or_handle·chat_identifier·
       service·content·class·phishing_probability·classification_reason·attachment_count)

⚠️ **이 파일은 `ingest_ui_scroll.py` 산출물을 대체한다(병행 금지).**
   UI 스크롤본은 대화목록 프리뷰라 본문이 잘려 있었다. 실측 대조 결과 431건 중
   198건 완전일치 + 131건이 "잘린 같은 문자". 둘 다 넣으면 잘린 중복이 섞인다.

라벨 방침:
  - `class=1` 27건은 **전수 육안 확인 완료 → label=1 채택.** 결제·카드 사칭,
    LINE/로맨스 유인, 성인 유인, 도박 환전, 리딩방. 오라벨 없음.
  - `class=0` 은 **라벨을 박지 않는다.** 근거가 "강한 피싱 유도 신호 없음"이라는
    규칙이라, 그대로 0을 박으면 모델이 그 규칙을 외운다. bucket/suspicion 힌트만.
  - `phishing_probability` 도 자동 스코어라 라벨로 쓰지 않고 notes에만 남긴다.

제외 대상:
  - `direction='발신'` — 본인이 쓴 메시지. 우리가 분류할 대상이 아니다.
  - **사적 대화** — 내가 답장한 적 있는 chat_identifier 전량(본인 데이터가 아님).
    `extract_imessage.py` 와 동일 기준.
  - **Apple 요약문** — 본문이 U+FFFC(￼)로 시작하는 행은 원문 문자가 아니라
    Apple Intelligence가 만든 알림 요약이다. 학습셋에 들어가면 오염.

사용:
    python ml/notebooks/ingest_imessage_export.py \\
        --src ~/Downloads/messages_full_classified.xlsx \\
        --source 이미르 \\
        --out ml/data/imessage_full_20260808.csv
"""
from __future__ import annotations

import argparse
import hashlib
import sys
from pathlib import Path

import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parent))
from extract_imessage import bucket_of, sender_type, suspicion  # noqa: E402
from merge_collected import mask_pii, normalize  # noqa: E402

APPLE_SUMMARY = "￼"   # 요약문 앞에 붙는 오브젝트 치환 문자


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", required=True)
    ap.add_argument("--sheet", default="상세정보")
    ap.add_argument("--source", default="이미르")
    ap.add_argument("--out", required=True)
    ap.add_argument("--collected-at", default="2026-08-08")
    ap.add_argument("--keep-personal", action="store_true")
    args = ap.parse_args()

    src = Path(args.src).expanduser()
    d = pd.read_excel(src, sheet_name=args.sheet)
    print(f"원본 {len(d)}행  ({d.datetime_kst.min():%Y-%m-%d} ~ {d.datetime_kst.max():%Y-%m-%d})")

    # 1) 발신 제외
    sent = int((d.direction == "발신").sum())
    d = d[d.direction == "수신"].copy()
    print(f"  발신 제외      : {sent}")

    # 2) 사적 대화 제외 (내가 답장한 적 있는 상대)
    replied = set(pd.read_excel(src, sheet_name=args.sheet)
                  .query("direction == '발신'").chat_identifier.dropna())
    personal = d.chat_identifier.isin(replied)
    if not args.keep_personal:
        print(f"  사적 대화 제외 : {int(personal.sum())}  (--keep-personal 로 복원)")
        d = d[~personal].copy()

    # 3) Apple 요약문 제외
    d["content"] = d.content.astype(str)
    summ = d.content.str.startswith(APPLE_SUMMARY)
    print(f"  Apple 요약문 제외: {int(summ.sum())}  (원문 아님)")
    d = d[~summ & d.content.str.strip().ne("")]

    # 4) 마스킹 + 중복 제거
    d["text"] = d.content.map(mask_pii)
    d["_n"] = d.text.map(normalize)
    dup = int(d["_n"].duplicated().sum())
    d = d.drop_duplicates("_n").drop(columns="_n").reset_index(drop=True)
    print(f"  중복 제거      : {dup}")

    # 5) 라벨: class=1(전수 확인 완료)만 채택, 나머지는 검수 대기
    label = pd.Series(pd.NA, index=d.index, dtype="Int64")
    label[d["class"] == 1] = 1

    stype = [sender_type(str(s)) for s in d.sender_or_handle]
    scored = [suspicion(t, False, st) for t, st in zip(d.text, stype)]
    out = pd.DataFrame({
        "id": [f"f-{i:05d}" for i in range(1, len(d) + 1)],
        "text": d.text.values,
        "label": label.values,
        "category": "",
        "source": args.source,
        "synthetic": 0,
        "collected_at": [str(x)[:10] for x in d.datetime_kst],
        "bucket": [bucket_of(t, False, st) for t, st in zip(d.text, stype)],
        "suspicion": [s for s, _ in scored],
        "signals": ["|".join(w) for _, w in scored],
        "orig_file": src.name,
        "notes": [f"sender={hashlib.sha1(str(s).encode()).hexdigest()[:8]}/{st}; "
                  f"svc={sv}; auto_p={p}; auto={r}"
                  for s, st, sv, p, r in zip(d.sender_or_handle, stype, d.service,
                                             d.phishing_probability, d.classification_reason)],
    })

    p = Path(args.out).expanduser(); p.parent.mkdir(parents=True, exist_ok=True)
    out.to_csv(p, index=False, encoding="utf-8-sig")
    print("=" * 60)
    print(f"저장: {p}  ({len(out)}행)")
    print(f"  라벨 완료(피싱) {int(label.notna().sum())} / 검수 대기 {int(label.isna().sum())}")
    print(out.bucket.value_counts().sort_index().to_string())


if __name__ == "__main__":
    main()
