# ml — 모델 만들 사람이 먼저 읽는 문서

모델·데이터 (김대연·국지호). **이 문서 하나로 "뭘로 학습하고 뭘로 평가하는지"가 끝나야 한다.**
컬럼 하나하나의 의미는 [docs/DATASET_SCHEMA.md](../docs/DATASET_SCHEMA.md),
수집 전략은 [docs/DATA_COLLECTION.md](../docs/DATA_COLLECTION.md).
역할의 단일 기준은 [docs/TEAM_ROLES](../docs/TEAM_ROLES.md)(2026-09-01 확정).

> 개정 2026-08-25 — 확정 피싱 80 → 170건, 학습/평가 분리 자동화

---

## 0. 빠른 시작

```bash
# 1) 학습셋·평가셋 생성 (ml/data/_build/ 에 나온다, gitignore)
python ml/notebooks/build_trainset.py

# 2) 데이터가 상했는지 확인 — 실패하면 exit 1
python ml/notebooks/check_dataset.py --csv ml/data/collected/dataset_20260824.csv

# 3) (선택) 증강본을 안전하게 얹은 버전도 비교해보고 싶으면 — 원본만 vs 증강 포함 A/B용
python ml/notebooks/build_augmented_trainset.py --aug <증강본_csv_경로>
```

```
학습셋            7,227행  (피싱 1,162 / 정상 6,065)   ml/data/_build/train.csv
평가셋              326행  (피싱    88 / 정상   238)   ml/data/_build/eval.csv
증강 포함 학습셋   8,770행  (피싱 1,198 / 정상 7,572)   ml/data/_build/train_augmented.csv  (선택)
```

컬럼은 `text, label, category, source` 넷뿐이다. `label`이 정답(`1`=피싱, `0`=정상).

---

## 1. 학습/평가 계약 ★가장 중요

### 평가셋에는 **사람이 검수한 라벨만** 들어간다

우리 통합본의 라벨 5,684건은 출처가 셋이고 **신뢰도가 다르다.**

| 검수자 | 건수 | 피싱 | 어떻게 만들어졌나 | 평가셋 |
|---|---:|---:|---|---|
| 팀장세션·지호 등 (**사람**) | 653 | 170 | 사람이 판정 트리로 한 건씩 | ✅ |
| `클로드1차` | 640 | 0 | 모델이 1차 스크린, 정상 판정분 | ❌ 학습만 |
| `일괄0_외부본검증` | 4,391 | 0 | 외부 라벨본 `label=0` 을 일괄 적용 | ❌ 학습만 |

**모델이 붙인 라벨로 모델을 채점하면 순환이다.** 노이즈 있는 라벨은 학습에는 견딜 만하지만
평가에서는 성능을 통째로 왜곡한다. `build_trainset.py` 가 `notes` 의 `[검수 <이름> <날짜>]`
스탬프를 읽어 자동으로 갈라준다 — **직접 CSV를 섞어서 split 하지 말 것.**

### split 은 `dup_group` 기준 (랜덤 금지)

CJ대한통운 배송알림처럼 **거의 같은 문자가 반복 수신된 것**이 있다(최대 그룹 273건,
5,685행 → 근사 고유 3,346건 = 1.7배). 랜덤 split 하면 같은 템플릿이 train/test 양쪽에
들어가 **점수가 실제보다 좋게 나온다.**

```python
from sklearn.model_selection import GroupShuffleSplit
gss = GroupShuffleSplit(test_size=0.2, random_state=42)
tr, te = next(gss.split(df.text, df.label, groups=df.dup_group))
```

`build_trainset.py` 는 평가셋에 들어간 그룹을 **그룹 통째로** 학습셋에서 뺀다.
외부 공개셋 중 평가셋과 근사중복인 것도 자동 제외한다(마지막 실행 기준 44건).

### 왜 평가셋이 326건뿐인가 — 그리고 언제 바꾸나

기본값은 사람 검수분의 **50%** 를 평가셋으로 뗀다(`--test-size 0.5`).

- **더 내리면(0.25)** 평가 양성이 40건 밑으로 떨어져 재현율 신뢰구간이 ±15%p를 넘는다.
  모델 A와 B를 구별할 수 없게 된다.
- **1.0으로 올리면** 평가는 튼튼해지지만(양성 170), **학습셋 양성이 전부 외부
  공개셋(2020~21년 검체)이 된다.** 우리가 모은 2025~26년 리딩방·도박을 모델이 한 번도
  못 본다.

> 💡 `--test-size 1.0` 은 버리는 옵션이 아니라 **발표용 실험**이다.
> "공개 데이터셋만으로 오늘의 한국 스미싱을 잡을 수 있나"를 재는 조건이고,
> 기본 조건과의 성능 차이가 **우리가 직접 수집한 이유의 증거**가 된다. 둘 다 돌려서 비교할 것.

### 평가 지표는 F1/재현율. **정확도 금지**

평가셋이 피싱 88 / 정상 238이라 전부 `0`으로 찍어도 정확도 73%가 나온다.
제품 관점에서도 놓친 피싱(FN)과 잘못된 경보(FP)의 비용이 완전히 다르다 —
경보 피로로 제품이 죽는 쪽이 더 무섭다([DATASET_SCHEMA 1절](../docs/DATASET_SCHEMA.md)).
**재현율·정밀도·F1을 따로 보고, 임계값별 곡선을 남길 것.**

---

## 2. 데이터 자산

| 파일 | 행수 | 성격 | git | 라이선스 |
|---|---:|---|---|---|
| `data/collected/dataset_20260824.csv` | 5,685 | **팀 실수집 리얼** | 추적 | 우리 것 |
| `data/public/hf_kor_smishing_20260824.csv` | 1,996 | 외부 HF (피싱 788) | ignore | **CC BY-NC-SA 4.0** |
| `data/public/ezsy01_phishing_20260808.csv` | 296 | 외부 공개셋 (피싱 293) | ignore | 표기 확인 필요 |
| `data/public/ezsy01_loanspam_20260808.csv` | 312 | **학습 제외 결정** | ignore | 〃 |
| `labels/manual_labels_*.csv` | — | **손검수 라벨 (자산)** | 추적 | 우리 것 |
| `data/_build/train.csv` · `eval.csv` | — | 빌드 산출물 | ignore | 혼합 |

### ⚠️ 외부 공개셋을 우리 통합본과 **한 파일로 합치지 말 것**

HF 셋이 **CC BY-NC-SA 4.0** 이다. SA(동일조건변경허락) 때문에 이걸 섞어 만든 파생
데이터셋도 같은 라이선스로 배포해야 하고, NC(비상업) 때문에 상용화 경로가 막힌다.
`build_trainset.py` 는 **학습 시점 메모리에서만** 합치고 파일로는 저장하지 않는다.
상용화를 검토하게 되면 `--no-external` 로 재학습해 성능 차이를 측정할 것.
([data/public/README.md](data/public/README.md))

### `data/collected/` 에는 **리얼만.** 합성은 절대 금지

합성이 섞이면 평가셋이 오염돼 성능이 정직하지 않게 나온다.
생성·증강 데이터는 `data/synthetic/`(gitignore), 생성 스크립트만 커밋한다.

---

## 3. 두 갈래

### 1) 피싱 URL 분류 (LightGBM) — 지금 가능
- **KISA 피싱 URL 27,582개(공개)**: https://www.data.go.kr/data/15109780/fileData.do
- **PhiUSIIL 23.5만(CC BY 4.0)**: https://archive.ics.uci.edu/dataset/967/phiusiil+phishing+url+dataset
- 정상 URL은 Tranco 상위 리스트와 페어링. URL 렉시컬 피처 → LightGBM.
- 텍스트 모델보다 리스크가 낮으니 **이쪽을 먼저 돌려 파이프라인을 뚫는다.**

### 2) 스미싱 텍스트 분류 (KcELECTRA)
- 베이스라인 먼저: **TF-IDF(char n-gram) + LogReg.** 대조군이자 폴백이다.
  트랜스포머가 이걸 못 이기면 데이터 문제지 모델 문제가 아니다.
- 본선: `beomi/KcELECTRA-base` 파인튜닝. 무료 Kaggle/Colab로 수 분, CPU 추론 1~3초.
- 불균형(피싱 16%) 대응: class-weight 또는 focal loss.
- 서버 룰 엔진(`server2/app/analysis/engine.py`)과의 앙상블은 그 다음 단계.

---

## 4. 하지 말 것 — 실제로 났던 사고

1. **증강본을 그대로 학습에 넣기** — 2026-08-23 인수본은 333,665행이었지만 고유 원본은
   2,329건(143배)이었다. 원문 앞뒤 접두어만 바꾼 것이라 랜덤 split 시 같은 문자가
   train/test 양쪽에 들어간다. 게다가 90%(300,905행)가 외부 HF 유래라
   `CC BY-NC-SA 4.0`이 붙어 있다 — 우리 것은 32,760행(고유 원문 333건)뿐.
   → `check_dataset.py` ①번 검사. 안전하게 쓰려면 `build_augmented_trainset.py`
   (평가셋 근사중복 원문 제외 + 외부 라이선스 유래 제외 + 원문당 heavy 변형 상한)
2. **라벨이 본문에 새어 있는 데이터** — 같은 날 받은 20만행 합성본은 시나리오 이름이
   본문에 박혀 `사칭` 한 단어로 라벨이 100% 예측됐다(TP 13,045 · FP 0 · FN 0). **폐기함.**
   → `check_dataset.py` ②번 검사
3. **재빌드로 손검수 라벨 날리기** — 라벨은 `ml/labels/*.csv` 에 따로 보관하고
   `apply_labels.py` 로 다시 입힌다. **손검수 결과는 데이터가 아니라 자산이다.**
   → `check_dataset.py` ③번 검사
4. **`label` 빈칸을 `0`으로 읽기** — 빈칸은 "아직 안 봄"이지 "정상"이 아니다.
5. **광고를 `1`로 학습시키기** — `1`은 스미싱·피싱 + 불법 유인만이다. 합법 광고는 `0`.
   모든 마케팅 문자에 🔴가 뜨면 경보 피로로 제품이 죽는다.

**새 데이터를 학습에 넣기 전에 반드시:**
```bash
python ml/notebooks/check_dataset.py --csv <파일>   # 실패하면 exit 1
```

---

## 5. 스크립트 지도

| 스크립트 | 역할 |
|---|---|
| `notebooks/build_trainset.py` | **학습셋/평가셋 생성.** 사람검수 분리 + 그룹 split + 외부 병합 |
| `notebooks/check_dataset.py` | **검증 게이트.** 증식·라벨누수·손검수 보존 3종 |
| `notebooks/apply_labels.py` | `ml/labels/*.csv` 손검수 라벨을 통합본에 다시 입힘 |
| `notebooks/backfill_signals.py` | `bucket`/`suspicion`/`signals` 빈 행 채움 |
| `notebooks/merge_collected.py` | 팀원 업로드 파일 → 통합본 (PII 마스킹 포함) |
| `notebooks/ingest_augmented_handover.py` | 증강본에서 고유 원본만 회수 + 출처 분리 |
| `notebooks/build_augmented_trainset.py` | 증강본을 학습셋에 안전 병합(평가셋 누수·외부 라이선스 제외 + heavy 상한) |
| `notebooks/extract_imessage.py` 등 | 각 수집 경로별 추출기 |

---

## 6. 지금 데이터의 한계 (발표 때 먼저 밝힐 것)

확정 피싱 170건의 유형 분포가 **투자·코인 99(58%) · 불법유인 39(23%)** 로 쏠려 있고,
**택배·배송 / 정부지원금·환급 / 부고·청첩장은 0건**이다.

이건 "한국형 스미싱 분포"가 아니라 **"20대 폰에 오는 것의 분포"** 다.
고령층 타겟 제품인데 고령층에게 주로 오는 유형이 우리 실수집에 없고 외부 공개셋에만 있다.
발표에서 분포 그래프를 근거로 쓰면 방어가 안 된다.
→ [DATA_COLLECTION 축 3](../docs/DATA_COLLECTION.md) (부모·조부모 폰)이 최우선인 이유.
