# 🍋 멈칫 (meomchit)

멈칫(MEOMCHIT)은 가족(피보호자) 휴대폰으로 들어오는 문자·장문(MMS)·QR 코드 속 링크를 사용자가 열기 전에 서버가 대신 검사해 주는 보호용 안드로이드 앱과 분석 서버 시스템입니다. 경기과학기술대학교 인공지능학과 4조 캡스톤디자인 졸업작품입니다.

- **상태**: 개발 완료 (2026-11-25 GTEC 최종 발표, 2026-11-29 최종 서류 제출 마무리). 작업 기간 2026-07 ~ 2026-11, 마지막 기능 변경 PR #23(커밋 `8ebccc4`, 2026-10-25). 버전: 앱 `0.1.0` / 서버1 `0.4.0` / 서버2 `0.2.0`.

> **공개용 사본 안내**: 이 저장소는 비공개 레포의 최종 상태를 커밋 하나로 옮긴 공개용 사본입니다(커밋 기록과 PR 24개는 비공개 레포에 있습니다).
> 공개 사본에서는 실제 문자 데이터(`ml/data/collected/dataset_20260824.csv`, `ml/labels/*.csv`)를 제외해 `ml/` 학습·평가 스크립트를 그대로 실행할 수 없으며, 앱 키(`meomchitApiKey`)는 임시 값(`changeme-app-key`)으로 바꾸고 배포 서버(GCP) 주소는 `<GCP-IP>`로 가렸습니다.
> 직접 실행하려면 아래 **방법 B(로컬 실행)**를 따르고, 서버1 `.env`의 `APP_API_KEY`를 앱과 같은 값으로 맞추면 됩니다.

## 무엇을 하는 앱인가

- **위험 링크 차단 및 알림**: 링크가 위험하다고 판정되면 경고 화면에서 열기를 멈추고 보호자 휴대폰으로 푸시 알림을 보냅니다.
- **보호자 차단 정책 적용**: 보호자가 알림을 확인한 뒤 `[차단하기]`를 누르면 차단 정책이 가족 휴대폰에 내려가 이후 그 링크가 열리지 않습니다(`"보호자가 차단한 링크예요"` 화면 표시).
- **링크 없는 문자 판정**: 링크가 없는 사기 의심 문자는 문자 모델이 본문 내용으로 판정합니다.
- **QR 코드 사전 검사**: 앱의 `[QR 코드 확인하기]`로 QR 코드를 비추면 링크를 열기 전에 검사하며, 위험하면 경고 화면과 함께 보호자에게 `"피보호자1 님이 위험한 QR 코드를 찍었어요"` 알림을 보냅니다.
- **기본 브라우저 연동**: 멈칫을 '기본 브라우저'로 지정하면 문자 앱에서 링크를 눌렀을 때 멈칫이 먼저 받아 검사합니다.
- **단일 앱 역할 선택**: 보호자와 가족은 같은 앱을 설치하고 첫 화면에서 역할만 고릅니다(`"이 휴대폰 지키기"` / `"가족 휴대폰 지켜보기"`).
- **3단계 판정 및 알림 정책**: 판정은 위험·주의·안전 3단계입니다. 푸시 알림은 위험일 때만 전송하며, 주의는 푸시 없이 보호자 앱 목록에만 기록합니다. 멈칫 알림은 위험 또는 주의일 때만 뜹니다.
- **UI**: 카드형 UI를 적용했으며 휴대폰 설정을 따르는 다크 모드를 지원합니다.

## 동작 흐름

1. **가족 휴대폰에 문자 도착**: 앱이 문자 수신 신호로 문자를 바로 받습니다(장문은 문자함에서 읽음).
2. **로컬 차단 목록 확인**: 보호자가 이미 막은 주소면 서버에 묻지 않고 휴대폰에서 바로 차단합니다.
3. **서버2 분석 요청**: 링크가 있으면 Google Safe Browsing 평판 조회 후 서버2가 분석합니다. 격리 브라우저가 링크를 대신 열어 이동 경로를 따라가며 비밀번호 입력란·외부 전송 폼이 있는지, 공식 브랜드를 흉내 내는지 확인합니다. 점수는 주소 패턴·키워드 규칙과 격리 브라우저 신호로 매기고, 문자 모델이 위험하다고 보면 최소 '주의'로 올립니다.
4. **위험도 판정**: 점수는 `0~1`이며 `0.4` 미만은 안전, `0.4` 이상은 주의, `0.7` 이상은 위험으로 판정하고 쉬운 문장으로 근거를 함께 돌려줍니다.
5. **서버1 기록 및 보호자 알림**: 위험이면 서버1에 링크·발신번호·위험도를 기록하고(문자 본문은 서버1에 저장하지 않음) Firebase로 보호자 휴대폰에 푸시를 보냅니다.
6. **차단 정책 전파**: 보호자가 `[차단하기]`를 누르면 서버1이 정책을 저장하고 가족 휴대폰에 푸시로 내려보냅니다.

- **시간 제한**: 링크 하나 5초, 문자 한 통 8초, QR 하나 8초, 서버2 분석 4초입니다. 서버 응답이 늦으면 휴대폰 안의 규칙으로 먼저 판정한 뒤 나중에 다시 검사합니다.
- **데이터 처리**: 분석을 위해 문자 본문·발신번호·링크(QR은 링크만)를 서버로 보냅니다. 서버1 기록과 보호자 푸시에는 문자 본문이 들어가지 않으며, 서비스 중 받은 문자는 모델 재학습에 쓰지 않습니다. 가족 휴대폰 안의 검사 기록에는 문자 원문이 남습니다.

## 시스템 구성

| 구성 요소 | 기술/형태 | 포트 | 주요 역할 |
| --- | --- | --- | --- |
| 앱 | Android, Kotlin | - | 문자·QR 링크 가로채기, 경고/차단 화면, 보호자 알림 |
| 서버1 운영 서버 | FastAPI | 8000 | 판정 기록, 차단 정책, 보호자 알림 |
| 서버2 분석 서버 | FastAPI | 8001 | 평판 조회, 격리 브라우저, 문자 모델 |
| 격리 브라우저 | Docker (Playwright·Chromium) | 3010 | 링크를 대신 열어 이동 경로·화면 글·입력 폼만 반환 |

- **GCP 배포**: Caddy가 443(HTTPS)으로 받아 호스트 이름에 따라 서버1·서버2로 나눕니다. 컨테이너 4개(`core`, `analysis`, `browser-sandbox`, `caddy`)로 구성되며 Google Cloud Compute Engine `e2-medium`(vCPU 2, 메모리 4GB), `asia-northeast3-a`(서울), Ubuntu 24.04.5 LTS, Docker 29.1.3, Docker Compose 2.40.3 환경에서 운영했습니다.
- **외부 서비스 및 인증**: Google Safe Browsing API(알려진 악성 주소 조회), Firebase Cloud Messaging(푸시)을 사용하며, 서버2 → 서버1 보고는 서버 간 키(`SERVER_TO_SERVER_API_KEY`)로 인증합니다.

## 레포 구조

| 폴더 | 설명 | 담당 |
| --- | --- | --- |
| [android/](android/) | 안드로이드 앱(Kotlin, Jetpack Compose) | 류도형 |
| [server/](server/) | 서버1 운영 서버(Core: API·DB·FCM·정책) | 이미르 |
| [server2/](server2/) | 서버2 분석 서버(Analysis), `server2/sandbox/`는 격리 브라우저 | 노가언 |
| [ml/](ml/) | 문자 모델 학습·평가 코드와 설정 | 김대연·국지호 |
| [docs/](docs/) | API 계약·역할 분담·서버 연동·앱 UX/디자인 문서 | - |
| [guides/](guides/) | 프로젝트 개요·기술 리뷰·Git 가이드 | - |
| [deliverables/](deliverables/) | 최종 산출물(발표·포스터·제출 서류·시연 영상) | - |

## 최종 산출물

| 산출물 | 파일 | 비고 |
| --- | --- | --- |
| 최종 제출 발표자료 | [멈칫_최종발표_시연2분34초.pptx](deliverables/final-submission/멈칫_최종발표_시연2분34초.pptx) | 16장, 7쪽에 시연 영상 2분 34초 내장, 2026-11-29 제출 |
| 시연 영상 | [멈칫_시연영상_2분34초.mp4](deliverables/final-submission/멈칫_시연영상_2분34초.mp4) | 2분 34초, 2560×1440 |
| 최종 결과보고서 | [캡스톤디자인_4조_멈칫_최종보고서.hwp](deliverables/final-submission/캡스톤디자인_4조_멈칫_최종보고서.hwp) | HWP, 8쪽, 학번 뒤 세 자리를 가린 사본 |
| 실행 매뉴얼 및 구동 환경 설명서 | [실행방법_및_구동환경.md](deliverables/final-submission/실행방법_및_구동환경.md) | 2026-11-28 기준 제출본(`meomchit-source/`는 이 레포 루트에 해당, `apk/`는 제출 압축본 기준) |
| GTEC 최종 발표 | [멈칫_GTEC_최종발표_15장.pdf](deliverables/presentation/멈칫_GTEC_최종발표_15장.pdf) | 15장, 2026-11-25, 원본 `.pptx` 같은 폴더 |
| GTEC 전시 포스터 최종 | [멈칫_GTEC_A1포스터_ver2.0.pdf](deliverables/poster/멈칫_GTEC_A1포스터_ver2.0.pdf) | A1 ver2.0, 원본 `.pptx` 및 이전 판(ver1.0·ver1.1·합의반영본) 같은 폴더 |

## 실행 방법

전체 절차는 [실행방법_및_구동환경.md](deliverables/final-submission/실행방법_및_구동환경.md)를 참고하세요.

### APK 빌드와 설치

APK는 레포에 없으므로 직접 빌드합니다(JDK 17, Android SDK platform 35 필요). 서버 주소는 빌드할 때 앱에 고정되므로 연결할 서버 주소를 넣어 빌드합니다.
```bash
cd android
# 방법 A(GCP 배포 서버)용
./gradlew assembleDebug -PmeomchitUseFakeApi=false -PmeomchitUiPlayground=false -PmeomchitCoreUrl=https://api.<GCP-IP>.nip.io/ -PmeomchitAnalysisUrl=https://analysis.<GCP-IP>.nip.io/
# 방법 B(로컬 서버)용
./gradlew assembleDebug -PmeomchitUseFakeApi=false -PmeomchitUiPlayground=false -PmeomchitCoreUrl=http://127.0.0.1:8000/ -PmeomchitAnalysisUrl=http://127.0.0.1:8001/
adb install -g app/build/outputs/apk/debug/app-debug.apk
```
- 결과 파일은 `android/app/build/outputs/apk/debug/app-debug.apk`에 생성됩니다.
- Android 15 이상에서 파일로 직접 설치하면 문자 권한이 '제한된 설정'으로 막히므로 `adb install -g`로 설치합니다.

### 방법 A: GCP 배포 서버 연결

GCP 배포 서버는 팀 크레딧으로 운영했으며, 공개 사본에서는 주소를 가렸습니다. 직접 실행하려면 아래 **방법 B(로컬 실행)**를 사용합니다.

### 방법 B: 로컬 실행 (맥 확인 기준)

파이썬은 3.12를 권장하며(3.11~3.13 실행 확인), `constraints.txt`로 의존성을 고정합니다. 시연용 기기 ID는 피보호자 `device-uuid-1234`, 보호자 `guardian-uuid-9`로 고정돼 있습니다.

```bash
# 1) 서버1 (포트 8000)
cd server
python3.12 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt -c constraints.txt
cp .env.example .env
# .env 설정: APP_API_KEY(android/gradle.properties의 meomchitApiKey와 같은 값, 공개 사본 기본값 changeme-app-key),
# SERVER_TO_SERVER_API_KEY(APP_API_KEY와 다른 아무 문자열, 서버2와 동일), CORE_ENABLE_DEMO_REGISTRATION=true
python tools/demo_devices.py --database ./data/core.db link --guardian-id guardian-uuid-9 --child-id device-uuid-1234
uvicorn app.main:app --host 127.0.0.1 --port 8000
```

```bash
# 2) 서버2 (새 터미널, 가상환경·설치는 서버1과 동일)
cd server2
python3.12 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt -c constraints.txt
cp .env.example .env
# .env 설정: CORE_SERVER_BASE_URL=http://127.0.0.1:8000, SERVER_TO_SERVER_API_KEY(서버1과 같은 값)
# GSB 키·격리 브라우저·문자 모델 값은 비워도 서버 실행 가능
uvicorn app.main:app --host 127.0.0.1 --port 8001
```

```bash
# 3) 격리 브라우저 (선택, Docker 필요 — server2/.env에 SANDBOX_ANALYZER_TOKEN=아무 긴 문자열, SANDBOX_ANALYZER_URL=http://127.0.0.1:3010 추가)
cd server2
docker compose --env-file .env -f sandbox/compose.yml up --build -d

# 4) 에뮬레이터 연결
adb reverse tcp:8000 tcp:8000
adb reverse tcp:8001 tcp:8001
```

- **키 없이 시험**: 문자 `"[Web발신] 계좌 확인이 필요합니다 http://kb-secure-test1.invalid/login"`을 보내면 실제로 존재하지 않는 주소라 위험으로 판정됩니다.
- **키가 없을 때 동작**: GSB 키가 없으면 알려진 악성 주소를 조회할 수 없고, 격리 브라우저가 없으면 정상 링크도 주의(분석 보류)로 판정됩니다. 문자 모델 가중치가 없으면 링크 없는 문자는 규칙(키워드)으로만 판정하며, Firebase 서비스 계정이 없으면 푸시만 가지 않을 뿐 이벤트 저장과 차단은 동작합니다.

## 기술 스택과 버전

| 영역 | 구성 |
| --- | --- |
| 앱 | Kotlin 2.0.21, Jetpack Compose BOM 2024.12.01, Room(SQLite) 2.6.1, Retrofit 2.11.0, OkHttp 4.12.0, Firebase BOM 33.7.0(Cloud Messaging), ZXing Android Embedded 4.3.0 / `minSdk` 26(Android 8.0), `targetSdk` 34, `compileSdk` 35 / JDK 17, Gradle 8.10.2, Android Gradle Plugin 8.7.3 |
| 서버1 | Python 3.12, FastAPI 0.141.1, uvicorn 0.52.4, pydantic 2.13.5, firebase_admin 7.5.0, SQLite |
| 서버2 | Python 3.12, FastAPI 0.141.1, torch 2.6.0+cpu, transformers 4.57.6 |
| 격리 브라우저 | Playwright 1.55.0, Chromium 140.0.7339.16 |
| 배포 | Docker Compose, Caddy 2.11.7(HTTPS 인증서 자동 발급) |

## 문자 모델과 데이터

- **수집 데이터**: 팀원 휴대폰의 실제 문자 데이터, 이름·전화번호를 가린 통합본 `ml/data/collected/dataset_20260824.csv`(5,685행, 확정 피싱 170), 라벨 파일 `ml/labels/*.csv` 모두 공개 사본에는 없습니다. 따라서 `ml/`의 학습·평가 스크립트는 데이터가 없어 그대로 실행할 수 없으며, 코드·보고서·평가 점수 파일만 포함되어 있습니다.
- **공식 평가셋**: 326건(정상 238, 스미싱 88)이며, 개발 중 반복 사용한 평가셋입니다.
- **B0 모델 성능**: `beomi/KcELECTRA-small-v2022` 기반 KcELECTRA-small(2026-09-15 결정론 체크포인트, 학습 6,525건)은 임계값 0.5에서 정밀도 97.44%, 재현율 86.36%, F1 91.57%, 오탐률 0.84%(정상 238건 중 2건)입니다. seed 7·42·123 평균 F1은 88.52% ± 3.69%입니다.
- **한계**: 학습과 겹치지 않는 외부 택배·지원금·부고 592건에서 B0 재현율은 1.69%입니다.
- **배포 모델 및 보고서**: 배포 서버는 이후 만든 `B0F2_FinFamily_20261101`(KcELECTRA-small 기반)을 사용하며, 이 모델의 가중치와 평가 보고서는 레포에 없습니다(가중치는 용량 때문에 GCP 서버에만 있음). 상세 내용은 [B0 보고서](ml/models/kcelectra_small/REPORT.md), [KcELECTRA-base 비교 실험](ml/model/base-KcELECTRA/REPORT.md), [데이터 설명](ml/data/README.md)에 있습니다.

## 검증 기록

| 날짜 | 검증 내용 |
| --- | --- |
| 2026-10-09 | 실제 안드로이드 휴대폰 2대 QA(갤럭시 Z 폴드 = 가족, 갤럭시 Jump2 = 보호자) |
| 2026-10-13 | 클라우드 서버 연동 문자 수신 → 보호자 푸시 → 차단 흐름 검증 |
| 2026-10-15 | 링크 없는 스미싱 의심 문자 판정 검증 |
| 2026-10-25 | QR 코드 링크 사전 검사 및 보호자 알림 검증 |
| 2026-11-28 | GCP 배포 서버 상태·버전과 시험 문구 판정 확인. 맥에서 제출 소스만으로 재설치해 테스트 통과(서버1 275개 통과, 서버2 106개 통과·1개 건너뜀). 키 없는 로컬 서버 + 에뮬레이터 2대로 위험 판정 → 보호자 `[차단하기]` → 차단 화면까지 확인 |

Windows 명령은 실제 Windows PC에서 실행해 보지 못했습니다.

## 알려진 제약

- 통신사 채팅(RCS) 메시지는 안드로이드 문자 수신 신호가 생기지 않아 받지 못합니다(문자 앱의 채팅 기능을 끄고 시험).
- 카카오톡 같은 메신저 앱 안의 브라우저로 연 링크는 기본 브라우저를 거치지 않아 잡지 못합니다.
- 시연용 설정으로 보호자-가족 연결이 고정돼 연결 코드 입력 기능이 없고, 서버에 차단 해제 기능이 없습니다.
- 기기 ID가 고정돼 여러 사람이 동시에 설치하면 보호자 알림이 마지막에 등록한 기기로 갑니다.
- 배포 서버 모델과 시연 영상 일부를 녹화한 맥 서버 모델이 달라 링크 없는 같은 문구라도 판정이 다를 수 있습니다.
- 서버가 오래 쉬었으면 처음 몇 번은 정상 링크도 "분석 보류(주의)"가 나올 수 있습니다.

## 레포에 넣지 않은 것

- **비밀 값**: `.env`, Firebase 서비스 계정 파일, Google Safe Browsing API 키, 서버 간 키, 격리 브라우저 토큰(비밀 값은 원래부터 레포에 없으며, `.env.example`에는 비밀 값 없는 예시만 포함합니다)
- **개인정보 및 대용량 파일**: 팀원 휴대폰의 실제 문자 데이터(원본, 이름·전화번호를 가린 통합본 `ml/data/collected/dataset_20260824.csv`, 라벨 파일 `ml/labels/*.csv`), 문자 모델 가중치, APK 파일, 서버 데이터베이스 파일
- **문서 내 비식별·가림 처리 및 개발 기록**: 최종 결과보고서의 학번 뒤 세 자리를 가렸고, README와 실행 매뉴얼의 배포 서버(GCP) 주소는 `<GCP-IP>`로 가렸습니다. 커밋 기록과 PR 24개는 비공개 레포에 있으며 공개 사본에는 최종 상태만 올렸습니다.
- **참고**: 앱 키(`meomchitApiKey`)는 공개 사본에서 임시 값(`changeme-app-key`)으로 바꾸었습니다(`android/gradle.properties`, `android/app/build.gradle.kts`, `docs/API_CONTRACT.md`). 로컬 실행 때는 서버1 `.env`의 `APP_API_KEY`를 앱과 같은 값으로 맞추면 됩니다.

## 주요 문서

- [guides/PROJECT_OVERVIEW.md](guides/PROJECT_OVERVIEW.md) — 프로젝트 개요
- [docs/API_CONTRACT.md](docs/API_CONTRACT.md) — 서버·앱 API 계약
- [docs/TEAM_ROLES.md](docs/TEAM_ROLES.md) — 역할 분담 확정본(2026-09-01)
- [docs/SERVER_INTEGRATION.md](docs/SERVER_INTEGRATION.md) — 두 서버 실행·연동
- [docs/app/APP_UX_SPEC.md](docs/app/APP_UX_SPEC.md) — 앱 화면·흐름 명세
- [docs/app/DESIGN.md](docs/app/DESIGN.md) — 디자인 규칙
- [server/README.md](server/README.md) · [server2/README.md](server2/README.md) · [android/README.md](android/README.md) · [ml/README.md](ml/README.md) — 각 구성 요소 안내
- [docs/QA_실기기_2026-10-09.xlsx](docs/QA_실기기_2026-10-09.xlsx) — 실기기 QA 기록

## 팀 (경기과학기술대학교 인공지능학과 4조)

| 이름 | 역할 |
| --- | --- |
| 류도형 (팀장) | 프론트엔드(앱 UI·UX, 탐지 흐름, FCM 수신) · 전체 통합·총괄 |
| 이미르 | 서버1 Core Backend(API·DB·FCM·정책) |
| 노가언 | 서버2 Analysis Backend(격리 브라우저·외부 보안 API·분석) |
| 김대연 · 국지호 | 문자 모델·데이터(수집·라벨링·학습·평가) |
