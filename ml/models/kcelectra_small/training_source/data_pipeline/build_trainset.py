"""학습셋·평가셋을 만든다. **파일 병합이 아니라 메모리 병합이다.**

**왜 파일로 안 합치는가 — 라이선스.**
외부 HF 데이터셋(`ml/data/public/hf_kor_smishing_*.csv`)은 **CC BY-NC-SA 4.0** 이다.
SA(동일조건변경허락) 때문에 이걸 섞어 만든 **파생 데이터셋도 같은 라이선스로 배포**해야 한다.
우리 수집분과 한 파일로 저장하는 순간 통합본 전체가 비상업 조건에 묶인다.
그래서 학습 시점에만 메모리에서 합치고, 출력은 gitignore 되는 `ml/data/_build/` 로만 쓴다.
([ml/data/public/README.md](../data/public/README.md))

**왜 평가셋은 사람 검수분만 쓰는가.**
2026-08-25 기준 `collected/` 라벨 5,684건의 출처는 세 가지고, 신뢰도가 다르다.

| reviewer | 건수 | 평가셋 사용 |
|---|---:|---|
| 팀장세션·지호 등 (사람) | 563 | ✅ |
| `클로드1차` (모델 1차 스크린) | 730 | ❌ 학습만 |
| `일괄0_외부본검증` (외부본 label=0 일괄) | 4,391 | ❌ 학습만 |

모델이 붙인 라벨로 모델을 채점하면 순환이다. 노이즈가 있는 라벨은 학습에는 견딜 만하지만
평가에서는 성능을 통째로 왜곡한다. `notes` 의 검수자 스탬프로 걸러낸다.

**왜 GroupShuffleSplit 인가.**
CJ대한통운 배송알림처럼 거의 같은 문자가 반복 수신된 게 있다(최대 273건). 랜덤 split 하면
같은 템플릿이 train/test 양쪽에 들어가 점수가 실제보다 좋게 나온다. `dup_group` 으로 끊는다.
평가셋에 들어간 그룹은 **그룹 통째로** 학습셋에서 뺀다.

사용:
    python ml/notebooks/build_trainset.py
    python ml/notebooks/build_trainset.py --no-external   # NC-SA 빼고 성능 비교용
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
from check_dataset import near_dup_groups  # noqa: E402
from merge_collected import normalize  # noqa: E402

csv.field_size_limit(10 ** 9)

ROOT = Path(__file__).resolve().parents[2]
COLLECTED = ROOT / "ml/data/collected/dataset_20260824.csv"
EXTERNAL = [
    ROOT / "ml/data/public/hf_kor_smishing_20260824.csv",
    ROOT / "ml/data/public/ezsy01_phishing_20260808.csv",
]
OUT_DIR = ROOT / "ml/data/_build"

# 사람 검수가 아닌 라벨의 검수자 이름. notes 스탬프로 찾는다.
AUTO_REVIEWERS = ("클로드1차", "일괄0_외부본검증")
_STAMP = re.compile(r"\[검수 (\S+) ")


def is_human_reviewed(notes: str) -> bool:
    """사람 검수자가 **한 명이라도** 스탬프를 남겼으면 사람 검수분이다.

    자동 스크린분을 사람이 확인해서 승격하면 `notes` 에 스탬프가 두 개 쌓인다
    (`[검수 클로드1차 …] … | [검수 팀장세션 …] …`). 2026-08-25에 `클로드1차` 90건을
    팀장이 전량 확인해 승격한 게 그 경우다. "자동 스탬프가 하나라도 있으면 제외"로
    판정하면 **사람이 확인한 라벨이 평가셋에서 빠진다.** 사람 스탬프 유무로 본다.
    """
    reviewers = _STAMP.findall(str(notes or ""))
    return any(r not in AUTO_REVIEWERS for r in reviewers)


def read(path: Path) -> list[dict]:
    with path.open(encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--test-size", type=float, default=0.5,
                    help="사람 검수분 중 평가셋으로 뺄 비율. 기본 0.5.\n"
                         "0.25 이하로 내리면 평가 양성이 40건 밑으로 떨어져 재현율 신뢰구간이 "
                         "±15%%p를 넘는다. 1.0으로 올리면 평가는 튼튼해지지만(양성 170) "
                         "**학습셋 양성이 전부 외부 공개셋(2020~21년 검체)이 된다** — "
                         "우리가 모은 2025~26년 리딩방·도박을 모델이 한 번도 못 본다. "
                         "1.0은 '공개셋만으로 오늘의 스미싱을 잡을 수 있나' 일반화 실험용으로 쓴다.")
    ap.add_argument("--seed", type=int, default=42)
    ap.add_argument("--no-external", action="store_true",
                    help="외부 공개셋(NC-SA) 제외 — 상용화 검토 시 성능 재측정용")
    args = ap.parse_args()

    rows = [r for r in read(COLLECTED) if (r.get("label") or "").strip() in ("0", "1")]
    print(f"■ 우리 수집분 {len(rows):,}행 (라벨된 것만)")

    human = [r for r in rows if is_human_reviewed(r.get("notes", ""))]
    auto = [r for r in rows if not is_human_reviewed(r.get("notes", ""))]
    print(f"   사람 검수 {len(human):,}  ·  자동 라벨 {len(auto):,}")
    if len(human) < 200:
        print("   ⚠️ 사람 검수분이 200건 미만이면 평가 신뢰구간이 너무 넓다.")

    # ── 평가셋: 사람 검수분에서 그룹 단위로 뽑는다 ──
    groups = {}
    for r in human:
        groups.setdefault(r.get("dup_group") or r["id"], []).append(r)
    keys = sorted(groups)
    rnd = __import__("random").Random(args.seed)
    rnd.shuffle(keys)

    target = int(len(human) * args.test_size)
    eval_rows, eval_groups = [], set()
    for k in keys:
        if len(eval_rows) >= target:
            break
        eval_rows.extend(groups[k])
        eval_groups.add(k)

    # ── 학습셋: 평가 그룹을 통째로 제외 ──
    train_rows = [r for r in rows
                  if (r.get("dup_group") or r["id"]) not in eval_groups]

    ext_rows = []
    if not args.no_external:
        for p in EXTERNAL:
            if not p.exists():
                print(f"   ⚠️ 건너뜀 (없음): {p.name}")
                continue
            e = [r for r in read(p) if (r.get("label") or "").strip() in ("0", "1")]
            ext_rows += [{"text": r["text"], "label": r["label"],
                          "category": r.get("category", ""), "source": p.stem} for r in e]
            print(f"   외부 {p.name}: {len(e):,}행")

    # 외부분이 평가셋과 겹치면 누수다. 근사 중복으로 막는다.
    if ext_rows:
        ev_texts = [r["text"] for r in eval_rows]
        allt = ev_texts + [r["text"] for r in ext_rows]
        g = near_dup_groups(allt)
        bad = set()
        for members in g.values():
            if any(i < len(ev_texts) for i in members):
                bad |= {i - len(ev_texts) for i in members if i >= len(ev_texts)}
        if bad:
            print(f"   ⚠️ 외부분 중 평가셋과 근사중복 {len(bad)}건 제외")
            ext_rows = [r for i, r in enumerate(ext_rows) if i not in bad]

    train = [{"text": r["text"], "label": r["label"],
              "category": r.get("category", ""), "source": r.get("source", "")}
             for r in train_rows] + ext_rows
    evalset = [{"text": r["text"], "label": r["label"],
                "category": r.get("category", ""), "source": r.get("source", "")}
               for r in eval_rows]

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    for name, data in (("train", train), ("eval", evalset)):
        p = OUT_DIR / f"{name}.csv"
        with p.open("w", encoding="utf-8-sig", newline="") as f:
            w = csv.DictWriter(f, fieldnames=["text", "label", "category", "source"])
            w.writeheader()
            w.writerows(data)

    def dist(d):
        c = Counter(r["label"] for r in d)
        return f"피싱 {c['1']:,} / 정상 {c['0']:,}"

    print("\n" + "=" * 60)
    print(f"학습셋 {len(train):,}행  ({dist(train)})   → {OUT_DIR/'train.csv'}")
    print(f"평가셋 {len(evalset):,}행  ({dist(evalset)})   → {OUT_DIR/'eval.csv'}")
    print("  평가셋은 **사람 검수분만**, 그룹 단위로 분리됨 (학습셋에 같은 그룹 없음)")
    if not args.no_external:
        print("  ⚠️ 학습셋에 CC BY-NC-SA 4.0 데이터가 포함돼 있다. 상용화 검토 시")
        print("     --no-external 로 다시 학습해 성능 차이를 측정할 것.")


if __name__ == "__main__":
    main()
