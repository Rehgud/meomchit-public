# ml/model/baseline-tfidf — TF-IDF + LogisticRegression 대조군

`beomi/KcELECTRA-base`([../base-KcELECTRA](../base-KcELECTRA))의 대조군이자 폴백
([ml/README.md](../../README.md) 3절). 트랜스포머가 이걸 못 이기면 데이터 문제지 모델 문제가
아니라는 걸 확인하는 용도라 학습이 초 단위로 끝난다 — A/B 둘 다 매번 새로 돌려도 부담 없음.

## 실행

```bash
python train_eval.py --train-csv ../../data/_build/train.csv \
    --eval-csv ../../data/_build/eval.csv --out results/original_metrics.json
python train_eval.py --train-csv ../../data/_build/train_augmented.csv \
    --eval-csv ../../data/_build/eval.csv --out results/augmented_metrics.json
```

## 설계

- `TfidfVectorizer(analyzer="char_wb", ngram_range=(2,4))` — 문자 n-gram. 형태소분석기 없이도
  한국어 조사·오타·필터회피 변형에 어느 정도 강건함.
- `LogisticRegression(class_weight="balanced")` — 피싱이 소수 클래스라 KcELECTRA 쪽과 동일하게
  불균형 보정.
- 평가 방식은 `base-KcELECTRA/evaluate.py`와 동일: precision/recall/F1(양성=피싱) + 임계값
  0.1~0.9 스윕, 정확도는 출력하지 않음.
