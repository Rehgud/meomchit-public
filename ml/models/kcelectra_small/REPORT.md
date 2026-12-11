# B0 KcELECTRA-Small 결정론 체크포인트 보고

## 배포 자산

- Release tag: `model-b0-small-deterministic-20260915`
- Asset: `kcelectra-small_augmented-seed42_deterministic_20260915.zip`
- Asset SHA-256: `99a131461a5a200f8ae30af58fed798498d35385c411d9a9901c04fa44a29f92`
- Model SHA-256: `ccbaf079b603a13d1726d11dc76b97ba45787422972a7c5c6871d370f12835f7`
- Evaluation SHA-256: `f1bd93bbe0f248d78b61a08d272df58ba2e558af36dad9ce94f9e94041b63537`

ZIP에는 `augmented_seed42` 결정론 체크포인트 한 개만 들어 있다. 다른 seed와 외부 혼합 실험 체크포인트는 포함하지 않았다.

## 학습 및 재현

- Base: `beomi/KcELECTRA-small-v2022`
- Training: 6,525건 (정상 6,407 / 스미싱 118)
- Epoch: 2
- Optimizer step: 458
- Seed: 42
- 결정론: `CUBLAS_WORKSPACE_CONFIG=:4096:8`, deterministic algorithms 활성화, TF32 비활성화
- 결정론 `common.py` SHA-256: `52f06c34ac53bbeccd8d1fd1f812fc52177abf87a0f3006a9ea41ce78bd292e7`

같은 seed 42를 독립 프로세스로 두 번 실행해 모델 SHA-256과 326건 예측 점수 SHA-256이 모두 일치했다.

## 평가 결과

공식 고정 평가셋 326건, 배포 기본 임계값 0.5:

| Precision | Recall | F1 | AP | FPR | TP / FP / FN / TN |
|---:|---:|---:|---:|---:|---:|
| 97.44% | 86.36% | 91.57% | 93.53% | 0.84% | 76 / 2 / 12 / 236 |

FPR 0.84%는 정상 238건 중 오탐 2건의 점추정치이며, 95% Clopper–Pearson 구간은 약 0.10~3.01%다. 링크 포함 정상 99건에서는 1건을 오탐해 점추정 1.01%, 95% 상한 약 5.50%다. 따라서 실서비스 오탐률 0%나 고정된 0.84%를 보장하지 않는다.

seed 7·42·123 평균은 F1 `88.52% ± 3.69%`, Recall `81.06% ± 6.46%`, AP `92.44% ± 1.88%`다. 단일 실행 결과만으로 모델 간 우열을 확정하지 않는다.

## 제한 사항

- 임계값 0.5는 독립 블라인드 평가에서 선택된 최적값이 아니라 배포 기본값이다.
- 평가셋은 과거에 반복 사용된 개발 평가셋이다.
- 학습과 중복되지 않는 외부 택배·지원금·부고 592건에서 기존 B0 재현율은 1.69%였다.
- 외부 데이터를 혼합한 탐색 모델은 외부 성능과 공식 성능을 동시에 유지하지 못해 배포에서 제외했다.
- PC에서 ONNX/INT8 변환 후 326건 판정 일치는 확인했지만 Android 실기기 성능은 아직 확인하지 않았다.

## 병합 범위

- 사용 PR: `#4`, `daeyeon/model-release -> main`
- 변경 경로: `ml/models/kcelectra_small/`만
- 제외 브랜치: `daeyeon/model-small` (`ml/README.md` 계약 문서를 덮어쓰므로 병합 금지)
- 모델 가중치: Git 추적 제외, 위 Release ZIP으로만 배포
- `main` 병합: 팀 검수 전이므로 미수행

발표 문구는 “증강 효과는 확실하지만 모델 간 우열은 현재 평가셋으로 확정할 수 없다”로 제한한다.
