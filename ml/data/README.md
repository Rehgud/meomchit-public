# ml/data

**데이터 파일은 원칙적으로 커밋 금지** (`.gitignore`). 예외는 두 개뿐이다 —
팀 실수집 통합본(`collected/`)과 출처·라이선스 고지 README.

```
ml/data/
├── collected/     ← ✅ git 추적. 팀 실수집 리얼 데이터. 평가셋의 원천
│   └── dataset_20260824.csv          5,685행 (확정 피싱 170)
├── public/        ← 외부 공개셋. README만 추적, 데이터는 각자 받기
│   ├── hf_kor_smishing_20260824.csv  1,996행  ⚠️ CC BY-NC-SA 4.0
│   └── ezsy01_*.csv
├── synthetic/     ← 생성·증강 데이터. 파일 대신 생성 스크립트만 커밋
├── _build/        ← build_trainset.py 산출물 (train.csv / eval.csv)
└── _backup/       ← 재빌드 전 스냅샷
```

## 각자 받아야 하는 것
- `kisa_phishing_urls.csv` — https://www.data.go.kr/data/15109780/fileData.do
- `phiusiil.csv` — https://archive.ics.uci.edu/dataset/967/phiusiil+phishing+url+dataset
- `public/hf_kor_smishing_*.csv` — https://huggingface.co/datasets/jmjmjm3/kor-smishing-message
- 나머지 정제본은 팀 드라이브에 백업

## 3원칙

1. **`collected/` 에는 리얼만.** 합성이 섞이면 held-out 평가셋이 오염돼
   성능이 정직하지 않게 나온다. → `synthetic/`
2. **외부 공개셋은 `public/` 에 따로.** 라이선스가 다르다. 특히 HF 셋은
   **CC BY-NC-SA 4.0**(비상업·동일조건변경허락)이라 우리 데이터와 한 파일로 합치면
   통합본 전체가 그 조건에 묶인다. 학습 시점 메모리에서만 합칠 것.
   → [public/README.md](public/README.md)
3. **손검수 라벨은 `ml/labels/` 에.** 통합본을 재빌드하면 CSV 본문의 라벨은 날아간다.
   라벨은 별도 파일로 보관하고 `apply_labels.py` 로 다시 입힌다.

> 학습·평가에 뭘 쓰는지는 → **[ml/README.md](../README.md)**
> 컬럼 정의는 → [docs/DATASET_SCHEMA.md](../../docs/DATASET_SCHEMA.md)
