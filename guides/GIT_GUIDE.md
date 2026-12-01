# 멈칫 — Git 사용법 (완전 초보용)

> git 처음이어도 괜찮습니다. **이 문서만 따라 하면 됩니다.** 막히면 팀장에게.
> 초보는 **GitHub Desktop(클릭으로 하는 방식)** 을 강력 추천. 명령줄도 아래 같이 있음.

---

## 0. 큰 그림 (30초만 읽기)

- **GitHub** = 우리 코드가 모이는 클라우드. **git** = 내 PC와 GitHub를 오가는 도구.
- 기본 흐름:
  ```
  GitHub에서 최신 내려받기(pull) → 내 PC에서 작업 → 저장(commit) → GitHub에 올리기(push)
  ```
- **황금 규칙**: `main` 브랜치에 **직접 올리지 않는다.** 내 브랜치에서 작업하고 → **PR**로 합친다.
  (그래야 서로 코드 안 덮어씀. 지금까지 "각자 개발하고 공유 안 됨" 문제를 이걸로 해결.)

---

## 1. 딱 한 번만 하는 준비

### ⭐ 방법 A — GitHub Desktop (초보 추천)
1. https://desktop.github.com 설치 → GitHub 계정으로 로그인
2. `File → Clone repository` → `Rehgud/meomchit` 선택 → Clone
   - 안 보이면 팀장이 아직 collaborator 초대를 안 한 것 (아래 ⚠️ 참고)
3. 끝. 이제 브랜치 만들기·커밋·push 전부 **버튼**으로 합니다.

### 방법 B — 명령줄 (VS Code 터미널 등)
```bash
# 이름/이메일 한 번만 설정 (GitHub 가입 이메일로)
git config --global user.name "본인이름"
git config --global user.email "본인GitHub이메일@example.com"

# 레포 내려받기
git clone https://github.com/Rehgud/meomchit.git
cd meomchit
```
> 💡 처음 clone/push 할 때 **브라우저 로그인 창**이 뜹니다(Git Credential Manager). GitHub 로그인하면 끝. 비밀번호 입력 필요 없음.

### ⚠️ 먼저: collaborator 초대 받기
이 레포는 **private** 입니다. 팀장이 여러분을 collaborator로 초대해야 접근 가능.
✅ **초대는 이미 완료(2026-07-22).** 이메일/GitHub 알림의 **수락**만 하면 clone 됩니다. 혹시 안 보이면 팀장에게.

---

## 2. 매일 하는 작업 (이 6단계가 전부)

### 명령줄 버전
```bash
# 1) 최신 상태 받기 (작업 시작 전 항상!)
git checkout main
git pull

# 2) 내 작업 브랜치 만들기  (형식: 트랙/이름/작업)
git checkout -b server-analysis/gaeon/redirect-trace

# 3) ... 코드 작업 ...

# 4) 뭐 바뀌었나 확인
git status

# 5) 변경 담고(add) 저장(commit)
git add .
git commit -m "[서버2] 리디렉션 추적 구현"

# 6) GitHub에 올리기
git push -u origin server-analysis/gaeon/redirect-trace
```

### GitHub Desktop 버전
1. 상단 `Current branch` → `New branch` → 이름 `server-analysis/gaeon/redirect-trace`
2. 코드 작업 (VS Code 등에서)
3. Desktop 왼쪽에 바뀐 파일 뜸 → 아래에 메시지 `[서버2] 리디렉션 추적 구현` → **Commit**
4. 오른쪽 위 **Push origin** 클릭

---

## 3. PR 만들어서 합치기 (GitHub 웹)

push 하고 나면:
1. `github.com/Rehgud/meomchit` 접속 → 노란 배너 **"Compare & pull request"** 클릭
   (없으면 Pull requests 탭 → New pull request)
2. 설명 3줄: **무엇을 / 왜 / 어떻게 테스트했는지**
3. **Create pull request**
4. 팀장 리뷰 → **Merge** 되면 `main`에 반영됨 🎉
5. 합쳐진 브랜치는 삭제해도 됨. 다음 작업은 다시 2번(새 브랜치)부터.

---

## 4. 브랜치 이름 규칙 (형식: `트랙/이름/작업`)
| 트랙 | 담당 | 예시 |
|---|---|---|
| 앱 · 프론트엔드 | 류도형(팀장) | `android/dohyeong/sms-detect` |
| 서버 1 — Core (API·DB·FCM·정책) | 이미르 | `server-core/mireu/fcm-push` |
| 서버 2 — Analysis (샌드박스·외부 보안 API·분석) | 노가언 | `server-analysis/gaeon/analyze-api` |
| 모델 · 데이터 | 김대연 · 국지호 | `ml/jiho/labeling` |

> 담당 범위가 헷갈리면 [docs/TEAM_ROLES.md](../docs/TEAM_ROLES.md)(2026-09-01 확정)가 기준.
> 서버는 **Core / Analysis 두 트랙**이라 접두어도 `server-core` · `server-analysis`로 나뉜다. `server/`는 쓰지 않는다.

---

## 5. 자주 터지는 문제 & 해결

| 상황 | 해결 |
|---|---|
| **push 했더니 `rejected` (뒤처짐)** | 남이 먼저 올림. `git pull` 먼저 하고 다시 `git push` |
| **`main`에 실수로 커밋함** | 커밋 후 push 전이면: `git branch 새브랜치` → `git reset --hard origin/main` → 새 브랜치에서 push. **애매하면 팀장 호출(push 하지 말 것)** |
| **충돌(conflict) 남** | 파일 안에 `<<<<<<<` `=======` `>>>>>>>` 표시 생김. 그 사이 코드를 맞는 걸로 직접 정리 → 저장 → `git add .` → `git commit`. 무서우면 팀장과 화면공유 |
| **`.env`/키 올릴 뻔** | `.gitignore`가 이미 막아줌. 그래도 실수로 올렸으면 **즉시 팀장에게** (키 폐기 필요) |
| **뭐 건드렸는지 모르겠음** | `git status`로 확인. 되돌리려면 `git checkout -- 파일명` (저장 안 한 변경 삭제) |
| **커밋 메시지 오타** | 그냥 두고 진행. 별거 아님 |

---

## 6. 절대 하지 말 것 🚫
- `main`에 직접 push
- `git push --force` (남 작업 날림)
- API 키·`.env`·비밀번호 커밋
- 대용량 데이터/모델 파일 커밋 (→ 팀 드라이브로)

---

## 7. 치트시트 (복붙용)
```bash
git pull                      # 최신 받기
git checkout -b 트랙/이름/작업   # 새 브랜치
git status                    # 상태 보기
git add .                     # 변경 담기
git commit -m "메시지"         # 저장
git push -u origin 브랜치명     # 올리기
git checkout main             # main으로 이동
git branch                    # 내 브랜치 목록
```

---

## 8. 막히면
- **24시간 안에 팀 공유.** 혼자 오래 붙들지 말기 (git은 원래 다 헤맴, 정상).
- 급하면 팀장과 화면공유 5분이면 해결됨.
