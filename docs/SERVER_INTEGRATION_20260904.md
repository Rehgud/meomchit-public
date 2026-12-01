# 서버1 ↔ 서버2 연동 체크리스트 — 2026-09-04

> 2026-09-09 이후의 실행·응답·장애 복구 기준은 [SERVER_INTEGRATION.md](SERVER_INTEGRATION.md)입니다.
> 아래는 당시 계획 기록이며 현재 비동기 FCM/outbox 계약은 새 문서를 따릅니다.

내일 연동의 최소 성공 기준은 서버2의 `riskLevel != "SAFE"` 분석 결과가 서버1
SQLite에 한 번만 저장되고, 같은 `analysisId` 재시도에 같은 `eventId`가 반환되는 것입니다.

## 1. 실행 전 환경변수

| 실행 주체 | 이름 | 값/주의사항 |
|---|---|---|
| 서버1 | `APP_API_KEY` | Android `meomchitApiKey`와 같은 값 |
| 서버1 | `SERVER_TO_SERVER_API_KEY` | 앱 키와 다른 서버 전용 값 |
| 서버1 | `CORE_DATABASE_PATH` | 예: `./data/core.db` |
| 서버2 | `CORE_SERVER_BASE_URL` | 예: `http://192.168.0.10:8000` |
| 서버2 | `SERVER_TO_SERVER_API_KEY` | 서버1의 서버 전용 키와 같은 값 |

서버1:

```bash
cd server
source .venv/bin/activate
uvicorn app.main:app --host 0.0.0.0 --port 8000
```

Android 실서버 빌드 예시:

```bash
cd android
JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
./gradlew assembleDebug \
  -PmeomchitUseFakeApi=false \
  -PmeomchitCoreUrl=http://192.168.0.10:8000/ \
  -PmeomchitAnalysisUrl=http://192.168.0.11:8001/ \
  -PmeomchitApiKey=YOUR_APP_KEY
```

## 2. 서버2가 반드시 맞출 요청 규칙

1. 분석 요청마다 UUID `analysisId`를 한 번 생성합니다. URL 해시는 사용하지 않습니다.
2. 같은 분석 결과의 네트워크 재시도에서만 같은 UUID를 재사용합니다.
3. `riskLevel`이 `WARNING` 또는 `DANGER`일 때만 서버1로 보냅니다.
4. `url`은 분석의 `finalUrl`, 없으면 원래 요청 URL을 사용합니다.
5. `childId`, `url`, `riskLevel`, `analysisId`는 필수이고 `sender`만 선택입니다.
6. 헤더는 `X-Api-Key: <SERVER_TO_SERVER_API_KEY>`입니다.
7. 서버1 보고 실패가 서버2 `/v1/analyze` 응답 전체 실패로 전파되면 안 됩니다.

## 3. 자동 HTTP 점검

서버2 담당자는 앱 키 없이 이벤트 계약만 확인할 수 있습니다.

```bash
cd server
CORE_SERVER_BASE_URL=http://192.168.0.10:8000 \
SERVER_TO_SERVER_API_KEY=YOUR_SERVER_KEY \
python tools/integration_check.py
```

예상 `checks`: `health`, `401`, `create`, `idempotency`, `openapi`.

서버1 담당자는 `APP_API_KEY`도 설정해 앱 폴백, 이벤트 조회, 원격 차단→정책 반영,
공개 접미사 차단 거부까지 검사합니다.

## 4. 현장에서 수동 확인할 순서

1. 서버1 `/health` 200 확인
2. 서버2에서 동일 `analysisId`로 `POST /v1/events` 두 번 전송
3. 두 응답의 `eventId`가 같은지 확인
4. 서버1 DB에서 해당 `analysisId` 행이 1개인지 확인
5. 앱 키로 `GET /v1/events?childId=...&limit=20` 최신 항목 확인
6. 앱의 `POST /v1/guardian/block` 후 `GET /v1/policy/{childId}`에 즉시 반영되는지 확인

## 5. 합의 전이라 이번 연동에서 바꾸지 않는 항목

- URL 없는 문자도 `/v1/analyze`에 보내도록 `url`을 optional로 바꿀지 여부
- 서버2 GSB 실제 연동, 휴리스틱 점수·브랜드 허용 집합·타이포 규칙
- 서버2 NFKC 정규화와 앱 문체에 맞춘 응답 문장

이 세 영역은 서버2 분석 의미가 바뀌므로 팀장·미르·가언 합의 후 계약부터 변경합니다.

## 6. 현재 남은 서버1 제한

- 페어링·FCM 토큰 등록 공개 API가 없어 실제 보호자/자녀 토큰 주입 경로는 아직 없습니다.
- 따라서 Firebase 설정이나 토큰이 없으면 이벤트 저장은 성공하지만
  `notifiedGuardians: 0`을 반환합니다.
- 원격 차단 DB 반영은 동작하지만 자녀 기기 `POLICY_UPDATE` FCM은 토큰 API 이후 연결합니다.
