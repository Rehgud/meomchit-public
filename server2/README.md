# server — 멈칫 백엔드 (FastAPI)

이 작업 폴더는 **서버2 Analysis Backend**입니다. `/v1/analyze`로 분석하고 위험 이벤트를
로컬 SQLite outbox에 먼저 저장한 뒤 서버1로 전송합니다. 서버1은 별도 작업 폴더에서 실행합니다.
서버1 이벤트·정책·보호자 API는 이 앱에서 제공하지 않습니다(404).
이 문서는 로컬 작업 브랜치 `codex/server2-event-reporting-fixes`의 수정본 기준입니다.
커밋·푸시 전이므로 현재 GitHub 서버2 브랜치와 같은 구현이라고 가정하지 마세요.

> 역할의 단일 기준은 [docs/TEAM_ROLES](../docs/TEAM_ROLES.md)(2026-09-01 확정). 여기는 서버 쪽 요약만 둔다.

## 실행
```bash
cd server2
python -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt -c constraints.txt
test -f .env || cp .env.example .env
# .env의 SERVER_TO_SERVER_API_KEY를 서버1과 동일한 서버 전용 값으로 설정
uvicorn app.main:app --host 0.0.0.0 --port 8001
```
- API 문서(자동): http://127.0.0.1:8001/docs
- 헬스체크: http://127.0.0.1:8001/health → `{"status":"ok","service":"analysis","version":"0.2.0","checks":{"gsb":"configured","sandbox":"not_configured","textModel":"disabled"}}`
  — `checks`는 설정 여부만 보여 줍니다(키·주소 값 없음). `gsb`·`sandbox`가 `not_configured`면 판정이 약해지고
  (GSB 미설정은 시작 후 첫 URL 분석에서 경고 로그 한 번), `textModel: error`면 모델 없이 규칙만으로 판정 중입니다.
- `.env`와 상대 `ANALYSIS_OUTBOX_PATH`는 항상 이 `server2/` 폴더 기준입니다.
- 같은 노트북의 서버1은 `http://127.0.0.1:8000`입니다. 다른 노트북이면 서버1의 LAN IP로 설정합니다.
- 서버1(Core)은 같은 레포의 `server/` 폴더에서 따로 실행합니다(포트 8000). 한 폴더에서 포트만 바꾸면 두 역할이 생기지 않습니다.

## 구조
```
server2/
├── app/
│   ├── main.py       # 분석 API + outbox lifespan worker
│   ├── event_outbox.py # SQLite 큐, lease, 재시도, 점검 CLI
│   ├── event_reporter.py # Core HTTP 응답 검증과 오류 분류
│   └── schemas.py    # 요청/응답 모델 (API_CONTRACT.md 와 1:1)
├── requirements.txt
└── .env.example      # 복사해서 .env 로. 키는 여기에.
```

## 이벤트 연동

```dotenv
CORE_SERVER_BASE_URL=http://127.0.0.1:8000
SERVER_TO_SERVER_API_KEY=YOUR_SERVER_ONLY_KEY
ANALYSIS_OUTBOX_PATH=./data/analysis-outbox.db
GOOGLE_SAFE_BROWSING_API_KEY=YOUR_GSB_KEY
ANALYSIS_MAX_SECONDS=4
```

서버1의 `APP_API_KEY`와 서버 전용 키는 서로 다른 값입니다. 실제 키, `.env`, SQLite 파일은
Git에 올리지 않습니다. Outbox에는 이벤트 URL과 발신자 정보가 있으므로 DB 접근도 제한하세요.

`WARNING`·`DANGER` 분석에서 `childId`가 있으면, 분석마다 생성한 UUID `analysisId`와
`childId`, `finalUrl`(없으면 요청 URL), `riskLevel`, 선택 `sender`를 outbox에 **응답 전에 commit**합니다.
별도 worker가 `POST /v1/events`로 보내고 `ok: true`, 비어 있지 않은 `eventId`,
0 이상의 정수 `notifiedGuardians`가 있는 성공 응답만 인정합니다. HTTP redirect는 따르지 않습니다.

분석 응답의 선택 필드 `eventDelivery`는 전달 시작 상태입니다. `QUEUED`는 서버1 저장 완료를
뜻하지 않으므로, 서버1 이벤트 조회나 outbox 상태로 최종 저장을 확인하세요.

| 값 | 의미 |
|---|---|
| `QUEUED` | 로컬 SQLite 큐 저장 완료, 전송/재시도 대상 |
| `NOT_REQUIRED` | SAFE 결과라 이벤트 불필요 |
| `MISSING_CHILD_ID` | childId 없는 단독 분석, 보고하지 않음 |
| `QUEUE_FAILED` | 로컬 큐 저장 실패. 분석 결과는 반환되지만 자동 전달은 보장되지 않음 |

`childId`는 생략 가능하며 제공 시 1~256자입니다. URL은 제공 시 1~8192자이고, URL이 없으면
공백만이 아닌 `context.smsBody`(최대 10,000자)가 필요합니다. URL 없는 위험 문자는 URL을 저장하지
않고 `MESSAGE_SMISHING` 이벤트로 큐잉합니다. ID/URL의 앞뒤 공백은 422로 거부합니다. sender는
최대 256자, 앞뒤 공백 제거 후 빈 값이면 null입니다.

연결/timeout/408/429/5xx는 1초부터 최대 300초까지 지수 backoff로 재시도합니다.
항상 최초 payload와 UUID를 유지하고, 재시작 후에도 pending 항목과 만료된 처리 lease를 복구합니다.
401/422/404/잘못된 성공 응답/설정 오류는 `failed`로 남겨 자동 재시도를 멈춥니다.
원인을 수정하고 재시작해 새 환경변수를 적용한 다음 해당 항목을 직접 재큐할 수 있습니다.

```bash
python -m app.event_outbox status
python -m app.event_outbox replay --analysis-id UUID_FROM_STATUS
```

CLI는 전송 상태·횟수·오류 코드만 표시하며 키, URL, 발신자를 출력하지 않습니다.
처리 중 프로세스가 종료되면 최대 30초 lease 만료 뒤 같은 이벤트를 다시 보내므로,
서버1의 analysisId 멱등 저장이 최종 중복을 방지합니다. 요청에 `analysisId`(UUID)를 주면 그 값이
멱등키가 되고(아니면 422), 없이 다시 보내면 새 UUID가 생깁니다. 네트워크 재전송 복구는 outbox replay를 사용하세요.

## 검증과 제한

```bash
python -m pytest -q
python -m compileall -q app test_*.py
```

테스트는 실제 위험 URL 접속 없이 큐 저장, 재시작, lease/경합, 응답 유실 재전송,
응답 검증, 오류 backoff, 영구 실패 수동 replay, 분석 실패 격리를 검사합니다.
실제 Firebase 발송은 서버1에서 별도로 검증합니다. GSB는 서버2에서 실제 조회하며 알려진
위협이면 최종 분석을 DANGER로 올립니다. GSB 오류는 안전으로 처리하지 않습니다. 외부 URL은
공인 HTTP(S) 80/443만 연결하고, DNS 결과를 실제 연결 IP에 고정하며 본문은 최대 2MB,
전체 분석은 앱 5초 예산보다 짧은 최대 4초로 제한합니다. 모델·URL 없는 문자 분석 계약은
여전히 별도 작업입니다.

## 필수: 격리 브라우저 URL 분석

URL 접속·리디렉션·DOM 분석은 아래 Playwright 컨테이너에서만 수행합니다. GSB는 서버2가
입력 URL을 먼저 조회하고, 워커가 확인한 최종 URL도 다시 조회합니다. 서버2는 **호스트
프로세스에서 대상 URL에 접속하지 않습니다.**

```powershell
cd server2
# .env에 SANDBOX_ANALYZER_URL/TOKEN을 먼저 저장한 뒤 실행합니다.
docker compose --env-file .env -f sandbox\compose.yml up --build -d
```

그 뒤 서버2 `.env`에 동일한 값을 설정합니다.

```dotenv
SANDBOX_ANALYZER_URL=http://127.0.0.1:3010
SANDBOX_ANALYZER_TOKEN=<같은-내부-토큰>
```

컨테이너는 비루트 사용자, 읽기 전용 루트 파일시스템, host mount 없음, 다운로드·대화상자·
popup 차단, PID/메모리/시간 제한으로 실행됩니다. Docker만으로 완전한 네트워크 격리가 되는
것은 아닙니다. **운영 배포에서는 컨테이너 egress를 공인 웹 80/443 프록시로 제한하고 내부망
대역을 방화벽에서 차단해야 합니다.** 설정하지 않거나 워커가 실패해도 분석 요청은 실패하지
않지만, 링크를 SAFE로 오인하지 않고 `WARNING`(분석 보류)으로 반환합니다.

상태·로그를 볼 때도 같은 `--env-file .env`를 붙입니다. 새 PowerShell 창에는 토큰 환경변수가
없으므로 이를 생략하면 Compose가 컨테이너 상태를 읽기 전 설정 오류를 낼 수 있습니다.

```powershell
docker compose --env-file .env -f sandbox\compose.yml logs --tail 20
```

## 선택: KcELECTRA 메시지 모델 연결

모델 가중치는 Git에 넣지 않습니다. 모델팀 Release ZIP을 받아 압축을 푼 뒤,
`model.safetensors`가 있는 폴더를 `.env`의 `KCELECTRA_MODEL_DIR`로 지정하세요.

```powershell
cd C:\dev\meomchit\server2
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
```

```dotenv
# 예시: Small B0 검증용.
KCELECTRA_MODEL_DIR=../ml/models/kcelectra_small/B0
KCELECTRA_MODEL_NAME=B0
```

서버 시작 시 모델을 한 번만 메모리에 올립니다. `context.smsBody`가 포함된
`POST /v1/analyze` 응답에는 선택 필드 `textModel`이 추가되어 모델명, 점수, 임계값,
0(정상)/1(스미싱) 판정을 반환합니다. 점수는 보정된 확률이 아니므로 점수 자체를 위험도에
더하지 않습니다. 다만 모델이 1(스미싱)로 분류하면 최종 결과를 최소 `WARNING`(0.4)으로
올리고, URL·GSB 증거가 추가될 때만 더 높은 위험도로 올립니다.

Base CB Release를 서버2의 2차 모델로 전환할 때는 `KCELECTRA_MODEL_DIR`만 Base의
`model.safetensors`가 있는 폴더로 바꾸고 `KCELECTRA_MODEL_NAME=KcELECTRA-base`로
설정한 뒤 서버를 재시작합니다. 해당 Release에는 `inference_config.json`이 없으므로,
Release 메모의 계약인 임계값 `0.5`·최대 길이 `256`을 호환값으로 사용합니다.

## 규칙
- 엔드포인트/필드 변경은 `../docs/API_CONTRACT.md` 먼저 수정 → PR.
- 키·`.env` 커밋 금지.
- 각 TODO 를 실제 구현으로 교체하면서 mock 제거.
