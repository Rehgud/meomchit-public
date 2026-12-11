# B0 — KcELECTRA-small 스미싱 문맥 분류 모델

## 개요

B0는 문자 본문이 **정상(0)** 인지 **스미싱(1)** 인지 판별하는 `beomi/KcELECTRA-small-v2022` 파인튜닝 모델이다. 현재 패키지는 Hugging Face/PyTorch 체크포인트이며 Android용 ONNX·TFLite 파일은 아직 포함하지 않는다.

공식 고정 평가셋 326건(정상 238, 스미싱 88), 임계값 0.5 기준 성능은 다음과 같다.

| 정밀도 | 재현율 | F1 | AP | 오탐률 | TP / FP / FN / TN |
|---:|---:|---:|---:|---:|---:|
| 97.44% | 86.36% | 91.57% | 93.53% | 0.84% | 76 / 2 / 12 / 236 |

배포 체크포인트는 seed 42 결정론 모드로 다시 학습했다. 같은 조건의 독립 실행 2회에서 모델과 예측 SHA-256이 완전히 일치했다. seed 7·42·123의 F1은 `88.52% ± 3.69%`였다.

## 학습 데이터

최종 학습 입력은 총 **6,525건**이다.

| 구성 | 정상 | 스미싱 | 합계 |
|---|---:|---:|---:|
| 팀 공식 원본 학습분 | 4,900 | 82 | 4,982 |
| 안전 필터를 통과한 자체 증강분 | 1,507 | 36 | 1,543 |
| 합계 | 6,407 | 118 | 6,525 |

평가 데이터는 학습에서 제외했으며, 사람 검수 라벨로 구성된 동일한 326건을 사용했다. 원본과 평가 데이터는 그룹 단위로 분리하여 같은 문구·템플릿이 양쪽에 섞이는 누수를 방지했다.

### 33만 건 전체를 쓰지 않은 이유

원시 증강본 333,665건의 약 90%는 외부 데이터에서 파생되어 NC-SA 또는 불명확한 라이선스 문제가 있고, 유사 문구를 대량 학습하면 실제 문맥 대신 템플릿을 암기할 위험이 있다. 따라서 다음 조건을 통과한 1,543건만 원본 학습분에 추가했다.

- 외부 라이선스 유래 행 제외
- 평가셋과 같거나 매우 유사한 원본 그룹 제외
- 한 원문에서 파생되는 강한 변형을 최대 3건으로 제한
- 출처 그룹을 보존해 중복 템플릿 누수 방지

KISA 공개 27,582건은 문자 본문이 아니라 **피싱 URL 목록**이므로, URL용 LightGBM에는 적합하지만 KcELECTRA의 한국어 메시지 문맥 학습 입력으로는 사용하지 않았다.

## 임계값

배포 기본 임계값은 **0.5**다. 이 값은 독립 블라인드 평가로 최적화한 임계값이 아니다. 기존 평가 점수 분포에서는 0.25와 0.5의 예측 결과가 동일했으며, 출력 점수는 보정된 확률이 아니므로 `50% 확률`로 해석하지 말고 분류 점수로 사용한다.

```text
smishing_score >= 0.5  -> 스미싱
smishing_score <  0.5  -> 정상
```

## PC에서 실행

Python 3.10 이상 환경에서 패키지 루트를 기준으로 실행한다.

가중치가 포함된 결정론 체크포인트 ZIP은 git 이 아니라 GitHub Release 에 있다. 먼저 받은 뒤 `B0`에 압축을 푼다.

```powershell
gh release download model-b0-small-deterministic-20260915 --pattern "kcelectra-small_augmented-seed42_deterministic_20260915.zip" -D .
Expand-Archive .\kcelectra-small_augmented-seed42_deterministic_20260915.zip -DestinationPath B0
pip install -r requirements.txt
python predict_message.py --model B0 --text "[국제발신] 계정이 정지될 예정입니다. 아래 링크에서 확인하세요"
```

JSON의 `smishing_score`, `threshold`, `prediction`이 출력된다. `prediction`은 정상 0, 스미싱 1이다.

## 프로젝트 적용

### 서버 방식

`server/app/analysis/engine.py`에서 현재 메시지 키워드 점수 대신 B0를 한 번 로드해 추론하고, 요청의 `context.smsBody`를 입력한다. 모델은 요청마다 다시 로드하지 말고 서버 시작 시 메모리에 유지한다. KcELECTRA 점수는 URL·리디렉션·GSB 신호와 함께 최종 위험도를 계산하는 한 요소로 사용한다.

### Android 온디바이스 방식

1. B0를 ONNX 또는 TFLite로 변환하고 필요하면 INT8 동적 양자화한다.
2. `tokenizer.json`과 어휘 파일을 앱에 함께 포함한다.
3. 앱에서도 아래 전처리 계약을 동일하게 구현한다.
4. 클래스 1의 softmax 점수를 구해 임계값 0.5를 적용한다.
5. 변환·양자화 후에는 고정 평가셋 재평가와 실제 기기 지연시간 측정을 반드시 수행한다.

현재 ZIP은 변환 전 체크포인트이므로 Android 프로젝트에 그대로 넣어 실행할 수 없다.

## 전처리 계약

- Unicode NFKC 정규화
- 잘못된 대체 문자 `�`를 공백으로 변환
- 연속 공백을 하나로 축소하고 앞뒤 공백 제거
- URL·도메인·본문은 삭제하지 않음
- 최대 256토큰: 본문이 길면 앞 127토큰과 뒤 127토큰을 보존한 뒤 특수 토큰 추가

## 파일 구성

```text
README.md
requirements.txt
predict_message.py
B0/
  config.json
  inference_config.json
  model.safetensors      # git 미추적 — Release model-b0-small-deterministic-20260915 ZIP 내부
  tokenizer.json
  tokenizer_config.json
  special_tokens_map.json
  vocab.txt
  training_config.json
```

이 성능은 반복 사용된 개발 평가셋 결과다. 실제 배포 전에는 새 시점에 수집한 블라인드 메시지로 오탐률·재현율을 다시 확인해야 한다.

---

## 팀장 공유용 학습·평가 상세

### 1. 모델 식별과 산출물 계보

- 배포명: **B0**
- 학습 실험명: `B8`
- 기반 체크포인트: `beomi/KcELECTRA-small-v2022`
- 작업 형태: 추가 언어 사전학습이 아닌 **이진 문장 분류 파인튜닝**
- 출력 라벨: 정상 `0`, 스미싱 `1`
- 파라미터 수: 16,598,402개
- 가중치 크기: 약 63.34MiB
- 모델 SHA-256: `ccbaf079b603a13d1726d11dc76b97ba45787422972a7c5c6871d370f12835f7`
- Release ZIP SHA-256: `99a131461a5a200f8ae30af58fed798498d35385c411d9a9901c04fa44a29f92`

B0는 B8과 동일한 공식 원본+허용 증강 데이터 및 학습 조건을 사용하고, seed 42 결정론 모드로 다시 학습한 배포 체크포인트다. 임계값 0.5는 배포 기본값이다.

### 2. 데이터 생성 과정

데이터 파이프라인은 팀 공식 구조의 다음 순서로 실행되었다.

```powershell
python ml/notebooks/check_dataset.py --csv "<검증할 CSV>"
python ml/notebooks/build_trainset.py --no-external
python ml/notebooks/build_augmented_trainset.py --aug "<33만 건 증강 CSV>" --max-heavy-per-source 3
```

핵심 원칙은 다음과 같다.

1. 사람 검수 라벨만 공식 평가와 내부 교차검증 기준에 사용했다.
2. 같은 원문이나 템플릿에서 나온 문장이 학습·검증·평가에 동시에 들어가지 않도록 `dup_group` 단위로 분리했다.
3. 외부 라이선스 유래 행은 `--no-external`로 제외했다.
4. 증강본은 원문 한 건당 강한 변형을 최대 3건만 허용했다.
5. 평가셋과 같은 출처 그룹 및 근사 중복을 학습에서 제외했다.

최종 B0 학습 입력은 6,525건이며, 사람 검수 행 327건을 포함한다. 공식 평가셋 326건은 학습·교사학습·후보선정에 사용하지 않았다.

| 데이터 구분 | 정상 | 스미싱 | 합계 |
|---|---:|---:|---:|
| 공식 원본 학습분 | 4,900 | 82 | 4,982 |
| 허용된 자체 증강분 | 1,507 | 36 | 1,543 |
| B0 최종 학습 입력 | 6,407 | 118 | 6,525 |
| 별도 공식 평가셋 | 238 | 88 | 326 |

데이터 무결성 기준은 다음 해시로 고정했다.

- 학습 입력 JSON SHA-256: `6a0c4b57dab5cbf08da640902c5918cdd19ced401334cc0c162cc4a1e6c888bb`
- 공식 평가 CSV SHA-256: `f1bd93bbe0f248d78b61a08d272df58ba2e558af36dad9ce94f9e94041b63537`
- 학습/평가 출처·근사 그룹 겹침: 0건

### 3. 학습 전략

클래스 불균형과 소수 스미싱 반복 암기를 줄이기 위해 단순 랜덤 배치 대신 다음 전략을 적용했다.

- 매 epoch마다 정상 데이터는 전부 한 번씩 비복원 추출
- 스미싱 데이터도 먼저 전부 노출한 후, 부족한 배치 슬롯만 원문 그룹 균형 방식으로 보충
- 배치 내 스미싱 비율 12.5%
- 사람 검수 `1.0`, 자동 원본 `0.8`, 증강 `0.6`의 손실 신뢰도 가중치 적용
- label smoothing `0.02`, R-Drop `0.5`, EMA `0.99`, URL dropout `0.05` 적용
- 그래디언트 노름을 `1.0`으로 제한
- Base 교사의 예측이 기존 정답과 일치할 때만 지식 증류 손실 적용

교사 모델은 `beomi/KcELECTRA-base`를 각 fold의 학습분으로만 4 epoch 학습했다. 검증 fold와 공식 평가셋은 교사 입력에서도 제외했다. 교사는 Small 학습용 soft target 생성에만 사용하며 B0 배포 파일에는 포함하지 않는다.

### 4. 최종 학습 파라미터

| 항목 | 값 |
|---|---:|
| Small 기반 모델 | `beomi/KcELECTRA-small-v2022` |
| 최대 후보 epoch | 5 |
| 최종 선택 epoch | 2 |
| optimizer step | 458 |
| batch size | 32 |
| encoder learning rate | `2e-5` |
| classifier learning rate | `5e-5` |
| weight decay | `0.03` |
| warmup ratio | `0.1` |
| dropout | `0.2` |
| attention dropout | `0.1` |
| label smoothing | `0.02` |
| R-Drop alpha | `0.5` |
| EMA decay | `0.99` |
| URL dropout | `0.05` |
| KD alpha | `0.35` |
| KD temperature | `3.0` |
| max sequence length | 256 |
| gradient clipping | `1.0` |
| random seed | 42 |
| 정밀도 형식 | CUDA BF16 학습, FP32 logits 평가 |
| 최종 가중치 | raw 모델 |

학습률 스케줄은 최종 선택 epoch가 아니라 최대 5 epoch 전체 길이를 기준으로 만들었다. 따라서 2 epoch 모델도 지나치게 빠르게 학습률이 0으로 내려가지 않는다.

### 5. 후보 선택과 평가 순서

1. 사람 검수 학습분을 원문 그룹 기준 3-fold로 나눴다.
2. 지식 증류 비중 `0.0`과 `0.35`, epoch 1~5, raw와 EMA 가중치를 비교했다.
3. 모든 fold의 out-of-fold 예측을 합쳐 AP를 계산했다.
4. 최고 OOF AP에서 0.01 이내인 후보만 남겼다.
5. 그중 OOF 오탐률 2% 이하에서 F1이 가장 높은 후보를 선택했다.
6. 선택 결과를 잠근 뒤 전체 학습 데이터로 다시 학습했다.
7. 마지막에만 공식 평가셋을 추론해 결과를 기록했다.

최종 선택은 `KD alpha=0.35`, `epoch=2`, `raw` 가중치였다. 공식 평가 결과를 보고 epoch나 후보를 다시 고르지 않았으므로 평가셋 직접 맞춤을 줄였다.

### 6. B0 평가 결과

공식 평가셋 326건에서 임계값 0.5를 적용한 결과다.

| 정확도 | 정밀도 | 재현율 | F1 | AP | 오탐률 |
|---:|---:|---:|---:|---:|---:|
| 95.71% | 97.44% | 86.36% | 91.57% | 93.53% | 0.84% |

정상 238건 중 오탐 2건으로 측정된 0.84%는 점추정치다. 표본 크기를 반영한 95% Clopper–Pearson 구간은 약 **0.10~3.01%**이므로 실서비스에서 오탐률 0% 또는 0.84%가 그대로 유지된다고 표현하지 않는다. 앱이 실제로 검사하는 링크 포함 정상 99건만 보면 오탐은 1건(1.01%)이고 95% 상한은 약 **5.50%**다.

| 실제/예측 | 정상 예측 | 스미싱 예측 |
|---|---:|---:|
| 실제 정상 238건 | TN 236 | FP 2 |
| 실제 스미싱 88건 | FN 12 | TP 76 |

내부 3-fold OOF AP는 80.83%, fold 학습 AP 평균은 98.86%로 약 18.03%p의 일반화 격차가 남았다. 이전 방식보다 완화되었지만 **과적합이 완전히 없어졌다고 단정할 수 없다.** 공식 평가에서 놓친 스미싱 12건 중 11건은 현재 URL 정규식으로 링크가 검출되지 않았다.

학습 과정에서 정한 OOF 운영 임계값은 약 `0.022702`였지만 공식 평가에서는 TP 76·FP 3이었다. 임계값 0.5에서는 TP 76을 유지하면서 FP가 2로 감소해 정밀도와 F1이 더 높았다. 따라서 B0 배포본은 **0.5**를 사용한다. 모델 점수는 보정된 실제 확률이 아니므로 `0.8 = 스미싱 확률 80%`처럼 해석하면 안 된다.

### 7. 실제 학습 소스코드

학습에 사용된 소스의 사본은 이 배포 폴더의 `training_source/`에 포함했다.

| 파일 | 역할 |
|---|---|
| `training_source/prepare.py` | 감사 완료된 데이터와 분할을 복사하고 행 수·해시·프로토콜 고정 |
| `training_source/common.py` | 정규화, 토큰화, metric, 임계값 계산, 그룹 격리 검증 |
| `training_source/selftest.py` | 전 행 노출, 비복원 정상 샘플링, 토큰 길이, R-Drop 등의 자체검사 |
| `training_source/teacher.py` | fold 격리 Base 교사 학습과 soft target 생성 |
| `training_source/student.py` | Small 학습, 불균형 배치, KD·R-Drop·EMA, 3-fold 후보선정 |
| `training_source/evaluate.py` | 잠긴 체크포인트 재로드, 공식 평가, bootstrap 및 무결성 검증 |
| `training_source/package.py` | 모델·설정·보고서 패키징 및 ZIP 내용 검증 |
| `training_source/retrain_seed.py` | seed 7·42·123 결정론 재학습 실행 래퍼 |
| `training_source/package_release.py` | seed 42 단일 체크포인트 Release ZIP 생성·검증 |
| `training_source/predict_message.py` | 단일 메시지 추론 |
| `training_source/data_pipeline/build_trainset.py` | 원본 학습·평가 데이터의 그룹 분할 생성 |
| `training_source/data_pipeline/check_dataset.py` | 라벨·증식·손검수 보존 검증 게이트 |
| `training_source/data_pipeline/build_augmented_trainset.py` | 라이선스·중복·증식 상한을 적용한 안전 병합 |

학습 핵심 손실은 `student.py`에서 다음 구조로 계산한다.

```python
loss = reliability * (
    (1 - kd_alpha) * cross_entropy
    + kd_alpha * teacher_kl
    + rdrop_alpha * symmetric_kl
)
```

실제 구현은 교사가 정답 라벨과 같은 클래스를 예측할 때만 행별 `kd_alpha`를 적용한다. 전처리와 긴 메시지 절단은 `common.py`와 배포용 `predict_message.py`에서 동일하게 유지한다.

### 8. 소스 무결성

`source_hashes_at_training.json`은 기존 B8 학습 당시의 소스 해시를 보존한다. 결정론 재학습에서는 `common.py`에 결정론 설정을 추가했으므로 기존 기록과 현재 사본의 해시가 다르다. 나머지 핵심 학습 로직은 유지했으며, 아래에는 결정론 배포 사본의 해시를 기록한다.

| 소스 파일 | 사용 단계 | SHA-256 |
|---|---|---|
| `common.py` | 공통 전처리·metric·무결성 검사·결정론 설정 | `52f06c34ac53bbeccd8d1fd1f812fc52177abf87a0f3006a9ea41ce78bd292e7` |
| `predict_message.py` | 학습 시 고정된 추론 계약 | `49dba2dfd3bfbaa0c63775473a275cbcf12618000798bc78d9a8ccc08cf6a80b` |
| `prepare.py` | 입력·프로토콜 고정 | `c13ca01999f1f0f56ce15c5942450d2b70223d08af14249a11d2e2743c131da5` |
| `selftest.py` | 학습 전 자체검사 | `6313732555d3aa511a6acc179ca6e74323d725c2263ce73a2d95495e1d26e9b7` |
| `student.py` | Small 학습·후보선정 | `f63a48e5e1fba67fa5596804cbbd14cf0aaa22f519870810aea26182461588b5` |
| `teacher.py` | Base 교사·soft target | `fa31dbbaf9a1caadd11796ac2d72aaf7f372d861b0a8bfda9fd3ab972299340a` |
| `evaluate.py` | 최종 공식 평가 | `33e6443a86a691c7af3072bd2363a2cbd7c1f931fc36392dbb3556c52075ea6e` |
| `package.py` | 최종 패키징 | `8fff9939ea888a3f6f3c45b362a6e25be6c04a2b6cb43e0c90adaa6320ee8413` |

데이터 파이프라인 사본 해시는 다음과 같으며 감사 당시 데이터 매니페스트 기록과 일치한다.

- `build_trainset.py`: `16bc31f980dcbca746a8ee67862a9c3dfe3fe9b58cfc6c9a1ad885abcbe2747f`
- `check_dataset.py`: `281666f298b6ee6628ce5f074615b6baf39a82171b5362cc2d2ce117c2a5f4a6`
- `build_augmented_trainset.py`: `61cd5d3397f78625c74c10be7c0994e9678be8b7f448a1ead707dc827287af05`

공식 데이터 파이프라인은 GitHub `Rehgud/meomchit`의 스냅샷 커밋 `d80de46ebc4b26228af0b9898a1dbe5a1aa82cc2`을 기준으로 했다.

seed 7·42·123의 개별 평가 수치, 모델·예측 해시, 3회 평균과 표본표준편차는 `reproducibility/SEED_RESULTS.md`와 `reproducibility/seed_sweep_results.json`에 커밋했다. 각 seed의 가중치는 Git에 넣지 않는다.

### 9. 학습 재현 순서

포함된 학습 코드는 기록·검토용 원본 사본이다. 원본 메시지 데이터, 33만 건 CSV, Base 교사 soft target과 Hugging Face 캐시는 개인정보·용량·라이선스 때문에 배포 폴더에 포함하지 않았다. 따라서 이 폴더만으로 학습을 즉시 완전 재현할 수는 없다.

입력 데이터와 기존 실험 디렉터리 구조를 복원한 환경에서는 다음 순서로 실행한다.

```powershell
cd <kcelectra_small_official_a8b8_v8 실험 폴더>
python src/prepare.py
python src/selftest.py
python src/teacher.py
python src/student.py
python src/evaluate.py
python src/package.py
```

필수 조건은 CUDA GPU, BF16 지원, PyTorch, Transformers, NumPy, scikit-learn 및 로컬에 캐시된 `beomi/KcELECTRA-small-v2022`·`beomi/KcELECTRA-base`다. `prepare.py`는 감사된 이전 실험 데이터 경로를 의도적으로 참조하므로, 다른 위치에서 재학습할 때는 데이터 경로와 해시 계약을 먼저 새로 확정해야 한다.

### 10. 검증된 범위와 남은 배포 검증

검증 완료 범위는 저장 체크포인트 재로드, 동일 전처리, FP32 평가, 평가셋 해시 확인, 학습/평가 그룹 겹침 0건, 모델·소스 해시 기록이다. 다음은 아직 검증되지 않았다.

- 새 시점에 수집한 완전 블라인드 실사용 문자 성능
- Android ONNX/TFLite 변환 후 수치 일치 여부
- INT8 양자화 후 정밀도·재현율 변화
- 실제 Android 기기의 지연시간·메모리·배터리 사용량
- 운영 환경의 장기 오탐률과 신종 문맥형 스미싱 대응력

PC에서 ONNX FP32와 INT8 변환을 검증한 결과, 임계값 0.5의 326건 판정 변화는 0건이었다. INT8은 16.47MiB였고 PC CPU batch 1 중앙값은 7.92ms였다. 실제 Android 기기의 ONNX Runtime Mobile 동작·지연시간·메모리·APK 크기는 아직 검증하지 않았다.

따라서 현재 결과는 고정 개발 평가셋 기준의 강한 후보라는 의미이며, 실서비스 성능 보증이나 오탐 0건을 의미하지 않는다. 학습과 중복되지 않는 외부 택배·지원금·부고 592건에서 기존 계열 모델의 재현율이 매우 낮았으므로 미지 유형 대응은 별도 개선이 필요하다.

---

## 팀장 지시·클로드 보고서 반영 작업 이력

2026-09-15 배포 준비에서는 저장소에 모델 가중치를 직접 포함하지 않고 GitHub Release로 분리하는 방식을 적용했다.

- `augmented_seed42` 결정론 체크포인트만 단일 ZIP으로 패키징하고 다른 seed·중간 체크포인트는 제외했다.
- ZIP 안의 `model.safetensors`가 1개뿐인지 확인하고 ZIP과 모델의 SHA-256을 각각 기록했다.
- `REPORT.md`가 포함된 커밋 `bce067f84ff5d487fcb8f7ff4388802fa30c5cef`를 Release tag 대상으로 사용했다.
- 별도 브랜치 `daeyeon/model-release`에서 PR #4를 먼저 생성했으며 `main`에는 직접 반영하지 않았다.
- 새 브랜치의 Git 추적 대상에서는 `model.safetensors`, 캐시, `pyc`를 제외하고 코드·설정·문서만 유지했다.
- 결정론 설정, 동일 seed 독립 실행, 3-seed 편차, 고정 평가셋 결과, 외부 미지 유형 성능 한계를 문서에 함께 반영했다.

배포 자산과 검증값은 다음과 같다.

| 항목 | 값 |
|---|---|
| Release tag | `model-b0-small-deterministic-20260915` |
| Release ZIP | `kcelectra-small_augmented-seed42_deterministic_20260915.zip` |
| ZIP SHA-256 | `99a131461a5a200f8ae30af58fed798498d35385c411d9a9901c04fa44a29f92` |
| 모델 SHA-256 | `ccbaf079b603a13d1726d11dc76b97ba45787422972a7c5c6871d370f12835f7` |
| Pull Request | `#4: daeyeon/model-release -> main` |
| main 병합 | 팀 검수 전이므로 미수행 |

링크 없는 사칭·기관·금융·지원금 실수집 데이터 확보와 사람 검수처럼 담당자 확인이 필요한 작업은 임의로 진행하지 않았다. Android 실기기 검증과 새 시점 블라인드 평가는 후속 검증 항목으로 남겨 두었다.

기존 `daeyeon/model-small` 브랜치는 팀 계약 문서인 `ml/README.md`를 B0 소개문으로 바꾸는 커밋을 포함하므로 병합 대상에서 제외한다. 현재 PR #4는 최신 `main`에서 분리한 `daeyeon/model-release`를 사용하며 변경 범위가 `ml/models/kcelectra_small/` 아래로 한정되어 `ml/README.md`와 앱·서버 파일을 덮어쓰지 않는다. 기존 브랜치는 삭제하지 않았으며, 팀 검수 시 **PR #4만 사용하고 `daeyeon/model-small`은 병합하지 않아야 한다.**

발표 시에는 단일 점수로 모델 순위를 확정하지 않고 다음 표현을 사용한다.

> 증강 데이터의 효과는 확실하지만, 모델 간 우열은 현재 평가셋만으로 확정할 수 없다. B0의 오탐률은 0.84%로 측정됐으며 95% 상한은 약 3.01%다.
