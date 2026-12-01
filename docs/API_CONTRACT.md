# 멈칫 — API 계약 (v0.6, MVP)

> 목적: **앱(팀장) · 서버 1 · 서버 2 세 갈래가 서로 안 기다리고 병렬 개발**하기 위한 단일 계약.
> 이 문서가 "진실의 원천(source of truth)". 엔드포인트·필드를 바꾸려면 **먼저 이 문서를 고치고 PR** → 합의 후 코드 반영.
> 앱은 이 계약대로 **mock 서버(또는 하드코딩 응답)**로 먼저 개발 시작하면 됨.
> 사람별 역할의 기준은 [TEAM_ROLES](TEAM_ROLES.md)(2026-09-01 확정). 이 문서는 그중 **엔드포인트 소유**만 다룬다.
> v0.6 (2026-09-27): 서버1(`server/`)·서버2(`server2/`) main 병합, URL 없는 스미싱 이벤트(`eventType: MESSAGE_SMISHING`), 서버2 outbox·격리 분석. 기존 서버2 분석·문구 기준(11절)은 유지한다.

---

## 0. 공통 규약

| 항목 | 값 |
|---|---|
| Base URL (개발) — **서버 1 · Core Backend** | `http://<서버1 IP>:8000` |
| Base URL (개발) — **서버 2 · Analysis Backend** | `http://<서버2 IP>:8001` |
| 한 대에서 같이 띄울 때 | 서버 1 `:8000` / 서버 2 `:8001`. 앱은 두 Base URL을 **별개 설정값**으로 보관 |
| 버전 prefix | `/v1` (예: `/v1/analyze`) |
| 요청/응답 | `application/json`, UTF-8 |
| 인증(MVP) — 앱 → 서버 1 | 헤더 `X-Api-Key: <APP_API_KEY>` |
| 서버 2 → 서버 1 인증 | 헤더 `X-Api-Key: <SERVER_TO_SERVER_API_KEY>`. 앱 키와 **다른 서버 전용 키** (8절) |
| 시간 형식 | ISO-8601 UTC (`2026-07-21T09:30:00Z`) |
| ID 규칙 | `childId`, `guardianId` 는 문자열. MVP는 기기 UUID로 대체 |

서버2의 분석 API에는 현재 앱 키 검증이 없으며, 두 역할의 키 설정을 혼동하지 않는다.
`GET /health`는 `{ "status": "ok", "service": "analysis", "version": "0.2.0", "checks": {...} }`를 반환한다.
서버2 `checks`는 `gsb`(`configured`|`not_configured`), `sandbox`(`configured`|`not_configured`),
`textModel`(`loaded`|`disabled`|`error`)이며 키·주소 값은 넣지 않는다. 모델 적재 실패는 서버를 멈추지 않고 `error`로 알린다.
서버1 health의 `service`는 `core`다. 서버2에서 이벤트·정책·보호자 Core 경로는 404이며,
두 서버는 같은 레포의 다른 폴더다 — 서버1은 `server/`, 서버2는 `server2/`에서 각각 실행한다(한 폴더에서 포트만 바꾸면 안 된다).

### 오류 응답
```json
{ "detail": { "code": "UNAUTHORIZED", "message": "유효한 API 키가 필요합니다." } }
```
서버1 인증 실패는 HTTP 401과 위 형식이다. 요청 검증 실패는 FastAPI 표준 HTTP 422
(`detail` 오류 목록), 미구현 경로는 HTTP 404 (`detail: "Not Found"`)를 사용한다.

### 위험도 공통 enum
- `riskLevel`: `"SAFE"` | `"WARNING"` | `"DANGER"`
- `color`: `"GREEN"` | `"YELLOW"` | `"RED"`
- `recommendedAction`: `"ALLOW"` | `"CAUTION"` | `"BLOCK"`
- `score`: 0.0 ~ 1.0 (float)

---

## 0-1. 엔드포인트 소유표

어느 엔드포인트가 **어느 서버에 붙고 누가 만드는지**. 앱은 호출할 때 Base URL을 이 표로 고른다.

| 엔드포인트 | 소유 서버 | 담당 | MVP |
|---|---|---|---|
| `POST /v1/gsb-check` (1-1) | 서버 2 | 노가언 | ✅ |
| `POST /v1/analyze` (1-2) | 서버 2 | 노가언 (서빙·배선) · 모델 산출물 대연·지호 | ✅ |
| `POST /v1/devices/fcm-token` (2-1) | 서버 1 | 이미르 | ✅ |
| `POST /v1/pairing/code` (2-2) | 서버 1 | 이미르 | ✅ (6절 5순위) |
| `POST /v1/pairing/link` (2-3) | 서버 1 | 이미르 | ✅ (6절 5순위) |
| `GET /v1/policy/{childId}` (3-1) | 서버 1 | 이미르 | ✅ |
| `POST /v1/whitelist` (3-2) | 서버 1 | 이미르 | ✅ |
| `POST /v1/events` (4-1) | 서버 1 | 이미르 | ✅ |
| `GET /v1/events` (4-2) | 서버 1 | 이미르 | ✅ |
| `POST /v1/guardian/block` (4-3) | 서버 1 | 이미르 | ✅ |
| FCM 발송 (5절 페이로드) | 서버 1 | 이미르 (앱 수신·표시는 팀장) | ✅ |

> 두 서버 사이에 오가는 호출(앱을 거치지 않는 것)은 **8절 내부 계약**에 따로 적었다.

위 MVP 열은 목표 범위다. 페어링·화이트리스트 추가 API는 아직 미구현이다.
이 서버2 작업 폴더에는 분석 API만 있으며 Core API는 서버1에서 제공한다.

---

## 1. 분석 (Analysis) — 서버 2 · 노가언

### 1-1. `POST /v1/gsb-check`  — 1차용 빠른 조회 *(MVP)*
온디바이스 1차 분석이 호출. GSB API 키를 앱에 두지 않기 위해 서버 경유. **가볍고 빠르게(목표 <300ms)**.
```jsonc
// Request
{ "url": "https://kbstarr.com/login" }
```
```jsonc
// Response 200
{ "safe": false, "riskLevel": "DANGER", "code": "GSB_LISTED", "source": "GSB",
  "reason": "Google Safe Browsing 악성 URL 데이터베이스에 등록된 주소입니다." }
```
`code`는 판정 사유다 — `GSB_LISTED`(GSB 위협 목록), `NOT_PUBLIC_URL`(http/https 가 아니거나
사설·예약 IP, DNS 조회 실패 — GSB 조회 없이 `safe: false`), `NOT_LISTED`(목록에 없음, `safe: true`).
앱은 `reason` 문장이 아니라 `code`로 분기한다. `reason`은 운영용 문장이라 화면에 그대로 쓰지 않는다
(기존 앱 호환을 위해 문장은 바꾸지 않는다).
> 참고: 화이트리스트/차단목록 우선 확인은 **앱 로컬**에서 먼저 하고, 여기서는 GSB만.
> 서버2는 `GOOGLE_SAFE_BROWSING_API_KEY`로 실제 조회한다. 키 미설정은 `503`, 제공자 조회 실패는
> `502`로 반환하며, 이 오류를 안전 판정으로 해석하지 않는다.

### 1-2. `POST /v1/analyze`  — 2차 정밀 분석 *(MVP: 휴리스틱+KcELECTRA, 확장: LightGBM)*
1차에서 "의심/미확인"인 URL 또는 링크 없는 문자를 전송한다(앱은 2026-10-15 부터 링크 없는 문자를 모두 본문만으로 보낸다 — `url` 생략, 빈 문자열은 422). URL 접속·리디렉션·DOM 분석은 격리 워커에서, GSB 조회와 모델 추론·최종 판정은 서버2에서 수행한다. 격리 워커를 사용할 수 없으면 URL을 SAFE로 판정하지 않고 WARNING(분석 보류)으로 반환한다.
```jsonc
// Request
{
  "url": "http://bit.ly/abc123",
  "context": {                      // 선택. 있으면 문맥 분석에 사용
    "smsBody": "고객님 계정이 정지되었습니다 지금 확인",
    "sender": "010-1234-5678",
    "source": "SMS"                 // "SMS" | "QR" | "MESSENGER" | "MANUAL"
  },
  "childId": "device-uuid-1234",
  "analysisId": "59c2298e-9228-44a6-922b-c72f6b3f6059" // 선택. 앱이 링크마다 만든 UUID(그 링크의 재검사도 같은 값)
}
```
```jsonc
// Response 200  ← 이 구조 그대로 신호등 UI가 렌더링
{
  "riskLevel": "DANGER",
  "score": 0.87,
  "color": "RED",
  "title": "위험한 링크예요",
  "summaryMessage": "이 링크를 열지 마세요.",
  "detailReasons": [
    "만들어진 지 3일밖에 안 된 주소예요.",
    "국민은행 공식 주소와 아주 비슷하게 흉내 냈어요.",
    "비밀번호를 입력하게 하는 화면이 있어요."
  ],
  "recommendedAction": "BLOCK",
  "redirectChain": ["http://bit.ly/abc123", "http://kbstarr-security.tk/login"],
  "finalUrl": "http://kbstarr-security.tk/login",
  "analysisId": "59c2298e-9228-44a6-922b-c72f6b3f6059", // 요청의 analysisId, 없으면 새 UUID
  "analysisPending": false,       // true = 격리 분석을 못 해서 내린 '분석 보류' WARNING
  "eventDelivery": "QUEUED"       // 서버2 로컬 큐 저장 완료; 서버1 저장 완료와 다름
}
```
**계약 규칙**: 서버는 내부 지표(brand_similarity=0.92 등)를 그대로 보내지 않고 **사람이 읽는 문장(detailReasons)으로 변환**해서 보낸다. (리뷰 문서 8단계 참고)

**QR 코드(2026-10-25)**: 앱은 QR 코드 속 링크를 `context: { "source": "QR" }` 로만 보낸다 — `smsBody`·`sender` 가 없고 **`childId` 도 싣지 않는다**.
그래서 서버2는 보호자 이벤트를 만들지 않는다(`eventDelivery: "MISSING_CHILD_ID"`). 🔴 과 서버가 확인한 🟡 은 **앱이 4-1 로 `source: "QR"` 을 실어 직접 보고**한다
(분석 보류 `analysisPending` 🟡·서버에 못 닿아 앱이 낸 🟡 은 보고하지 않는다 — 정상 링크에도 나와 보호자 알림이 헛울린다) —
서버2가 보고하면 출처가 빠져 보호자 알림이 "문자가 왔어요"가 되고, 한 건의 보고 주체가 둘이 된다(P0-3).

`url`은 선택 1~8192자다. 다만 `url`이 없으면 공백만이 아닌 `context.smsBody`가 반드시 있어야
한다. `childId`는 선택(제공 시 1~256자)이며 앞뒤 공백·공백만인 값을 422로 거부한다.
`context.smsBody`는 최대 10,000자, `context.sender`는 선택·최대 256자이며 앞뒤 공백 제거 후
빈 값은 null이다. URL 없는 본문 분석은 외부 URL 요청을 하지 않고 문자·모델 신호만 사용한다.

선택 요청 필드 `analysisId`는 UUID 문자열이다. 있으면 소문자 정규형(`8-4-4-4-12`)으로 바꿔
그대로 응답 `analysisId`·outbox·서버1 이벤트의 멱등키로 쓰고, UUID가 아니면 422다. 없으면 서버가 새 UUID를
만든다. 같은 `analysisId`로 같은 판정을 다시 요청하면 outbox는 한 줄로 유지된다(8-1).

응답 `analysisPending`(기본 false)은 격리 워커가 미설정·장애·시간 초과여서 페이지를 보지 못했고 판정이
WARNING(분석 보류)일 때만 true다. 워커 없이도 다른 근거만으로 DANGER가 났으면 확정이라 false다. 앱은 true인
판정을 서버 확정으로 취급하지 않고 온디바이스 판정처럼 다시 검사한다.

선택 응답 필드 `eventDelivery`는 `QUEUED`(outbox commit 완료), `NOT_REQUIRED`(SAFE),
`MISSING_CHILD_ID`(자녀 ID가 없어 전송 생략), `QUEUE_FAILED`(큐 기록 실패) 중 하나다.
큐 기록 실패도 분석 판정은 반환하지만 이벤트 자동 전달은 보장되지 않는다.

`context.smsBody`가 있고 서버에 KcELECTRA 모델이 설정되어 있으면 응답에는 선택 필드
`textModel`이 추가된다. `smishingScore`는 보정된 확률이 아니며, `prediction: 1`일 때만
최종 위험도를 최소 `WARNING`으로 올린다. URL·GSB 신호가 없는 모델 양성만으로 `DANGER`를
확정하지 않는다.

---

## 2. 기기 등록 & 페어링 — 서버 1 · 이미르

### 2-1. `POST /v1/devices/fcm-token`  *(MVP)*
- 개발용 구현: `CORE_ENABLE_DEMO_REGISTRATION=true`에서만 사용한다(기본 false).
- 인증: `X-Api-Key: <APP_API_KEY>`. 서버 간 키는 사용할 수 없다.
- 서버의 로컬 도구로 미리 등록한 기기만 허용한다. 이 요청은 보호자–자녀 연결을 만들지 않는다.
- `userId`는 이번 MVP의 기기 식별자(기기당 현재 토큰 하나), `role`은 `child`/`guardian`,
  `platform`은 `Android`(생략 시 기본값). 기존 Kotlin DTO가 기본값을 생략하므로 호환한다.
  `userId`, `role`, `fcmToken`은 필수이며 추가 필드는 거부한다.
- 같은 토큰 재등록은 200, 같은 기기의 새 토큰은 기존 토큰을 교체한다. 토큰과 갱신 시각은 SQLite에 저장한다.
- `userId`는 1~256자, `fcmToken`은 1~4096자의 공백 없는 출력 가능한 ASCII 문자열이다.
  토큰의 Firebase 유효성은 등록 시 네트워크로 검증하지 않는다. 토큰 값은 응답·목록·오류에 반환하지 않는다.
- 401: 앱 키 누락/오류(서버 간 키 포함), 403: 기능 비활성/미등록·비활성 기기,
  409: 아래 `code`로 구분, 422: 요청 검증 실패. 토큰 원문은 오류 응답에 넣지 않는다.
- 409 본문은 401과 같은 `{ "detail": { "code", "message" } }` 형식이다. 앱은 `message`가 아니라 `code`로 분기한다.

  | code | 뜻 | 앱 동작 |
  |---|---|---|
  | `TOKEN_IN_USE` | 이 토큰이 이미 다른 기기에 연결돼 있다 | 토큰을 지우고(deleteToken) 새 토큰으로 한 번 다시 등록. 단 `onNewToken`에서 온 등록이면 재발급하지 않는다 |
  | `ROLE_MISMATCH` | 기기에 사전 지정된 역할과 요청 `role`이 다르다 | 토큰을 바꿔도 풀리지 않으므로 재발급하지 않고 서버 `message`를 로그로 남긴다 |
  | `DEVICE_CONFLICT` | 그 밖의 기기 충돌 | 옛 서버와 같게 취급(아래) |

  `detail`이 문자열인 옛 서버나 모르는 code는 기존 동작(`onNewToken`이 아니면 한 번 재발급)을 유지한다.
- **공유 앱 키는 사용자 인증이 아니다. 신뢰하는 테스트 기기와 제한된 LAN에서만 사용하며 인터넷 공개 금지.**
  실제 계정 인증·기기 소유 검증·정식 페어링은 별도 구현한다.
- 운영자 연결/해제·기기 비활성화는 로컬 도구만 제공한다. [실행·실기기 안내](FCM_REGISTRATION.md).
```jsonc
// Request
{ "userId": "device-uuid-1234", "role": "child", "fcmToken": "xxx", "platform": "Android" }
// Response 200
{ "ok": true }
// Response 409
{ "detail": { "code": "TOKEN_IN_USE", "message": "다른 기기에 연결된 토큰은 등록할 수 없습니다." } }
```

### 2-2. `POST /v1/pairing/code`  — 자녀가 페어링 코드 발급 *(MVP)*
```jsonc
// Response 200
{ "pairingCode": "482913", "expiresAt": "2026-07-21T09:40:00Z" }
```
### 2-3. `POST /v1/pairing/link`  — 보호자가 코드 입력해 연결 *(MVP)*
```jsonc
// Request
{ "guardianId": "guardian-uuid-9", "pairingCode": "482913" }
// Response 200
{ "ok": true, "childId": "device-uuid-1234" }
```

---

## 3. 정책 & 화이트리스트 — 서버 1 · 이미르

### 3-1. `GET /v1/policy/{childId}`  — 자녀 앱이 로컬에 동기화 *(MVP)*
서버1 앱 키로 인증한다. 정책이 없는 자녀는 빈 목록, false 설정값과 `updatedAt: null`을 반환한다.
```jsonc
// Response 200
{
  "childId": "device-uuid-1234",
  "blockedDomains": ["fakebank-login.com", "kbstarr.com"],
  "blockedSenders": ["010-1234-5678"],
  "whitelistDomains": ["kbstar.com", "naver.com"],
  "strictMode": true,
  "alwaysCheckServer": false,
  "updatedAt": "2026-07-21T09:30:00Z"
}
```
### 3-2. `POST /v1/whitelist`  *(MVP)*
```jsonc
// Request
{ "targetUserId": "device-uuid-1234", "urlOrDomain": "naver.com",
  "addedBy": "guardian-uuid-9", "reason": "사용자 직접 추가" }
// Response 200 → { "ok": true }
```

---

## 4. 보호자 알림 & 원격 대응 — 서버 1 · 이미르

### 4-1. `POST /v1/events`  — 위험 이벤트 보고 *(MVP)*
서버1은 이벤트를 SQLite에 저장하고, DANGER의 보호자 알림은 별도 worker가 시도한다.
기본 서버 간 호출자는 서버2 outbox다. 앱은 서버2가 보고를 맡지 않은 판정만 앱 키로 직접 보고한다
(`eventDelivery`가 QUEUED 가 아닌 서버 판정·온디바이스·GSB·로컬 차단 — P0-3, 10절). 서버2 체인만 따로 검증할 때는
debug 빌드에서 `-PmeomchitAppReportsEvents=false`로 앱 보고를 끈다(8-1).

- 인증: 서버2는 `X-Api-Key: <SERVER_TO_SERVER_API_KEY>`, 앱은 `<APP_API_KEY>`.
- 필수 필드: `childId`, `riskLevel`, `analysisId`. `sender`, `eventType`, `url`은 조건부 선택이다.
- `eventType` 기본값은 `URL_RISK`이며 이때 `url`이 반드시 필요하다. 링크 없는 문자 분석은
  `eventType: "MESSAGE_SMISHING"`과 URL 생략으로 보낸다. `MESSAGE_SMISHING`에 URL을 넣으면 422다.
- `source`(선택, 2026-10-25): `"QR"`이면 자녀가 QR 코드 속 링크를 확인한 판정이다(앱이 직접 보고, `URL_RISK`만 — 아니면 422).
  없으면 문자다. 서버2 outbox·앱의 문자 보고는 싣지 않는다. 목록(4-2)·FCM(5)에 그대로 실려, 보호자 앱이 "문자가 왔어요" 대신
  "QR 코드를 찍었어요"라고 쓴다.
- `childId`·`analysisId`는 최대 256자, `url`은 제공 시 최대 8192자, `sender`는 최대 256자.
  필수 문자열의 공백뿐인 값과 앞뒤 공백은 거부하고 sender의 빈 값은 null로 처리한다.
- `riskLevel`은 `WARNING` 또는 `DANGER`이며 SAFE는 보내지 않는다.
- `analysisId UNIQUE`로 중복을 방지한다. 동일 ID의 재전송은 기존 eventId를 반환하며 FCM을 다시 보내지 않는다.
- 같은 `analysisId`의 위험도는 올라가기만 한다. 저장된 WARNING 뒤에 같은 ID·같은 `childId`의 DANGER가 오면
  같은 eventId를 DANGER로 올리고(`url`·`eventType`은 DANGER 보고 값, `sender`는 있으면 새 값) 보호자 알림을
  한 번 보낸다. DANGER 뒤의 WARNING·같은 등급 재전송은 저장된 행을 그대로 돌려준다.
  링크 없는 WARNING은 알림 발송을 시작하기 전(`PENDING`·`NO_GUARDIAN_TOKENS`·`NOT_CONFIGURED`)에만 올리고,
  WARNING 알림이 이미 나갔으면 WARNING으로 둔다 — 보호자 앱은 같은 eventId를 다시 울리지 않는다.
```jsonc
// Request
{ "childId": "device-uuid-1234", "url": "http://kbstarr-security.tk/login",
  "sender": "010-1234-5678", "riskLevel": "DANGER",
  "analysisId": "59c2298e-9228-44a6-922b-c72f6b3f6059", "eventType": "URL_RISK" }
// Response 200 → { "ok": true, "notifiedGuardians": 0, "eventId": "e1", "fcmStatus": "PENDING" }
```
POST 200은 서버1 SQLite 저장 완료이며 FCM 완료를 기다리지 않는다. 문자 속 링크 WARNING(`URL_RISK`)은 저장만 하고
`fcmStatus: NOT_REQUIRED`다(분석 보류 WARNING이 섞여 있다). DANGER와 링크 없는 WARNING(`MESSAGE_SMISHING`,
2026-10-24 부터)·QR 코드 WARNING(`source: "QR"`, 2026-10-25 부터)은 `PENDING` → `SENDING` → `SENT`/`PARTIAL`/`FAILED`로
처리하며 최종 결과는 GET 조회로 확인한다. 토큰·Firebase 설정이 없어도 이벤트 저장은 성공한다.
`notifiedGuardians`는 해당 응답 시점의 성공 보호자 수이며 PENDING/SENDING의 0은 최종 실패가 아니다.
미발송 PENDING은 재시작 후 처리한다. 송신 도중 종료된 SENDING은 UNKNOWN으로 남기고
중복 알림 방지를 위해 자동 재발송하지 않는다. FCM 실패는 이벤트 저장을 롤백하지 않는다.

### 4-2. `GET /v1/events?childId={id}&limit=20`  — 보호자 앱 이벤트 목록 *(MVP)*
서버1 앱 키로 인증한다. childId는 필수, limit은 기본 20(1~100), createdAt 최신 순이다.
```jsonc
// Response 200
{ "events": [
  { "eventId":"e1","analysisId":"59c2298e-9228-44a6-922b-c72f6b3f6059",
    "childId":"...","url":"...","sender":null,"riskLevel":"DANGER","eventType":"URL_RISK",
    "source":null,                  // "QR" = QR 코드(4-1). null = 문자
    "createdAt":"2026-07-21T09:30:00Z","status":"OPEN",
    "notifiedGuardians":0,"fcmStatus":"NO_GUARDIAN_TOKENS" } ] }
```
fcmStatus 값은 `PENDING`, `SENDING`, `UNKNOWN`, `NOT_REQUIRED`, `NO_GUARDIAN_TOKENS`,
`NOT_CONFIGURED`, `SENT`, `PARTIAL`, `FAILED`다.

### 4-3. `POST /v1/guardian/block`  — 보호자 원격 차단 *(MVP)*
서버1 앱 키로 인증하고 **자기 정책 DB(3절)를 갱신**한 뒤, 자녀 기기에 FCM `POLICY_UPDATE`(5절)를
best-effort로 보낸다. 발송은 **응답을 보낸 뒤 백그라운드**에서 하므로 200은 FCM을 기다리지 않는다. (경계는 8-2)
대상은 `role=child`로 등록된 그 `childId` 기기의 활성 토큰뿐이다(2-1). Firebase 미설정·자녀 토큰 없음이면
보내지 않고 오류도 내지 않는다. 발송 실패는 차단 저장을 되돌리지 않으며, 자녀 앱은 다음 정책 동기화(3-1)에서 받는다.
응답의 `policyPush`: `SCHEDULED`(발송 예약 — 도착 확인 아님) | `NOT_CONFIGURED`(Firebase 미설정) |
`NO_CHILD_TOKEN`(등록된 자녀 토큰 없음). 앱은 모르는 필드를 무시하므로 읽지 않아도 된다.
`BLOCK_DOMAIN`은 domain, `BLOCK_SENDER`는 sender가 필수다. 정책 도메인은 private suffix까지
포함한 PSL로 검증하며 `github.io`·`co.kr` 같은 접미사 자체는 거부한다.
```jsonc
// Request
{ "guardianId":"guardian-uuid-9", "childId":"device-uuid-1234",
  "domain":"kbstarr-security.tk", "sender":"010-1234-5678", "action":"BLOCK_DOMAIN" }
// Response 200 → { "ok": true, "policyPush": "SCHEDULED" }
```

---

## 5. FCM 푸시 페이로드 (서버 1 → 앱, 참고용)
발송·토큰 관리는 서버 1(미르), 앱에서의 수신·표시는 팀장.
알림이 아닌 **data 메시지**로 보내 앱이 처리.
```jsonc
// 보호자에게 (위험 감지)
{ "type":"DANGER_DETECTED", "eventId":"...", "analysisId":"...",
  "childId":"...", "url":"...", "riskLevel":"DANGER", "eventType":"URL_RISK", "sender":"..." }
// 링크 없는 스미싱 문자 (riskLevel 은 DANGER 또는 WARNING)
{ "type":"MESSAGE_SMISHING", "eventId":"...", "analysisId":"...",
  "childId":"...", "riskLevel":"DANGER", "eventType":"MESSAGE_SMISHING", "sender":"..." }
// QR 코드 (2026-10-25, riskLevel 은 DANGER 또는 WARNING) — 위험 감지와 같은 type 에 source 만 더한다
{ "type":"DANGER_DETECTED", "eventId":"...", "analysisId":"...",
  "childId":"...", "url":"...", "riskLevel":"WARNING", "eventType":"URL_RISK", "source":"QR" }
// 자녀에게 (정책 갱신)
{ "type":"POLICY_UPDATE", "blockedDomains":"[...]", "blockedSenders":"[...]", "strictMode":"true" }
```

---

자녀 `POLICY_UPDATE`는 4-3 차단 직후 서버1이 보낸다. `blockedDomains`·`blockedSenders`는 발송 시점의
**전체** 정책 목록을 JSON 배열 문자열로 담고(`GET /v1/policy`와 같은 값), `strictMode`는 `"true"`/`"false"`다.
Android priority는 high다. 키·값 UTF-8 합이 FCM data 한도 4096바이트를 넘으면 두 목록을 `"[]"`로 보낸다 —
이때 푸시는 "정책이 바뀌었다"는 신호일 뿐이며, 앱은 적용 뒤 `GET /v1/policy`로 다시 받아 실제 목록을 채운다.
`UNREGISTERED` 응답을 받은 자녀 토큰은 위험 알림 경로와 같게 비활성화한다. 서버 로그에는 childId·개수·오류 종류만 남긴다.

위 위험 푸시의 sender는 값이 있을 때만 보낸다. title·summaryMessage·detailReasons 확장은
미확정 제안이며 현재 서버1은 저장·발송하지 않는다.
앱의 FCM 수신은 2026-09-27 연결됐다(`DANGER_DETECTED`·`POLICY_UPDATE`, 앱 PR #6). `MESSAGE_SMISHING`은
2026-10-15 부터 `DANGER_DETECTED`와 같이 보호자 알림으로 표시한다(url 은 빈 값). 막을 링크가 없으므로 G2 에 [차단하기]가 없다.

## 6. MVP 우선순위 (이 순서로 구현)
1. `POST /v1/gsb-check` ← 서버 2 · 가언 (미르가 만든 GSB 연동 코드 인계)
2. `POST /v1/analyze` ← 서버 2 · 가언 (리디렉션·메타·Playwright + 점수·앙상블 서빙). 모델 산출물은 대연·지호
3. `POST /v1/events` + FCM 발송 ← 서버 1 · 미르
4. `GET /v1/policy` + `POST /v1/guardian/block` ← 서버 1 · 미르
5. 페어링(2-x) ← 서버 1 · 미르 (여유 되면)

## 7. 확장(고도화, MVP 이후)
- 계정 로그인(JWT)로 `X-Api-Key` 대체
- `/v1/analyze` 내부 LightGBM + KcELECTRA 실모델 교체
- Redis 캐시(`analysisId` 기준), Rate limiting
- WebSocket로 실시간 이벤트 스트림

---

## 8. 서버 1 ↔ 서버 2 내부 계약 (경계)

앱은 분석을 **서버 2**에, 이벤트·정책·FCM을 **서버 1**에 요청한다. 그 사이에 앱을 거치지 않고 두 서버가 직접 주고받는 부분이 여기다. 인증은 앱 공유키가 아닌 **서버 전용 `X-Api-Key`**.

### 8-1. 분석 결과 → 이벤트·FCM (서버 2 → 서버 1)
`POST /v1/analyze`(1-2) 결과가 WARNING/DANGER이고 childId가 있으면, 서버2는 분석 응답 전에
SQLite outbox에 저장한다. worker가 **서버1의 `POST /v1/events`(4-1)를 호출**하며,
서버1은 이벤트를 저장하고 DANGER와 링크 없는 WARNING의 연결 보호자 FCM을 비동기로 처리한다(4-1).

- **환경변수**: `CORE_SERVER_BASE_URL=http://127.0.0.1:8000`, `SERVER_TO_SERVER_API_KEY`,
  `ANALYSIS_OUTBOX_PATH=./data/analysis-outbox.db`. `.env`와 상대 큐 경로는 서버2 `server2/` 폴더 기준이다.
- **전달 필드**: URL 분석은 `childId`, `url`(= `finalUrl`, 없으면 요청 `url`), `sender`(요청 `context.sender` 가 있을 때), `riskLevel`, `analysisId`를 보낸다. URL 없는 위험 문자 분석은 `childId`, `sender`, `riskLevel`, `analysisId`, `eventType: "MESSAGE_SMISHING"`만 보낸다.
- **멱등키는 `analysisId`**: 같은 `analysisId`로 두 번 들어오면 서버 1은 새로 저장·발송하지 않고 기존 `eventId`를 그대로 돌려준다. 단 위험도는 올라가기만 한다 — 앱 폴백 WARNING이 먼저 저장되고 같은 ID의 서버2 DANGER가 늦게 오면 그 이벤트를 DANGER로 올려 보호자에게 한 번 알린다(4-1)
- **발급**: 요청에 `analysisId`(UUID)가 있으면 그 값(소문자 정규형)이 outbox·이벤트의 멱등키다. 없으면 서버2가 분석 요청마다 새 UUID를 생성한다. URL 해시는 사용하지 않으며, 같은 `analysisId`에 다른 payload가 들어오면 새로 큐에 넣지 않고 `QUEUE_FAILED`로 알린다(서버1이 같은 키로 이미 한 건을 갖는다).
- **성공 검증**: 2xx뿐 아니라 `ok: true`, 비어 있지 않은 `eventId`, 0 이상 정수 `notifiedGuardians`를 검사한다. HTTP redirect는 따르지 않는다.
- **장애 격리**: 연결 오류·timeout·408/429/5xx는 1~300초 지수 backoff로 재시도한다. 큐는 재시작 후에도 남고 만료된 처리 lease를 복구한다. 401/422/설정 오류/잘못된 성공 응답 등은 failed로 보관해 자동 재시도를 멈춘다.
- **수동 복구**: 서버2에서 `python -m app.event_outbox status`로 상태를 확인한다. 원인을 수정하고 환경변수 변경은 재시작으로 적용한 뒤 `python -m app.event_outbox replay --analysis-id UUID`로 해당 failed 이벤트를 재큐한다.
- **앱 직접 보고**: 앱은 기본 `APP_REPORTS_EVENTS=true`로 서버2가 맡지 않은 위험 결과를 서버1에 직접 보고한다(P0-3). 앱은 링크마다(링크 없는 문자는 문자 한 통에) UUID 하나를 만들어 `analysisId`로 보내고, 그 링크에 대한 앱 폴백 보고(분석 timeout 뒤 온디바이스·GSB·로컬 판정, 재검사)에도 같은 값을 쓴다. 서로 다른 링크가 같은 값을 쓰면 안 된다 — 같은 키에 다른 payload가 오면 outbox가 `QUEUE_FAILED`로 거절한다. 늦게 도착한 서버2 outbox 보고는 서버1 `analysisId UNIQUE`에서 앱 보고와 한 건이 된다. 먼저 온 보고가 이기는 것이 아니라, 나중 보고의 `riskLevel`이 더 높으면 서버1이 저장된 이벤트를 그 단계로 올리고 WARNING→DANGER면 그때 보호자 FCM을 보낸다. `analysisPending: true` 판정은 서버 확정이 아니라 앱이 다시 검사한다(1-2). 링크 없는 문자의 앱 보고는 `eventType: "MESSAGE_SMISHING"`·`url` 생략으로 보낸다(4-1, 넣으면 422).
- **첫 체인 연동 설정**: 앱 debug 빌드에 `-PmeomchitAppReportsEvents=false`를 설정해 서버2 outbox 경로를 먼저 검증한다. 이 설정은 앱의 온디바이스·GSB·로컬 판정 이벤트 보고도 끄므로 해당 알림 전달을 보장하지 않는다. release 빌드는 현재 true로 고정되어 있어 이 시험은 debug 빌드로 한다.
- **분석 응답의 `eventDelivery`**: `QUEUED`는 outbox 저장 완료(서버1 저장 완료와 다름 — 서버1 도착/FCM 완료는 서버1 이벤트 조회로 확인), `NOT_REQUIRED`는 SAFE, `MISSING_CHILD_ID`는 자녀 ID가 없어 보고 생략, `QUEUE_FAILED`는 로컬 큐 기록 실패다. 큐 기록 실패도 분석 판정을 없애지 않지만 자동 복구를 보장하지 않는다.

### 8-2. 원격 차단 → 정책 DB (서버 1 내부)
`POST /v1/guardian/block`(4-3)이 갱신하는 대상은 **3절 정책 DB와 같은 저장소**다. 즉 차단 직후 `GET /v1/policy/{childId}`(3-1)의 응답 `blockedDomains`·`blockedSenders`가 바뀌고 `updatedAt`이 올라간다. 앱은 시작·foreground 복귀 시 정책을 동기화하고, FCM `POLICY_UPDATE`를 받으면 바로 적용한다(앱 FCM 수신은 2026-09-27 연결). 서버1은 차단을 저장한 뒤 자녀 기기에 `POLICY_UPDATE`를 백그라운드로 보낸다(4-3·5절, 2026-09-27). 푸시는 best-effort라 자녀 토큰이 없거나 전송이 실패하면 자녀가 앱을 다시 열기 전까지 옛 정책이 남을 수 있다 — 그래서 앱이 경고 화면에서 링크를 열기 전에 정책을 다시 받아 확인하는 안전망(앱 PR #6)은 그대로 둔다. 정책 DB는 **서버1 소유**이며 서버2는 여기에 쓰지 않는다.

정책 도메인은 private suffix를 포함한 전용 PSL로 처리한다. `bad.github.io`는 해당 사이트로
유지하고 `github.io`·`co.kr` 같은 접미사 자체는 거부한다. 기존 DB의 부적절한 접미사 행은
삭제하지 않지만 조회 응답에서 제외한다. blockedSenders·strictMode 의 앱 판정 반영은 아직 별도 작업이다.

### 8-3. 소유 경계 요약

| 자원 | 소유 | 다른 쪽 접근 |
|---|---|---|
| 정책·화이트리스트 DB | 서버 1 | 서버 2는 필요 시 `GET /v1/policy/{childId}` 읽기만 |
| 이벤트 DB · FCM 토큰·발송 | 서버 1 | 서버 2는 `POST /v1/events` 호출로만 기록 |
| GSB 등 외부 보안 API 키 | 서버 2 | 서버 1은 외부 평판 API를 직접 부르지 않음 |
| 모델 아티팩트(LightGBM·KcELECTRA) | 대연·지호가 산출 → 서버 2가 서빙 | 서버 1은 관여하지 않음 |

---

## 9. 구현 현황 (2026-09-16 토큰 등록 API 추가)

> **2026-09-27 갱신:** 서버1은 main `server/`(PR #7), 서버2는 `server2/`로 병합(가언 브랜치), 앱 FCM 수신 연결(PR #6). 아래 표는 9/16 실측이며 gsb-check 는 이제 스텁이 아니다(실제 GSB, 키 필요).

앱에서 엔드포인트 10개를 **실제로 호출해서** 확인한 결과다. 추측이 아니라 응답 코드 기준이고,
재현 방법은 `android/` 앱 개발 빌드의 개발용 띠 → [API 검사] 버튼이었다
(mock/실서버 양쪽에 같은 검사가 돈다 — 2026-10-25 서버 연동이 끝나 지웠다).

앱·mock 열은 9/2 앱 실측이다. 실서버 열은 서버1 `server-core/mir/events-integration`과
서버2 `codex/server2-event-reporting-fixes`의 자동 테스트·실제 HTTP 결과로 갱신했다.
두 브랜치는 별도 작업 폴더에서 실행한다. [현재 실행 문서](SERVER_INTEGRATION.md)를 참고하고,
팀 브랜치에 반영한 후 앱의 [API 검사]로 같은 순서를 다시 확인한다.

| 엔드포인트 | 소유 | 앱 | mock | 소유 서버의 실제 구현 |
|---|---|---|---|---|
| `POST /v1/gsb-check` | 서버2 | ✅ | ✅ | ⚠️ 라우트는 있으나 **항상 `safe: true` 스텁** |
| `POST /v1/analyze` | 서버2 | ✅ | ✅ | ✅ **분석 + UUID + SQLite outbox**, 전달 상태는 eventDelivery |
| `POST /v1/devices/fcm-token` | 서버1 | ✅ | ✅ | ✅ **개발용 사전등록·앱 키 인증·SQLite 토큰 교체**, 기본 비활성 |
| `POST /v1/pairing/code` | 서버1 | ✅ | ✅ | ❌ 404 — 라우트 없음 |
| `POST /v1/pairing/link` | 서버1 | ✅ | ✅ | ❌ 404 — 라우트 없음 |
| `GET /v1/policy/{childId}` | 서버1 | ✅ | ✅ | ✅ **SQLite 정책 조회 + 앱 키 인증** |
| `POST /v1/whitelist` | 서버1 | ✅ | ✅ | ❌ 404 — 라우트 없음 |
| `POST /v1/events` | 서버1 | ✅ | ✅ | ✅ **SQLite 저장·멱등·비동기 FCM**, 송신 중 중단은 UNKNOWN |
| `GET /v1/events` | 서버1 | ✅ | ✅ | ✅ **자녀별 최신 순 조회** |
| `POST /v1/guardian/block` | 서버1 | ✅ | ✅ | ✅ **정책 DB 반영** (자녀 FCM은 토큰 API 후 연결) |

### 미르 피드백 조치 결과

1. `POST /v1/guardian/block`은 SQLite 정책 저장소를 갱신하며, 직후
   `GET /v1/policy/{childId}`에서 차단 도메인·발신자를 확인할 수 있다.
2. `EventResponse.eventId`를 필수 필드로 구현했고 `analysisId UNIQUE` 멱등 저장과
   중복 시 동일 `eventId` 반환을 자동 테스트한다.
3. `GET /v1/events`를 구현해 앱 키 인증, 자녀 필터, `createdAt` 최신 순을 보장한다.
4. Android 개발용 API 검사의 명시적 보고와 서버2 직접 보고를 함께 지원하되 `APP_API_KEY`와
   `SERVER_TO_SERVER_API_KEY` 값은 분리한다. 최신 앱 직접 보고와 서버2 outbox의 중복 조건은 8-1을 따른다.

아래 모델·코퍼스 피드백은 9/2~9/3 팀 공유 기록이다. 이번 수정에서는 모델·점수·GSB·
URL 없는 문자 계약을 바꾸거나 탐지 성능을 재측정하지 않았다.

### 가언이 알아야 할 것

**1. `POST /v1/gsb-check` 가 어떤 URL을 넣어도 `safe: true` 를 돌려준다(스텁).**
✅ **③단계에서 앱 쪽 방어 완료** — 앱은 gsb 의 **위험 신호만** 받고 `safe: true` 는 버린다.
실제 GSB 를 붙이면 알려 달라. 앱의 `ScanPipeline.trustGsbSafe` 를 켜면 된다.

**2. `server/app/analysis/url_pattern.py` 의 규칙 3개가 정상 문자에 오탐을 만든다.**
앱이 그 로직을 온디바이스로 이식했다가 팀 코퍼스(`ml/data/collected/dataset_20260824.csv`,
정상 5,514 · 스미싱 170)로 재보니 **정상 문자의 15.4%(848건)에 경고가 뜨고 스미싱 DANGER 는
0건**이었다. 앱 쪽은 규칙을 바꿔 0.02%로 내렸는데, **같은 문제가 서버에도 그대로 있다.**

| 규칙 | 실측 | 제안 |
|---|---|---|
| `_SHORTENERS` 가산 | 정상 **666건(12.2%)** 오탐 / 스미싱 17건 적중 | 점수로 쓰지 말 것. "리디렉션을 펼쳐야 할 이유"로만 |
| `_BRANDS` (브랜드당 공식 도메인 1개) | 정상 오탐 상위: naver 44 · coupang 40 · hanabank 30 · kakao 28 | **브랜드 → 허용 등록도메인 집합**으로. `naver.me` `hanabank.me` `coupa.ng` `coupangeats.com` `tossbank.com` `kbcard.com` 등 계열·단축 도메인 포함 |
| `_edit_distance <= 2` | 정밀도 **2.8%** (오탐 35 : 적중 1). `coupangeats`↔`coupang` | 폐기하거나 "의심 TLD 동시" 조건에서만 |

`_SHORTENERS` 목록 자체도 실사용과 어긋난다. 코퍼스의 스미싱이 쓰는 단축 도메인은
`t.me`(12) · `me2.kr`(8) · `bit.ly`(7) · `vo.la`(5) · `vvd.bz`(4) · `han.gl`(4) · `invite.ac` ·
`alie.kr` · `zrr.kr` · `is.gd` · `iii.im` · `ko.gl` · `t.ly` · `reurl.cc` 인데, 목록에 있는 건
4개뿐이고 그중 `me2.do` 는 코퍼스에 1건(실사용은 `me2.kr` 8건)이다.

**3. NFKC 정규화가 서버에도 필요하다.** 코퍼스 본문의 **13.3%(756건)** 가 NFKC 로 바뀐다.
실존 난독화: `ⓘⓈ.gd` → `is.gd`, `79ⓑⓔⓣ-a.com` → `79bet-a.com`, `v𝘷𝘥.im` → `vvd.im`.
브라우저는 이걸 정상 도메인으로 열어주므로, 정규화하지 않으면 차단목록·평판 조회가 영원히 안 맞는다.
앱은 ③에서 본문 NFKC 정규화를 넣었다.

**4. `url_utils.registered_domain()` 이 공개 접미사를 등록도메인으로 돌려줄 수 있다.**
그 값이 정책 `blockedDomains` 로 내려오면 앱의 서브도메인 매칭(`endsWith(".co.kr")`)이
**`.co.kr` 도메인 전체를 차단한다.** 앱은 공개 접미사 규칙을 버리는 방어 코드를 넣었지만,
근본은 `tldextract`(공개 접미사 목록) 기반으로 바꾸는 것이다.

✅ **서버1 브랜치 조치 완료** — 네트워크 조회 없는 `tldextract` 내장 PSL을 사용하고,
`co.kr`·`com` 자체는 빈 등록도메인으로 판정해 정책 저장을 422로 거부한다.

### 가언 — 응답 문장이 앱 문체와 다르다 (2026-09-03)

`title` · `summaryMessage` · `detailReasons` 는 앱이 **그대로 출력한다**(METADATA_SCOPE 3절).
그래서 앱의 라이팅 원칙이 이 문장들에도 적용된다 — [APP_WRITING](app/APP_WRITING.md).
지금 1-2절 예시가 이미 어긋나 있고, **앱 mock 은 이미 오른쪽 문장을 쓴다.**
실서버가 왼쪽을 보내면 ⑧ 통합에서 화면 말투가 갑자기 바뀐다.

| 지금 계약 예시 | 문제 | 제안 |
|---|---|---|
| `이 링크는 접속하지 않는 것을 권장합니다.` | 문어체·한자어. 앱은 `~어요` 체 | `이 링크는 열지 않는 게 좋아요.` |
| `도메인이 생성된 지 3일밖에 되지 않았습니다.` | "도메인"은 대상 사용자가 모르는 말 | `만들어진 지 3일밖에 안 된 주소예요.` |
| `국민은행 공식 사이트와 매우 유사한 주소입니다.` | "유사한"·"사이트" | `국민은행 공식 주소와 아주 비슷하게 흉내 냈어요.` |
| `로그인 정보 입력을 유도하는 폼이 감지되었습니다.` | "폼"·"감지"·피동 문어체 | `비밀번호를 입력하게 하는 화면이 있어요.` |
| `단축·리디렉션으로 실제 목적지를 숨기고 있습니다.` | "리디렉션" | `짧게 줄인 주소로 진짜 주소를 숨기고 있어요.` |

METADATA_SCOPE 3절의 M1~M8 표준 문구도 같은 대상이다. 대상 사용자가 고령자라
용어 하나가 그대로 진입 장벽이 된다 — **우리가 막으려는 문자와 같은 말을 쓰면 안 된다.**

계약 변경이라 이 문서를 먼저 고치고 서버를 맞추는 순서다. 팀장·가언 합의 사항.

### 미르·가언 공통 — `/v1/analyze` 계약의 구멍 *(닫힘: 서버 2026-09-27 a08f460·d343704, 앱 2026-10-15)*

> 아래는 2026-09-03 기록이다. 9/27 에 서버2가 `url` 없이 `context.smsBody` 만 받게 됐고(1-2), 서버1이
> `MESSAGE_SMISHING` 이벤트를 받는다(4-1). 앱은 10/15 에 링크 없는 문자를 본문만으로 묻고 보호자 알림을 표시한다.

**스미싱 170건 중 61건(36%)은 URL 이 아예 없다.** 카드 승인 사칭, 롯데 카드발급 사칭,
라인 ID 유인처럼 **전화를 걸게 만드는 부류**이고, 고령자 피해가 가장 큰 유형이다
(전화 → 원격제어 앱 설치).

지금 계약은 `POST /v1/analyze` 가 `url` 을 필수로 받고, `server/app/analysis/engine.py` 의
`analyze()` 도 `url` 이 없으면 조기 반환으로 SAFE 를 준다. 그래서 **이 부류는 파이프라인에
들어오지도 못한다.** 앱은 링크가 없는 문자를 검사하지 않고 이력에도 남기지 않는다.

→ 결정이 필요하다: `url` 을 optional 로 하고 `context.smsBody` 만으로도 키워드·문맥 경로를
태울 것인가. 계약 변경이라 **팀장·미르·가언 합의 후 이 문서를 먼저 고친다.**
(KcELECTRA 문맥 모델이 붙는 지점이기도 하다 — ROADMAP P1 10번.)

> 앱은 이 상태와 무관하게 mock 으로 ⑦까지 간다(APP_DEV_PROCESS 3절). 위 표는 ⑧ 통합에서
> 무엇이 남아 있는지를 미리 알기 위한 것이고, 서버가 채워질 때마다 같은 검사를 다시 돌리면 된다.

---
*변경 이력: v0.1 (2026-07-21) 최초 작성 — 팀장.*
*v0.2 (2026-09-01) 서버 1(Core) / 서버 2(Analysis) 분리 반영 — Base URL 이원화, 엔드포인트 소유표(0-1절) 신설, 절별 담당 표기를 [TEAM_ROLES](TEAM_ROLES.md) 확정본에 맞춤, 서버 간 내부 계약(8절) 신설.*
*v0.3 (2026-09-03) 서버1 이벤트 SQLite 저장·멱등성·분리 API 키·조회·FCM 실패 격리 계약을 실제 구현과 동기화.*
*v0.4 (2026-09-03) 원격 차단→정책 DB 반영, 앱 이벤트 폴백 인증, PSL 기반 도메인 안전장치와 서버1 구현 현황 반영.*
*v0.5 (2026-09-09) 서버 역할 분리·health, 입력 검증, private PSL 정책 경계, 비동기 FCM 상태와 장애 복구, 서버2 영속 outbox·eventDelivery·실행 폴더 계약 반영.*

---

## 10. ⑤ 보호자 모드에서 나온 계약 제안 (2026-09-09, 앱 트랙 → 미르·가언) — **제안이지 확정이 아니다**

> 최신 main 제안을 보존한 기록이다. 현재 확정 동작은 위 4·5·8절을 따른다.
> `analysisId`는 여전히 필수이며 sender만 선택이다. 아래 7번은 현재 SQLite로 해결했고,
> 앱 키는 APP_API_KEY와 맞추되 SERVER_TO_SERVER_API_KEY와 같은 값으로 통일하지 않는다.
> 앱·서버2 양쪽 보고의 멱등성은 **동일 analysisId일 때만** 성립한다.

앱은 ⑤(보호자 모드)를 mock 으로 끝까지 만들면서 아래를 발견했다. 전부 **optional 필드 추가 / 엔드포인트 신설**이라
기존 클라이언트를 깨지 않는다. 앱 쪽 DTO 는 이미 nullable 로 받게 해 두었다(`Dtos.kt`). 합의되면 이 절을 본문으로 올린다.

| # | 제안 | 왜 |
|---|---|---|
| 1 | 4-1 요청·4-2 응답에 `sender · analysisId · title · summaryMessage · detailReasons · finalUrl` (optional) | 보호자 화면(G2)이 "S3 와 같은 정보"를 보여줘야 하는데 이벤트에는 `url·riskLevel` 뿐이다. 서버2가 이미 계산한 값이고 서버1은 저장만 한다. 없으면 앱은 근거를 **안 그린다**(지어내지 않는다) |
| 2 | 4-2 `status` enum 명시: `OPEN \| BLOCKED \| CLOSED` | 지금 예시는 `OPEN` 하나 |
| 3 | 4-3 `POST /v1/guardian/block` 에 optional `eventId` → 서버1이 그 이벤트를 `BLOCKED` 로 | 지금은 앱이 로컬에만 표시한다 |
| 4 | 신설 `PATCH /v1/events/{eventId}` `{ "guardianId": "...", "status": "CLOSED" }` → `{ "ok": true }` | G2 [괜찮아요]의 유일한 출구. 지금은 계약에 없어 앱 로컬 처리 |
| 5 | 5절 `DANGER_DETECTED` 페이로드에 `eventId · sender · createdAt · title · summaryMessage · detailReasons(JSON 문자열)` | eventId 없이는 알림 탭이 어느 이벤트인지 못 정하고, sender 없이는 알림 둘째 줄이 빈다. 앱 파서(`PushMessage`)는 이미 이 키를 읽는다 |
| 6 | ~~8-1 에 한 줄: "앱이 폴백으로 보고할 때 `analysisId` 가 없으면 `app-<uuid>` 를 발급한다"~~ → C4(2026-09-27)로 대체: 앱이 링크마다 UUID 를 만들어 분석·폴백 보고·재검사에 같이 쓴다(8-1) | 온디바이스·GSB·로컬 차단 판정은 `analysisId` 가 없어 재시도가 중복 이벤트가 된다. 서버1은 값을 해석하지 않으므로 계약 위반이 아니다 |
| 7 | (9절 재강조) `POST /v1/guardian/block` 이 정책 DB 에 실제 반영 · `GET /v1/events` 405 해소 · `EventResponse.eventId` | 앱은 차단 성공을 200 이 아니라 **`GET /v1/policy` 재조회에 도메인이 있을 때**로 판정한다. no-op 이면 시연에서 "차단하지 못했어요"가 뜬다 |
| 8 | (P1) `pairing/link` 요청 `guardianName`, 응답 `childName` | 이름이 계약 어디에도 없어 앱 상수(`DEMO_CHILD_NAME`)다 |
| 9 | X-Api-Key 값 통일 — 앱 `changeme-app-key` vs 서버 `.env.example` `changeme-shared-dev-key` | 서버가 키 검사를 붙이는 순간 전 엔드포인트 401 |

**앱이 이미 하는 것.** 자녀 앱은 🔴/🟡 판정 뒤 **서버2가 보고를 맡지 않았을 때만** `POST /v1/events` 를 보낸다
(P0-3 결정, 2026-09-14 팀장). 서버2 `/v1/analyze` 응답의 `eventDelivery` 가 `QUEUED` 면 앱은 보내지 않고, 그 밖
(온디바이스·GSB·로컬 차단 판정, `MISSING_CHILD_ID`·`QUEUE_FAILED`·필드 없음)은 앱이 보낸다. 재검사는
`childId` 없이 묻고(실으면 서버2가 느릴 때 앱을 열 때마다 이벤트가 쌓였다), 판정이 올라가면(🟢→🟡·🔴, 🟡→🔴) 앱이 그 링크의 `analysisId` 로 보고하고 서버1이 같은 이벤트를 올린다(8-1). 전체 끄기는 `BuildConfig.APP_REPORTS_EVENTS`. 푸시 수신 진입점은 `push/PushInbox` 하나이고 ⑧에서
`FirebaseMessagingService.onMessageReceived(m.data)` 가 같은 함수를 부른다. 그 전까지는 `android/tools/push.sh` 로
adb 가 서버1 역할을 한다. 미르가 위 7번(메모리 dict 로도 충분)을 넣어 주면 두 에뮬레이터를 같은 `:8000` 에 붙여
FCM 없이도 서버를 거친 상태 공유를 시연할 수 있다.

## 11. 서버 2 판정·문구 보정 기준 (2026-09-03 합의)

앱은 `title`, `summaryMessage`, `detailReasons`를 수정 없이 화면에 표시한다. 따라서
서버 2는 [APP_WRITING](app/APP_WRITING.md)을 따른다 — `~어요/~예요` 체, 4절 금지어(`URL`·`도메인`·`폼`·
`리디렉션`·`악성`·`스미싱`·`~습니다` 등) 없음, 제목=판정·요약=행동·근거=이유(5절).

| 판정 | `title` | `summaryMessage` |
|---|---|---|
| 🔴 링크 | `위험한 링크예요` | `이 링크를 열지 마세요.` |
| 🟡 링크 | `확인이 필요한 링크예요` | `열기 전에 한 번 더 확인해 주세요.` |
| 🟢 링크 | `안전한 링크예요` | `특별한 문제를 찾지 못했어요.` |
| 🔴 링크 없는 문자 | `위험한 문자예요` | `이 문자가 시키는 대로 하지 마세요.` |
| 🟡 링크 없는 문자 | `확인이 필요한 문자예요` | `답하기 전에 한 번 더 확인해 주세요.` |
| 🟢 링크 없는 문자 | `안전한 문자예요` | `특별한 문제를 찾지 못했어요.` |

| 근거 | 표준 문장 (`detailReasons`) |
|---|---|
| GSB 위협 목록 | `이미 위험하다고 신고된 주소예요.` (앱의 gsb-check 판정 문장과 같다) |
| 격리 분석 못 함(`analysisPending`) | `링크를 열면 나오는 화면을 아직 확인하지 못했어요.` |
| 새 주소(확장) | `만들어진 지 3일밖에 안 된 주소예요.` |
| 브랜드 사칭 | `○○ 공식 주소와 아주 비슷하게 흉내 냈어요.` |
| 숫자 주소 · 의심 꼬리 · 하이픈 · `@` | `이름 없이 숫자로만 된 주소예요.` · `누구나 공짜로 만들 수 있는 주소예요.` · `진짜 주소처럼 보이려고 여러 단어를 이어 붙였어요.` · `주소 앞부분으로 진짜 주소를 가리고 있어요.` |
| 문자 키워드 | 분류별 한 문장(`급하게 서두르라고 재촉하는 문자예요.` 등, 앱 온디바이스와 같다). 내부 분류명·매칭 단어는 넣지 않는다 |
| 문맥 모델 양성 | `위험한 문자와 비슷한 내용이에요.` |
| 페이지 신호 M1~M6 | [METADATA_SCOPE 3절](METADATA_SCOPE.md) 표 그대로 |

근거가 없으면 `detailReasons`는 빈 목록이다(요약을 되풀이하는 줄을 넣지 않는다 — APP_WRITING ③). SAFE 판정에는 근거를 싣지 않는다 — 문턱에 못 미친 약한 신호가 "특별한 문제를 찾지 못했어요" 아래 붙으면 판정과 부딪힌다.
GSB 미설정·조회 실패 같은 운영 문제는 사용자 문장에 넣지 않고 서버 로그와 `/health`의 `checks`로만 알린다.

`url_pattern.py`는 다음의 오탐 방지 규칙을 지킨다.

- 단축 URL 자체는 점수·경고 근거로 쓰지 않는다. 모든 URL은 리디렉션 추적으로 실제 착지 주소를 확인한다.
- HTTP→HTTPS 전환을 포함한 리디렉션 횟수는 점수·사용자 문구로 쓰지 않는다.
- 대상 URL 접속은 서버2가 아니라 격리 워커만 수행한다. 워커는 공인 HTTP(S) 80/443만 허용하고,
  최대 8개 체인·3초 워커 시간·4초 전체 분석 예산 안에서 제한된 DOM 신호만 반환한다. 운영 환경에서는
  별도 egress proxy/firewall로 워커의 내부·예약 IP 대역을 차단한다.
- 브랜드별 공식 등록 도메인은 하나가 아니라 집합으로 관리한다. `naver.me`, `hanabank.me`,
  `coupa.ng`, `coupangeats.com`, `tossbank.com`, `kbcard.com`, `kbcard-ad.com` 같은 공식 계열을 포함한다.
- 편집거리만으로 브랜드 사칭을 판정하지 않는다.
- 문자 본문과 직접 받은 URL은 NFKC 정규화 후 URL 추출·차단 목록·외부 평판 조회에 사용한다.
- 등록 도메인은 Public Suffix List 기반으로 계산하며 공개 접미사(`co.kr` 등)를 정책 차단 대상으로 반환하지 않는다.

`url` 없이 `context.smsBody`만 있는 분석은 링크 없는 스미싱 처리를 위해 지원한다. 문자 신호만으로
판정된 위험 결과는 URL을 비워 저장하고 `MESSAGE_SMISHING` 이벤트로 보호자에게 전달한다.

---
*변경 이력: v0.1 (2026-07-21) 최초 작성 — 팀장.*
*v0.2 (2026-09-01) 서버 1(Core) / 서버 2(Analysis) 분리 반영 — Base URL 이원화, 엔드포인트 소유표(0-1절) 신설, 절별 담당 표기를 [TEAM_ROLES](TEAM_ROLES.md) 확정본에 맞춤, 서버 간 내부 계약(8절) 신설.*
*2026-09-03: 앱 코퍼스 실측에 따른 서버 2 URL 판정·문구 기준을 9절에 반영.*
*v0.5 (2026-09-09): 서버 역할 분리, SQLite outbox·재시도·eventDelivery, 서버1 멱등 저장·비동기 FCM 및 현재 구현 제한 동기화. 기존 서버2 분석·문구 기준 유지.*
*v0.6 (2026-09-20): URL 없는 문자 분석과 `MESSAGE_SMISHING` 이벤트·FCM 페이로드를 추가.*
*v0.6 (2026-09-14): 서버2 실제 GSB 조회·분석 반영, 리디렉션 점수 제거, URL fetch SSRF/본문/시간 제한 반영.*
*2026-09-27: 서버2 gsb-check `code`, analyze 요청 `analysisId`(앱 발급 멱등키)·응답 `analysisPending`, health `checks`, 응답 문장을 APP_WRITING 5절 표준으로(11절).*
*2026-10-24: 링크 없는 WARNING(`MESSAGE_SMISHING`)도 보호자 FCM 을 보낸다(4-1, 팀장 결정). 링크 WARNING 은 그대로 목록에만.*
*2026-10-25: 이벤트에 `source`(선택, `"QR"` = QR 코드). QR 판정은 앱이 직접 보고하고 🟡 도 보호자 FCM 을 보낸다(4-1·4-2·5, 팀장 결정). 서버2 는 그대로다.*
