"""수집 데이터 병합 스크립트.

팀원들이 각자 올린 원본(xlsx/csv)을 하나의 CSV로 합친다.
- 라벨 통일: 1 = 피싱/스미싱, 0 = 정상
- 개인정보 마스킹 (DATA_COLLECTION.md 규칙)
- 정규화 텍스트 기준 중복 제거
- 합성 데이터는 `synthetic` 컬럼으로 구분 (held-out 오염 방지 — ml/data/README 참고)

사용:
    python ml/notebooks/merge_collected.py --src ~/Downloads --out ml/data/merged_YYYYMMDD.csv
"""
from __future__ import annotations

import argparse
import re
from pathlib import Path

import pandas as pd

# ---------------------------------------------------------------------------
# 입력 파일 정의  (파일명, 텍스트컬럼, 라벨컬럼, source 태그, 합성여부, 인코딩)
# ---------------------------------------------------------------------------
SOURCES = [
    ("roh_data.xlsx",     "content", "class", "노가언",       False, None),
    ("kdy_msg_data.xlsx", "content", "class", "김대연",       False, None),
    ("message_kook.csv",  "text",    "label", "국지호",       False, "cp949"),
    ("messages.csv",      "text",    "label", "합성_벤치마크", True,  None),
]

# ---------------------------------------------------------------------------
# 개인정보 마스킹
# ---------------------------------------------------------------------------
# 팀원 실명 (수집자 본인 이름이 문자에 박혀 있음)
NAMES = ["국지호", "김대연", "노가언", "류도형", "이미르"]

def normalize_newlines(text: str) -> str:
    """CR을 LF로 통일. CR이 남으면 CSV 왕복 시 행이 쪼개진다."""
    return str(text).replace("\r\n", "\n").replace("\r", "\n")


def mask_pii(text: str) -> str:
    t = normalize_newlines(text)

    # 주민등록번호
    t = re.sub(r"\d{6}\s*-\s*\d{7}", "[주민번호]", t)
    # 개인 휴대폰만 마스킹. 앞뒤 숫자 경계로 운송장번호 오탐 방지.
    # 080(수신거부)·02/031(기관 대표번호)는 공개 정보이자 '정상 광고' 판별 신호라 보존.
    t = re.sub(r"(?<!\d)01[016789][-.\s]?\d{3,4}[-.\s]?\d{4}(?!\d)", "[전화번호]", t)
    # 0507 안심번호(가상번호). 개인 번호는 아니지만 **실번호로 연결되는 1:1 중계번호**라
    # 사실상 개인 식별자다. 다만 배달·중고거래 등 정상 서비스에서만 쓰여 '정상' 신호이므로,
    # [전화번호]로 뭉개지 말고 별도 치환자로 남겨 신호를 보존한다.
    t = re.sub(r"(?<!\d)0507[-.\s]?\d{3,4}[-.\s]?\d{4}(?!\d)", "[안심번호]", t)
    # 운송장/송장 번호 (라벨은 남기고 값만 마스킹)
    t = re.sub(r"(운송장\s*번호|운송장번호|송장번호)(\s*[:：]\s*)[\d\s-]{8,}",
               r"\1\2[운송장번호]", t)
    # 계좌번호 (라벨이 붙은 경우만 — 무라벨 숫자열 오탐 방지)
    t = re.sub(r"(계좌\s*번호|계좌)(\s*[:：]\s*)[\d-]{8,}", r"\1\2[계좌]", t)
    # 주소 (라벨 뒤 줄 끝까지)
    t = re.sub(r"(주소)(\s*[:：]\s*)[^\n]+", r"\1\2[주소]", t)
    # 수하인/수취인 이름
    t = re.sub(r"(수하인|수취인|받는\s*분)(\s*[:：]\s*)\S+", r"\1\2[이름]", t)
    # 실명 (마스킹 변형 김*연 형태 포함)
    for n in NAMES:
        t = t.replace(n, "[이름]")
        t = re.sub(re.escape(n[0]) + r"\s*\*\s*" + re.escape(n[2]), "[이름]", t)

    return t


def normalize(text: str) -> str:
    """중복 판정용 정규화 (원문은 보존)."""
    return re.sub(r"\s+", " ", str(text)).strip()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", default="~/Downloads", help="원본 파일이 있는 폴더")
    ap.add_argument("--out", required=True, help="출력 CSV 경로")
    ap.add_argument("--collected-at", default="2026-08-07", help="수집일 YYYY-MM-DD")
    args = ap.parse_args()

    src_dir = Path(args.src).expanduser()
    frames = []

    for fname, tcol, lcol, source, synthetic, enc in SOURCES:
        path = src_dir / fname
        if not path.exists():
            print(f"⚠️  건너뜀 (파일 없음): {path}")
            continue

        if path.suffix == ".xlsx":
            df = pd.read_excel(path)
        else:
            df = pd.read_csv(path, encoding=enc) if enc else pd.read_csv(path)

        out = pd.DataFrame({
            "text": df[tcol].astype(str),
            "label": pd.to_numeric(df[lcol], errors="coerce").astype("Int64"),
        })
        out["source"] = source
        out["synthetic"] = int(synthetic)
        out["orig_file"] = fname
        frames.append(out)
        print(f"✔  {fname:22s} {len(out):4d}행  (0={int((out.label==0).sum())}, 1={int((out.label==1).sum())})")

    merged = pd.concat(frames, ignore_index=True)

    # 빈 텍스트 / 라벨 결측 제거
    before = len(merged)
    merged = merged[merged.text.str.strip().ne("") & merged.label.notna()]
    if before != len(merged):
        print(f"   빈 행 제거: {before - len(merged)}")

    # 개인정보 마스킹
    raw = merged.text.copy()
    merged["text"] = merged.text.map(mask_pii)
    print(f"   마스킹 적용된 행: {int((raw != merged.text).sum())}")

    # 중복 제거 (정규화 텍스트 기준, 첫 등장 유지)
    merged["_norm"] = merged.text.map(normalize)
    dup = int(merged["_norm"].duplicated().sum())
    merged = merged.drop_duplicates("_norm", keep="first").drop(columns="_norm")
    print(f"   중복 제거: {dup}")

    # 스키마 정리 (ml/data/collected/README 컬럼 규약)
    merged = merged.reset_index(drop=True)
    merged.insert(0, "id", [f"m-{i:04d}" for i in range(1, len(merged) + 1)])
    merged["category"] = ""          # 스미싱 유형 — 수기 라벨링 대상
    merged["collected_at"] = args.collected_at
    merged["notes"] = ""
    merged = merged[["id", "text", "label", "category", "source",
                     "synthetic", "collected_at", "orig_file", "notes"]]

    out_path = Path(args.out).expanduser()
    out_path.parent.mkdir(parents=True, exist_ok=True)
    merged.to_csv(out_path, index=False, encoding="utf-8-sig")

    print("\n" + "=" * 60)
    print(f"저장: {out_path}  ({len(merged)}행)")
    print(merged.groupby(["synthetic", "label"]).size().to_string())


if __name__ == "__main__":
    main()
