# Isolated Browser Renderer

`server2/app/analysis`가 직접 Chromium을 실행하지 않도록 분리한 내부 전용 Playwright 서비스다.
외부에 공개하지 않고, Analysis API가 `SANDBOX_ANALYZER_TOKEN` 헤더로만 호출한다.

## Local run

```powershell
cd server2
# SANDBOX_ANALYZER_TOKEN은 server2/.env에만 저장한다.
docker compose --env-file .env -f sandbox\compose.yml up --build
```

macOS·Linux 는 `docker compose --env-file .env -f sandbox/compose.yml up --build -d`.
맥에 Docker Desktop 이 없으면 `brew install colima docker docker-compose && colima start` 로 충분하다
(2026-09-27 Apple Silicon 에서 빌드·실행·차단 확인. `docker compose` 대신 `docker-compose`).

호스트에서는 `127.0.0.1:3010`으로만 포트를 연다. 서버2 `.env`에 같은 토큰과
`SANDBOX_ANALYZER_URL=http://127.0.0.1:3010`를 설정하면, URL 접속·리디렉션·DOM 분석을
최대 3초 동안 이 컨테이너에서만 수행한다. 워커를 사용할 수 없을 때 서버2는 호스트 HTTP
분석으로 대체하지 않고, 분석 보류로 응답한다.

## Boundaries

- 반환값은 title, 제한된 본문 텍스트, 폼 신호, 리디렉션 체인과 최종 URL뿐이다. 쿠키·다운로드·
  스크린샷·HTML 원문은 보관하거나 반환하지 않는다. 폼 신호에는 페이지와 호스트 이름이 다른 action 의
  대상(http·https 는 호스트 이름, 그 밖은 스킴. 최대 9개)이 들어 있다 — 공식 도메인 안에서 도는
  폼인지는 서버2가 판단한다(`docs/METADATA_SCOPE.md` M3).
  페이지에서 읽는 값은 이미지 안에서 실제 Chromium 으로 확인한다:
  `docker compose --env-file .env -f sandbox/compose.yml run --rm --build browser-sandbox python -m app.selfcheck` → `ok`
- 컨테이너는 비루트 사용자·read-only root·tmpfs·capability drop·PID/메모리 제한으로 실행하고
  host volume·API 키·Firebase 자격증명을 받지 않는다.
- Chromium 은 자체 샌드박스로 돈다(Playwright 기본값 `--no-sandbox` 를 끔). 이를 위해 compose 가
  Docker 기본 seccomp 프로필(moby/profiles `default.json`)에 `clone`·`unshare`·`setns`·`chroot`
  네 개만 더한 `chromium-seccomp.json` 을 쓴다. 워커가 `Chromium sandboxing failed` 로 뜨지 않으면
  호스트가 사용자 네임스페이스를 막은 것이다 — 로그를 팀에 공유할 것(`--no-sandbox` 로 되돌리지 말 것).
- Chromium 의 모든 연결은 워커 안 루프백 프록시(`app/egress.py`)를 거친다. 프록시가 이름을 **한 번만**
  풀어 모든 주소가 공인 IP·포트 80/443 일 때만 **그 IP 로** 연결한다. 검사 뒤 브라우저가 이름을 다시
  풀어 내부 IP 로 가는 DNS 재바인딩을 막는다. WebRTC UDP 는 끈다. 컨테이너 안의 방어이므로 운영
  환경에서는 egress 방화벽으로 내부·예약 IP 대역을 한 번 더 막는 게 좋다.
- 동시 렌더링은 2개까지다. 나머지는 같은 3초 안에서 차례를 기다리고, 넘으면 422 → 서버2 는 분석 보류.
  (CPU 1개에서 6개를 한꺼번에 돌리면 전부 3초를 넘기고 PID 128 도 모자랐다.)
- 이 폴더의 `compose.yml` 은 `cpus: 1.0` 이지만 배포 서버(vCPU 2개, 측정 당시 GCP e2-medium)의 배포 compose 는
  `cpus: 2.0` 이다(2026-10-11). 1.0 일 때는 워커가 CPU 한도에 걸려 멈춘 시간이 누적 89초였고
  (`docker exec <워커> cat /sys/fs/cgroup/cpu.stat` 의 `throttled_usec`), 이미지가 많은 정상 페이지가
  2.9초 걸려 5번에 1번 분석 보류였다. 2.0 으로 올린 뒤 같은 페이지가 2.0초다.
- 다운로드한 파일이나 APK를 실행하지 않는다. APK 정적 분석과 스크린샷 저장은 별도 설계·보관
  정책이 정해진 뒤 추가한다.
