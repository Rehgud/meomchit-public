<p align="center"><b>한국어</b> · <a href="README.en.md">English</a></p>

<p align="center">
  <img src="docs/readme/hero.png" width="100%" alt="멈칫 — 먼저 멈추고 보호자가 막아요. 가족 휴대폰의 빨간 경고 화면과 보호자 휴대폰의 알림 화면">
</p>

멈칫(MEOMCHIT)은 QR 코드나 가족 휴대폰으로 온 문자·장문 문자(MMS) 속 링크를 열기 전에 서버가 대신 검사하고, 위험하면 경고 화면에서 멈추게 한 뒤 보호자에게 알리는 안드로이드 앱과 분석 서버입니다. 보호자와 가족은 같은 앱을 설치하고 첫 화면에서 역할("이 휴대폰 지키기" / "가족 휴대폰 지켜보기")만 고릅니다. 경기과학기술대학교 인공지능학과 4조가 2026년 7월부터 11월까지 제작해 2026-11-25 GTEC 최종 발표에서 선보인 캡스톤디자인 졸업작품이자 연구 프로토타입입니다. 2026-12-01에 경기과학기술대학교에서 [2026 GTEC Design & Engineering Fair 우수상](deliverables/award/멈칫_GTEC_우수상_상장.jpg)을 수상했습니다.

<p align="center">
  <a href="deliverables/award/멈칫_GTEC_우수상_상장.jpg"><img src="https://img.shields.io/badge/2026%20GTEC%20Design%20%26%20Engineering%20Fair-%EC%9A%B0%EC%88%98%EC%83%81-937000" alt="2026 GTEC Design &amp; Engineering Fair 우수상"></a>
  <br>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0 이상">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin, Jetpack Compose">
  <img src="https://img.shields.io/badge/FastAPI-Python%203.12-009688?logo=fastapi&logoColor=white" alt="FastAPI, Python 3.12">
  <img src="https://img.shields.io/badge/%EB%AC%B8%EC%9E%90%20%EB%AA%A8%EB%8D%B8-KcELECTRA--small-8E0000" alt="문자 모델 KcELECTRA-small">
  <img src="https://img.shields.io/badge/%EC%BA%A1%EC%8A%A4%ED%86%A4%EB%94%94%EC%9E%90%EC%9D%B8-2026-1A1A1A" alt="캡스톤디자인 2026">
</p>

> **공개용 사본 안내**: 이 저장소는 비공개 레포의 최종 상태를 옮긴 공개용 사본입니다(개발 중 커밋 기록과 PR 24개는 비공개 레포에 있습니다).
> 실제 문자 데이터(`ml/data/collected/dataset_20260824.csv`, `ml/labels/*.csv`)를 제외해 `ml/` 학습·평가 스크립트는 그대로 실행할 수 없으며, 앱 키(`meomchitApiKey`)는 임시 값(`changeme-app-key`)으로 바꾸고 배포 서버(GCP) 주소는 `<GCP-IP>`로 가렸습니다.
> 직접 실행하려면 아래 [직접 실행해 보기](#직접-실행해-보기)의 <b>방법 B(로컬 실행)</b>를 따르고, 서버1 `.env`의 `APP_API_KEY`를 앱과 같은 값으로 맞추면 됩니다.

## 한눈에 보기

<p align="center">
  <img src="docs/readme/store-1.png" width="32%" alt="이유를 쉽게 풀어 열기 전에 멈춰요 — 가족 휴대폰의 빨간 경고 화면 "위험한 링크예요"">
  <img src="docs/readme/store-2.png" width="32%" alt="애매하면 겁주지 않고 차분히 알려요 — 가족 휴대폰의 노란 경고 화면 "확인이 필요한 링크예요"">
  <img src="docs/readme/store-3.png" width="32%" alt="QR을 찍는 순간 서버가 대신 살펴요 — 가족 휴대폰의 QR 스캐너와 빨간 경고 화면">
</p>
<p align="center">
  <img src="docs/readme/store-4.png" width="32%" alt="꼭 필요할 때만 보호자에게 알려요 — 보호자 휴대폰 홈 "피보호자1 님 휴대폰에 위험한 문자가 왔어요"와 받은 알림 목록">
  <img src="docs/readme/store-5.png" width="32%" alt="보호자가 결정하면 링크 열기가 막혀요 — 보호자 휴대폰 "차단했어요"와 가족 휴대폰 "보호자가 차단한 링크예요"">
  <img src="docs/readme/store-6.png" width="32%" alt="직접 누르지 않아도 조용히 다 확인해요 — 가족 휴대폰 홈 "모두 안전해요"">
</p>

위 이미지는 안드로이드 에뮬레이터에서 찍은 앱 화면입니다(대부분 개발용 빌드에 예시 데이터를 넣어 촬영했습니다). 화면 속 "피보호자1"과 "보호자1"은 시연용 이름입니다.

## 왜 만들었나

형사사법정보시스템(KICS)에 따르면 스미싱(문자 속 링크로 속여 개인정보나 돈을 노리는 사기) 피해 금액은 2020년 11억 원에서 2024년 546억 원으로 4년 사이 약 50배 커졌습니다. 2023년(144억 원)과 비교해도 1년 사이 약 3.8배 늘었습니다. 경찰청 국가수사본부 통계에서도 보이스피싱 피해자 가운데 60대 이상이 37.6%로 가장 많은 비중을 차지했습니다.

탐지 기술이 계속 나와도 피해는 더 빠르게 커지고 있습니다. 기존 대응에는 아래와 같은 한계가 있습니다.

- 경고는 대부분 당사자 화면에서 끝납니다. 경고를 받아도 뜻을 이해하고 대응하지 못하면 피해로 이어집니다.
- 취약계층에게는 링크나 문자를 복사해 직접 검사해 보라는 방식 자체가 높은 벽입니다.
- 보호자에게 알림을 주는 앱이 있어도 가족 휴대폰에 온 링크를 직접 막아 주지는 못합니다.

## 기획 의도

학생 팀이 통신사와 데이터 규모로 겨루기는 어려우므로, 멈칫은 탐지 정확도가 아니라 경고 이후의 개입 구조를 경쟁 축으로 잡았습니다. 핵심 원칙은 "판단은 보호자가, 차단은 가족 휴대폰에서"입니다.

### 막기 전에 먼저 멈추고, 보호자가 차단합니다

정상 링크를 위험으로 잘못 판정해도 보호자가 확인하고 판단할 여지를 남기기 위해 기본 동작은 차단이 아니라 "멈칫"으로 정했습니다. 서비스 이름 "멈칫"이 곧 이 설계입니다. 보호자 역시 알림만 받고 끝나는 관전자가 아니라 직접 개입할 수 있어야 합니다.

- 위험하면 가족 휴대폰에 경고 화면을 띄워 먼저 멈춥니다(가족 본인이 두 번 확인하면 열 수는 있습니다).
- 위험으로 판정되면 보호자에게도 알림이 가고, 보호자가 [차단하기]를 누르면 차단 정책이 가족 휴대폰에 내려가 그 링크가 기기에서 열리지 않습니다. 같은 QR 코드를 다시 찍어도 차단 화면이 뜹니다.

### 가족이 직접 검사하지 않아도 됩니다

어르신이나 취약계층이 수상한 문자를 따로 복사해 검사기에 붙여 넣기는 어렵습니다. 그래서 가족이 따로 조작하지 않아도 검사가 이루어지도록 만들었습니다.

- 문자는 받는 순간 앱이 검사하며, 장문 문자(MMS)는 문자함에서 읽어 확인합니다.
- 멈칫을 기본 브라우저로 지정하면 문자 앱에서 링크를 눌렀을 때 멈칫이 먼저 넘겨받습니다.
- QR 코드는 앱 안의 [QR 코드 확인하기]로 찍으면 되고, 멈칫을 기본 브라우저로 설정해 두면 삼성 기본 카메라로 찍어도 링크가 열리기 전에 멈칫이 먼저 받아 확인합니다.

### 어르신이 한눈에 알아보는 경고 화면

경고를 띄워도 글자가 작거나 뜻이 어려우면 멈추기 어렵습니다. 어르신과 색약 사용자를 기준으로 화면 규칙을 세웠습니다.

- 위험·주의·안전을 색만이 아니라 색과 도형(빨간 팔각형·노란 삼각형·초록 원), 글자로 함께 보여 줍니다(국가표준 KS X 3253의 "색만으로 정보 전달 금지" 반영).
- 터치 영역은 최소 60dp(약 9.5mm, KS X 3253 기준 9mm 이상), 본문 글자는 18sp 이상, 본문 글자 대비는 17.4:1로 맞췄습니다.
- 글자 크기는 앱 안에서 작게·보통·크게·아주 크게 4단계로 바꿀 수 있고, 휴대폰 설정을 따르는 다크 모드도 지원합니다.
- 화면에는 "피싱", "스미싱", "URL", "도메인" 같은 전문 용어를 쓰지 않고 "누구나 공짜로 만들 수 있는 주소예요"처럼 쉬운 말로 이유를 설명합니다.
- 확인된 위험만 "이 링크를 열지 마세요"처럼 지시형으로 쓰고, 주의는 "열기 전에 한 번 더 확인해 주세요"처럼 권하는 말로 적어 겁주거나 사용자를 탓하지 않습니다.

### 꼭 필요한 알림만 보내 알림 피로를 줄입니다

정상 문자마다 "안전합니다"를 띄우거나 애매한 판정까지 모두 푸시 알림으로 보내면, 가족도 보호자도 알림을 끄고 정작 위험한 순간을 놓치게 됩니다.

- 안전한 문자에는 아무것도 띄우지 않고 홈 화면 기록에만 조용히 쌓습니다.
- 보호자 푸시 알림은 위험이면 바로 보냅니다. 주의는 링크 없는 문자와 QR 코드일 때만 보냅니다. 링크 없는 문자는 막을 링크가 없어 보호자가 가족에게 직접 알려 주는 것이 유일한 대응이고, QR 코드는 가족이 직접 찍을 때만 생기는 알림이라 드물기 때문입니다.
- 문자 속 링크의 주의 판정에는 서버가 분석을 끝내지 못한 "분석 보류"도 섞여 있어, 푸시 없이 보호자 앱 목록에만 남깁니다.
- 홈 화면의 초록색 "모두 안전해요"는 오늘 온 문자에 위험·주의가 없고 모두 서버 판정까지 받았을 때만 표시합니다. 서버와 연결되지 않으면 초록색 표시 대신 "지금은 이 휴대폰에서만 검사하고 있어요"라고 알립니다.

### 여러 단서를 겹치고, 링크는 서버가 대신 열어 봅니다

신고된 주소 목록에는 새로 만든 주소가 아직 없고, 주소 모양만으로는 링크가 실제로 어디로 이어져 무엇을 입력하라고 하는지 알 수 없습니다. 그래서 가족 휴대폰에서 링크를 열지 않은 채 아래 순서로 단서를 겹쳐 판단합니다.

1. 보호자가 이미 막은 주소는 가족 휴대폰에서 바로 막습니다.
2. Google Safe Browsing(구글이 관리하는 알려진 악성 주소 목록)으로 신고된 주소인지 확인합니다.
3. 주소 모양과 포함된 단어로 기본 점수를 매깁니다.
4. 격리 브라우저(서버 안에 따로 떼어 둔 브라우저)가 링크를 대신 열어 이동 경로, 비밀번호 입력란, 외부로 보내는 입력 폼, 공식 브랜드 흉내 여부를 확인해 점수를 더합니다.
5. 링크가 없는 문자는 한국어 언어 모델 KcELECTRA-small을 학습시킨 문자 모델이 본문으로 판정합니다.

### 늦으면 휴대폰이 먼저 판단합니다

링크를 누른 사람을 오래 기다리게 할 수는 없습니다. 그래서 링크 하나 5초, 문자 한 통 8초, QR 하나 8초, 서버 분석 4초로 시간 제한을 두었습니다. 서버 응답이 늦으면 휴대폰 안의 규칙으로 먼저 판정한 뒤 나중에 다시 검사합니다.

### 문자 본문은 서버에 남기지 않습니다

일상 문자의 사적인 내용까지 서버에 쌓이면 개인정보 부담이 커집니다. 판정을 위해 문자 본문·발신번호·링크를 분석 서버로 보내지만(QR은 링크만 보냅니다), 운영 서버 기록과 보호자 알림에는 문자 본문이 들어가지 않습니다. 서비스 중 받은 문자로 모델을 다시 학습시키지도 않으며, 가족 휴대폰 안의 검사 기록에만 문자 원문이 남습니다. 정식 서비스로 운영하려면 개인정보 동의 절차가 필요합니다.

## 기존 서비스와 무엇이 다른가

| 서비스 | 하는 일 | 못 하는 일 |
|---|---|---|
| 후후·후스콜·에이닷·익시오 | 발신자 식별, 스팸 필터 | 문자 속 링크 판별 없음, 보호자 개념 없음 |
| 시티즌코난(경찰청) | 악성 앱 설치 검사 | 링크·문자 판별이 아님, 경고는 당사자에게만 |
| 피싱아이즈 | 보호자(가족) 알림(유료), 제휴 금융사 거래 차단 | 보호자는 알림을 받는 데서 끝남, 가족 휴대폰에 개입할 수 없음 |
| Google Family Link | 자녀 기기 관리 | 콘텐츠 필터이며 피싱 대응이 아님 |

피싱아이즈처럼 보호자에게 알림을 보내는 서비스는 이미 있습니다. 멈칫은 보호자 알림에서 그치지 않고 가족 휴대폰의 링크 열기를 막는 보호자 개입 흐름을 끝까지 잇는 구조로 설계했습니다.

참고: 2026년 7월 팀 조사 기준이며, 각 서비스의 공식 안내와 앱 스토어 설명을 바탕으로 정리했습니다.

## 이렇게 작동합니다

<p align="center">
  <img src="docs/readme/how-it-works.png" width="100%" alt="작동 방식 4단계: 1. 먼저 검사해요 → 2. 경고로 멈춰요 → 3. 보호자에게 알려요 → 4. 보호자가 막아요">
</p>

문자가 오거나 QR 코드를 찍으면 앱이 즉시 검사해 위험한 링크 앞에서 경고 화면을 띄워 먼저 멈춥니다(가족 본인이 두 번 확인하면 열 수는 있습니다). 위험으로 판정되면 보호자 휴대폰에도 푸시 알림이 갑니다. 보호자가 알림을 보고 [차단하기]를 누르면 차단 정책이 가족 휴대폰에 내려가 그 링크가 기기에서 열리지 않습니다.

### 판정은 세 단계입니다

| 판정 | 점수 (0~1) | 가족 휴대폰 | 보호자 |
|---|---|---|---|
| 위험(빨강) | 0.7 이상 | 빨간 경고 화면·멈칫 알림 | 푸시 알림 |
| 주의(노랑) | 0.4 이상 0.7 미만 | 노란 경고 화면·멈칫 알림 | 링크 없는 문자·QR만 푸시 알림 |
| 안전(초록) | 0.4 미만 | 띄우지 않음(홈 기록에만) | 알림 없음 |

### 문자가 와서 차단되기까지

```mermaid
sequenceDiagram
    autonumber
    participant F as 가족 휴대폰
    participant A as 서버2 · 분석
    participant S as 격리 브라우저
    participant O as 서버1 · 운영
    participant G as 보호자 휴대폰
    Note over F: 문자 도착 → 링크 추출<br/>보호자가 막은 주소면 여기서 바로 차단
    F->>A: 본문 · 발신번호 · 링크
    A->>A: 구글 신고 목록 · 주소 규칙 · 문자 모델
    A->>S: 링크를 대신 열어 보기
    S-->>A: 이동 경로 · 화면 글 · 입력 폼
    A-->>F: 위험 + 쉬운 말로 쓴 근거
    Note over F: 멈칫 알림<br/>링크를 누르면 빨간 경고 화면에서 멈춤
    A->>O: 위험 이벤트 보고 (본문 제외)
    O->>G: 푸시 "피보호자1 님 휴대폰에 위험한 문자가 왔어요"
    G->>O: [차단하기]
    O->>F: 푸시로 차단 정책 전달
    Note over F: 같은 링크를 다시 열면<br/>"보호자가 차단한 링크예요"
```

### 시스템 구성

```mermaid
---
config:
  flowchart:
    wrappingWidth: 260
---
flowchart TB
    subgraph GCP["Google Cloud 서버 한 대 · 컨테이너 4개"]
        AN["서버2 · 분석<br/>주소 규칙 · 문자 모델"]
        SB["격리 브라우저<br/>Playwright · Chromium"]
        CORE["서버1 · 운영<br/>판정 기록 · 가족 연결<br/>차단 정책"]
        CADDY["Caddy<br/>HTTPS 입구"]
    end
    GSB[("Google Safe Browsing")]
    FCM{{"Firebase 푸시"}}
    F["가족 휴대폰 · 멈칫 앱<br/>문자 · 장문 · QR 검사<br/>경고 · 차단 화면"]
    G["보호자 휴대폰 · 멈칫 앱"]
    AN -- "신고된 주소인가?" --> GSB
    AN -- "대신 열어 보기" --> SB
    AN -- "위험 · 주의 이벤트<br/>(본문 제외)" --> CORE
    AN <--> CADDY
    CORE <--> CADDY
    CORE --> FCM
    CADDY <-- "본문 · 발신번호 · 링크<br/>⇄ 판정 · 근거" --> F
    CADDY <-- "[차단하기] · 알림 목록" --> G
    FCM -- "차단 정책" --> F
    FCM -- "알림" --> G
```

안드로이드 앱(Kotlin·Jetpack Compose)이 문자와 QR 링크를 받아 서버로 보내면, Google Cloud 서울 리전의 서버 한 대(e2-medium)에서 컨테이너 4개가 일을 나눕니다. 입구의 Caddy가 HTTPS 요청을 두 FastAPI 서버인 운영 서버(서버1)와 분석 서버(서버2)로 넘기고, 분석 서버는 격리 브라우저(Playwright·Chromium) 컨테이너로 링크를 대신 열어 본 뒤 위험이나 주의로 판정하면 운영 서버에 보고합니다. 운영 서버는 판정 기록·가족 연결·차단 정책을 관리하고, Firebase Cloud Messaging으로 보호자에게는 알림을, 가족 휴대폰에는 차단 정책을 보냅니다.

## 결과

실제 휴대폰 두 대(가족: 갤럭시 Z 폴드, 보호자: 갤럭시 Jump2)와 클라우드 서버를 연결해 전체 흐름을 검증했습니다. 일반 문자·장문 문자·링크 없는 문자·QR 코드 모두 판정부터 보호자 알림까지 이어지는 것을 확인했고, 링크가 있는 문자와 QR 코드는 보호자 원격 차단까지 확인했습니다.

- QR 실측(실제 휴대폰): 판독 0.8초, 판정 0.3초, 보호자 알림까지 0.9초가 걸렸습니다.
- 자동 테스트(2026-11-28 제출 소스 재설치 기준): 서버1 275개 통과, 서버2 106개 통과·1개 건너뜀입니다.

문자 본문을 판정하는 문자 모델(KcELECTRA-small 기반)의 평가 결과와 한계는 아래와 같습니다. 두 모델 모두 같은 평가셋 326건(정상 238건, 스미싱 88건)으로 평가했습니다. 여기서 정밀도는 위험으로 판정한 문자 중 실제 스미싱 비율, 재현율은 실제 스미싱 중 탐지한 비율, F1은 두 값의 조화평균, 오탐률은 정상 문자를 위험으로 잘못 판정한 비율입니다.

| 모델 | 성능 | 한계 |
|---|---|---|
| 배포 서버 모델 `B0F2_FinFamily` (KcELECTRA-small 기반, 금융·가족 사칭 보완 구조 추가, 학습 7,061건) | 스미싱 88건 중 77건 탐지(재현율 87.5%), 정상 오탐 2건 | 가족 사칭 16건은 모두 잡았으나 금융 사칭 12건 중 6건만 탐지(카드 승인·전화 유도 문자에 약함). 87.5%는 문자 모델 하나의 재현율이고 앱 전체 탐지율이 아님. 평가셋은 모델을 고를 때 여러 번 쓴 개발용이라 독립된 시험 결과가 아니며, 모델 가중치는 용량 때문에 레포에 없음 |
| 레포 포함 B0 모델 (임계값 0.5, 학습 6,525건) | 정밀도 97.44%, 재현율 86.36%, F1 91.57%, 오탐률 0.84%(2건) / seed 3개 평균 F1 88.52% ± 3.69% | 학습과 겹치지 않는 외부 택배·지원금·부고 문자 592건에서는 재현율 1.69%로, 학습에 없는 유형에 약함 |

상세 내용은 [B0 보고서](ml/models/kcelectra_small/REPORT.md), [KcELECTRA-base 비교 실험](ml/model/base-KcELECTRA/REPORT.md), [데이터 설명](ml/data/README.md)에 있습니다.

<details>
<summary><b>날짜별 검증 기록</b></summary>

| 날짜 | 검증 내용 |
| --- | --- |
| 2026-10-09 | 실제 안드로이드 휴대폰 2대 QA(갤럭시 Z 폴드 = 가족, 갤럭시 Jump2 = 보호자) |
| 2026-10-13 | 클라우드 서버 연동 문자 수신 → 보호자 푸시 → 차단 흐름 검증 |
| 2026-10-15 | 링크 없는 스미싱 의심 문자 판정 검증 |
| 2026-10-25 | QR 코드 링크 사전 검사 및 보호자 알림 검증 |
| 2026-11-28 | GCP 배포 서버 상태·버전과 시험 문구 판정 확인. 맥에서 제출 소스만으로 재설치해 테스트 통과(서버1 275개 통과, 서버2 106개 통과·1개 건너뜀). 키 없는 로컬 서버 + 에뮬레이터 2대로 위험 판정 → 보호자 `[차단하기]` → 차단 화면까지 확인 |

Windows 명령은 실제 Windows PC에서 실행해 보지 못했습니다.

</details>

## 한계와 다음 과제

- 보호자-가족 연결과 기기 ID가 시연용으로 고정되어 있어 여러 사람이 동시에 설치하면 보호자 알림이 마지막에 등록한 기기로 갑니다. 연결 코드 입력 기능이 필요합니다.
- 카드 승인이나 전화 유도 같은 금융 사칭 문자 데이터를 더 모아야 합니다.
- 오래 쉬던 서버의 첫 요청은 시간 제한을 넘어 정상 링크도 "분석 보류(주의)"로 나올 수 있습니다.
- 통신사 채팅(RCS) 메시지는 안드로이드 문자 수신 신호가 생기지 않아 받지 못합니다.
- 카카오톡 같은 메신저 앱 안의 자체 브라우저로 연 링크는 기본 브라우저를 거치지 않아 잡지 못합니다.
- 서버에 한 번 설정한 차단을 해제하는 기능이 없습니다.
- 문자 읽기 권한 정책 때문에 플레이 스토어보다 원스토어나 통신사·지자체 제휴가 현실적인 배포 경로입니다.
- 판정할 때 문자 본문을 분석 서버로 보내므로 정식 서비스 전 개인정보 동의 절차가 필요합니다.
- 배포 서버 모델과 시연 영상 일부를 녹화한 맥 서버 모델이 달라 링크 없는 같은 문구라도 판정이 다를 수 있습니다.

## 직접 실행해 보기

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

GCP 배포 서버는 팀 크레딧으로 운영했으며, 공개 사본에서는 주소를 가렸습니다. 직접 실행하려면 아래 <b>방법 B(로컬 실행)</b>를 사용합니다.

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

- **앱**: Kotlin 2.0.21, Jetpack Compose BOM 2024.12.01, Room(SQLite) 2.6.1, Retrofit 2.11.0, OkHttp 4.12.0, Firebase BOM 33.7.0(Cloud Messaging), ZXing Android Embedded 4.3.0 / `minSdk` 26(Android 8.0), `targetSdk` 34, `compileSdk` 35 / JDK 17, Gradle 8.10.2, Android Gradle Plugin 8.7.3
- **서버1**: Python 3.12, FastAPI 0.141.1, uvicorn 0.52.4, pydantic 2.13.5, firebase_admin 7.5.0, SQLite
- **서버2**: Python 3.12, FastAPI 0.141.1, torch 2.6.0+cpu, transformers 4.57.6
- **격리 브라우저**: Playwright 1.55.0, Chromium 140.0.7339.16
- **배포**: Docker Compose, Caddy 2.11.7(HTTPS 인증서 자동 발급)

## 레포 구조

| 폴더 | 설명 | 담당 |
| --- | --- | --- |
| [android/](android/) | 안드로이드 앱(Kotlin, Jetpack Compose) | 류도형 |
| [server/](server/) | 서버1 운영 서버(Core: API·DB·FCM·정책) | 이미르 |
| [server2/](server2/) | 서버2 분석 서버(Analysis), `server2/sandbox/`는 격리 브라우저 | 노가언 |
| [ml/](ml/) | 문자 모델 학습·평가 코드와 설정 | 김대연·국지호 |
| [docs/](docs/) | API 계약·역할 분담·서버 연동·앱 UX/디자인 문서 | - |
| [guides/](guides/) | 프로젝트 개요·기술 리뷰·Git 가이드 | - |
| [deliverables/](deliverables/) | 최종 산출물(발표·포스터·제출 서류·시연 영상·상장) | - |

## 레포에 넣지 않은 것

- **비밀 값**: `.env`, Firebase 서비스 계정 파일, Google Safe Browsing API 키, 서버 간 키, 격리 브라우저 토큰(비밀 값은 원래부터 레포에 없으며, `.env.example`에는 비밀 값 없는 예시만 포함합니다)
- **개인정보 및 대용량 파일**: 팀원 휴대폰의 실제 문자 데이터(원본, 이름·전화번호를 가린 통합본 `ml/data/collected/dataset_20260824.csv`, 라벨 파일 `ml/labels/*.csv`), 문자 모델 가중치, APK 파일, 서버 데이터베이스 파일
- **문서 내 비식별·가림 처리 및 개발 기록**: 최종 결과보고서의 학번 뒤 세 자리를 가렸고, README와 실행 매뉴얼의 배포 서버(GCP) 주소는 `<GCP-IP>`로 가렸습니다. 커밋 기록과 PR 24개는 비공개 레포에 있으며 공개 사본에는 최종 상태만 올렸습니다.
- **참고**: 앱 키(`meomchitApiKey`)는 공개 사본에서 임시 값(`changeme-app-key`)으로 바꾸었습니다(`android/gradle.properties`, `android/app/build.gradle.kts`, `docs/API_CONTRACT.md`). 로컬 실행 때는 서버1 `.env`의 `APP_API_KEY`를 앱과 같은 값으로 맞추면 됩니다.

## 산출물과 문서

| 산출물 | 파일 | 비고 |
| --- | --- | --- |
| 최종 제출 발표자료 | [멈칫_최종발표_시연2분34초.pptx](deliverables/final-submission/멈칫_최종발표_시연2분34초.pptx) | 16장, 7쪽에 시연 영상 2분 34초 내장, 2026-11-29 제출 |
| 시연 영상 | [멈칫_시연영상_2분34초.mp4](deliverables/final-submission/멈칫_시연영상_2분34초.mp4) | 2분 34초, 2560×1440 |
| 최종 결과보고서 | [캡스톤디자인_4조_멈칫_최종보고서.hwp](deliverables/final-submission/캡스톤디자인_4조_멈칫_최종보고서.hwp) | HWP, 8쪽, 학번 뒤 세 자리를 가린 사본 |
| 실행 매뉴얼 및 구동 환경 설명서 | [실행방법_및_구동환경.md](deliverables/final-submission/실행방법_및_구동환경.md) | 2026-11-28 기준 제출본(`meomchit-source/`는 이 레포 루트에 해당, `apk/`는 제출 압축본 기준) |
| GTEC 최종 발표 | [멈칫_GTEC_최종발표_15장.pdf](deliverables/presentation/멈칫_GTEC_최종발표_15장.pdf) | 15장, 2026-11-25, 원본 `.pptx` 같은 폴더 |
| GTEC 전시 포스터 최종 | [멈칫_GTEC_A1포스터_ver2.0.pdf](deliverables/poster/멈칫_GTEC_A1포스터_ver2.0.pdf) | A1 ver2.0, 원본 `.pptx` 및 이전 판(ver1.0·ver1.1·합의반영본) 같은 폴더 |
| GTEC 우수상 상장 | [멈칫_GTEC_우수상_상장.jpg](deliverables/award/멈칫_GTEC_우수상_상장.jpg) | 2026 GTEC Design & Engineering Fair, 2026-12-01, 경기과학기술대학교 앵커 사업단장 수여, 상장 사진 |

### 주요 문서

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
