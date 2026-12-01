# 서버1 Core Backend (FastAPI)

이 작업 폴더는 **서버1 Core Backend(이미르)**를 실행합니다. 분석은 별도 서버2 코드 폴더의 8001 포트에서 실행합니다.
이벤트 수신·조회와 정책 조회·원격 차단은 SQLite 기반 실제 구현입니다.

> 역할의 단일 기준은 [docs/TEAM_ROLES](../docs/TEAM_ROLES.md)(2026-09-01 확정). 여기는 서버 쪽 요약만 둔다.

## 실행
```bash
cd server
python -m venv .venv
source .venv/bin/activate          # macOS·Linux
python -m pip install -r requirements.txt -c constraints.txt
test -f .env || cp .env.example .env  # 두 API 키를 서로 다른 값으로 변경
uvicorn app.main:app --host 0.0.0.0 --port 8000
```
- API 문서(자동): http://127.0.0.1:8000/docs
- 헬스체크: http://127.0.0.1:8000/health

`/health`의 `service`는 `core`여야 합니다. `/v1/analyze`는 Core에서 404이며
서버2의 올바른 작업 폴더에서 따로 실행해야 합니다. 같은 폴더에서 포트만 바꾸면 안 됩니다.
두 서버의 구체적 실행 순서는 [SERVER_INTEGRATION.md](../docs/SERVER_INTEGRATION.md)를 따릅니다.

## 구조
```
server/
├── app/
│   ├── main.py           # FastAPI 엔드포인트와 의존성 조립
│   ├── config.py         # 환경변수 설정 및 키 분리 검증
│   ├── database.py       # SQLite 이벤트/FCM 토큰 저장소
│   ├── event_service.py  # 멱등 저장과 FCM 실패 격리
│   ├── notifications.py  # FCM 인터페이스와 Firebase Admin 구현
│   ├── fcm_worker.py     # SQLite 대기열·프로세스 잠금·발송 복구
│   ├── policy_domains.py # 정책 전용 private PSL 경계
│   ├── policy_service.py # 정책 조회·원격 차단 도메인 검증
│   └── schemas.py        # 요청/응답 모델
├── tests/                # 이벤트·정책·도메인 단위/통합 테스트
├── tools/integration_check.py
├── tools/integration_e2e.py
├── requirements.txt
└── .env.example      # 복사해서 .env 로. 키는 여기에.
```

## 서버1 환경변수

| 이름 | 용도 |
|---|---|
| `SERVER_TO_SERVER_API_KEY` | 서버2가 `POST /v1/events`를 호출할 때 쓰는 전용 키 |
| `APP_API_KEY` | 앱의 이벤트 조회·정책 조회·원격 차단·이벤트 폴백용 키 |
| `CORE_DATABASE_PATH` | SQLite 파일 경로(기본 `./data/core.db`) |
| `FIREBASE_CREDENTIALS_PATH` | Firebase 서비스 계정 JSON 경로. 미설정 가능 |
| `FCM_HTTP_TIMEOUT_SECONDS` | FCM HTTP 제한, 기본 2초(0 초과 30 이하) |
| `CORE_ENABLE_DEMO_REGISTRATION` | 개발용 토큰 등록 API 활성화. 기본 false, 사전 등록한 기기와 제한된 LAN에서만 true |

두 API 키가 없거나 같은 값이면 서버는 시작하지 않습니다. `.env`, SQLite DB,
Firebase 서비스 계정 파일은 Git에 포함하지 마세요.

키는 공백 없는 출력 가능한 ASCII여야 합니다. `.env`와 상대 DB·인증서 경로는
실행한 셸 위치와 무관하게 이 `server/` 폴더 기준입니다. 셸 환경변수가 `.env`보다 우선합니다.

Android 실서버 검사 시 `APP_API_KEY`는 앱 빌드의 `meomchitApiKey`와 맞춥니다.

서버2 환경에는 아래 두 값을 둡니다.

```dotenv
CORE_SERVER_BASE_URL=http://127.0.0.1:8000
SERVER_TO_SERVER_API_KEY=YOUR_SERVER_KEY
ANALYSIS_OUTBOX_PATH=./data/analysis-outbox.db
```

서버2는 `riskLevel != "SAFE"`인 분석 결과만 전송합니다. `analysisId`는 URL
해시가 아니라 **링크마다 앱이 만든 UUID**(앱이 보내지 않으면 서버2가 분석마다 생성)이며,
그 링크의 서버2 outbox 보고·앱 폴백 보고·재검사 보고가 같은 값을 씁니다.

## 이벤트 동작

- `POST /v1/events`: 서버 간 키 또는 앱 폴백 키 인증, `analysisId UNIQUE` 멱등 저장
- `GET /v1/events?childId=...&limit=20`: 앱 키 인증, 최신 순 조회
- `WARNING`: 저장만 수행
- 같은 `analysisId`가 다시 오면 새로 저장하지 않지만, WARNING으로 저장된 이벤트에 DANGER가 오면 DANGER로 올리고 그때 보호자 FCM을 보냄(위험도는 올라가기만 함)
- `DANGER`: 활성 보호자 토큰·설정이 있으면 PENDING으로 저장 후 별도 worker가 FCM 발송
- 토큰·Firebase 설정이 없거나 발송이 실패해도 저장은 성공하고 알림 수는 0

POST의 200은 SQLite 저장 완료이며 FCM 완료를 기다리지 않습니다. 응답은
`ok,notifiedGuardians,eventId,fcmStatus`입니다. 알림 수는 응답 시점의 값이며
PENDING/SENDING일 때 0이어도 최종 실패는 아닙니다. GET으로 SENT/PARTIAL/FAILED를 확인합니다.
worker는 DB 옆 `.fcm-worker.lock`으로 발송권을 하나만 유지합니다.
macOS/Linux는 `fcntl.flock`, Windows는 `msvcrt.locking`의 0번 위치 1바이트 잠금을 사용합니다.
Windows에서는 잠금 충돌(`EACCES`)만 재시도하고, 다른 잠금 오류는 기록 후 worker를 종료합니다.
Windows 분기는 모의 테스트 대상이며, 실제 Windows의 기동·동시 worker·강제 종료 후 인계는 별도 검증이 필요합니다.
미발송 PENDING은 재시작 후 복구합니다. 발송 도중 종료된 SENDING은 UNKNOWN으로 표시하고
중복 알림 방지를 위해 자동 재발송하지 않습니다. 외부 FCM exactly-once 도착을 보장하지 않습니다.
기존 token UNIQUE 스키마는 시작 시 트랜잭션으로 데이터를 보존하며 복합키로 옮겨 다자녀 연결을 유지합니다.

`POST /v1/devices/fcm-token`은 앱 키 인증 후 사전 등록된 개발용 기기의 토큰을 저장·교체합니다.
`CORE_ENABLE_DEMO_REGISTRATION=true`가 필요하며, 정식 사용자 인증/페어링 API는 아닙니다.
409는 `{"detail":{"code","message"}}`이며 앱은 `code`(`TOKEN_IN_USE`·`ROLE_MISMATCH`·`DEVICE_CONFLICT`)로 분기합니다.
실행·연결 설정·앱 전달사항·실기기 시험은 [FCM_REGISTRATION.md](../docs/FCM_REGISTRATION.md)를 참고하세요.
Firebase 설정이 준비되면 [FCM_DEVICE_TEST.md](../docs/FCM_DEVICE_TEST.md)의
읽기 전용 사전 점검과 명시적 시험 발송 도구를 사용할 수 있습니다.
기존 내부 토큰 테이블은 보존합니다. 그 ID와 겹치는 기기를 개발 도구로 암묵적으로 재설정하지 않습니다.
실제 토큰은 API로만 등록하고 명령행 인자·로그·문서에 넣지 마세요.

## 정책·원격 차단 동작

- `GET /v1/policy/{childId}`: 앱 키 인증, SQLite 정책 조회
- `POST /v1/guardian/block`: 앱 키 인증 후 차단 도메인/발신자를 같은 DB에 저장
- 정책 전용 private PSL로 `bad.github.io` 개인 사이트 경계를 보존
- `co.kr`, `com` 같은 공개 접미사 자체는 `422`로 거부
- 저장 뒤 자녀 기기(`role=child`로 등록된 활성 토큰)에 FCM `POLICY_UPDATE`를 **응답 후 백그라운드로** 한 번 보냄.
  응답의 `policyPush`는 `SCHEDULED`(발송 예약, 도착 확인 아님)·`NOT_CONFIGURED`(Firebase 미설정)·`NO_CHILD_TOKEN`.
  발송 실패는 차단 저장을 되돌리지 않고, 자녀 앱은 다음 정책 동기화에서 같은 결과를 받음

기존 DB의 접미사 자체/잘못된 차단·허용 규칙은 삭제하지 않고 조회에서 제외하며 개수만 경고합니다.
원래 차단하려던 개별 사이트를 확인한 후 해당 사이트 규칙을 다시 등록합니다.

## 검증

```bash
cd server
source .venv/bin/activate
python -m pytest -q
python -m compileall -q app tests tools

# 임시 DB/키 + 실제 HTTP, FCM만 모의 전송. 실제 Firebase/기기에 절대 발송하지 않음.
python tools/fcm_registration_e2e.py --analysis-server-dir ../server2

# 서버2 담당자: 서버 간 이벤트 계약만 점검(APP_API_KEY 불필요)
CORE_SERVER_BASE_URL=http://127.0.0.1:8000 \
SERVER_TO_SERVER_API_KEY=YOUR_SERVER_KEY \
python tools/integration_check.py

# 서버1 담당자: 앱 폴백·조회·원격 차단까지 전체 점검
CORE_SERVER_BASE_URL=http://127.0.0.1:8000 \
SERVER_TO_SERVER_API_KEY=YOUR_SERVER_KEY APP_API_KEY=YOUR_APP_KEY \
python tools/integration_check.py
```

두 서버의 장애·재시작 복구까지 임시 DB/키로 확인하려면 다음을 실행합니다.

```bash
python tools/integration_e2e.py --analysis-server-dir ../server2
```

기본은 사용 가능한 임시 포트입니다. 비어 있는 실제 포트를 쓰려면 `--core-port 8000 --analysis-port 8001`을
추가합니다. integration_e2e는 실제 DB/키를 사용하지 않고 생성한 프로세스와 임시 자료를 정리합니다.
기존 integration_check는 대상 DB에 integration-child 테스트 이벤트/정책을 남깁니다.

## 구현 순서 ([API_CONTRACT](../docs/API_CONTRACT.md) 6절)
1. `POST /v1/gsb-check` — 서버 2 · 가언 (외부 평판 API 호출·키 관리. 미르가 쓴 GSB 코드를 인계받아 시작)
2. `POST /v1/analyze` — 서버 2 · 가언 (리디렉션·메타·Playwright, 스코프 [METADATA_SCOPE](../docs/METADATA_SCOPE.md) + 점수·앙상블 서빙. 모델 산출물은 대연·지호가 넘긴다)
3. `POST /v1/events` + `GET /v1/events` + FCM 서버 발송 — 서버 1 · 미르 (**구현됨**)
4. `GET /v1/policy` · `POST /v1/guardian/block` — 서버 1 · 미르 (**DB 반영 구현됨**)

## 규칙
- 엔드포인트/필드 변경은 `../docs/API_CONTRACT.md` 먼저 수정 → PR.
- 키·`.env` 커밋 금지.
- 각 TODO 를 실제 구현으로 교체하면서 mock 제거.
