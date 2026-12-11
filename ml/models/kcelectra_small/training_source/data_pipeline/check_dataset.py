"""데이터셋을 학습에 넣기 **전에** 돌리는 검증 게이트.

2026-08-23 증강본 인수 때 두 가지 사고가 있었고, 둘 다 아래 검사 하나면 즉시 잡혔다.
증강 스크립트 자체는 정상 동작했다 — 빠진 건 **증강 결과를 의심하는 단계**였다.

**① 단일 키워드 라벨 누수** (`smishing_synthetic_200k_labeled.csv`, 폐기됨)
    시나리오 이름이 본문에 그대로 박혀서 `사칭` 한 단어로 라벨이 100% 맞았다.

        규칙 "사칭 이 있으면 label=1"  →  TP 13,045 · FP 0 · FN 0 · TN 186,955
        precision 1.0000  recall 1.0000  accuracy 1.0000

    이런 데이터로 학습하면 모델은 사기 수법이 아니라 그 단어를 외운다. 실제 문자에
    "사칭"이라고 써 있을 리 없으므로 현장 성능은 0에 수렴한다. 부차 누수도 있었다 —
    `예시용`·`비식별` 은 label=0 에만 51,369건, `hxxp://…example.invalid` 는 20,259건.

**② 증식 배수 / 그룹 누수** (`smishing_training_fully_labeled_20260823.csv`)
    고유 원본 2,329건이 접두어 240종을 달고 333,665행이 됐다(143배). 본문이 동일하므로
    랜덤 split 하면 같은 문자가 train/test 양쪽에 들어가 정확도가 가짜로 99%가 된다.
    **split 은 반드시 원문 기준 그룹 단위로** 끊어야 한다.

사용:
    python ml/notebooks/check_dataset.py --csv ml/data/collected/dataset_20260824.csv
    python ml/notebooks/check_dataset.py --csv <아무_증강본> --text-col text --label-col label

종료 코드: 치명적 문제가 있으면 1 (CI 에 물릴 수 있게).
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import heapq
import re
import sys
import zlib
from collections import Counter, defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from merge_collected import normalize  # noqa: E402

csv.field_size_limit(10 ** 9)

# 한글/영숫자 덩어리. 2자 이상만 본다 (조사·1글자는 노이즈).
TOKEN = re.compile(r"[가-힣]{2,}|[A-Za-z]{3,}")

# 이 F1 을 넘는 단일 토큰이 있으면 라벨이 본문에 새어 있다고 본다.
LEAK_F1 = 0.90
# 증식 배수 두 단계.
#   FAIL: 이 정도면 인위적 증식이다 (접두어 교체 등). 학습 금지.
#   WARN: 실제로 반복 수신된 템플릿 문자(택배·인증번호 등)에서 자연히 나온다. 데이터는
#         정상이지만 랜덤 split 하면 같은 템플릿이 train/test 로 갈려 낙관 편향이 생긴다.
FAIL_INFLATION = 3.0
WARN_INFLATION = 1.2


def key_of(text: str) -> str:
    return hashlib.sha1(normalize(str(text)).encode()).hexdigest()[:10]


SKETCH_K = 4  # 문서당 보관할 최소 해시 개수


def sketch(text: str) -> list[int]:
    """단어 5-gram 해시의 하위 k개 (bottom-k 스케치).

    **정확 일치로는 못 잡는 이유.** 2026-08-23 증강본은 원문 앞뒤에 접두어만 바꿔 달았다.
    문자열로는 전부 서로 달라서 `set(texts)` 는 333,665개 전부를 "고유"로 센다.
    단어 5-gram 은 접두어가 붙어도 **본문 내부 gram 이 그대로 보존**되므로 겹친다.

    **왜 최소 해시 1개가 아니라 k개인가.** 접두어가 붙으면 경계에 새 gram 이 몇 개 생기는데,
    그중 하나라도 기존 최소값보다 작으면 지문이 통째로 바뀐다. 실제로 k=1 로는 143배 증식이
    5.5배로밖에 안 잡혔다. 하위 4개를 남기고 **하나라도 겹치면 union** 하면 88배까지 접힌다.
    """
    words = normalize(text).split()
    if len(words) < 5:
        return [zlib.crc32(normalize(text).encode())]
    hs = {zlib.crc32(" ".join(words[i:i + 5]).encode()) for i in range(len(words) - 4)}
    return heapq.nsmallest(SKETCH_K, hs)


def near_dup_groups(texts: list[str]) -> dict[int, list[int]]:
    """스케치를 공유하는 문서끼리 union-find 로 묶는다."""
    parent = list(range(len(texts)))

    def find(x: int) -> int:
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    seen: dict[int, int] = {}
    for i, t in enumerate(texts):
        for h in sketch(t):
            if h in seen:
                a, b = find(i), find(seen[h])
                if a != b:
                    parent[a] = b
            else:
                seen[h] = i

    groups = defaultdict(list)
    for i in range(len(texts)):
        groups[find(i)].append(i)
    return groups


def check_inflation(texts: list[str]) -> bool:
    """행 수 대비 고유 본문 수. 접두어/접미어 증식을 잡는다."""
    print("\n■ ① 중복·증식 검사")
    n = len(texts)
    exact = len(set(texts))
    norm = len(set(normalize(t) for t in texts))

    groups = near_dup_groups(texts)
    near = len(groups)
    ratio = n / max(near, 1)

    print(f"   행 수                 {n:>9,}")
    print(f"   고유 본문(정확)        {exact:>9,}")
    print(f"   고유 본문(공백정규화)   {norm:>9,}")
    print(f"   고유 본문(근사·5gram)  {near:>9,}")
    print(f"   증식 배수             {ratio:>9.1f}배")

    if ratio > FAIL_INFLATION:
        print(f"   ✗ 치명: 같은 원문이 평균 {ratio:.0f}개 변형으로 복제돼 있다 — 인위적 증식.")
        print("     정확 일치로는 서로 달라 보이지만 본문이 같다 (접두어/접미어만 교체).")
        print("     증식분을 걷어내고 고유 원본만 남길 것.")
    elif ratio > WARN_INFLATION:
        print(f"   ⚠️  경고: 근사 중복 {ratio:.1f}배 — 실제로 반복 수신된 템플릿 문자로 보인다.")
        print("     데이터 자체는 정상이지만 랜덤 split 하면 같은 템플릿이 train/test 로 갈린다.")
        print("     GroupShuffleSplit 필수 (--write-groups 로 dup_group 컬럼을 찍을 수 있다).")
    else:
        print("   ✓ 통과")
        return True

    big = max(groups.values(), key=len)
    print(f"     최대 그룹 {len(big):,}건 — 예시 2개:")
    for i in big[:2]:
        print(f"       {normalize(texts[i])[:78]!r}")
    return ratio <= FAIL_INFLATION


def check_keyword_leak(texts: list[str], labels: list[str]) -> bool:
    """단일 토큰으로 라벨이 예측되는지. 데이터 누수의 가장 흔한 형태."""
    print("\n■ ② 단일 키워드 라벨 누수 검사")
    pos_total = sum(1 for l in labels if l == "1")
    neg_total = sum(1 for l in labels if l == "0")
    if not pos_total or not neg_total:
        print("   건너뜀 (한쪽 라벨만 존재)")
        return True

    tp = Counter()  # 토큰이 있는 label=1 문서 수
    fp = Counter()  # 토큰이 있는 label=0 문서 수
    for t, l in zip(texts, labels):
        if l not in ("0", "1"):
            continue
        for tok in set(TOKEN.findall(t)):
            (tp if l == "1" else fp)[tok] += 1

    leaks = []
    for tok, a in tp.items():
        b = fp[tok]
        prec = a / (a + b)
        rec = a / pos_total
        f1 = 2 * prec * rec / (prec + rec) if prec + rec else 0.0
        if f1 >= LEAK_F1:
            leaks.append((f1, tok, prec, rec, a, b))
    # 역방향(정상 쪽에만 나오는 토큰)도 같은 사고다
    for tok, b in fp.items():
        a = tp[tok]
        prec = b / (a + b)
        rec = b / neg_total
        f1 = 2 * prec * rec / (prec + rec) if prec + rec else 0.0
        if f1 >= LEAK_F1:
            leaks.append((f1, tok, prec, rec, b, a))

    if not leaks:
        print(f"   ✓ 통과 (F1 ≥ {LEAK_F1} 인 단일 토큰 없음)")
        return True

    leaks.sort(reverse=True)
    print(f"   ✗ 치명: 단일 토큰 {len(leaks)}개가 라벨을 거의 그대로 예측한다.")
    for f1, tok, prec, rec, hit, miss in leaks[:10]:
        print(f"     {tok!r:20s} F1={f1:.4f} precision={prec:.4f} recall={rec:.4f} "
              f"(해당라벨 {hit:,} / 반대라벨 {miss:,})")
    print("     → 라벨 정보가 본문에 새어 있다. 이 데이터로는 학습도 평가도 불가.")
    return False


def check_hand_labels(texts: list[str], labels: list[str], cats: list[str],
                      label_dir: Path) -> bool:
    """손검수 라벨이 보존됐는지. 재빌드·증강 때 가장 자주 유실되는 자산."""
    print("\n■ ③ 손검수 라벨 보존 검사")
    hand: dict[str, tuple[str, str]] = {}
    files = sorted(label_dir.glob("manual_labels_*.csv"))
    for p in files:
        with p.open(encoding="utf-8-sig", newline="") as f:
            for row in csv.DictReader(f):
                if row.get("key"):
                    hand[row["key"]] = ((row.get("label") or "").strip(),
                                        (row.get("category") or "").strip())
    if not hand:
        print("   건너뜀 (손라벨 파일 없음)")
        return True
    print(f"   손검수 라벨 {len(hand):,}건 ({len(files)}개 파일)")

    idx = defaultdict(list)
    for i, t in enumerate(texts):
        idx[key_of(t)].append(i)

    found = agree = conflict = missing_label = 0
    conflicts = []
    for k, (hl, hc) in hand.items():
        if k not in idx:
            continue
        found += 1
        i = idx[k][0]
        cur = (labels[i] or "").strip()
        if hl and not cur:
            missing_label += 1
        elif hl and cur != hl:
            conflict += 1
            if len(conflicts) < 5:
                conflicts.append((hl, cur, hc, cats[i], texts[i][:70].replace("\n", " ")))
        elif hl:
            agree += 1

    lost = len(hand) - found
    print(f"   데이터셋에 존재      {found:,} / {len(hand):,}")
    print(f"   라벨 일치           {agree:,}")
    print(f"   라벨 충돌           {conflict:,}")
    print(f"   존재하나 라벨 비어있음 {missing_label:,}")
    for hl, cur, hc, cc, t in conflicts:
        print(f"     손검수={hl}({hc}) 현재={cur or '빈칸'}({cc}) | {t}")
    if lost:
        print(f"   ✗ 치명: 손검수 {lost:,}건이 데이터셋에서 사라졌다.")
        print("     손검수 결과는 데이터가 아니라 자산이다 — 베이스를 잘못 잡았는지 확인할 것.")
        return False
    if conflict:
        print("   ✗ 라벨 충돌 — apply_labels.py 를 다시 돌릴 것.")
        return False
    print("   ✓ 통과")
    return True


def report(labels: list[str], cats: list[str], sources: list[str]) -> None:
    print("\n■ 분포")
    lc = Counter(l if l.strip() else "(빈칸=검수대기)" for l in labels)
    n = len(labels)
    for a, b in lc.most_common():
        print(f"   label {a:18s} {b:>7,} {b / n * 100:5.1f}%")
    cc = Counter(c for c in cats if c.strip())
    if cc:
        print(f"   category 기입 {sum(cc.values()):,} / {n:,}")
        for a, b in cc.most_common(8):
            print(f"     {a:16s} {b:>7,}")
    sc = Counter(sources)
    print("   source")
    for a, b in sc.most_common(8):
        print(f"     {a:36s} {b:>7,} {b / n * 100:5.1f}%")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--csv", required=True)
    ap.add_argument("--text-col", default="text")
    ap.add_argument("--label-col", default="label")
    ap.add_argument("--category-col", default="category")
    ap.add_argument("--source-col", default="source")
    ap.add_argument("--labels-dir", default="ml/labels")
    ap.add_argument("--write-groups", action="store_true",
                    help="근사 중복 그룹 번호를 dup_group 컬럼으로 제자리에 기록 "
                         "(GroupShuffleSplit(groups=df.dup_group) 에 그대로 쓴다)")
    args = ap.parse_args()

    path = Path(args.csv).expanduser()
    with path.open(encoding="utf-8-sig", newline="") as f:
        rows = list(csv.DictReader(f))
    texts = [r.get(args.text_col) or "" for r in rows]
    labels = [(r.get(args.label_col) or "").strip() for r in rows]
    cats = [(r.get(args.category_col) or "").strip() for r in rows]
    srcs = [(r.get(args.source_col) or "") for r in rows]

    print("=" * 62)
    print(f"검증: {path}  ({len(rows):,}행)")
    print("=" * 62)
    report(labels, cats, srcs)

    ok = True
    ok &= check_inflation(texts)
    ok &= check_keyword_leak(texts, labels)
    ok &= check_hand_labels(texts, labels, cats, Path(args.labels_dir).expanduser())

    if args.write_groups:
        gid = {}
        for i, members in enumerate(near_dup_groups(texts).values(), start=1):
            for m in members:
                gid[m] = f"g-{i:05d}"
        cols = list(rows[0].keys())
        if "dup_group" not in cols:
            cols.append("dup_group")
        for i, r in enumerate(rows):
            r["dup_group"] = gid[i]
        with path.open("w", encoding="utf-8-sig", newline="") as f:
            w = csv.DictWriter(f, fieldnames=cols)
            w.writeheader()
            w.writerows(rows)
        print(f"\n   dup_group 기록: {path} ({len(set(gid.values())):,}개 그룹)")

    print("\n" + "=" * 62)
    print("결과: " + ("✓ 통과 — 학습에 사용 가능" if ok else "✗ 실패 — 이대로 학습 금지"))
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
