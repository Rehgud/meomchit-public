# KcELECTRA-base 원본 vs 증강 비교

공통 평가셋: `C:\Users\user\Documents\workspace\gtec\meomchit\ml\data\_build\eval.csv` (326행, 양성 88건, real-only)

| 변형 | 학습 데이터 | 임계값 0.5 | 최적 임계값 |
|---|---|---|---|
| 원본만 | train.csv | precision=1.000 recall=0.659 f1=0.795 | t=0.1 precision=1.000 recall=0.670 f1=0.803 |
| 원본+증강 | train_augmented.csv | precision=1.000 recall=0.898 f1=0.946 | t=0.3 precision=1.000 recall=0.909 f1=0.952 |
