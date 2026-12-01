# 서버1 → 실제 보호자 Android FCM 시험 절차

상태: 2026-09-16 현재 **준비·모의 자동 검증 완료 / 실제 Firebase·휴대폰 전송 미검증**.
이 문서는 팀의 Firebase 프로젝트 및 보호자 시험 기기가 마련되었을 때만 실기기 시험에 사용합니다.

## 누가 무엇을 준비하는가

- 팀: 공통 Firebase 프로젝트 ID를 정하고 Android 앱을 같은 프로젝트에 등록합니다.
- 앱 담당: 같은 프로젝트의 `google-services.json`을 Android 빌드에 연결하고
  Firebase Messaging SDK/수신 서비스/기존 알림 화면 연결, 토큰 등록·갱신, 권한·채널,
  동일 eventId 재알림 억제를 구현/확인합니다. 앱의 현 작업 브랜치와 역할을 확인한 뒤 진행합니다.
- 사용자님(서버1): 서버 전용 서비스 계정 파일을 로컬에 안전하게 보관하고,
  별도의 개발 DB·키·기기 연결을 준비한 다음 아래 점검/발송 결과를 확인합니다.
  실제 파일·토큰·키는 채팅, Git, 보고 ZIP에 넣지 않습니다.

프로젝트 생성·Android 연동과 서버용 서비스 계정 파일 발급은
[Firebase Android 설정](https://firebase.google.com/docs/cloud-messaging/android/get-started),
[서버 환경](https://firebase.google.com/docs/cloud-messaging/server-environment),
[Admin SDK 설정](https://firebase.google.com/docs/admin/setup)을 참고합니다.
기존 팀 프로젝트가 있으면 그것을 먼저 확인하고 새 프로젝트를 중복으로 만들지 않습니다.

## 서버 준비

`server/` 폴더에서 기존 `.venv`로 실행하며, 실제 앱 빌드는 mock 서버 모드를 꺼야 합니다.
실제 휴대폰 앱은 `http://<서버1 노트북의 LAN IP>:8000/`으로 접속합니다.
서버2가 같은 PC에 있으면 `CORE_SERVER_BASE_URL=http://127.0.0.1:8000`입니다.

서버의 `.env`를 덮어쓰지 말고 별도 시험 키 두 개와 설정을 맞춥니다:

```dotenv
CORE_DATABASE_PATH=./data/fcm-demo.db
CORE_ENABLE_DEMO_REGISTRATION=true
APP_API_KEY=<앱용 별도 개발 키>
SERVER_TO_SERVER_API_KEY=<서버2용 별도 개발 키>
FIREBASE_CREDENTIALS_PATH=<서버에만 있는 팀 Firebase 서비스 계정의 로컬 경로>
```

```bash
python tools/demo_devices.py --database ./data/fcm-demo.db link --guardian-id guardian-uuid-9 --child-id device-uuid-1234
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000
```

그다음 보호자 앱은 현재 FCM 토큰을 `POST /v1/devices/fcm-token`으로 등록해야 합니다.
이 API는 `APP_API_KEY`를 요구합니다. 등록 응답 200은 토큰 저장이지 유효성 보증이 아닙니다.
앱 서버 모드, 실제 기기/권한/인터넷 상태, 서버가 같은 프로젝트 서비스 계정을 쓰는지도 확인합니다.

## 먼저 읽기 전용 점검

서버1 호스트의 `server/`에서 다른 터미널로 실행합니다. 프로젝트 ID는 식별자이지 비밀키가 아닙니다.

```bash
python tools/fcm_device_check.py --guardian-id guardian-uuid-9 --child-id device-uuid-1234 --project-id <팀 Firebase 프로젝트 ID>
```

선택한 Android `google-services.json`의 프로젝트 ID까지 대조하려면
`--android-config <로컬 파일 경로>`를 추가합니다. 파일 내용은 출력하거나 서버로 전송하지 않습니다.
기본 접속 주소는 `http://127.0.0.1:8000`; 다른 로컬 포트면 `--base-url http://127.0.0.1:<포트>`.
도구는 숫자 루프백 주소만 허용하며 DB를 초기화/수정하거나 토큰을 출력하지 않습니다.
`localChecksPassed=true`여도 실제 Firebase 통신·휴대폰 도착·앱 푸시 수신은 아직 미확인입니다.
선택한 DB 파일·`.env`와 실행 중인 서버 설정이 같은지는 아래 무발송 WARNING 시험에서 확인합니다.

## 실제 휴대폰에 시험 알림 한 건

보호자에게 시험 알림이 갈 수 있다는 것을 미리 알리고, 제한된 개발용 LAN에서만 실행합니다.
아래 보고서 경로는 **새 파일이어야** 합니다. 예시 디렉터리는 서버가 DB를 만들며 생성합니다.

```bash
python tools/fcm_device_check.py --guardian-id guardian-uuid-9 --child-id device-uuid-1234 --project-id <팀 Firebase 프로젝트 ID> --send-test --report ./data/fcm-device-check-20260916.json
```

실행 순서: 사전 점검 → 새 UUID를 보고서에 기록 → WARNING(FCM 없음)으로 실제 서버 DB 일치 확인
→ 단일 보호자 목적지를 다시 확인 → DANGER 1건 → 같은 analysisId 재요청 → `GET /v1/events`로 FCM 결과 대기.
DB에는 시험용 WARNING/DANGER 각 1행이 남습니다. `--send-test`는 기기 등록·연결을 대신하지 않습니다.
전용 자녀에 실제로 알림 대상 보호자가 **정확히 한 명**이 아니면 발송하지 않습니다.

`AWAITING_DEVICE_CONFIRMATION`과 `firebaseAcceptanceReported=true`는 서버에서 `SENT`라고
기록되었다는 뜻뿐입니다. 휴대폰에 수신되었는지 앱 알림/상세 화면에서 직접 확인하고
보고서의 eventId와 대조하세요. 종료 전에는 항상 `realDeviceVerified=false`로 남습니다.
실패·타임아웃에도 보고서의 analysisId를 먼저 조회하세요. 이미 전송 중일 수 있으므로
원인을 확인하지 않고 새 시험을 반복해 중복 알림을 만들지 마세요.
보고서에 토큰/키는 넣지 않지만 기기 식별자를 담은 이벤트 DB와 보고서는 인계 ZIP에 넣지 마세요.

시험 후에는 `demo_devices.py`로 연결을 해제하거나 기기를 비활성화하고,
제한된 LAN을 벗어나기 전 `CORE_ENABLE_DEMO_REGISTRATION=false`로 되돌리세요.
이 개발용 공유 키는 정식 사용자 인증이 아닙니다.

현재 준비된 서버 측 모의 시험의 증거와 한계는
[FCM 등록 검증 결과](FCM_REGISTRATION_VERIFICATION_20260916.md)를 참고하세요.
