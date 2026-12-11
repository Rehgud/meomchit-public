# 대연 모델 작업 일일 보고 — 2026-09-15

## 오늘 한 일

- 팀장 브랜치 `daeyeon/model`을 로컬 원격 참조 `13d3bdae`까지 fast-forward하고 B0 가중치가 Git 추적에서 제거된 것을 확인했다.
- 배포용 `augmented_seed42` 결정론 체크포인트 하나만 ZIP으로 구성하고 다른 seed·중간 체크포인트를 제외했다.
- `REPORT.md` 포함 커밋에 Release tag를 연결하고 Release 노트에 ZIP·모델 SHA-256을 기록했다.
- B0 학습 코드에서 모델 초기화 전 seed 고정, CUDA 결정론 모드, TF32 비활성화가 적용됐는지 다시 확인했다.
- 모델·예측 해시가 같은 seed 42 독립 실행에서 일치하고, seed 7·42·123 분산이 문서에 반영됐는지 확인했다.
- 공식 평가 FPR 0.84%에 95% 상한 3.01%를 병기하고, 링크 포함 정상 부분집합은 1.01%·상한 5.50%로 별도 표시했다.
- `daeyeon/model-small`이 팀 계약 문서 `ml/README.md`를 덮어쓰는 문제를 확인했다. 해당 브랜치는 병합 대상에서 제외하고, `ml/models/kcelectra_small/`만 추가하는 PR #4를 사용하도록 정리했다.
- seed 7·42·123 개별 결과와 3-seed 평균·편차를 원시 JSON 및 Markdown으로 추가하고, 결정론 재학습·단일 체크포인트 패키징 스크립트를 PR #4에 포함했다.

## 핵심 결론

1. B0 가중치는 Git이 아니라 GitHub Release ZIP으로 분리됐고 새 PR에는 가중치가 없다.
2. PR #4는 앱·서버·`ml/README.md`를 변경하지 않아 기존 기술과 계약 문서를 덮어쓰지 않는다.
3. B0의 고정 평가셋 성능은 재현됐지만 링크 없는 사칭·기관·금융·지원금 유형과 Android 실기기 성능은 미검증 상태다.
4. 발표 문구는 “증강 효과는 확실하지만 모델 간 우열은 현재 평가셋으로 확정할 수 없다”로 제한한다.

## 산출물

- 브랜치: `daeyeon/model-release`
- PR: `#4`
- Release tag: `model-b0-small-deterministic-20260915`
- ZIP: `kcelectra-small_augmented-seed42_deterministic_20260915.zip`
- ZIP SHA-256: `99a131461a5a200f8ae30af58fed798498d35385c411d9a9901c04fa44a29f92`
- 모델 SHA-256: `ccbaf079b603a13d1726d11dc76b97ba45787422972a7c5c6871d370f12835f7`

## 남은 일

- 팀 검수 후 PR #4 병합 여부 결정 (`main` 직접 병합은 하지 않음)
- 새 시점 블라인드 평가 및 Android 실기기 ONNX/INT8 검증
- 링크 없는 사칭 유형 데이터 확보·검수는 데이터 담당 확인이 필요해 이번 작업에서 제외

## 확인 한계

GitHub 인증창을 띄우지 않도록 원격 fetch는 비대화식으로 실행했으며 인증 부족으로 실패했다. 따라서 팀장 브랜치 확인은 현재 로컬에 저장된 최신 원격 참조 `13d3bdae` 기준이다.
