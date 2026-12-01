# ml/model/base-KcELECTRA — 원본 vs 증강 데이터 A/B

`beomi/KcELECTRA-base`를 파인튜닝해 스미싱 텍스트 분류기를 만든다. 단순 학습이 아니라
**"우리 실수집 원본만" vs "안전 필터링된 증강분을 얹었을 때"** 성능 차이를 재는 비교 실험이다
([ml/README.md](../../README.md) 1절 — "둘 다 돌려서 비교할 것").

## 실행

```bash
# 0) ml/ 전용 가상환경 (server/와 별개)
cd ml
python -m venv .venv
source .venv/Scripts/activate          # Windows Git Bash
pip install -r requirements.txt
pip install torch --index-url https://download.pytorch.org/whl/cu124   # CUDA 12.4. 드라이버에 맞게 조정

# 1) 데이터 준비 (없으면) — 반드시 --no-external.
#    data/public/ 에 외부 공개셋 CSV가 있으면 이 옵션 없이는 train.csv 에 조용히 섞여
#    "원본만" 비교가 깨진다 (compare.py 가 감지하면 중단함)
python notebooks/build_trainset.py --no-external
python notebooks/build_augmented_trainset.py --aug <증강본_csv_경로>
#   → data/_build/train.csv(원본만), eval.csv, train_augmented.csv(원본+증강)
#   외부 포함 변형이 필요하면: --no-external 없이 빌드한 뒤 train.csv 를 train_external.csv 로
#   이름을 바꾸고, 다시 --no-external 로 train.csv 를 복구한다 (REPORT.md 의 E 계열)

# 2) 학습 + 평가 (두 변형 한 번에)
cd model/base-KcELECTRA
python compare.py
```

개별 실행도 가능:
```bash
python train.py --train-csv ../../data/_build/train.csv --out-dir checkpoints/original
python evaluate.py --model-dir checkpoints/original \
    --eval-csv ../../data/_build/eval.csv --out results/original_metrics.json
```

## 설계 메모

- **평가셋은 항상 `data/_build/eval.csv`(real-only, 사람 검수분만) 하나.** 두 변형 모두 여기에만
  채점한다 — `build_augmented_trainset.py`가 증강분을 학습셋에만 섞고 eval.csv는 건드리지 않기
  때문에 공정 비교가 성립한다.
- **재현성은 결정론 모드가 기본.** `train.py`는 모델 로드 전에 `enable_full_determinism(seed)`를 건다.
  seed만 고정하면 헤드 초기화는 같아져도 fp16 CUDA 커널 비결정성이 수천 스텝 누적돼 실행마다 다른
  모델이 나온다 (같은 seed 2회: F1 0.846 / 0.842, 첫 CB 0.946). 속도가 급하면 `--no-deterministic`.
- **불균형 대응은 class-weight.** 피싱이 소수 클래스라 `WeightedTrainer`(`train.py`)가 라벨 빈도
  역수로 가중치를 줘서 `CrossEntropyLoss`에 적용한다. focal loss는 지금 단계에선 과설계라 보류.
- **평가 지표는 precision/recall/F1(양성=피싱) + 임계값 0.1~0.9 스윕.** 정확도는 절대 출력하지
  않는다 — 평가셋이 불균형이라 전부 `0`으로 찍어도 정확도가 높게 나온다.
- **체크포인트는 커밋 금지.** `checkpoints/`는 `.gitignore`로 막혀 있다. `results/*.json`,
  `comparison.md`는 작은 텍스트라 추적 대상 — 발표 근거로 남긴다.

## 산출물

```
checkpoints/original/    학습 완료 모델(원본만) — git 추적 안 함
checkpoints/augmented/   학습 완료 모델(원본+증강) — git 추적 안 함
results/original_metrics.json
results/augmented_metrics.json
results/comparison.md    두 변형 비교표
```
