# android — 멈칫 앱 (네이티브 Kotlin)

프론트엔드(앱). 사용자가 실제로 보는 앱이 여기 들어갑니다.
오너는 **류도형(팀장) 한 명** — UI·UX와 탐지 배관을 같이 가진다.

> 📐 **코드 쓰기 전에 기획부터** → **[docs/app/](../docs/app/)**
> 화면 명세는 [APP_UX_SPEC](../docs/app/APP_UX_SPEC.md), 색·크기는 [DESIGN](../docs/app/DESIGN.md),
> 작업 순서는 [APP_DEV_PROCESS](../docs/app/APP_DEV_PROCESS.md).

> ⚠️ **네이티브 Android(Kotlin)로 확정.** React Native 아님.
> 이유: SMS `BroadcastReceiver`, `NotificationListenerService`(카톡 알림 읽기), 오버레이(`SYSTEM_ALERT_WINDOW`)는 네이티브 필수이고 iOS는 원천 불가. ([PLAN_REVIEW 3절](../guides/PLAN_REVIEW.md))

## 담당 범위 — 류도형(팀장) 단독 오너

> 역할의 단일 기준은 [docs/TEAM_ROLES](../docs/TEAM_ROLES.md)(2026-09-01 확정). 여기는 앱 쪽 요약만 둔다.

**앱 UI·UX** (Claude가 Compose 코드 지원) → [APP_UX_SPEC](../docs/app/APP_UX_SPEC.md) · [DESIGN](../docs/app/DESIGN.md)
- 신호등 경고 UI (색+아이콘+텍스트) + 자세히 보기(Bottom Sheet)
- 보호자 연동 화면 (페어링 · 원격 차단 요청 UI)
- FCM **수신·표시** (보호자 알림 / 정책 동기화)

**앱 탐지 배관** (Claude가 Kotlin 코드 지원)
- SMS URL 감지 (`BroadcastReceiver`, `RECEIVE_SMS`) · 장문 문자(LMS)·MMS 는 도착 알림 뒤 문자 앱의 보관함에서 읽는다 (`RECEIVE_MMS`·`READ_SMS`)
- 카톡 링크 감지 (`NotificationListenerService` — 알림 읽기)
- QR 스캔 (ZXing) — 큐싱 대응
- 1차 온디바이스: 로컬 화이트리스트/차단목록 → `gsb-check`(서버 2) → 키워드·URL패턴
- 서버 `/v1/analyze` 호출부(Retrofit 등) · 로컬 정책 캐시(Room)

### 경계선 — 여기서 하지 않는 것

| 주제 | 앱(팀장) | 서버 |
|---|---|---|
| FCM | 수신 · 알림 표시 | 발송 · 토큰 · 정책 = **서버 1 (이미르)** |
| 정책 · 화이트리스트 | Room 캐시 · 적용 | 원본 DB · 엔드포인트 = **서버 1 (이미르)** |
| 원격 차단 | 보호자 앱 화면 | 정책 DB · 엔드포인트 = **서버 1 (이미르)** |
| URL 분석 | 호출 · 결과 표시 | 리디렉션 · 메타데이터 · GSB · 점수 서빙 = **서버 2 (노가언)** |

앱 ↔ 서버 계약을 바꿔야 하면 팀장 ↔ 미르 합의 후 [API_CONTRACT](../docs/API_CONTRACT.md)를 먼저 고친다.

## 서버 연동
- 실서버 없이도 개발 가능: [`server/`](../server/) mock 서버를 `uvicorn app.main:app --reload` 로 띄우고 `http://<PC-IP>:8000` 로 호출.
- 계약: [`docs/API_CONTRACT.md`](../docs/API_CONTRACT.md)

## 데모/배포 주의 ([PLAN_REVIEW 7절](../guides/PLAN_REVIEW.md))
- SMS 리더는 Google Play 배포 제약, 카톡은 NotificationListener로 접근성 정책 회피 → **사이드로드(APK) 데모** 전제.
- 데모 기기: **알림 접근 권한**(NotificationListener) + SMS 수신 권한 사전 허용.
- 시연 메인 = SMS 감지 + URL 판별 + 경고 화면. 카톡 감지는 보조.
  > ⚠️ 예전엔 "오버레이 경고"라고 적혀 있었으나, **P0는 알림 + 경고 화면**으로 확정했다.
  > 오버레이는 리허설에서 필요할 때만 얹는다 ([APP_UX_SPEC 1절](../docs/app/APP_UX_SPEC.md)).

## 빌드

Android Studio 없이 CLI 로만 돈다.

```bash
cd android
./gradlew assembleDebug                                       # gradle 이 아니라 ./gradlew
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.meomchit/.MainActivity          # 설치 후 반드시 1회 실행(아래 참조)
adb shell cmd role add-role-holder android.app.role.BROWSER com.meomchit   # 링크 가로채기 켜기
adb shell pm grant com.meomchit android.permission.RECEIVE_SMS             # 문자 검사 켜기 (아래 둘까지 셋 다 있어야 관문 통과)
adb shell pm grant com.meomchit android.permission.RECEIVE_MMS             #   장문 문자(LMS)·MMS 도착 알림
adb shell pm grant com.meomchit android.permission.READ_SMS                #   장문 문자 본문 읽기
adb shell am start -n com.meomchit/.MainActivity          # 권한을 준 뒤 한 번 더 앞으로 — 장문 문자는 이때부터 온 것을 검사한다
adb shell pm grant com.meomchit android.permission.POST_NOTIFICATIONS      # 알림 켜기
adb emu sms send 01012345678 "[Web발신] 국민지원금 안내 http://kbstarr-security.tk/login"
tools/mms.py "[Web발신] 80바이트를 넘는 장문 문자 … http://kbstarr-login.xyz/verify"   # 장문 문자 흉내(root 되는 에뮬레이터)
adb logcat -d -s "Meomchit:*"
./gradlew testDebugUnitTest                                # 단위 테스트 96개
```

> ⚠️ **설치 직후 앱을 한 번 실행하지 않으면 문자가 오지 않는다.** `stopped` 상태의 앱은
> 시스템이 브로드캐스트 대상에서 아예 제외한다 — 로그도 안 남는 무성 실패다.
> 사용자가 설정에서 "강제 중지"를 눌러도 같은 상태가 되고, 그때 앱 화면은 멀쩡해 보인다.

AGP 8.7.3 / Gradle 8.10.2 / Kotlin 2.0.21 / KSP 2.0.21-1.0.28 / **compileSdk 35**(34 아님) /
targetSdk 34 / minSdk 26. 버전은 `gradle/libs.versions.toml` 에만 적는다.

**material3 를 의존성에 넣지 않는다.** `foundation` + `ui` 만 쓰고 자체 컴포넌트로 화면을
만든다 — Card·TopAppBar·MaterialTheme 을 실수로도 못 쓰고, 템플릿 보라색이 남을 코드 경로가
물리적으로 존재하지 않는다. 디자인 토큰은 `ui/theme/` 에 코드로 고정돼 있고
근거는 [DESIGN.md](../docs/app/DESIGN.md) 다.

## 개발용 UI 규칙 — 보라색이 보이면 제품이 아니다

앱을 켰을 때 화면 맨 위에 **보라색 띠**가 있으면 그건 개발용 빌드다.
띠 안에서 [이전]/[다음] 으로 홈 화면의 상태 14가지를 넘겨볼 수 있다.

```
┌────────────────────────────────────────────┐
│ 개발용 · 시연 빌드에는 없음                  │  ← #6650A4
│ 1/14  실제 데이터            [이전] [다음]  │
│ API: mock    [문자 주입] [푸시 주입] [서버 끊기] │
└────────────────────────────────────────────┘
```

- **[문자 주입]** — 캔 문자를 `ScanPipeline` 에 흘려 넣는다. `adb emu sms send` 와
  **같은 경로**를 타므로(리시버를 흉내 내지 않는다) 여기서 확인한 동작은 실제 문자에서도 같다.
  에뮬레이터가 없는 실기기 리허설에서 문자를 기다리지 않으려고 만들었다.
- **[푸시 주입]** — FCM 을 흉내 내 `PushInbox` 에 넣는다(보호자면 위험 감지, 자녀면 정책 갱신). `adb shell am broadcast -a com.meomchit.dev.PUSH` 와 같은 경로다.
- **[서버 끊기]** — mock 을 통째로 끊는다(핫스팟이 끊긴 시연 재현). 엔드포인트 왕복 자체검사였던 [API 검사]는 서버 연동이 끝나 2026-10-25 지웠다.

`#6650A4` 는 Android Studio Compose 템플릿의 기본 보라색이고 **디자인 시스템이 금지한 색**이다
([Color.kt](app/src/main/java/com/meomchit/ui/theme/Color.kt) 팔레트 19개 어디에도 없다).
그래서 개발용 전용으로 예약했다. 규칙은 한 줄이다:

> **보라색이 보이면 제품이 아니라 개발용이다.**

발표 자료나 시연 영상에 이 띠가 들어가 있으면 잘못된 빌드를 쓴 것이다. 눈에 띄라고 그 색을 골랐다.

**시연·발표용 빌드 (띠 없음)**
```bash
./gradlew assembleDebug -PmeomchitUiPlayground=false
```
게이트는 `BuildConfig.UI_PLAYGROUND` 이고 **`BuildConfig.DEBUG` 를 쓰지 않는다** —
시연 APK 자체가 debug 빌드(사이드로드)라 `DEBUG` 는 이 프로젝트에서 게이트가 될 수 없다.

개발용 코드는 [`dev/`](app/src/main/java/com/meomchit/dev/) 안에만 있고, 조립은 `MainActivity`
에서만 한다. `HomeScreen` 같은 제품 컴포저블에는 개발용 코드가 한 줄도 없다.
`dev/` 는 제품 팔레트(`ui/theme`)를 가져다 쓰지 않는다 — 색이 섞이면 이 규칙이 무너진다.

### 홈 화면 상태 10가지

| # | 상태 | 무엇을 확인하나 |
|---|---|---|
| **1** | **실제 데이터** | **Room 이력·실제 권한. 하드코딩이 아니다** |
| 2 | 연결됨·위험1 | 기본 화면 |
| 3 | 연결됨·위험0 | 위험이 없는 날 — 유채색이 거의 없다 |
| 4 | 보호 꺼짐(브라우저) | 기본 브라우저 미등록 |
| 5 | 보호 꺼짐(문자) | 문자 권한(`RECEIVE_SMS`·`RECEIVE_MMS`·`READ_SMS`) 중 빠진 것이 있음 |
| 6 | 보호 꺼짐(알림) | `POST_NOTIFICATIONS` 없음 |
| 7 | 미연결 | 보호자 연결 전 |
| 8 | 이력 0건 | 빈 상태 |
| 9 | 서버 없음 | 온디바이스 판정으로 축소 동작 |
| 10 | 첫 실행 | 미연결 + 기록 없음 + 문자 권한 없음 |

1번은 실제 데이터라 `adb emu sms send` 로 문자를 넣으면 여기에 쌓인다.
2번부터는 하드코딩이다 — "위험 0건인 날"이나 "이력 0건"은 실제 데이터로 만들어낼 수 없다.

**관문(4·5·6번)은 한 번에 하나만 뜬다.** 문자 → 알림 → 기본 브라우저 순으로,
막힌 첫 번째 것만 헤더에 나오고 버튼도 하나다(APP_UX_SPEC S1).
개발용으로 강제 전환하지 않아도 실제 권한 상태가 그대로 반영된다.

## TODO
- [x] Gradle 프로젝트 생성 (Kotlin · Compose · minSdk 26 · targetSdk 34) — 2026-09-02
- [x] **①.5 스파이크** — ✅ 성공. 문자 앱 링크 탭 → 차단 화면 E2E 확인.
      단 intent-filter 만으론 부족하고 **`ROLE_BROWSER` 보유가 필수**
      ([APP_DEV_PROCESS ①.5 결과](../docs/app/APP_DEV_PROCESS.md))
- [x] ② 서버 계약 mock 배선 — ✅ mock 13/13 왕복. 실서버 7/13
      ([API_CONTRACT 9절](../docs/API_CONTRACT.md))
- [x] **③ SMS 감지** — ✅ 리시버·URL 추출·1차 온디바이스·`/v1/analyze`·알림·Room 이력.
      `adb emu sms send` → logcat 판정 확인. 홈 "최근 검사"가 실제 이력이 됐다
      ([APP_DEV_PROCESS ③ 결과](../docs/app/APP_DEV_PROCESS.md))
- [x] **④ (a) 신호등 UI** — ✅ 알림 탭 → S3 경고 화면 + S4 상세. 🔴/🟡 전면 배경,
      "그래도 열기" 2단계 확인, 리디렉션 체인 표시
      ([APP_DEV_PROCESS ④ 결과](../docs/app/APP_DEV_PROCESS.md))
- [ ] ④ (b) 링크 탭 → S3 (③ 판정을 캐시에 넣는 배관 — ⑥과 같은 자리)

## 화면 확인 명령 (④에서 추가)

```bash
# 글꼴 200% 에서 레이아웃이 깨지는지
adb shell settings put system font_scale 2.0   # 확인 후 1.0 으로 되돌린다

# 색을 빼도 신호가 구분되는지 — screencap 은 색보정 이전을 찍으므로 로컬에서 변환한다
adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png
sips --matchTo '/System/Library/ColorSync/Profiles/Generic Gray Profile.icc' s.png --out mono.png

# 터치 영역 60dp 를 눈이 아니라 좌표로 확인
adb shell uiautomator dump /sdcard/ui.xml && adb shell cat /sdcard/ui.xml
```

## 단위 테스트 (③에서 신설)

```bash
./gradlew testDebugUnitTest
```

**오탐 경계만 테스트한다.** 화면·알림·Room 은 에뮬레이터에서 눈으로 보이지만
"정상 문자를 위험으로 오인하는가"는 문자 몇 통 넣어서는 안 보인다. 그리고 그 오탐이
이 제품의 유일한 실패 모드다 — 고령 사용자가 정상 문자마다 경고를 받으면 앱을 지운다.

규칙은 팀 코퍼스(`ml/data/collected/dataset_20260824.csv`, 정상 5,514 · 스미싱 170)로 골랐다.
서버 `url_pattern.py` 이식본은 정상 문자의 **15.4%** 에 경고를 띄웠고 지금은 **0.02%(1건)** 다.
`OnDeviceHeuristicTest` 의 "경고하면 안 되는 것" 케이스가 그 15.4%를 만들던 실제 주소들이라,
규칙을 늘릴 때 거기가 깨지면 그 규칙은 넣으면 안 되는 것이다.

> Compose 로 확정된 이유는 [DESIGN.md](../docs/app/DESIGN.md) 의 토큰(60dp 터치영역,
> fontScale 200% 대응)을 코드로 강제하기 쉬워서다. `minimumInteractiveComponentSize()` 가
> 48dp 라 그대로 쓰면 안 된다는 것도 거기 적혀 있다.
