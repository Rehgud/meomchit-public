# 서버1·서버2 실행과 장애 복구 — 2026-09-09

## 같은 PC 실행 기준

| 항목 | 서버1 Core | 서버2 Analysis |
|---|---|---|
| 레포 폴더 | `server/` | `server2/` |
| 코드 출처 | 미르 `5f14342` + 가언 `d343704` (main, PR #7) | 가언 `server-analysis/gaeon/event-reporting` (main 병합 PR) |
| 포트 | 8000 | 8001 |
| health.service | core | analysis |
| DB 환경변수 | CORE_DATABASE_PATH | ANALYSIS_OUTBOX_PATH |

두 서버는 같은 레포의 다른 폴더다(2026-09-27 main 병합 — 한 `server/` 를 두 앱이 덮어쓰던 것을 나눴다).
각 폴더에 `.env`와 `.venv`를 따로 준비하고 레포 루트에서 터미널 두 개로 실행합니다.
두 서버의 SERVER_TO_SERVER_API_KEY는 같은 값이며 APP_API_KEY와는 다릅니다.
Python 은 uv 3.12 등 SQLite 3.52 이상을 권장합니다(anaconda 의 SQLite 3.51 에서 서버1 교착).

```bash
# 레포 루트에서 터미널1
cd server
source .venv/bin/activate
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000
```

```bash
# 레포 루트에서 터미널2
cd server2
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt -c constraints.txt
test -f .env || cp .env.example .env
# .env의 서버 전용 키를 서버1과 맞춘 뒤 실행합니다.
python -m uvicorn app.main:app --host 0.0.0.0 --port 8001
```

서버2 설정:

```dotenv
CORE_SERVER_BASE_URL=http://127.0.0.1:8000
SERVER_TO_SERVER_API_KEY=replace-with-shared-server-key
ANALYSIS_OUTBOX_PATH=./data/analysis-outbox.db
```

별도 PC로 옮기면 CORE_SERVER_BASE_URL의 호스트를 서버1 LAN IP로 바꿉니다.
`0.0.0.0`은 수신 바인딩 주소이며 요청 목적지가 아닙니다. 같은 서버1 폴더에서
포트만 8001로 바꾸면 최신 서버2가 실행되지 않습니다.

## 요청·응답 확인

서버2 `/v1/analyze` 시험에 childId를 포함해야 이벤트가 생성됩니다.
WARNING/DANGER 분석마다 UUID가 발급되고 먼저 outbox에 저장됩니다.

```json
{
  "childId": "integration-child",
  "url": "http://127.0.0.1/local-test",
  "context": {"smsBody": "긴급 계정 정지 비밀번호 확인", "sender": "test-sender"}
}
```

루프백 예시는 외부 위험 사이트를 방문하지 않는 합성 통합 시험용입니다.
`eventDelivery: QUEUED`는 서버2 로컬 저장 완료입니다. 서버1 도착은 비동기이므로
앱 키로 `GET /v1/events?childId=integration-child&limit=20`을 제한 시간 내 폴링합니다.
서버1 POST는 `ok,notifiedGuardians,eventId,fcmStatus`를 반환합니다.
PENDING/SENDING일 때 알림 수 0은 최종 실패가 아니며 GET으로 최종 상태를 확인합니다.

## 장애 복구

서버2 outbox는 원래 payload/UUID를 유지합니다. 연결 오류·timeout·408/429/5xx는
backoff로 재전송하며 프로세스 재시작에도 복구합니다. ACK 유실로 중복 전송돼도 서버1 저장은 1회입니다.
401/422, 잘못된 성공 응답 등은 failed로 보관합니다. 서버2 폴더에서 상태를 확인하고
키·주소·계약 오류를 해결한 뒤 해당 실패 이벤트만 재큐합니다.

```bash
python -m app.event_outbox status
python -m app.event_outbox replay --analysis-id <실패한-analysisId>
```

명령은 전달 메타데이터만 출력합니다. `QUEUE_FAILED`는 outbox 기록 실패이므로 자동 복구되지 않습니다.
디스크·경로 문제를 해결해야 합니다. 자녀 ID 없는 분석은 `MISSING_CHILD_ID`입니다.

## Android

에뮬레이터는 10.0.2.2, 실제 휴대폰은 노트북 LAN IP를 사용합니다.

```bash
./gradlew assembleDebug \
  -PmeomchitUseFakeApi=false \
  -PmeomchitUiPlayground=false \
  -PmeomchitAppReportsEvents=false \
  -PmeomchitCoreUrl=http://10.0.2.2:8000/ \
  -PmeomchitAnalysisUrl=http://10.0.2.2:8001/
```

앱 meomchitApiKey는 서버1 APP_API_KEY와 일치해야 합니다.
최신 main 앱은 기본적으로 이벤트를 직접 보고합니다. 위 debug 명령은 서버2 체인만 확인하기 위해
앱 보고를 끕니다. 온디바이스/GSB 판정의 이벤트 보고도 꺼진다는 점에 유의하세요.
앱은 링크마다 UUID를 만들어 분석 요청·앱 폴백 보고·재검사에 같이 쓰므로, 분석 timeout 뒤 앱 보고와
뒤늦은 서버2 outbox 보고는 서버1에서 한 건이 됩니다. 나중 보고가 더 위험하면 서버1이 그 이벤트를 올리고
WARNING→DANGER면 그때 보호자에게 알립니다(API_CONTRACT 8-1). release 빌드는 이 스위치가 true로 고정돼 있습니다.
최신 앱 정책은 시작/foreground 복귀 시 동기화되고, 서버1은 원격 차단 뒤 자녀 기기에
POLICY_UPDATE 푸시를 보냅니다. 이 푸시는 best-effort라 자녀 토큰이 없거나 전송이 실패하면
다음 동기화에서 받습니다. 실제 Firebase 수신과 발신자 차단 정책의 앱 판정 반영은 별도 완료 조건입니다.

## 자동 검증

Core server/ 폴더에서 실행합니다. 두 서버를 임시 DB/키로 띄워 저장·동시 멱등·인증·정책·
서버1 중단·서버2 재시작·서버1 복구를 검증하고 종료합니다.

```bash
python tools/integration_e2e.py --analysis-server-dir ../server2
```

토큰 등록 API까지 포함하는 실제 HTTP 시험(FCM 전송은 모의)은 다음과 같습니다.

```bash
python tools/fcm_registration_e2e.py --analysis-server-dir ../server2
```

이 시험은 임시 DB·키·포트를 사용하며 실제 Firebase에는 접속하지 않습니다.
실제 FCM은 Firebase 설정과 기기 토큰 준비 후 별도로 검증합니다.
기기 사전등록과 앱 전달사항은 [FCM_REGISTRATION.md](FCM_REGISTRATION.md)를 따릅니다.
미발송 PENDING은 재시작 후 처리하지만 송신 도중 종료된 SENDING은 UNKNOWN으로 표시하며
중복 알림을 피하기 위해 자동 재발송하지 않습니다. worker 잠금은 macOS/Linux의 `fcntl`과
Windows의 `msvcrt`로 분기합니다. Windows 잠금 충돌만 재시도하고 다른 오류는 로그에 남깁니다.
실제 Windows에서의 기동·동시 worker·프로세스 종료 후 잠금 인계는 별도 검증해야 합니다.
