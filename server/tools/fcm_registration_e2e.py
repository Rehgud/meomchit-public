"""Isolated real-HTTP FCM registration tests. FCM transport is always simulated.

No real .env, database, Firebase credential, or device is used. Optional Analysis
process exercises /analyze -> outbox -> Core -> simulated push. Evidence contains
only synthetic events and token hashes, never API keys or real registrations.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import time
import uuid

import requests


SERVER_DIR = Path(__file__).resolve().parents[1]


def serve_test_core(database: Path, records: Path, port: int) -> None:
    sys.path.insert(0, str(SERVER_DIR))
    import uvicorn
    from app.config import Settings
    from app.main import create_app
    from app.notifications import NotificationResult

    class SyntheticSender:
        def send_danger(self, event, destinations):
            with records.open("a", encoding="utf-8") as output:
                output.write(json.dumps({
                    "eventId": event.event_id,
                    "targets": [{"guardianId": target.guardian_id,
                                 "tokenHash": hashlib.sha256(target.token.encode()).hexdigest()}
                                for target in destinations],
                }) + "\n")
            if any(target.token == "synthetic-fail" for target in destinations):
                raise RuntimeError("synthetic transport failure")
            return NotificationResult(len({d.guardian_id for d in destinations}), "SENT")

        def send_policy_update(self, child_id, data, tokens):
            with records.open("a", encoding="utf-8") as output:
                output.write(json.dumps({
                    "type": data["type"], "childId": child_id,
                    "blockedDomains": json.loads(data["blockedDomains"]),
                    "tokenHashes": [hashlib.sha256(token.encode()).hexdigest() for token in tokens],
                }) + "\n")
            return NotificationResult(len(tokens), "SENT")

    # Deliberately construct settings, not from_env(): no actual Firebase can run.
    config = Settings(database, os.environ["SERVER_TO_SERVER_API_KEY"],
                      os.environ["APP_API_KEY"], enable_demo_registration=True)
    uvicorn.run(create_app(config, SyntheticSender()), host="127.0.0.1", port=port,
                log_level="warning")


def free_port():
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def exercise_device_cli(scratch, env, url, store, pushes):
    """Actual subprocess CLI against synthetic Core, NEVER the Firebase network."""
    from cryptography.hazmat.primitives import serialization
    from cryptography.hazmat.primitives.asymmetric import rsa

    before_rows, before_pushes = store.count_events(), len(pushes())
    with tempfile.TemporaryDirectory(prefix="synthetic-fcm-credential-") as temporary:
        credential = Path(temporary) / "synthetic-service-account.json"
        key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        credential.write_text(json.dumps({
            "type": "service_account", "project_id": "synthetic-project",
            "private_key": key.private_bytes(serialization.Encoding.PEM,
                serialization.PrivateFormat.PKCS8, serialization.NoEncryption()).decode(),
            "client_email": "synthetic@synthetic-project.iam.gserviceaccount.com",
            "token_uri": "https://oauth2.googleapis.com/token",
        }))
        # Only the CLI parses this disposable key locally. The Core process still
        # uses SyntheticSender and has no Firebase credentials. Key is not archived.
        cli_env = dict(env, FIREBASE_CREDENTIALS_PATH=str(credential))
        command = [sys.executable, str(SERVER_DIR / "tools" / "fcm_device_check.py"),
                   "--base-url", url, "--guardian-id", "test-guardian", "--child-id", "test-child",
                   "--project-id", "synthetic-project"]
        for mode in ("preflight", "send"):
            path = scratch / f"device-cli-{mode}.json"
            extra = ["--send-test"] if mode == "send" else []
            result = subprocess.run(command + ["--report", str(path)] + extra,
                                    cwd=SERVER_DIR, env=cli_env, capture_output=True, text=True, timeout=40)
            assert result.returncode == 0, f"Device CLI {mode} failed; inspect its sanitized report"
            report = json.loads(path.read_text())
            assert report["realDeviceVerified"] is False
            if mode == "preflight":
                assert report["status"] == "PREFLIGHT_PASSED"
                assert store.count_events() == before_rows and len(pushes()) == before_pushes
            else:
                assert report["status"] == "AWAITING_DEVICE_CONFIRMATION" and report["idempotencyVerified"]
                assert store.count_events() == before_rows + 2 and len(pushes()) == before_pushes + 1


def exercise(scratch: Path, analysis_dir: Path | None, checks: list[str]) -> None:
    from contextlib import ExitStack
    sys.path.insert(0, str(SERVER_DIR))
    from app.database import SqliteStore

    database, records = scratch / "core.db", scratch / "simulated-push.jsonl"
    store = SqliteStore(database)
    store.initialize()
    store.seed_demo_link("test-guardian", "test-child")
    app_key, server_key = uuid.uuid4().hex, uuid.uuid4().hex
    port, analysis_port = free_port(), free_port()
    while analysis_port == port:
        analysis_port = free_port()
    url, analysis_url = f"http://127.0.0.1:{port}", f"http://127.0.0.1:{analysis_port}"
    env = dict(os.environ)
    env.pop("PYTHONPATH", None)
    env.update(APP_API_KEY=app_key, SERVER_TO_SERVER_API_KEY=server_key,
               CORE_DATABASE_PATH=str(database), CORE_SERVER_BASE_URL=url,
               CORE_ENABLE_DEMO_REGISTRATION="true", FIREBASE_CREDENTIALS_PATH="",
               ANALYSIS_OUTBOX_PATH=str(scratch / "analysis-outbox.db"),
               PYTHON_DOTENV_DISABLED="1", PYTHONDONTWRITEBYTECODE="1")
    processes = {}

    def passed(name):
        checks.append(name)
        print(f"PASS {name}", flush=True)

    def stop(name):
        process = processes.pop(name, None)
        if process is not None:
            process.terminate()
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=5)

    with ExitStack() as files:
        def start(name):
            if name == "core":
                command = [sys.executable, str(Path(__file__).resolve()), "--serve-test-core",
                           "--database", str(database), "--records", str(records), "--port", str(port)]
                cwd, address = SERVER_DIR, url
            else:
                command = [sys.executable, "-m", "uvicorn", "app.main:app", "--host", "127.0.0.1",
                           "--port", str(analysis_port), "--log-level", "warning"]
                cwd, address = analysis_dir, analysis_url
            log = files.enter_context((scratch / f"{name}.log").open("a", encoding="utf-8"))
            process = subprocess.Popen(command, cwd=cwd, env=env, stdout=log, stderr=subprocess.STDOUT)
            processes[name] = process
            deadline = time.monotonic() + 15
            while time.monotonic() < deadline:
                if process.poll() is not None:
                    raise RuntimeError(f"{name} process exited; inspect its synthetic test log")
                try:
                    health = requests.get(address + "/health", timeout=.5)
                    if health.status_code == 200:
                        assert health.json()["service"] == name
                        return
                except requests.RequestException:
                    pass
                time.sleep(.1)
            raise AssertionError(f"{name} startup timeout")

        def register(token="synthetic-token-a", key=app_key):
            return requests.post(url + "/v1/devices/fcm-token", timeout=5,
                                 headers={"X-Api-Key": key} if key else {}, json={
                                     "userId": "test-guardian", "role": "guardian",
                                     "fcmToken": token, "platform": "Android"})

        def payload(analysis_id, risk="DANGER"):
            return {"analysisId": analysis_id, "childId": "test-child", "riskLevel": risk,
                    "url": "https://example.test/synthetic-fcm"}

        def post(body):
            response = requests.post(url + "/v1/events", json=body,
                                     headers={"X-Api-Key": server_key}, timeout=5)
            assert response.status_code == 200
            return response.json()

        def event(analysis_id, status="SENT"):
            deadline = time.monotonic() + 20
            while time.monotonic() < deadline:
                response = requests.get(url + "/v1/events", params={"childId": "test-child"},
                                        headers={"X-Api-Key": app_key}, timeout=5)
                response.raise_for_status()
                for row in response.json()["events"]:
                    if row["analysisId"] == analysis_id and row["fcmStatus"] == status:
                        return row
                time.sleep(.05)
            raise AssertionError(f"Event did not reach {status}")

        def pushes():
            return [json.loads(line) for line in records.read_text().splitlines()] if records.exists() else []

        try:
            start("core")
            schema = requests.get(url + "/openapi.json", timeout=5).json()
            assert "/v1/devices/fcm-token" in schema["paths"]
            (scratch / "openapi.json").write_text(json.dumps(schema, ensure_ascii=False, indent=2))
            passed("real-http-health-openapi")
            for key in (None, "wrong", server_key):
                assert register(key=key).status_code == 401
            passed("missing-wrong-and-server-key-rejected")
            assert register().json() == {"ok": True}
            assert register().json() == {"ok": True}
            assert len(store.get_guardian_destinations("test-child")) == 1
            passed("register-token-without-duplicate-destination")
            first = post(payload("first"))
            assert event("first")["notifiedGuardians"] == 1
            passed("registered-token-to-event-to-simulated-push")
            with ThreadPoolExecutor(max_workers=8) as pool:
                repeated = list(pool.map(lambda _: post(payload("first")), range(24)))
            assert {result["eventId"] for result in repeated} == {first["eventId"]}
            assert store.count_events() == 1 and len(pushes()) == 1
            passed("24-concurrent-duplicates-one-row-one-send")
            assert post(payload("warning", "WARNING"))["fcmStatus"] == "NOT_REQUIRED"
            assert len(pushes()) == 1
            passed("warning-storage-without-push")
            assert register("synthetic-token-b").status_code == 200
            post(payload("rotated"))
            event("rotated")
            assert pushes()[-1]["targets"][0]["tokenHash"] == hashlib.sha256(b"synthetic-token-b").hexdigest()
            passed("token-rotation-only-new-target")
            stop("core")
            start("core")
            assert event("first")["eventId"] == first["eventId"]
            post(payload("restarted"))
            event("restarted")
            assert pushes()[-1]["targets"][0]["tokenHash"] == hashlib.sha256(b"synthetic-token-b").hexdigest()
            passed("process-restart-preserves-device-link-token-and-events")
            assert register("synthetic-fail").status_code == 200
            failed = post(payload("failed"))
            event("failed", "FAILED")
            attempts = len(pushes())
            assert post(payload("failed"))["eventId"] == failed["eventId"]
            assert len(pushes()) == attempts
            passed("send-failure-preserves-event-no-duplicate-retry")
            assert register("synthetic-token-b").status_code == 200
            if analysis_dir is not None:
                start("analysis")
                response = requests.post(analysis_url + "/v1/analyze", timeout=15, json={
                    "childId": "test-child", "url": "http://127.0.0.1/synthetic-test",
                    "context": {"smsBody": "긴급 계정 정지 비밀번호 확인", "sender": "synthetic-sender"},
                })
                response.raise_for_status()
                analyzed = response.json()
                assert analyzed["riskLevel"] == "DANGER" and analyzed["eventDelivery"] == "QUEUED"
                received = event(analyzed["analysisId"])
                assert received["notifiedGuardians"] == 1
                assert any(push["eventId"] == received["eventId"] for push in pushes())
                passed("analysis-http-outbox-core-registered-token-simulated-push")
            exercise_device_cli(scratch, env, url, store, pushes)
            passed("device-cli-read-only-preflight-and-one-simulated-alert")
            store.unlink_demo_devices("test-guardian", "test-child")
            assert post(payload("unlinked"))["fcmStatus"] == "NO_GUARDIAN_TOKENS"
            passed("unlinked-guardian-not-notified")
            child = requests.post(url + "/v1/devices/fcm-token", timeout=5,
                                  headers={"X-Api-Key": app_key}, json={
                                      "userId": "test-child", "role": "child",
                                      "fcmToken": "synthetic-child-token"})
            assert child.status_code == 200
            taken = register("synthetic-child-token")
            assert taken.status_code == 409 and taken.json()["detail"]["code"] == "TOKEN_IN_USE"
            passed("409-code-token-in-use")
            blocked = requests.post(url + "/v1/guardian/block", timeout=5,
                                    headers={"X-Api-Key": app_key}, json={
                                        "guardianId": "test-guardian", "childId": "test-child",
                                        "domain": "https://blocked.example.test/path"})
            assert blocked.json() == {"ok": True, "policyPush": "SCHEDULED"}
            # 실제 uvicorn 에서 응답 뒤 백그라운드로 도는지 본다. 기록이 생길 때까지 기다린다.
            deadline = time.monotonic() + 10
            while not any(push.get("type") == "POLICY_UPDATE" for push in pushes()):
                assert time.monotonic() < deadline, "POLICY_UPDATE was not sent"
                time.sleep(.05)
            policy_push = [push for push in pushes() if push.get("type") == "POLICY_UPDATE"]
            assert policy_push == [{
                "type": "POLICY_UPDATE", "childId": "test-child",
                "blockedDomains": ["blocked.example.test"],
                "tokenHashes": [hashlib.sha256(b"synthetic-child-token").hexdigest()],
            }]
            passed("guardian-block-to-child-policy-update-simulated-push")
        finally:
            for name in list(processes):
                stop(name)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--analysis-server-dir", type=Path)
    parser.add_argument("--evidence-dir", type=Path, help="New directory; existing directories are refused")
    parser.add_argument("--serve-test-core", action="store_true", help=argparse.SUPPRESS)
    parser.add_argument("--database", type=Path, help=argparse.SUPPRESS)
    parser.add_argument("--records", type=Path, help=argparse.SUPPRESS)
    parser.add_argument("--port", type=int, help=argparse.SUPPRESS)
    args = parser.parse_args()
    if args.serve_test_core:
        if not all((args.database, args.records, args.port)):
            parser.error("Internal synthetic server requires database/records/port")
        serve_test_core(args.database, args.records, args.port)
        return
    analysis_dir = args.analysis_server_dir.resolve() if args.analysis_server_dir else None
    if analysis_dir is not None and not (analysis_dir / "app" / "main.py").is_file():
        parser.error("Analysis app/main.py not found")
    scratch = args.evidence_dir.resolve() if args.evidence_dir else Path(tempfile.mkdtemp(prefix="fcm-registration-"))
    if args.evidence_dir:
        scratch.mkdir(parents=True, exist_ok=False)
    report = {"fcmTransport": "simulated", "realDeviceVerified": False, "checks": [], "passed": False,
              "startedAt": datetime.now(timezone.utc).isoformat(), "python": sys.version.split()[0]}
    try:
        exercise(scratch, analysis_dir, report["checks"])
        report["passed"] = True
    except Exception as exc:
        report["errorType"] = type(exc).__name__
        raise
    finally:
        report["completedAt"] = datetime.now(timezone.utc).isoformat()
        (scratch / "result.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"Evidence: {scratch}")


if __name__ == "__main__":
    main()
