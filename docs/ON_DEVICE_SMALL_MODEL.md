# KcELECTRA-small — Android 1차 온디바이스 계약

## 목적

Small(B0) 모델을 FP32 ONNX로 내보내 Android 앱의 1차 문자 문맥 탐지에 사용한다.
이는 모델 재학습이나 INT8 양자화가 아니라 **동일 가중치의 실행 형식 변환**이다.

## 앱에 전달할 자산

- `kcelectra_small_fp32.onnx`
- `kcelectra_small_fp32.manifest.json`
- 원본 Release의 `tokenizer.json`, `tokenizer_config.json`, `special_tokens_map.json`, `vocab.txt`

모델·토크나이저는 대용량 자산이므로 Git에 커밋하지 않고 Release 또는 팀 드라이브로 전달한다.

## 입력 계약

1. Unicode NFKC 정규화
2. `U+FFFD`를 공백으로 변경
3. 연속 공백 축소 및 앞뒤 공백 제거
4. URL·도메인·본문은 삭제하지 않음
5. 토큰 최대 길이 256. 초과 시 앞 127 + 뒤 127 토큰 보존
6. 입력 텐서: `input_ids`, `attention_mask`, `token_type_ids` (모두 `int64`)
7. 출력 텐서: `logits`; softmax의 클래스 1 점수가 `>= 0.5`이면 스미싱

점수는 보정된 확률이 아니다. Small이 양성이면 앱은 즉시 확정 차단하지 않고 URL·GSB·정책
신호와 함께 2차 서버2 Base 분석 대상으로 보낸다.

## 필수 검증

- Python 원본 Small과 ONNX logits의 최대 차이 및 동일 입력 판정을 기록한다.
- 고정 평가셋 326건에서 원본과 ONNX의 판정 차이가 0건인지 확인한다.
- 실제 Android 기기에서 지연시간·메모리·APK 증가량을 측정한다.
- 앱의 Kotlin 토크나이저 결과가 Python `tokenizer.json` 결과와 일치하는지 테스트한다.
