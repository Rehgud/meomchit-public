# ml/notebooks — 실험·전처리 코드

전처리·EDA·학습 실험 **코드(.ipynb / .py)**를 여기에 올립니다.

## 무엇을 올리나 (코드 O / 데이터 X)
- ✅ 전처리 스크립트, 노트북, 베이스라인 학습 코드 → **여기 올림(추적됨)**
- ❌ 데이터 파일(csv 등)은 여기 올리지 않음 — `ml/data/`는 `.gitignore`가 막음.
  - 실제 수집한 **마스킹된 문자**만 예외적으로 `ml/data/collected/` 에.
  - 생성·증강 데이터는 `ml/data/synthetic/`(gitignore), **생성 스크립트만 커밋**한다. (held-out 오염 방지)

## 파일명
- `이름_주제.ipynb` (예: `jiho_preprocess.ipynb`, `jiho_baseline_tfidf.ipynb`)

스크립트별 역할은 [ml/README 5절 스크립트 지도](../README.md#5-스크립트-지도).

> 노트북 커밋 전 `Kernel → Restart & Clear Output`으로 출력 비우기(용량·개인정보).
