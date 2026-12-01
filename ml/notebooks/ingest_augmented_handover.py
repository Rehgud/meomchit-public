"""미르·가언 증강본(`smishing_training_fully_labeled_*.csv`)에서 **원본 메시지만** 회수한다.

**왜 증강본을 그대로 안 쓰는가.**
2026-08-23 인수본은 333,665행이지만 고유 메시지는 **2,329건**뿐이다 (143배). 99.1%가
`heavy_augmentation_experimental=true` 로, 원문 앞뒤에 중립 문맥 접두어 240종
("수신 문자:", "전달된 문자:", "문자 내용:" …)을 붙인 것이다. 본문은 바이트 단위로 동일하다.

    수신 문자:   [Web발신] 이젠 눈을 뜨세요! … [수신 문자]
    전달된 문자: [Web발신] 이젠 눈을 뜨세요! … [수신 문자]

그래서 이 증강분은 **버려도 정보 손실이 0이다.** 오히려 남겨두면 랜덤 split 시 같은 본문이
train/test 양쪽에 들어가 정확도가 가짜로 99%가 된다. 회수 대상은 고유 원본 2,329건뿐이다.

**원본 복원이 안전한 근거.** `source_text_masked` 는 source_id 당 값이 하나뿐이고(2,329/2,329),
빈 값이 없으며, `original_masked`/`external_original` 행의 `text` 와 2,328/2,328 정확히 일치한다.
접두어를 정규식으로 벗겨낼 필요가 없다.

**출력이 두 갈래인 이유.**
고유 2,329건 중 1,996건(85.7%)이 외부 HF 데이터셋 `jmjmjm3/kor-smishing-message` 이고
라이선스가 **CC BY-NC-SA 4.0**(비상업·동일조건변경허락)이다. 우리 수집분과 한 파일에 섞으면
통합본 전체가 NC-SA 에 오염돼 상용화 경로가 막히고 출처 고지도 불가능해진다. 그래서
외부분은 `ml/data/public/` 에 라이선스 컬럼을 살린 채 따로 뺀다.

**신규 팀 수집분의 label 을 왜 빈칸으로 넣는가.**
증강본의 label/category 는 사람이 검수한 게 아니라 파이프라인이 자동 배정한 값이고,
실제로 오배정이 확인됐다 (학원매물 광고·치과 안내·AS 설문 → `평소대화`). DATASET_SCHEMA.md 규약대로
**빈칸 = 검수 대기**로 넣고, 자동 배정값은 `notes` 에 `[증강본제안 …]` 으로 남긴다.
검수자는 제안을 보고 확인/반려만 하면 되므로 작업량은 줄고 확정 라벨의 순도는 유지된다.

사용:
    python ml/notebooks/ingest_augmented_handover.py \\
        --aug ~/Downloads/smishing_training_fully_labeled_20260823.csv \\
        --base ml/data/collected/dataset_20260824.csv \\
        --out  ml/data/collected/dataset_YYYYMMDD.csv \\
        --out-public ml/data/public/hf_kor_smishing_20260824.csv

(--base 와 --out 은 다른 경로로 둘 것. 기존 통합본은 보존하고 새 날짜 파일을 만든다.)

이후 순서:
    python ml/notebooks/apply_labels.py --dataset ml/data/collected/dataset_YYYYMMDD.csv \\
        --labels ml/labels/manual_labels_*.csv
    python ml/notebooks/backfill_signals.py --csv ml/data/collected/dataset_YYYYMMDD.csv
    python ml/notebooks/check_dataset.py --csv ml/data/collected/dataset_YYYYMMDD.csv --write-groups
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import re
import sys
from collections import Counter
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from merge_collected import normalize  # noqa: E402

csv.field_size_limit(10 ** 9)

EXTERNAL_SOURCE = "external_hf_jmjmjm3_kor-smishing-message"

# 통합본 컬럼 규약 (DATASET_SCHEMA.md)
BASE_COLS = ["id", "text", "label", "category", "source", "synthetic",
             "collected_at", "bucket", "suspicion", "signals", "orig_file", "notes"]

# 외부 공개본은 출처 추적 컬럼을 살려서 따로 보관한다.
PUBLIC_COLS = ["id", "text", "label", "category", "source",
               "external_source_url", "external_license", "external_row_number"]


def key_of(text: str) -> str:
    """apply_labels.py 와 동일한 키 — 정규화 본문 sha1 앞 10자."""
    return hashlib.sha1(normalize(str(text)).encode()).hexdigest()[:10]


def collapse(aug_path: Path) -> dict[str, dict]:
    """증강본을 source_id 기준 고유 원본으로 접는다."""
    uniq: dict[str, dict] = {}
    rows = 0
    with aug_path.open(encoding="utf-8-sig", newline="") as f:
        for row in csv.DictReader(f):
            rows += 1
            sid = row["source_id"]
            if sid in uniq:
                continue
            text = (row.get("source_text_masked") or "").strip()
            if not text:
                continue
            uniq[sid] = {
                "text": text,
                "label": (row.get("label") or "").strip(),
                "category": (row.get("category") or "").strip(),
                "source": row.get("source") or "",
                "external_source_url": row.get("external_source_url") or "",
                "external_license": row.get("external_license") or "",
                "external_row_number": row.get("external_row_number") or "",
            }
    print(f"   증강본 {rows:,}행 → 고유 원본 {len(uniq):,}건 "
          f"({rows / max(len(uniq), 1):.0f}배 증식분 폐기)")
    return uniq


def read_base(base_path: Path) -> tuple[list[dict], set[str], int]:
    with base_path.open(encoding="utf-8-sig", newline="") as f:
        rows = list(csv.DictReader(f))
    keys = {key_of(r["text"]) for r in rows}
    maxid = 0
    for r in rows:
        m = re.search(r"(\d+)$", r.get("id", ""))
        if m:
            maxid = max(maxid, int(m.group(1)))
    return rows, keys, maxid


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--aug", required=True, help="증강본 CSV")
    ap.add_argument("--base", required=True, help="기존 통합본 CSV")
    ap.add_argument("--out", required=True, help="신규분이 추가된 통합본 출력")
    ap.add_argument("--out-public", required=True, help="외부 HF분 출력")
    ap.add_argument("--collected-at", default="2026-08-23")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    aug = Path(args.aug).expanduser()
    base_path = Path(args.base).expanduser()

    print(f"■ 증강본 접기: {aug.name}")
    uniq = collapse(aug)

    print(f"■ 기존 통합본: {base_path.name}")
    base_rows, base_keys, maxid = read_base(base_path)
    print(f"   {len(base_rows):,}행 (id 최대 {maxid})")

    external, team_new, team_dup = [], [], 0
    for sid, rec in uniq.items():
        if rec["source"] == EXTERNAL_SOURCE:
            external.append((sid, rec))
        elif key_of(rec["text"]) in base_keys:
            team_dup += 1
        else:
            team_new.append((sid, rec))

    print(f"■ 분류: 외부 {len(external):,} · 팀 신규 {len(team_new):,} · 팀 기존중복 {team_dup:,}")
    by_src = Counter(r["source"] for _, r in team_new)
    for s, c in by_src.most_common():
        print(f"     신규 {s:36s} {c:>4,}건")

    # ── 통합본에 신규 팀 수집분 추가 (기존 id 보존, 뒤에 이어 붙임) ──
    appended = []
    for i, (sid, rec) in enumerate(team_new, start=1):
        proposal = f"[증강본제안 label={rec['label'] or '?'} category={rec['category'] or '?'}]"
        appended.append({
            "id": f"d-{maxid + i:05d}",
            "text": rec["text"],
            "label": "",                     # 빈칸 = 검수 대기 (규약)
            "category": "",
            "source": rec["source"],
            "synthetic": "0",
            "collected_at": args.collected_at,
            "bucket": "", "suspicion": "", "signals": "",
            "orig_file": aug.name,
            "notes": proposal,
        })

    out_rows = [{c: r.get(c, "") for c in BASE_COLS} for r in base_rows] + appended

    # ── 외부 HF분 ──
    pub_rows = []
    for i, (sid, rec) in enumerate(sorted(external), start=1):
        pub_rows.append({
            "id": f"hf-{i:05d}",
            "text": rec["text"],
            "label": rec["label"],
            "category": rec["category"],
            "source": rec["source"],
            "external_source_url": rec["external_source_url"],
            "external_license": rec["external_license"],
            "external_row_number": rec["external_row_number"],
        })
    lic = Counter(r["external_license"] for r in pub_rows)

    if args.dry_run:
        print("\n[dry-run] 저장 안 함")
        return

    out = Path(args.out).expanduser()
    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=BASE_COLS)
        w.writeheader()
        w.writerows(out_rows)

    pub = Path(args.out_public).expanduser()
    pub.parent.mkdir(parents=True, exist_ok=True)
    with pub.open("w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=PUBLIC_COLS)
        w.writeheader()
        w.writerows(pub_rows)

    print("\n" + "=" * 62)
    print(f"저장: {out}  ({len(out_rows):,}행, 신규 {len(appended):,})")
    print(f"저장: {pub}  ({len(pub_rows):,}행)  라이선스: {dict(lic)}")
    print("⚠️  외부분은 CC BY-NC-SA 4.0 — 통합본에 병합 금지, 발표 시 출처 고지 필요")


if __name__ == "__main__":
    main()
