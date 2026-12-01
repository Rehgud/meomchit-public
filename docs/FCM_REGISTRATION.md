# 서버1 개발용 FCM 토큰 등록과 실제 휴대폰 연동

갱신: 2026-09-27. **서버 구현과 자동 검증용 문서입니다. 실제 Firebase 전송·휴대폰 수신 완료를 뜻하지 않습니다.**
사용자 요청에 따라 Firebase 설정/기기가 없는 상태에서 서버 구현과 모의 발송 검증을 먼저 진행합니다.
AWS·정식 로그인·페어링은 이번 범위가 아닙니다. 원격 차단 뒤 자녀 `POLICY_UPDATE` 푸시는 2026-09-27 추가했습니다(4절 끝).

## 1. 제공하는 것과 보안 한계

- 앱: `POST /v1/devices/fcm-token`, `X-Api-Key: <APP_API_KEY>`.
- 서버 운영자: 로컬 도구로 보호자–자녀 연결, 해제, 기기 활성화/비활성화.
- 기본 `CORE_ENABLE_DEMO_REGISTRATION=false`: 앱 키가 맞아도 등록은 403.
- true인 경우에도 운영자가 미리 등록한 활성 기기만 수락합니다. 요청으로 관계를 만들 수 없습니다.
- **공유 앱 키는 사용자 본인/기기 소유를 증명하지 않습니다.** ID를 아는 신뢰된 시험 참여자가
  다른 시험 기기의 토큰을 바꿀 수 있는 구조입니다. 합성 데이터·전용 DB·제한된 LAN에서만 사용하세요.
- 포트 포워딩/공개 터널/인터넷 공개 금지. 일반 사용자 배포 전에 계정 인증과 소유/관계별 권한 검증이 필요합니다.
- 등록 기능을 끄는 것은 발송 중지가 아닙니다. 시험 종료 시 기기 비활성화 또는 연결 해제를 수행하세요.

## 2. SQLite 모델과 호환성

`demo_devices`: 기기 ID(`userId`), role, platform, 현재 토큰 1개, enabled,
token_active, updated_at. 계정의 여러 기기를 나타내는 모델은 아직 아닙니다.

`demo_guardian_links`: guardian_id, child_id, active. 동일 보호자 기기를 여러 자녀와 연결할 수 있습니다.
토큰과 연결은 별도이며, 자녀 토큰은 보호자 위험 알림 대상으로 사용하지 않습니다.
자녀 토큰은 원격 차단 뒤 `POLICY_UPDATE`를 받는 데에만 씁니다.

기존 events/정책/guardian_fcm_tokens는 보존하고 기존 내부 목적지도 계속 조회합니다.
새 도구가 기존 내부 ID를 자동으로 가져와 덮어쓰지는 않습니다. ID 충돌 시 실패하며 별도 시험 ID를 사용합니다.
기존 DB를 수동으로 삭제/초기화하지 마세요. 새 개발용 DB를 권장합니다.

토큰 교체와 중복 등록은 단일 SQLite 트랜잭션입니다. 기존 토큰은 신규 발송 대상에서 제외됩니다.
이미 진행 중인 발송은 취소할 수 없습니다. 전송 도중 토큰이 바뀌면 이전 토큰의 실패 결과가
새 토큰을 비활성화하지 않도록 실패한 토큰 값과 현재 값을 비교합니다.

## 3. 서버 실행 준비

명령은 Core 작업 폴더의 `server/`에서 프로젝트 Python 가상환경으로 실행합니다.
아래 경로는 예시이며 도구의 상대 경로는 현재 작업 폴더 기준입니다. 서버 환경변수의 상대 경로는
항상 `server/` 기준이므로, 혼동되면 두 곳 모두 같은 절대 DB 경로를 지정하세요.

```bash
python tools/demo_devices.py --database ./data/fcm-demo.db link --guardian-id guardian-uuid-9 --child-id device-uuid-1234
python tools/demo_devices.py --database ./data/fcm-demo.db status
```

기존 `.env`를 덮어쓰지 말고 다음 설정을 맞춥니다. 두 키는 서로 다른 값으로 별도 전달하며 예시 파일에는 실제 값을 넣지 않습니다.

```dotenv
CORE_DATABASE_PATH=./data/fcm-demo.db
CORE_ENABLE_DEMO_REGISTRATION=true
APP_API_KEY=<앱과 합의한 개발 전용 키>
SERVER_TO_SERVER_API_KEY=<서버2와 합의한 별도의 개발 전용 키>
FIREBASE_CREDENTIALS_PATH=<서버 전용 서비스 계정 파일의 로컬 경로>
FCM_HTTP_TIMEOUT_SECONDS=2
```

```bash
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000
```

Firebase 파일이 아직 없으면 `FIREBASE_CREDENTIALS_PATH`는 비워 둡니다.
등록·저장·조회는 가능하지만 발송 상태는 `NOT_CONFIGURED`입니다.
서버는 외부 Firebase로 발송 요청을 보내므로 인터넷 연결이 필요합니다. 외부에서 서버로 들어오는 포트는 열 필요가 없습니다.
서비스 계정 파일은 서버에만 둡니다. 앱용 `google-services.json`을 서버 서비스 계정 파일로 사용하면 안 됩니다.

## 4. 요청·응답과 토큰 수명

```http
POST /v1/devices/fcm-token
X-Api-Key: <APP_API_KEY>
Content-Type: application/json
```

```json
{
  "userId": "guardian-uuid-9",
  "role": "guardian",
  "fcmToken": "<SDK에서 발급받은 현재 등록 토큰>",
  "platform": "Android"
}
```

응답: `200 {"ok":true}`. 이것은 SQLite 등록 성공이지 토큰 유효성/푸시 도착 확인이 아닙니다.
필수는 userId/role/fcmToken입니다. 기존 Kotlin 직렬화가 기본값을 생략하므로 platform 생략도 Android로 처리합니다.
role은 child/guardian, platform은 Android만 허용합니다. userId는 1~256자, fcmToken은 1~4096자의
공백 없는 출력 가능한 ASCII 문자열입니다. 추가 필드/빈 값은 거부합니다.

| 상황 | 결과 |
|---|---|
| 동일 기기·동일 토큰 재등록 | 200, 중복 목적지 없음, 갱신 시각 업데이트 |
| 동일 기기·새 토큰 | 200, 현재 토큰 교체, 기존 다자녀 연결 유지 |
| 키 누락/오류/서버 간 키 사용 | 401 |
| 기능 비활성/기기 미등록/기기 비활성 | 403 |
| 다른 기기가 보유한 토큰 | 409 `code: TOKEN_IN_USE` — 앱은 토큰을 지우고 한 번 재등록(`onNewToken` 경로 제외) |
| 사전 역할과 다른 role | 409 `code: ROLE_MISMATCH` — 토큰을 바꿔도 해결되지 않으므로 재발급 금지 |
| 필드 누락·형식/길이/플랫폼 오류·추가 필드 | 422, 입력 원문(토큰) 미반환 |

FCM `UNREGISTERED`가 확인된 토큰만 비활성화합니다. 타임아웃·프로젝트 불일치·일반 INVALID_ARGUMENT은
정상 토큰까지 폐기하지 않도록 비활성화하지 않습니다. 발송 실패 시 이벤트는 유지되고 FAILED/PARTIAL로 기록됩니다.
모든 발송 결과는 기존 worker를 통해 저장하며, 이벤트 HTTP 재전송으로 실패 알림을 자동 재발송하지 않습니다.
오류 로그에는 eventId와 오류 분류만 남기며 upstream 메시지/토큰을 출력하지 않습니다.

등록 전 만들어진 NO_GUARDIAN_TOKENS 이벤트는 등록 후 소급 발송하지 않습니다.
시험 시 토큰·연결 준비를 끝낸 뒤 새로운 analysisId로 이벤트를 생성하세요.

409 본문은 `{"detail":{"code":"TOKEN_IN_USE","message":"..."}}` 형식입니다(그 밖의 충돌은 `DEVICE_CONFLICT`).
문구는 바뀔 수 있으니 앱은 `code`로만 분기합니다. 계약: [API_CONTRACT 2-1](API_CONTRACT.md).

**자녀 정책 푸시.** `POST /v1/guardian/block`이 정책을 저장하면, `role=child`로 등록된 그 자녀 기기의
활성 토큰에 `type=POLICY_UPDATE` data 메시지를 응답 뒤 백그라운드로 한 번 보냅니다(Android high priority).
Firebase 미설정·자녀 토큰 없음이면 보내지 않고 차단 응답의 `policyPush`가 각각 `NOT_CONFIGURED`·`NO_CHILD_TOKEN`입니다.
`SCHEDULED`는 발송 예약이지 도착 확인이 아닙니다. 목록이 FCM 4096바이트 한도를 넘으면 빈 목록(`"[]"`)만 보내고
앱이 `GET /v1/policy`로 다시 받습니다. `UNREGISTERED` 자녀 토큰은 위험 알림과 같게 비활성화하며,
재시도·큐는 없습니다 — 실패해도 자녀 앱은 다음 정책 동기화에서 받습니다.

## 5. 앱 담당자에게 전달할 작업

이번 서버 작업에서는 Android 소스를 변경하지 않습니다. 아래는 앱 담당자가 실제 브랜치에서 확인할 체크리스트입니다.

1. 같은 Firebase 프로젝트의 Android 앱 설정·Messaging SDK·수신 서비스 준비.
2. 보호자 모드 선택 후 현재 토큰을 등록하고, 앱 시작/토큰 변경 때 최신 값을 서버와 동기화.
3. 등록 실패 시 최신 토큰만 재시도. 동시에 과거 토큰 요청을 보내 새 토큰을 되돌리지 않도록 직렬화.
4. `FirebaseMessagingService`의 data 메시지를 기존 PushInbox 처리부에 연결.
5. 알림 권한과 채널을 확인하고 짧은 수신 처리 안에 저장·표시. 긴 작업은 적절한 수명 관리 필요.
6. 동일 eventId 재수신 시 알림 소리/표시를 반복하지 않는지 검증.
   현재 Core 폴더의 앱은 DB 중복 삽입은 막지만 PushInbox에서 notifyAlert를 다시 호출합니다.
7. 알림 탭에서 같은 eventId의 상세 화면이 열리는지 검증.

기존 서버는 `messaging.Message(token=...)` 계약을 사용합니다. 설치된 Admin SDK 7.5.0에서는
동작하지만 deprecated 경고가 있습니다. 앱 SDK와 호환되는 토큰 API 버전을 합의하고,
Firebase Installation ID를 fcmToken 필드에 임의로 넣지 마세요. FID 전환은 별도 계약 변경입니다.

서버 payload는 문자열로만 된 data 메시지이며 DANGER에 Android high priority를 지정합니다.
`type=DANGER_DETECTED`, eventId, analysisId, childId, url, riskLevel, 선택 sender를 제공합니다.
과대 payload는 FAILED로 남기며 이벤트 저장은 성공합니다. 모든 이벤트 길이가 FCM 전송 한도 안에 드는 것은 아닙니다.
민감한 URL/발신자/토큰 전체를 앱 로그에 남기지 마세요.

폰의 서버1 주소는 `http://<PC의 LAN IP>:8000/`입니다. 폰에서 127.0.0.1은 PC가 아닙니다.
같은 PC의 서버2는 `CORE_SERVER_BASE_URL=http://127.0.0.1:8000`을 사용할 수 있습니다.
앱 mock 모드를 끄고 올바른 앱 키를 설정합니다. 서버2 경로 시험에서는 앱의 중복 이벤트 보고를 꺼 둡니다.

## 6. 자동 검증과 증거

```bash
python -m pytest -q
python -m compileall -q app tests tools
python tools/fcm_registration_e2e.py --analysis-server-dir ../server2
```

두 서버를 실제 HTTP로 실행하되 Firebase 대신 기록용 발송기를 사용합니다. 시험 전용 DB·키를 생성하고
`.env` 로딩과 실제 Firebase 경로를 차단합니다. 생성한 프로세스는 종료하고 임시 증거 폴더 경로를 출력합니다.
`--evidence-dir <새 폴더>`로 보관 위치를 지정할 수 있습니다. 기존 폴더는 덮어쓰지 않습니다.
Analysis 경로를 생략하면 서버1 단독 HTTP 시험만 실행합니다.

검증: 인증, OpenAPI, 토큰 중복 등록/교체, 24건 동시 이벤트 중복, WARNING 무발송,
발송 실패 후 저장 유지, 프로세스 재시작 후 등록/연결/이벤트 유지,
서버2 analyze→outbox→서버1→모의 발송, 연결 해제 후 무발송,
409 `TOKEN_IN_USE` 코드, 원격 차단→자녀 `POLICY_UPDATE` 모의 발송(실제 uvicorn 백그라운드 작업).
result.json의 `fcmTransport=simulated`, `realDeviceVerified=false`를 실제 FCM 성공으로 바꾸어 해석하지 마세요.

## 7. 실기기 완료 체크리스트 (아직 미수행)

서버 측 사전 점검·실제 시험 호출은 [실기기 시험 절차](FCM_DEVICE_TEST.md)를 따릅니다.
기본 점검은 읽기 전용이고, 실제 알림을 보내는 명령은 명시적인 `--send-test`가 필요합니다.
시험 전에는 전용 자녀 ID에 예상 보호자 토큰 **정확히 하나만** 연결되었는지 확인하세요.

- [ ] 팀 Firebase 프로젝트와 서버 서비스 계정 준비; 앱 프로젝트 ID 일치 확인
- [ ] Android 실제 휴대폰에서 보호자 모드·알림 권한·실서버 접속 확인
- [ ] 실제 토큰을 API로 등록 (등록값을 채팅/명령행 인자/로그에 노출하지 않음)
- [ ] 새 합성 DANGER 직접 POST → DB 저장 → Firebase 접수 → 폰 표시 → 상세 화면
- [ ] 같은 analysisId 반복 → 이벤트 행/발송 작업 추가 없음
- [ ] WARNING 저장 → 알림 없음
- [ ] 서버2 실제 analyze부터 시작해 동일 경로 확인
- [ ] 앱 전면/백그라운드/화면 꺼짐, 서버 재시작 후 새 이벤트 수신 확인
- [ ] eventId를 기준으로 서버 상태와 휴대폰 증거를 대조하고 개인정보 마스킹

`SENT`/notifiedGuardians는 Firebase가 접수한 보호자 수이지 휴대폰 수신 확인 응답이 아닙니다.
전송 중 중단은 UNKNOWN이며 자동 재발송하지 않습니다. 외부 FCM의 exactly-once 도착은 보장하지 않습니다.
앱 강제 중지/권한 차단/네트워크 단절을 정상 백그라운드 상태와 혼동하지 마세요.

## 8. 시험 종료

```bash
python tools/demo_devices.py --database ./data/fcm-demo.db unlink --guardian-id guardian-uuid-9 --child-id device-uuid-1234
python tools/demo_devices.py --database ./data/fcm-demo.db disable-device --user-id guardian-uuid-9
```

DB를 삭제하지 않고 관계/기기를 비활성화합니다. 재사용하려면 운영자가 enable-device를 실행하고
토큰을 API로 다시 등록합니다. 연결 해제 상태는 별도로 link 해야 하며 비활성 기기를 link가 자동 복구하지 않습니다.
Firebase 자격증명·DB·.env·실제 토큰을 인계 ZIP이나 Git에 포함하지 마세요.
