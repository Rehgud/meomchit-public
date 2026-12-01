"""외부 공개셋으로 평가셋의 빈 유형(택배·정부지원금·부고)이 메워지는지 직접 잰다.

공식 평가셋에는 이 유형이 0건이라 F1·AP 로는 보이지 않는다(REPORT 3절). 외부셋(HF·ezsy01)의
해당 유형 스미싱을 근사중복 그룹 단위로 반씩 나눠, 절반은 held-out 프로브로 두고 절반만 학습에
넣는다. 세 조건을 같은 프로브와 같은 eval.csv 로 채점한다.

  A  CB                          — train_augmented.csv (checkpoints/augmented_seed42 재사용)
  B  CB + 외부(프로브 제외)        — 대상 유형 예시 절반이 학습에 들어감
  C  CB + 외부(대상 유형 전부 제외) — 유형 예시 없이 다른 외부 데이터만. 전이만으로 잡히는지

프로브 본문은 CC BY-NC-SA 라 저장하지 않는다 — results/probe/ 에는 키(정규화 본문 sha1 앞 10자)와
지표만 남긴다. 학습 CSV 는 ml/data/_build/(gitignore)에만 쓴다.

사용:
    python probe_coverage.py
"""
from __future__ import annotations

import csv
import hashlib
import json
import random
import sys
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parents[0]))
sys.path.insert(0, str(ROOT / "ml" / "notebooks"))
from check_dataset import near_dup_groups  # noqa: E402
from dataset import read_rows  # noqa: E402
from evaluate import evaluate as run_eval, predict_scores  # noqa: E402
from merge_collected import normalize  # noqa: E402
from train import train as run_train  # noqa: E402

csv.field_size_limit(10 ** 9)

BUILD_DIR = ROOT / "ml" / "data" / "_build"
PUBLIC_DIR = ROOT / "ml" / "data" / "public"
EXTERNAL_FILES = [PUBLIC_DIR / "hf_kor_smishing_20260824.csv", PUBLIC_DIR / "ezsy01_phishing_20260808.csv"]
TRAIN_AUG_CSV = BUILD_DIR / "train_augmented.csv"
EVAL_CSV = BUILD_DIR / "eval.csv"
CKPT_DIR = HERE / "checkpoints"
OUT_DIR = HERE / "results" / "probe"
SEED = 42

KEYWORDS = {
    "택배·배송": ["택배", "배송", "운송장", "CJ대한통운", "우체국", "반송", "수취인", "편의점보관"],
    "정부지원금·환급": ["지원금", "환급", "국세청", "건강보험", "근로장려금", "재난지원", "국민지원"],
    "부고·청첩장": ["부고", "청첩장", "부친상", "모친상", "발인", "결혼식", "예식장"],
}


def key_of(text: str) -> str:
    return hashlib.sha1(normalize(text).encode()).hexdigest()[:10]


def type_of(text: str) -> str | None:
    for t, kws in KEYWORDS.items():
        if any(k in text for k in kws):
            return t
    return None


def write_train(path: Path, rows: list[dict]) -> None:
    with path.open("w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=["text", "label", "category", "source"])
        w.writeheader()
        w.writerows({"text": r["text"], "label": r["label"], "category": r.get("category", ""),
                     "source": r["source"]} for r in rows)


def probe_recall(model_dir: str, probe: list[dict]) -> dict:
    _, scores = predict_scores(model_dir, probe)
    out = {}
    for t_name, t in (("t0.5", 0.5), ("t0.25", 0.25), ("t0.05", 0.05)):
        by_type: dict[str, list[int]] = defaultdict(list)
        for r, s in zip(probe, scores):
            by_type[r["ptype"]].append(1 if s >= t else 0)
        out[t_name] = {"전체": sum(sum(v) for v in by_type.values()) / len(probe),
                       **{k: sum(v) / len(v) for k, v in by_type.items()}}
    out["n"] = {k: len([r for r in probe if r["ptype"] == k]) for k in KEYWORDS}
    out["n"]["전체"] = len(probe)
    return out


def main() -> None:
    for p in (TRAIN_AUG_CSV, EVAL_CSV, *EXTERNAL_FILES):
        if not p.exists():
            raise SystemExit(f"{p} 없음 — REPORT.md 2절의 복원 절차 참고")

    eval_rows = read_rows(EVAL_CSV)
    ext_rows = []
    for p in EXTERNAL_FILES:
        for r in read_rows(p):
            ext_rows.append({"text": r["text"], "label": r["label"], "category": r.get("category", ""),
                             "source": p.stem, "file": p.name, "ptype": type_of(r["text"]) if r["label"] == "1" else None})

    # ── 평가셋과 근사중복인 외부 행 제거 (build_trainset.py 와 같은 기준) ──
    texts = [r["text"] for r in eval_rows] + [r["text"] for r in ext_rows]
    n_eval = len(eval_rows)
    leaked = set()
    for members in near_dup_groups(texts).values():
        if any(i < n_eval for i in members):
            leaked |= {i - n_eval for i in members if i >= n_eval}
    ext_rows = [r for i, r in enumerate(ext_rows) if i not in leaked]
    print(f"외부 행 {len(ext_rows):,} (평가셋 근사중복 {len(leaked)}건 제외)")

    targets = [r for r in ext_rows if r["ptype"]]
    others = [r for r in ext_rows if not r["ptype"]]
    print(f"대상 유형 스미싱 {len(targets):,}건: " +
          ", ".join(f"{k} {sum(r['ptype'] == k for r in targets)}" for k in KEYWORDS))

    # ── 대상 유형을 근사중복 그룹 단위로 반씩: 프로브 / 학습 추가 ──
    groups = list(near_dup_groups([r["text"] for r in targets]).values())
    random.Random(SEED).shuffle(groups)
    probe_idx, add_idx = set(), set()
    for g in groups:
        (probe_idx if len(probe_idx) <= len(add_idx) else add_idx).update(g)
    probe = [targets[i] for i in sorted(probe_idx)]
    train_add = [targets[i] for i in sorted(add_idx)]
    print(f"프로브 {len(probe)}건 / 학습 추가 {len(train_add)}건 (그룹 {len(groups)}개)")

    base = read_rows(TRAIN_AUG_CSV)
    for r in base:
        r.setdefault("source", "")
    write_train(BUILD_DIR / "train_probeB.csv", base + others + train_add)
    write_train(BUILD_DIR / "train_probeC.csv", base + others)

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    with (OUT_DIR / "probe_keys.csv").open("w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(["file", "key", "type", "split"])
        for r in probe:
            w.writerow([r["file"], key_of(r["text"]), r["ptype"], "probe"])
        for r in train_add:
            w.writerow([r["file"], key_of(r["text"]), r["ptype"], "train"])

    conds = {
        "A_CB": (None, CKPT_DIR / "augmented_seed42"),
        "B_CB+ext(프로브제외)": (BUILD_DIR / "train_probeB.csv", CKPT_DIR / "probe_B"),
        "C_CB+ext(대상유형제외)": (BUILD_DIR / "train_probeC.csv", CKPT_DIR / "probe_C"),
    }
    summary = {}
    for name, (train_csv, ckpt) in conds.items():
        print(f"\n{'=' * 60}\n{name}\n{'=' * 60}")
        if train_csv is not None and not (ckpt / "config.json").exists():
            run_train(str(train_csv), str(ckpt), seed=SEED)
        ev = run_eval(str(ckpt), str(EVAL_CSV), str(OUT_DIR / f"{name.split('_')[0]}_eval_metrics.json"))
        pr = probe_recall(str(ckpt), probe)
        summary[name] = {"probe_recall": pr, "eval_t0.5": ev["at_threshold_0.5"], "eval_ap": ev["ap"],
                         "n_train": len(read_rows(train_csv)) if train_csv else len(base)}

    (OUT_DIR / "probe_metrics.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")

    types = list(KEYWORDS) + ["전체"]
    n = summary["A_CB"]["probe_recall"]["n"]
    lines = ["# 빈 유형 프로브 — 외부셋이 택배·정부지원금·부고를 메우는가", "",
             f"프로브 = 외부셋 대상 유형 스미싱의 절반(held-out), {n['전체']}건 "
             f"({', '.join(f'{t} {n[t]}' for t in KEYWORDS)}). 결정론 seed {SEED}, 평가셋 326건 공통.", "",
             "| 조건 | 학습 행수 | " + " | ".join(f"프로브 recall {t}" for t in types) +
             " | eval F1(0.5) | eval FP | eval AP |",
             "|---|---:|" + "---:|" * len(types) + "---:|---:|---:|"]
    for name, s in summary.items():
        pr = s["probe_recall"]["t0.5"]
        e = s["eval_t0.5"]
        lines.append(f"| {name} | {s['n_train']:,} | " + " | ".join(f"{pr[t]*100:.1f}%" for t in types) +
                     f" | {e['f1']*100:.2f}% | {e['fp']} | {s['eval_ap']*100:.2f}% |")
    lines += ["", "임계값 0.25 / 0.05 에서의 프로브 recall 은 probe_metrics.json 참고.",
              "프로브 본문은 저장하지 않았다(CC BY-NC-SA) — probe_keys.csv 의 키로 public/ 파일에서 복원."]
    (OUT_DIR / "probe_summary.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n" + "\n".join(lines))


if __name__ == "__main__":
    main()
