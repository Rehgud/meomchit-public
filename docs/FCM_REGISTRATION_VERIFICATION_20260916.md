# FCM 토큰 등록 서버 구현·검증 결과 — 2026-09-16

## 결론

서버1의 개발용 FCM 토큰 등록·교체, 보호자–자녀 연결 도구, 실패 토큰 처리를 구현했습니다.
실제 두 서버 HTTP 경로에서 등록 토큰을 사용한 발송 작업까지 확인했습니다.
**FCM 전송만 모의이며 실제 Firebase/휴대폰 수신은 미검증입니다.**
사용자가 Firebase 설정·기기 미준비를 확인하고 서버 구현/자동 검증 우선으로 지정했습니다.

## 변경 범위

| 파일 | 내용 |
|---|---|
| [main.py](../server/app/main.py) | 앱 키 전용 토큰 등록 API, 개발 모드 제한, 토큰을 반사하지 않는 422 응답 |
| [schemas.py](../server/app/schemas.py) | 필수 3필드·Android 기본값·역할/길이/문자 검증 |
| [config.py](../server/app/config.py) | CORE_ENABLE_DEMO_REGISTRATION, 기본 false |
| [database.py](../server/app/database.py) | 개발 기기/연결 테이블, 등록·교체·해제, 기존 데이터 보존, 폐기 토큰 비활성화 |
| [notifications.py](../server/app/notifications.py) | high priority data 메시지, UNREGISTERED 분류, 비밀값 없는 오류 로그 |
| [fcm_worker.py](../server/app/fcm_worker.py) | 결과 저장과 폐기 토큰 처리를 함께 반영, 결과 저장 재시도 중 중복 발송 방지 |
| [demo_devices.py](../server/tools/demo_devices.py) | 명시한 시험 DB의 연결/해제·기기 활성화/비활성화·토큰 없는 상태 조회 |
| [fcm_registration_e2e.py](../server/tools/fcm_registration_e2e.py) | 실제 HTTP·별도 프로세스·재시작·서버2 연결 검증, 실제 Firebase 사용 차단 |
| [test_device_registration.py](../server/tests/test_device_registration.py) | 등록 계약·인증·연결·회전·멱등·동시성·영속성·CLI 시험 |
| [test_fcm_registration_delivery.py](../server/tests/test_fcm_registration_delivery.py) | SDK 호출 계약·부분 실패·폐기 토큰·회전 경쟁·로그 비노출 시험 |

API_CONTRACT, server/.env.example, server/README, SERVER_INTEGRATION, 루트 README를 갱신했습니다.
[실행·앱 인계 안내](FCM_REGISTRATION.md)를 추가했습니다. 기존 Android 변경은 보존했고 이번에 앱 소스는 수정하지 않았습니다.

## 실제 검증 결과

| 검증 | 결과 |
|---|---|
| 수정 전 서버 전체 테스트 | 164 passed |
| 수정 후 서버 전체 테스트 | **215 passed** (새 검사 51개) |
| Python compileall (app/tests/tools) | 통과 |
| pip check | No broken requirements found |
| 신규 FCM 등록 실제 HTTP 시험 | **11/11 통과**, FCM은 모의 |
| 기존 두 서버 실제 HTTP 회귀 시험 | **10/10 통과**, 장애·재시작·정책 포함 |
| Git diff 공백 검사 | 통과 |
| 새 파일 후행 공백 검사 | 발견 없음 |
| .env/SQLite/WAL/서비스 계정 예시 경로의 Git 제외 | 확인 |

신규 HTTP 증거: [result.json](../../fcm-registration-evidence-20260916-final/result.json).
같은 폴더에 OpenAPI, 합성 core.db/analysis-outbox.db, 모의 발송 기록, 프로세스 로그가 있습니다.
기록용 발송기는 토큰 값 대신 해시만 기록하고, API 키와 Firebase 자격증명은 남기지 않습니다.

11개 검사: health/OpenAPI, 앱 키 인증, 등록 중복 방지, 등록→이벤트→모의 발송,
동일 analysisId 24건 동시 요청의 DB 1행·발송 1회, WARNING 무발송, 토큰 교체,
프로세스 재시작 유지, 발송 실패 후 저장·멱등 유지, 실제 서버2 분석/outbox 경로, 연결 해제 후 무발송.

기존 회귀 10개: 서비스 역할 health, 잘못된 역할 경로 404, 실제 WARNING/DANGER 분석,
24건 중복, 필수값/키 오류, 자녀 필터·최신 정렬, private suffix 정책 경계, OpenAPI,
서버1 중단+서버2 재시작 후 복구, 서버1 재시작 후 데이터 유지.

## 발견·해결한 문제

- Kotlin DTO가 기본 platform을 생략하므로 서버에서 Android 기본값을 허용했습니다.
- 샌드박스의 로컬 포트 bind 거부는 권한 승인 후 같은 시험을 재실행해 해결했습니다.
- 폐기 토큰과 일반 실패를 구분하고, 이전 토큰 실패가 새 등록을 끄는 경쟁 상황을 검사했습니다.
- validation 오류에 실제 토큰 입력을 포함하지 않도록 응답을 제한했습니다.

상세: [troubleshooting.txt](../../troubleshooting.txt) TS-011~TS-015.
첫 포트 제한 실패 증거도 별도 폴더에 보존했으며 성공 결과로 덮어쓰지 않았습니다.

## 남은 한계

- 실제 Firebase 프로젝트·서비스 계정·앱 수신 연결·휴대폰 시험 필요.
- 정식 계정/기기 소유 인증이 아님. 공유 앱 키와 사전 등록 ID는 제한된 개발 LAN에서만 사용.
- 기기당 현재 토큰 하나인 MVP. 여러 기기를 가진 계정 모델/정식 페어링/정책 푸시는 제외.
- 앱 SDK 수신 서비스와 동일 eventId 재알림 억제는 앱 담당자 후속 작업.
- SDK Message.token의 사용 중단 예정 경고와 TestClient 경고가 남아 있음. 기존 계약을 임의로 FID로 바꾸지 않음.
- pip 캐시 쓰기 권한 경고가 있었으나 의존성 검사는 정상 완료. 캐시/환경 권한을 임의 변경하지 않음.
- 실제 Windows의 프로세스 잠금/기동 검증은 미수행. 모의 Windows 분기 회귀 시험은 전체 테스트에 포함.
- 알림 송신 중 중단은 UNKNOWN, 자동 재발송 없음. Firebase 접수와 휴대폰 도착은 별도 상태.

커밋·푸시·병합·실제 DB/.env/Firebase 설정 변경은 수행하지 않았습니다.

## 후속 작업: 실기기 시험 준비 도구 (2026-09-16)

팀 Firebase·실제 Android 기기가 아직 없는 상황에서 서버1 호스트용
[fcm_device_check.py](../server/tools/fcm_device_check.py)를 추가했습니다.
읽기 전용으로 프로젝트 ID·서비스 계정 파일 형식, 연결된 **단일** 보호자 토큰,
서버 health/라우트/앱 키 조회를 검사합니다. 선택한 Android 설정 파일과 프로젝트 ID도 대조할 수 있습니다.
`--send-test`를 명시한 경우에만 새 보고서에 UUID를 먼저 저장하고,
발송 없는 WARNING으로 서버 HTTP와 SQLite가 같은 DB인지 확인한 후
새 DANGER를 1건 전송하고 같은 analysisId 재요청으로 멱등성을 확인합니다.
실제 Firebase의 `SENT`도 휴대폰 도착 증거가 아니며 결과는 항상 `realDeviceVerified=false`입니다.

신규 자동 검사 38개를 추가했습니다. 전체 서버 테스트 **253 passed**,
Python 컴파일 및 의존성 검사 통과. 실제 두 서버 HTTP 시험 **12/12** 통과;
추가 항목은 도구의 읽기 전용 점검과 1건 발송 절차를 **모의 전송**으로 확인했습니다.
증거: [result.json](../../fcm-device-readiness-evidence-20260916-final/result.json),
[시험 보고서](../../fcm-device-readiness-evidence-20260916-final/device-cli-send.json).
처음 시도한 기본 샌드박스는 로컬 포트 바인딩을 거부하여 별도 실패 기록으로 남겼고,
승인된 실행 환경에서 동일 검증을 다시 실시했습니다.

실제 Firebase 전송·Android 수신·화면 진입은 **아직 미완료**입니다.
설정/기기 준비 후 [실기기 시험 절차](FCM_DEVICE_TEST.md)로 이어집니다.
