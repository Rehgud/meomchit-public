> 공개용 사본 안내: 아래 본문은 `dataset_20260824.csv`가 있다고 설명하고 있으나, 공개 사본에는 `dataset_20260824.csv`를 넣지 않았습니다.

# ml/data/collected — 팀 실수집 통합본

**여기 있는 건 `dataset_20260824.csv` 하나다.** 팀 전원이 수집한 실제 문자를 마스킹·중복제거해
통합한 파일이고, **git으로 추적되는 유일한 데이터 파일**이다 (`git pull` 이면 받아짐).

> ⚠️ 예전에는 `본인이름_YYYYMMDD.csv` 로 각자 올리는 폴더였지만 **그 방식은 끝났다.**
> 지금은 통합본 하나만 두고, 새 수집분은 아래 3절 절차로 편입한다.

---

## 1. 현황 (2026-08-25)

```
dataset_20260824.csv   5,685행
├ 확정 피싱      170   ← 사람 검수
├ 확정 정상    5,514   ← 사람 483 + 자동 5,031
└ 검수 대기        1
```

**라벨이 다 같은 라벨이 아니다.** 검수자에 따라 신뢰도가 다르고, 평가셋에는 사람 검수분만
들어간다. 반드시 [ml/README.md 1절](../../README.md)의 학습/평가 계약을 먼저 읽을 것.

---

## 2. 컬럼 13개

| 구분 | 컬럼 | 누가 채우나 |
|---|---|---|
| **데이터 본체** | `id` `text` `label` `category` | **사람** (검수) |
| 출처·이력 | `source` `synthetic` `collected_at` `orig_file` | 스크립트 |
| 자동 판정 힌트 | `bucket` `suspicion` `signals` `notes` | 스크립트 — **정답 아님** |
| 분할용 | `dup_group` | 스크립트 — split 에만 씀 |

- `label` — `1`=스미싱·피싱 **+ 불법 유인**(도박·성인·무등록 대부·리뷰조작 알바),
  `0`=정상(**합법 광고·스팸 포함**), **빈칸=아직 안 봄**
- `category` — `label=1`은 피싱 유형 11종, `label=0`은 정상 소분류 7종. **둘 다 채운다.**
- `notes` 의 `[검수 <이름> <날짜>]` 스탬프가 **누가 이 라벨을 붙였는지**를 말해준다.
  `클로드1차`·`일괄0_외부본검증`은 사람 검수가 아니다.

컬럼 하나하나의 정의·주의사항은 → **[docs/DATASET_SCHEMA.md](../../../docs/DATASET_SCHEMA.md)**

---

## 3. 새 수집분을 넣는 절차

CSV를 이 폴더에 직접 올리지 말 것. 통합본에 편입해야 한다.

```bash
# 1) 원본(xlsx/csv)을 ~/Downloads 에 두고 통합
python ml/notebooks/merge_collected.py --src ~/Downloads --out /tmp/new.csv

# 2) 손검수 라벨 다시 입히기 (재빌드하면 라벨이 날아간다)
python ml/notebooks/apply_labels.py --dataset ml/data/collected/dataset_YYYYMMDD.csv \
    --labels ml/labels/manual_labels_*.csv

# 3) 자동 신호 백필
python ml/notebooks/backfill_signals.py --csv ml/data/collected/dataset_YYYYMMDD.csv

# 4) 검증 — 실패하면 커밋 금지
python ml/notebooks/check_dataset.py --csv ml/data/collected/dataset_YYYYMMDD.csv --write-groups
```

---

## 4. 규칙

1. **개인정보 마스킹 필수.** `merge_collected.py` 의 `mask_pii()` 가 자동 처리한다 —
   이름 `[이름]`, 휴대폰 `[전화번호]`, 0507 안심번호 `[안심번호]`, 계좌 `[계좌]`,
   주민번호 `[주민번호]`, 주소 `[주소]`, 운송장 `[운송장번호]`.
   080/02/031 대표번호는 **일부러 보존**한다(정상 광고 판별 신호).
2. **리얼만.** 합성·증강 데이터는 여기 넣지 말 것 → `ml/data/synthetic/`(gitignore).
   섞이면 평가셋이 오염돼 성능이 가짜로 나온다.
3. **외부 공개셋도 여기 넣지 말 것** → `ml/data/public/`. 라이선스가 섞이면
   통합본 전체가 비상업 조건에 묶인다 ([public/README](../public/README.md)).
4. **라벨을 CSV에 직접 손대지 말 것.** 재빌드 한 번이면 날아간다.
   라벨은 `ml/labels/*.csv` 에 쓰고 `apply_labels.py` 로 입힌다.
5. **`id` 로 특정 행을 지목하지 말 것.** 재빌드 때마다 재부여된다.
   행을 가리켜야 하면 정규화 본문의 sha1 앞 10자(= 라벨 파일의 `key`)를 쓴다.
