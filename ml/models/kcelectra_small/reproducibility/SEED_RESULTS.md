# B0 결정론 시드 재검증 결과

동일한 B 학습셋 6,525건과 공식 평가셋 326건을 사용하고, 난수 seed만 7·42·123으로 바꿔 독립 학습했다. 모든 결과는 임계값 0.5 기준이다.

| Seed | Precision | Recall | F1 | AP | FPR | TP / FP / FN / TN |
|---:|---:|---:|---:|---:|---:|---:|
| 7 | 98.48% | 73.86% | 84.42% | 90.26% | 0.42% | 65 / 1 / 23 / 237 |
| 42 | 97.44% | 86.36% | 91.57% | 93.53% | 0.84% | 76 / 2 / 12 / 236 |
| 123 | 97.33% | 82.95% | 89.57% | 93.52% | 0.84% | 73 / 2 / 15 / 236 |
| 평균 ± 표본표준편차 | 97.75 ± 0.64% | 81.06 ± 6.46% | 88.52 ± 3.69% | 92.44 ± 1.88% | 0.70 ± 0.24% | — |

seed 42를 별도 프로세스에서 두 번 실행한 결과 모델 SHA-256과 공식 평가 326건의 예측 점수 SHA-256이 모두 일치했다. 배포 ZIP에는 세 모델을 넣지 않고 가장 높은 F1을 기록한 seed 42 결정론 체크포인트 하나만 포함한다.

## 고정 입력

- 학습 데이터 SHA-256: `6a0c4b57dab5cbf08da640902c5918cdd19ced401334cc0c162cc4a1e6c888bb`
- 공식 평가셋 SHA-256: `f1bd93bbe0f248d78b61a08d272df58ba2e558af36dad9ce94f9e94041b63537`
- Base 교사 target SHA-256: `e337651542d8bbb068ceedd2b0756fab93b8b70e1f3ef311276bbc65b543b3d3`
- 환경: PyTorch `2.11.0+cu128`, CUDA `12.8`, NVIDIA GeForce RTX 5060 Ti

세부 수치와 해시는 `seed_sweep_results.json`에 있다. 원본 메시지, 교사 target, 각 seed의 모델 가중치는 개인정보·용량·배포 정책상 Git에 포함하지 않는다.

## 재학습 및 패키징

아래 명령에서 경로는 각 팀원의 승인된 로컬 실험 경로로 지정한다. `PYTHONHASHSEED`는 Python 시작 전에 seed와 같은 값으로 설정해야 한다.

```powershell
$env:PYTHONHASHSEED='42'
python ..\training_source\retrain_seed.py `
  --experiment-root <실험 루트> `
  --teacher-targets <Base 교사 targets.npz> `
  --seed 42 `
  --tag seed42_a

python ..\training_source\package_release.py `
  --model-dir <실험 루트>\models\seed42_a `
  --output kcelectra-small_augmented-seed42_deterministic.zip
```

seed 7과 123은 환경변수, `--seed`, `--tag`를 각각 같은 번호로 바꿔 독립 프로세스에서 실행한다. 동시에 여러 seed를 실행하면 공용 `reports/protocol.json`을 덮어쓸 수 있으므로 순차 실행하거나 실험 루트를 seed별로 복사해 사용한다.
