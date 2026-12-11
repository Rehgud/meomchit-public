<p align="center"><a href="README.md">한국어</a> · <b>English</b></p>

<p align="center">
  <img src="docs/readme/en/hero.png" width="100%" alt="Meomchit — Pause first. Guardians block. Red warning screen on the family phone and alert screen on the guardian phone">
</p>

Meomchit (MEOMCHIT / 멈칫) is an Android app and analysis server that inspects links inside QR codes or SMS/MMS messages on a family member's phone before they are opened, pauses the user at a warning screen if risky, and notifies a guardian. Both the guardian and the family member install the same app and simply select their role on the first screen ("Protect This Phone" / "Watch Family's Phone"). It was built by Team 4, Department of Artificial Intelligence, Gyeonggi University of Science and Technology (GTEC), from July to November 2026 as a capstone design graduation project and research prototype presented at the GTEC final presentation on 2026-11-25. On 2026-12-01, it received the [2026 GTEC Design & Engineering Fair Excellence Award](deliverables/award/멈칫_GTEC_우수상_상장.jpg) from GTEC.

<p align="center">
  <a href="deliverables/award/멈칫_GTEC_우수상_상장.jpg"><img src="https://img.shields.io/badge/2026%20GTEC%20Design%20%26%20Engineering%20Fair-Excellence%20Award-937000" alt="Excellence Award, 2026 GTEC Design &amp; Engineering Fair"></a>
  <br>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin, Jetpack Compose">
  <img src="https://img.shields.io/badge/FastAPI-Python%203.12-009688?logo=fastapi&logoColor=white" alt="FastAPI, Python 3.12">
  <img src="https://img.shields.io/badge/Text%20Model-KcELECTRA--small-8E0000" alt="Text Model KcELECTRA-small">
  <img src="https://img.shields.io/badge/Capstone%20Design-2026-1A1A1A" alt="Capstone Design 2026">
</p>

> **Public Copy Notice**: This repository is a public copy reflecting the final state of a private repository (the development commit history and 24 PRs remain in the private repository).
> Real SMS datasets (`ml/data/collected/dataset_20260824.csv`, `ml/labels/*.csv`) were excluded, so the `ml/` training and evaluation scripts cannot be run as-is. The app key (`meomchitApiKey`) was replaced with a placeholder (`changeme-app-key`), and the deployed server (GCP) address is masked as `<GCP-IP>`.
> To run the project yourself, follow <b>Method B (Local Run)</b> under [Running It Yourself](#running-it-yourself) below, and set `APP_API_KEY` in Server 1 `.env` to match the app's value.

## At a Glance

<p align="center">
  <img src="docs/readme/en/store-1.png" width="32%" alt="Explain the risk before it opens — Red warning screen 'Dangerous link' on the family phone">
  <img src="docs/readme/en/store-2.png" width="32%" alt="If uncertain, warn without fear — Yellow warning screen 'Link needs checking' on the family phone">
  <img src="docs/readme/en/store-3.png" width="32%" alt="Scan a QR code, checked on server — QR scanner and red warning screen on the family phone">
</p>
<p align="center">
  <img src="docs/readme/en/store-4.png" width="32%" alt="Alert guardians only when needed — Guardian home screen showing 'A dangerous text arrived on 피보호자1's phone' and alert list">
  <img src="docs/readme/en/store-5.png" width="32%" alt="Guardian decides, link won't open — Guardian screen 'Blocked' and family screen 'Link blocked by guardian'">
  <img src="docs/readme/en/store-6.png" width="32%" alt="No taps needed, checked quietly — Family phone home screen showing 'All safe'">
</p>

The images above are screenshots captured on Android emulators (mostly using development builds populated with sample data). The app UI itself is Korean-only (translated into English in this document for clarity), and "피보호자1" (Protected Member 1) and "보호자1" (Guardian 1) shown on screen are demo names.

## Why We Built It

According to the Korea Information System of Criminal Justice Services (KICS), damages from smishing (fraud targeting personal data or money via deceptive links in text messages) grew roughly 50-fold over four years, from KRW 1.1 billion in 2020 to KRW 54.6 billion in 2024—up about 3.8-fold in a single year from 2023 (KRW 14.4 billion). Statistics from the Korean National Police Agency's National Office of Investigation (NOI) also show that adults aged 60 and older accounted for the largest share of voice phishing victims at 37.6%.

Even as detection techniques continue to emerge, financial losses are growing faster. Existing responses share key limitations:

- Warnings usually stop at the recipient's own screen. If the recipient cannot understand the warning or act on it, harm still follows.
- Requiring vulnerable users to copy a link or message and paste it into a checker is itself a high barrier.
- Even apps that notify a guardian cannot directly stop a link from opening on the family member's phone.

## Design Intent

Because a student team cannot compete with telecom carriers on data scale, Meomchit competes not on detection accuracy but on what happens after a warning: the intervention flow. The core principle is: "Guardians decide; the family phone blocks."

### Pause First, Then Let Guardians Block

To leave room for a guardian to review and decide even if a legitimate link is misclassified as dangerous, the default action is a pause—not outright blocking. The app's name, "Meomchit" (meaning "hesitate / pause"), reflects this design. Guardians should also be able to step in directly rather than remaining passive observers who only receive alerts.

- When a link is risky, a warning screen pauses the user on the family phone (the family member can still open it after confirming twice).
- When flagged as Danger, the guardian is also notified; if the guardian taps [Block], a block policy is pushed to the family phone so that link cannot be opened on that device. Scanning the same QR code again also brings up the blocked screen.

### No Manual Checking Required for Family Members

Older adults or vulnerable users struggle to copy suspicious messages into a separate checker. Meomchit is built so inspection happens without extra user steps.

- SMS messages are checked the moment they arrive, and MMS messages are read from the inbox for inspection.
- With Meomchit set as the default browser, links tapped in the messaging app go to Meomchit first.
- QR codes can be scanned with [Check QR Code] inside the app, and with Meomchit set as the default browser, even codes scanned with Samsung Camera are routed through Meomchit first.

### Warning Screens Designed for Older Adults

Even a warning fails to stop users if the text is too small or hard to understand. The UI rules were designed around older adults and users with color vision deficiency.

- Danger, Caution, and Safe are conveyed through shape and text alongside color (red octagon, yellow triangle, green circle), reflecting Korean Industrial Standard KS X 3253 ("do not convey information by color alone").
- Touch targets are at least 60dp (about 9.5mm; KS X 3253 specifies 9mm or larger), body text is at least 18sp, and body text contrast is 17.4:1.
- Text size can be adjusted in-app across four levels (Small, Medium, Large, Extra Large), and dark mode follows system settings.
- The screens avoid jargon like "phishing", "smishing", "URL", or "domain", explaining reasons in plain words such as "This is an address anyone can create for free."
- Imperative wording like "Do not open this link" is used only for Danger verdicts, while Caution uses gentle advice such as "Please double-check before opening" so users are neither frightened nor blamed.

### Sending Only Essential Alerts to Prevent Alert Fatigue

Showing "Safe" popups for every normal text or pushing every borderline verdict causes both family members and guardians to mute notifications and miss real threats.

- Safe messages trigger no popup or notification and are quietly logged in the home screen history.
- Guardian push notifications are sent immediately for Danger. For Caution, they are sent only for linkless SMS and QR codes: a linkless SMS has no link to block, so the guardian contacting the family member directly is the only response, and QR alerts are rare because they occur only when the family member scans a code themselves.
- Caution verdicts for links inside SMS can include "Analysis Pending" cases where the server could not finish inspection, so they appear only in the guardian app's list without a push notification.
- The green "All safe" badge on the home screen is shown only when today's messages have no Danger or Caution verdicts and all have received server verdicts. When disconnected from the server, it instead displays "Checking on this phone only right now."

### Layering Multiple Signals and Opening Links on the Server

Newly created URLs are not yet on blocklists, and a URL's appearance alone does not reveal where it redirects or what it asks the user to enter. Without opening the link on the family phone, Meomchit combines signals in this order:

1. URLs already blocked by the guardian are blocked immediately on the family phone.
2. Google Safe Browsing (Google's list of known malicious URLs) is queried to check if the address has been reported.
3. A base score is calculated from the URL's structure and keywords.
4. An isolated browser (a sandboxed browser running separately on the server) opens the link to inspect redirect chains, password inputs, external form submissions, and brand impersonation, adding to the score.
5. Linkless SMS messages are evaluated on their text body by a classifier fine-tuned from the Korean language model KcELECTRA-small.

### Falling Back to On-Device Rules When Slow

Users who tap a link cannot be kept waiting for long. Timeouts are capped at 5 seconds per link, 8 seconds per SMS, 8 seconds per QR code, and 4 seconds for server analysis. If the server is slow, on-device rules produce an initial verdict first and the item is re-checked afterward.

### SMS Bodies Are Not Stored on Servers

Storing private everyday messages on a server raises privacy concerns. While the SMS body, sender number, and links are sent to the Analysis Server (Server 2) for evaluation (only the link is sent for QR), SMS bodies are excluded from Core Server (Server 1) logs and guardian notifications. Incoming messages are not used to retrain production models, and original SMS text remains only in the inspection history on the family phone. Operating as a public service would require a formal privacy consent process.

## How It Differs from Existing Services

| Service | What It Does | What It Cannot Do |
|---|---|---|
| WhoWho (후후) · Whoscall · A. (에이닷) · ixi-O (익시오) | Caller ID, spam filtering | No link inspection inside SMS, no guardian role |
| Citizen Conan (시티즌코난, Korean National Police Agency) | Checks for installed malicious apps | Does not inspect SMS/links; warnings go only to the device owner |
| Phishing Eyes (피싱아이즈) | Guardian (family) alerts (paid), blocks transactions at partner financial institutions | Guardian involvement ends at receiving alerts; cannot intervene on the family phone |
| Google Family Link | Child device management | Content filtering, not anti-phishing intervention |

Services that send alerts to guardians, like Phishing Eyes (피싱아이즈), already exist. Meomchit is designed to go beyond notifications and complete the guardian intervention loop by blocking links on the family member's phone.

Note: Based on team research as of July 2026, compiled from each service's official guides and app store descriptions.

## How It Works

<p align="center">
  <img src="docs/readme/en/how-it-works.png" width="100%" alt="How it works in 4 steps: 1. Check First → 2. Pause & Warn → 3. Alert Guardian → 4. Guardian Block">
</p>

When an SMS arrives or a QR code is scanned, the app inspects it immediately and pauses the user at a warning screen before a risky link opens (the family member can still open it after confirming twice). If flagged as Danger, a push notification is also sent to the guardian's phone. When the guardian taps [Block], a block policy is pushed to the family phone so that link cannot be opened on that device.

### Three Verdict Levels

| Verdict | Score (0–1) | Family Phone | Guardian |
|---|---|---|---|
| Danger (Red) | 0.7 or higher | Red warning screen · Meomchit notification | Push notification |
| Caution (Yellow) | 0.4 to under 0.7 | Yellow warning screen · Meomchit notification | Push notification for linkless SMS & QR only |
| Safe (Green) | Under 0.4 | No popup (home history only) | No notification |

### From Message Arrival to Blocking

```mermaid
sequenceDiagram
    autonumber
    participant F as Family Phone
    participant A as Server 2 · Analysis
    participant S as Isolated Browser
    participant O as Server 1 · Core
    participant G as Guardian Phone
    Note over F: SMS arrives → extract link<br/>Block immediately here if guardian-blocked
    F->>A: Body · Sender · Link
    A->>A: Safe Browsing · URL rules · Text model
    A->>S: Open link remotely
    S-->>A: Redirects · Page text · Input forms
    A-->>F: Danger + plain-language reasons
    Note over F: Meomchit notification<br/>A tapped link stops at the red warning screen
    A->>O: Report Danger event (body excluded)
    O->>G: Push "A dangerous text arrived on 피보호자1's phone"
    G->>O: [Block]
    O->>F: Push block policy
    Note over F: Re-opening the same link shows<br/>"Link blocked by guardian"
```

### System Architecture

```mermaid
---
config:
  flowchart:
    wrappingWidth: 260
---
flowchart TB
    subgraph GCP["Single Google Cloud VM · 4 Containers"]
        AN["Server 2 · Analysis<br/>URL rules · Text model"]
        SB["Isolated Browser<br/>Playwright · Chromium"]
        CORE["Server 1 · Core<br/>Verdict logs · Family link<br/>Block policy"]
        CADDY["Caddy<br/>HTTPS Gateway"]
    end
    GSB[("Google Safe Browsing")]
    FCM{{"Firebase Push"}}
    F["Family Phone · Meomchit App<br/>SMS · MMS · QR checks<br/>Warning · Block screens"]
    G["Guardian Phone · Meomchit App"]
    AN -- "Reported URL?" --> GSB
    AN -- "Open remotely" --> SB
    AN -- "Danger · Caution event<br/>(body excluded)" --> CORE
    AN <--> CADDY
    CORE <--> CADDY
    CORE --> FCM
    CADDY <-- "Body · Sender · Link<br/>⇄ Verdict · Reasons" --> F
    CADDY <-- "[Block] · Alert list" --> G
    FCM -- "Block policy" --> F
    FCM -- "Alert" --> G
```

When the Android app (Kotlin · Jetpack Compose) captures an SMS or QR link and sends it to the server, four containers on a single Google Cloud VM (e2-medium, Seoul region) share the workload. Caddy at the gateway routes HTTPS requests to two FastAPI servers: the Core Server (Server 1) and the Analysis Server (Server 2). Server 2 opens links inside an isolated browser container (Playwright · Chromium) and reports Danger or Caution events to Server 1. Server 1 manages verdict logs, family links, and block policies, and uses Firebase Cloud Messaging to deliver alerts to the guardian and block policies to the family phone.

## Results

The end-to-end flow was verified with two physical phones (Family: Galaxy Z Fold, Guardian: Galaxy Jump2) connected to the cloud server. Standard SMS, MMS, linkless SMS, and QR codes were all verified from classification through guardian notification, and remote blocking by the guardian was verified for SMS links and QR codes.

- QR field timing (physical phones): 0.8s to read, 0.3s for verdict, and 0.9s to guardian notification.
- Automated tests (clean reinstall from the 2026-11-28 submission source): Server 1: 275 passed; Server 2: 106 passed, 1 skipped.

Evaluation results and limitations of the SMS body text model (based on KcELECTRA-small) are summarized below. Both models were evaluated on the same 326-item evaluation set (238 benign, 88 smishing). Precision is the share of messages flagged as Danger that were actually smishing, recall is the share of actual smishing caught, F1 is their harmonic mean, and false positive rate is the share of benign messages misclassified as Danger.

| Model | Performance | Limitations |
|---|---|---|
| Deployed model `B0F2_FinFamily` (KcELECTRA-small base, financial/family impersonation enhancements, 7,061 training items) | Caught 77 of 88 smishing items (87.5% recall), 2 benign false positives | Caught all 16 family-impersonation cases, but only 6 of 12 financial-impersonation cases (weak on card-approval and callback-lure texts). 87.5% is the recall of the text model alone, not the app's overall detection rate. The eval set was reused across model selection, so it is a development result rather than an independent benchmark; model weights are omitted from the repo due to size |
| In-repo B0 model (threshold 0.5, 6,525 training items) | Precision 97.44%, Recall 86.36%, F1 91.57%, FPR 0.84% (2 items) / 3-seed mean F1 88.52% ± 3.69% | On 592 external delivery/subsidy/obituary messages outside the training data, recall dropped to 1.69% (weak on unseen patterns) |

Further details are in [B0 Report](ml/models/kcelectra_small/REPORT.md) (Korean), [KcELECTRA-base Comparison](ml/model/base-KcELECTRA/REPORT.md) (Korean), and [Dataset Description](ml/data/README.md) (Korean).

<details>
<summary><b>Verification Log by Date</b></summary>

| Date | What Was Verified |
| --- | --- |
| 2026-10-09 | QA on 2 physical Android phones (Galaxy Z Fold = Family, Galaxy Jump2 = Guardian) |
| 2026-10-13 | End-to-end cloud server test: SMS arrival → guardian push → block |
| 2026-10-15 | Classification of suspected linkless smishing SMS |
| 2026-10-25 | QR code link pre-check and guardian alert |
| 2026-11-28 | Checked GCP deployed server health/version and test phrase verdicts. Reinstalled from submission source on Mac and passed tests (Server 1: 275 passed; Server 2: 106 passed, 1 skipped). Verified Danger verdict → guardian `[Block]` → blocked screen using keyless local servers + 2 emulators |

Windows commands have not been executed on a physical Windows PC.

</details>

## Limitations and Next Steps

- Guardian-family linking and device IDs are hardcoded for the demo, so if multiple users install the app concurrently, guardian alerts route to the most recently registered device. A pairing code flow is needed.
- More training data is needed for financial-impersonation texts such as card approvals and phone callback lures.
- After the server sits idle, the first request may exceed the timeout and classify even a normal link as "Analysis Pending (Caution)".
- Carrier chat (RCS) messages do not trigger Android's standard SMS broadcast intent and are not captured.
- Links opened inside an in-app browser such as KakaoTalk bypass the default browser and cannot be intercepted.
- There is no feature to remove a block policy once registered on the server.
- Because of Play Store SMS permission policies, ONE store or telecom/municipal partnerships are more realistic distribution channels.
- Since message bodies are sent to the analysis server during evaluation, a privacy consent flow is required before any public launch.
- Because the deployed server model differs from the Mac server model used to record parts of the demo video, identical linkless texts may receive different verdicts.

## Running It Yourself

See [실행방법_및_구동환경.md](deliverables/final-submission/실행방법_및_구동환경.md) (Korean) for the full procedure.

### Building and Installing the APK

The APK is not included in the repository and must be built locally (requires JDK 17 and Android SDK platform 35). Server URLs are baked in at build time, so pass your target server URLs when building.
```bash
cd android
# For Method A (GCP deployed server)
./gradlew assembleDebug -PmeomchitUseFakeApi=false -PmeomchitUiPlayground=false -PmeomchitCoreUrl=https://api.<GCP-IP>.nip.io/ -PmeomchitAnalysisUrl=https://analysis.<GCP-IP>.nip.io/
# For Method B (local server)
./gradlew assembleDebug -PmeomchitUseFakeApi=false -PmeomchitUiPlayground=false -PmeomchitCoreUrl=http://127.0.0.1:8000/ -PmeomchitAnalysisUrl=http://127.0.0.1:8001/
adb install -g app/build/outputs/apk/debug/app-debug.apk
```
- The output APK is generated at `android/app/build/outputs/apk/debug/app-debug.apk`.
- On Android 15 and above, "Restricted settings" blocks SMS permissions for an APK installed directly from a file, so install it with `adb install -g`.

### Method A: Connecting to the GCP Deployed Server

The GCP server was operated using team credits, and its address is masked in this public copy. To run the app yourself, use <b>Method B (Local Run)</b> below.

### Method B: Local Run (Verified on Mac)

Python 3.12 is recommended (verified on 3.11–3.13), with dependencies pinned via `constraints.txt`. Demo device IDs are fixed to `device-uuid-1234` (family member) and `guardian-uuid-9` (guardian).

```bash
# 1) Server 1 (port 8000)
cd server
python3.12 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt -c constraints.txt
cp .env.example .env
# .env settings: APP_API_KEY (same as meomchitApiKey in android/gradle.properties; public copy default is changeme-app-key),
# SERVER_TO_SERVER_API_KEY (any string different from APP_API_KEY, matching Server 2), CORE_ENABLE_DEMO_REGISTRATION=true
python tools/demo_devices.py --database ./data/core.db link --guardian-id guardian-uuid-9 --child-id device-uuid-1234
uvicorn app.main:app --host 127.0.0.1 --port 8000
```

```bash
# 2) Server 2 (new terminal; same venv and install steps as Server 1)
cd server2
python3.12 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt -c constraints.txt
cp .env.example .env
# .env settings: CORE_SERVER_BASE_URL=http://127.0.0.1:8000, SERVER_TO_SERVER_API_KEY (same as Server 1)
# GSB key, isolated browser, and text model values can be left blank to run the server
uvicorn app.main:app --host 127.0.0.1 --port 8001
```

```bash
# 3) Isolated browser (optional, requires Docker — add SANDBOX_ANALYZER_TOKEN=any_long_string and SANDBOX_ANALYZER_URL=http://127.0.0.1:3010 to server2/.env)
cd server2
docker compose --env-file .env -f sandbox/compose.yml up --build -d

# 4) Connect emulators
adb reverse tcp:8000 tcp:8000
adb reverse tcp:8001 tcp:8001
```

- **Testing without API keys**: Sending the SMS `"[Web발신] 계좌 확인이 필요합니다 http://kb-secure-test1.invalid/login"` triggers a Danger verdict because the domain does not actually exist.
- **Behavior without keys**: Without a GSB key, known malicious URLs cannot be queried; without the isolated browser, even normal links fall back to Caution (Analysis Pending). Without text model weights, linkless SMS are evaluated by keyword rules only, and without a Firebase service account, push alerts are skipped while event logging and blocking still work.

## Tech Stack and Versions

- **App**: Kotlin 2.0.21, Jetpack Compose BOM 2024.12.01, Room (SQLite) 2.6.1, Retrofit 2.11.0, OkHttp 4.12.0, Firebase BOM 33.7.0 (Cloud Messaging), ZXing Android Embedded 4.3.0 / `minSdk` 26 (Android 8.0), `targetSdk` 34, `compileSdk` 35 / JDK 17, Gradle 8.10.2, Android Gradle Plugin 8.7.3
- **Server 1**: Python 3.12, FastAPI 0.141.1, uvicorn 0.52.4, pydantic 2.13.5, firebase_admin 7.5.0, SQLite
- **Server 2**: Python 3.12, FastAPI 0.141.1, torch 2.6.0+cpu, transformers 4.57.6
- **Isolated Browser**: Playwright 1.55.0, Chromium 140.0.7339.16
- **Deployment**: Docker Compose, Caddy 2.11.7 (automatic HTTPS certificates)

## Repository Structure

| Folder | Description | Owner |
| --- | --- | --- |
| [android/](android/) | Android app (Kotlin, Jetpack Compose) | 류도형 |
| [server/](server/) | Server 1 Core Backend (API · DB · FCM · Policy) | 이미르 |
| [server2/](server2/) | Server 2 Analysis Backend (`server2/sandbox/` is the isolated browser) | 노가언 |
| [ml/](ml/) | Text model training & evaluation code and configs | 김대연 · 국지호 |
| [docs/](docs/) | API contract, role division, server integration, app UX/design docs | - |
| [guides/](guides/) | Project overview, technical reviews, Git guide | - |
| [deliverables/](deliverables/) | Final deliverables (slides, poster, submission docs, demo video, award certificate) | - |

## Excluded from This Repository

- **Secrets**: `.env`, Firebase service account files, Google Safe Browsing API keys, server-to-server keys, and isolated browser tokens (secrets were never committed to the repository; `.env.example` contains secret-free templates only).
- **Personal Data & Large Binaries**: Real SMS datasets from team members' phones (raw files, merged de-identified dataset `ml/data/collected/dataset_20260824.csv`, label files `ml/labels/*.csv`), text model weights, APK files, and server database files.
- **Redactions & History**: The last three digits of student IDs were masked in the final report, and the GCP server IP is masked as `<GCP-IP>` in the README and runbook. The commit history and 24 PRs remain in the private repository; only the final state is published here.
- **Note**: The app key (`meomchitApiKey`) was changed to a placeholder (`changeme-app-key`) in this public copy (`android/gradle.properties`, `android/app/build.gradle.kts`, `docs/API_CONTRACT.md`). For local runs, match `APP_API_KEY` in Server 1 `.env` to the app's value.

## Deliverables and Documentation

| Deliverable | File | Notes |
| --- | --- | --- |
| Final Presentation Deck | [멈칫_최종발표_시연2분34초.pptx](deliverables/final-submission/멈칫_최종발표_시연2분34초.pptx) (Korean) | 16 slides, 2m 34s demo video embedded on slide 7, submitted 2026-11-29 |
| Demo Video | [멈칫_시연영상_2분34초.mp4](deliverables/final-submission/멈칫_시연영상_2분34초.mp4) (Korean) | 2m 34s, 2560×1440 |
| Final Report | [캡스톤디자인_4조_멈칫_최종보고서.hwp](deliverables/final-submission/캡스톤디자인_4조_멈칫_최종보고서.hwp) (Korean) | HWP, 8 pages, last three digits of student IDs masked |
| Runbook & Environment Guide | [실행방법_및_구동환경.md](deliverables/final-submission/실행방법_및_구동환경.md) (Korean) | Submitted as of 2026-11-28 (`meomchit-source/` corresponds to this repo root; `apk/` refers to the submission archive) |
| GTEC Final Presentation | [멈칫_GTEC_최종발표_15장.pdf](deliverables/presentation/멈칫_GTEC_최종발표_15장.pdf) (Korean) | 15 slides, 2026-11-25, original `.pptx` in the same folder |
| GTEC Exhibition Poster (Final) | [멈칫_GTEC_A1포스터_ver2.0.pdf](deliverables/poster/멈칫_GTEC_A1포스터_ver2.0.pdf) (Korean) | A1 ver2.0, original `.pptx` and earlier versions (ver1.0 · ver1.1 · agreed-upon draft) in the same folder |
| GTEC Excellence Award Certificate | [멈칫_GTEC_우수상_상장.jpg](deliverables/award/멈칫_GTEC_우수상_상장.jpg) (Korean) | 2026 GTEC Design & Engineering Fair, 2026-12-01, awarded by the Director of the Anchor Project Group, Gyeonggi University of Science and Technology, certificate photo |

### Key Documentation

- [guides/PROJECT_OVERVIEW.md](guides/PROJECT_OVERVIEW.md) (Korean) — Project overview
- [docs/API_CONTRACT.md](docs/API_CONTRACT.md) (Korean) — Server–app API contract
- [docs/TEAM_ROLES.md](docs/TEAM_ROLES.md) (Korean) — Confirmed team role division (2026-09-01)
- [docs/SERVER_INTEGRATION.md](docs/SERVER_INTEGRATION.md) (Korean) — Running and integrating the two servers
- [docs/app/APP_UX_SPEC.md](docs/app/APP_UX_SPEC.md) (Korean) — App screen and flow specification
- [docs/app/DESIGN.md](docs/app/DESIGN.md) (Korean) — Design rules
- [server/README.md](server/README.md) (Korean) · [server2/README.md](server2/README.md) (Korean) · [android/README.md](android/README.md) (Korean) · [ml/README.md](ml/README.md) (Korean) — Component guides
- [docs/QA_실기기_2026-10-09.xlsx](docs/QA_실기기_2026-10-09.xlsx) (Korean) — Physical device QA log

## Team (GTEC Dept. of Artificial Intelligence, Team 4)

| Name | Role |
| --- | --- |
| 류도형 (Team Lead) | Frontend (App UI/UX, detection flow, FCM reception) · Overall integration & coordination |
| 이미르 | Server 1 Core Backend (API · DB · FCM · Policy) |
| 노가언 | Server 2 Analysis Backend (Isolated browser · External security API · Analysis) |
| 김대연 · 국지호 | Text model & data (Collection · Labeling · Training · Evaluation) |
