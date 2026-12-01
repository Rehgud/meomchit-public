"""증강본(`smishing_training_fully_labeled_20260823.csv`)을 학습셋에 **안전하게** 얹는다.

**문제.** 이 파일은 333,665행이지만 고유 원문(`source_id`)은 2,329건뿐이고 나머지는
접두어 240종만 바꾼 143배 증식이다. 이걸 그대로 쓰면 두 가지가 새는(leak) 나간다.

1. **평가셋 오염.** 원문이 `build_trainset.py`가 뽑은 real-only 평가셋과 같으면, 그
   원문의 증강 변형이 학습셋에 들어가는 순간 모델이 사실상 정답을 외워서 맞춘다.
2. **라이선스 오염.** 333,665행 중 300,905행(90%)이 외부 HF 데이터셋 유래라
   `external_license=CC BY-NC-SA 4.0` 이 붙어 있다. `ml/data/public/` 밖으로
   나가면 안 되는 내용이다 (`build_trainset.py` 문서 참고). 진짜 "우리 것"인
   증강행은 32,760행뿐(고유 원문 333건).

**해법.**
1. `build_trainset.py`가 만든 `eval.csv`(real-only, 고정)와 각 원문을 근사중복
   검사(`check_dataset.near_dup_groups`, 5-gram 스케치라 접두어를 붙여도 잡힘)해서
   겹치면 그 `source_id`의 증강 변형을 통째로 버린다.
2. `external_license`가 있는 행(NC-SA 유래)은 전부 제외 — 우리 수집분 유래(333개
   원문)만 남긴다.
3. 접두어만 바꾼 `heavy_augmentation_experimental=true` 변형은 원문당
   `--max-heavy-per-source`(기본 3)개로 자른다. 143배를 다 넣으면 모델이 스미싱
   패턴이 아니라 접두어 패턴을 외운다. 진짜 표현 변형(`heavy_...=false`)은 전부 남긴다.
4. `label`/`category`는 파이프라인 자동 배정값이라 사람 검수가 아니다(오배정 확인
   이력 있음 — `ingest_augmented_handover.py` 참고). 그래서 평가에는 안 쓰고,
   `source` 컬럼을 `augmented_handover_autolabel`로 태깅해 학습셋에서도 구분되게 남긴다.

사용:
    python ml/notebooks/build_trainset.py                      # 1) real-only train/eval 먼저
    python ml/notebooks/build_augmented_trainset.py \\
        --aug ~/.Trash/smishing_training_fully_labeled_20260823.csv   # 2) 증강분 안전 병합

출력: `ml/data/_build/train_augmented.csv` (= train.csv + 필터링된 증강분).
`eval.csv`는 건드리지 않는다 — 평가셋은 언제나 real-only.
"""
from __future__ import annotations

import argparse
import csv
import sys
from collections import Counter, defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from check_dataset import near_dup_groups  # noqa: E402

csv.field_size_limit(10 ** 9)

ROOT = Path(__file__).resolve().parents[2]
BUILD_DIR = ROOT / "ml/data/_build"
TRAIN_IN = BUILD_DIR / "train.csv"
EVAL_IN = BUILD_DIR / "eval.csv"
OUT = BUILD_DIR / "train_augmented.csv"

SOURCE_TAG = "augmented_handover_autolabel"


def read_dicts(path: Path) -> list[dict]:
    with path.open(encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


def dist(rows: list[dict]) -> str:
    c = Counter(r["label"] for r in rows)
    return f"피싱 {c.get('1', 0):,} / 정상 {c.get('0', 0):,}"


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--aug", required=True, help="원본 증강본 CSV 경로 (팀 드라이브/로컬 백업)")
    ap.add_argument("--max-heavy-per-source", type=int, default=3,
                     help="원문(source_id)당 접두어치환형(heavy) 변형 최대 개수. 기본 3.")
    args = ap.parse_args()

    if not TRAIN_IN.exists() or not EVAL_IN.exists():
        sys.exit("먼저 `python ml/notebooks/build_trainset.py`로 train.csv/eval.csv를 만드세요.")

    train_rows = read_dicts(TRAIN_IN)
    eval_rows = read_dicts(EVAL_IN)
    print(f"■ 기존 학습셋 {len(train_rows):,}행 · 평가셋 {len(eval_rows):,}행 (real-only, 고정)")

    aug_path = Path(args.aug).expanduser()
    if not aug_path.exists():
        sys.exit(f"증강본을 찾을 수 없음: {aug_path}")
    aug_rows = read_dicts(aug_path)
    print(f"■ 증강본 원본 {len(aug_rows):,}행 로드 ({aug_path.name})")

    # ── 1) 라이선스 필터: 외부 유래(NC-SA) 제외, 우리 수집분 유래만 ──
    own_rows = [r for r in aug_rows if not (r.get("external_license") or "").strip()]
    print(f"   라이선스 필터: 외부(NC-SA) 유래 {len(aug_rows) - len(own_rows):,}행 제외 "
          f"→ 우리 수집분 유래 {len(own_rows):,}행")

    # ── 2) 원문(source_id) 단위로 평가셋과 근사중복 검사 ──
    eval_texts = [r["text"] for r in eval_rows]
    source_ids = sorted({r["source_id"] for r in own_rows})
    source_probe_text = {}
    for r in own_rows:
        source_probe_text.setdefault(r["source_id"], r.get("source_text_masked") or r["text"])

    probe_texts = eval_texts + [source_probe_text[sid] for sid in source_ids]
    groups = near_dup_groups(probe_texts)
    eval_idx_set = set(range(len(eval_texts)))
    leaked_sources = set()
    for members in groups.values():
        if any(i in eval_idx_set for i in members):
            leaked_sources.update(
                source_ids[i - len(eval_texts)] for i in members if i >= len(eval_texts)
            )
    if leaked_sources:
        print(f"   ⚠️ 평가셋과 근사중복인 원문 {len(leaked_sources)}건 → 해당 source_id 전체 제외")

    usable = [r for r in own_rows
              if r["source_id"] not in leaked_sources
              and (r.get("label") or "").strip() in ("0", "1")]

    # ── 3) heavy 변형은 원문당 상한, light 변형은 전부 유지 ──
    by_source: dict[str, list[dict]] = defaultdict(list)
    for r in usable:
        by_source[r["source_id"]].append(r)

    kept: list[dict] = []
    for rows in by_source.values():
        light = [r for r in rows if (r.get("heavy_augmentation_experimental") or "").lower() != "true"]
        heavy = [r for r in rows if (r.get("heavy_augmentation_experimental") or "").lower() == "true"]
        heavy.sort(key=lambda r: r["augmentation_id"])
        kept.extend(light)
        kept.extend(heavy[:args.max_heavy_per_source])

    print(f"   라벨 없음/평가셋 중복 제외 → {len(usable):,}행, "
          f"원문당 heavy 상한({args.max_heavy_per_source}개) 적용 → {len(kept):,}행")

    aug_out = [{"text": r["text"], "label": r["label"], "category": r.get("category", ""),
                "source": SOURCE_TAG} for r in kept]

    out_rows = train_rows + aug_out
    BUILD_DIR.mkdir(parents=True, exist_ok=True)
    with OUT.open("w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=["text", "label", "category", "source"])
        w.writeheader()
        w.writerows(out_rows)

    print("\n" + "=" * 60)
    print(f"원본만 학습셋     {len(train_rows):,}행  ({dist(train_rows)})")
    print(f"증강 추가분       {len(aug_out):,}행  ({dist(aug_out)})  "
          f"← source='{SOURCE_TAG}'로 구분됨, label/category는 자동배정값")
    print(f"증강 포함 학습셋  {len(out_rows):,}행  ({dist(out_rows)})  → {OUT}")
    print(f"평가셋(불변)      {len(eval_rows):,}행  → {EVAL_IN}")
    print("\n⚠️ label/category는 사람 검수가 아니라 파이프라인 자동배정값이다(오배정 이력 있음).")
    print("   평가에는 절대 쓰지 말 것 — eval.csv는 그대로 real-only로 고정.")


if __name__ == "__main__":
    main()
