# ml/data/public — 외부 공개 데이터셋

**여기 있는 파일은 우리가 수집한 게 아니다.** 라이선스가 각각 다르고, 그중 일부는
비상업 조건이 붙어 있다. `collected/` 와 **절대 한 파일로 합치지 말 것** — 합치는 순간
통합본 전체가 가장 제한적인 라이선스에 묶이고, 출처 고지도 불가능해진다.

## 파일

| 파일 | 행 수 | 출처 | 라이선스 |
|---|---:|---|---|
| `hf_kor_smishing_20260824.csv` | 1,996 | [jmjmjm3/kor-smishing-message](https://huggingface.co/datasets/jmjmjm3/kor-smishing-message) | **CC BY-NC-SA 4.0** |
| `ezsy01_phishing_20260808.csv` | — | [Ez-Sy01/KOR_phishing_Detect-Dataset](https://github.com/Ez-Sy01/KOR_phishing_Detect-Dataset) | 저장소 표기 확인 필요 |
| `ezsy01_loanspam_20260808.csv` | — | 〃 | 〃 |

## ⚠️ CC BY-NC-SA 4.0 이 무슨 뜻인가

`hf_kor_smishing_20260824.csv` 에 걸린 조건이다. 셋 다 지켜야 한다.

- **BY** (저작자표시) — 발표 자료·논문·README 에 출처를 밝혀야 한다.
- **NC** (비상업) — 상업적 이용 금지. **졸업과제 발표·데모는 되지만, 이 데이터로 학습한
  모델을 제품으로 파는 경로는 막힌다.** 상용화를 검토하게 되면 이 데이터를 뺀 상태로
  재학습해서 성능을 다시 측정해야 한다.
- **SA** (동일조건변경허락) — 이걸 섞어 만든 **파생 데이터셋도 CC BY-NC-SA 4.0 으로
  배포**해야 한다. 우리 수집분과 합치면 우리 데이터까지 이 조건에 묶인다.

그래서 실무 규칙은 하나다 — **학습 때 메모리에서만 합치고, 파일로는 합치지 않는다.**

## 이 파일이 여기 있게 된 경위

2026-08-23 미르·가언이 넘긴 증강본(`smishing_training_fully_labeled_20260823.csv`,
333,665행)의 고유 원본 2,329건 중 **1,996건(85.7%)이 이 HF 데이터셋**이었다.
증강본은 출처를 컬럼으로만 구분하고 한 파일에 섞어놨는데, 그대로 두면 우리 통합본이
NC-SA 에 오염된다. `ingest_augmented_handover.py` 가 출처 기준으로 갈라서 여기로 뺐다.

원본 회수·분리 과정은 [`ml/notebooks/ingest_augmented_handover.py`](../../notebooks/ingest_augmented_handover.py) 참고.
