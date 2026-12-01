"""Run isolated Core/Analysis HTTP tests, including durable delivery after restart.

Uses temporary SQLite databases and generated test keys. Never uses the real DB or
Firebase credentials. Only synthetic text and loopback URLs are analyzed.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import socket
import sqlite3
import subprocess
import sys
import tempfile
import time
import uuid

import requests


def free_port() -> int:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


class TestServers:
    def __init__(self, core_dir: Path, analysis_dir: Path, scratch: Path,
                 python: str, core_port: int, analysis_port: int):
        self.directories = {"core": core_dir, "analysis": analysis_dir}
        self.scratch, self.python = scratch, python
        self.ports = {"core": core_port, "analysis": analysis_port}
        self.urls = {role: f"http://127.0.0.1:{port}" for role, port in self.ports.items()}
        self.database = scratch / "core.db"
        self.server_key, self.app_key = uuid.uuid4().hex, uuid.uuid4().hex
        self.processes: dict[str, subprocess.Popen] = {}
        self.log_files = []

    def start(self, role: str):
        with socket.socket() as probe:
            probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            probe.bind(("127.0.0.1", self.ports[role]))
        env = dict(os.environ)
        env.pop("PYTHONPATH", None)
        env.update(
            SERVER_TO_SERVER_API_KEY=self.server_key, APP_API_KEY=self.app_key,
            CORE_DATABASE_PATH=str(self.database),
            CORE_SERVER_BASE_URL=self.urls["core"] + "/",
            ANALYSIS_OUTBOX_PATH=str(self.scratch / "outbox.db"),
            FIREBASE_CREDENTIALS_PATH="", FCM_HTTP_TIMEOUT_SECONDS="2",
            PYTHONDONTWRITEBYTECODE="1", PYTHON_DOTENV_DISABLED="1",
        )
        output = (self.scratch / f"{role}.log").open("a")
        self.log_files.append(output)
        proc = subprocess.Popen(
            [self.python, "-m", "uvicorn", "app.main:app", "--host", "0.0.0.0",
             "--port", str(self.ports[role])],
            cwd=self.directories[role], env=env, stdout=output, stderr=subprocess.STDOUT,
        )
        self.processes[role] = proc
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            if proc.poll() is not None:
                raise RuntimeError(f"{role} startup exited {proc.returncode}")
            try:
                response = requests.get(self.urls[role] + "/health", timeout=.5)
                response.raise_for_status()
                if response.json().get("service") != role:
                    raise RuntimeError(f"Wrong {role} code folder: /health service mismatch")
                return
            except requests.RequestException:
                time.sleep(.1)
        raise RuntimeError(f"{role} startup timed out")

    def stop(self, role: str):
        proc = self.processes.pop(role, None)
        if proc is None:
            return
        proc.terminate()
        try:
            proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait(timeout=5)

    def close(self):
        for role in list(self.processes):
            self.stop(role)
        for log in self.log_files:
            log.close()

    def events(self, child_id: str):
        response = requests.get(
            self.urls["core"] + "/v1/events", params={"childId": child_id, "limit": 100},
            headers={"X-Api-Key": self.app_key}, timeout=5,
        )
        response.raise_for_status()
        return response.json()["events"]

    def wait_event(self, analysis_id: str, child_id: str, timeout=20):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            matching = [e for e in self.events(child_id) if e["analysisId"] == analysis_id]
            if len(matching) == 1:
                return matching[0]
            time.sleep(.1)
        raise AssertionError("Queued analysis was not stored before deadline")

    def post_event(self, payload, headers=None):
        return requests.post(self.urls["core"] + "/v1/events", json=payload,
                             headers=headers if headers is not None else
                             {"X-Api-Key": self.server_key}, timeout=5)

    def analyze(self, child_id: str, danger=False):
        payload = {"childId": child_id, "url": "http://127.0.0.1/local-test"}
        if danger:
            payload["context"] = {"smsBody": "긴급 계정 정지 비밀번호 확인", "sender": "test-sender"}
        response = requests.post(self.urls["analysis"] + "/v1/analyze", json=payload, timeout=10)
        response.raise_for_status()
        result = response.json()
        assert result["eventDelivery"] == "QUEUED", result.get("eventDelivery")
        uuid.UUID(result["analysisId"])
        assert result["riskLevel"] == ("DANGER" if danger else "WARNING")
        return result

    def analyze_message(self, child_id: str):
        response = requests.post(self.urls["analysis"] + "/v1/analyze", json={
            "childId": child_id,
            "context": {"smsBody": "긴급 계정 정지 비밀번호 확인", "sender": "test-sender"},
        }, timeout=10)
        response.raise_for_status()
        result = response.json()
        assert result["riskLevel"] == "DANGER"
        assert result["finalUrl"] is None
        assert result["eventDelivery"] == "QUEUED"
        return result


def run(servers: TestServers):
    checks = []

    def passed(name):
        checks.append(name)
        print(f"PASS {name}", flush=True)

    servers.start("core")
    servers.start("analysis")
    passed("distinct-service-health")
    assert requests.post(servers.urls["core"] + "/v1/analyze", json={"url": "x"}, timeout=3).status_code == 404
    assert requests.post(servers.urls["analysis"] + "/v1/events", json={}, timeout=3).status_code == 404
    passed("wrong-role-routes-rejected")
    child = "e2e-" + uuid.uuid4().hex
    danger = servers.analyze(child, danger=True)
    first = servers.wait_event(danger["analysisId"], child)
    assert first["sender"] == "test-sender"
    message = servers.analyze_message(child)
    message_event = servers.wait_event(message["analysisId"], child)
    assert message_event["url"] is None
    assert message_event["eventType"] == "MESSAGE_SMISHING"
    warning = servers.analyze(child)
    second = servers.wait_event(warning["analysisId"], child)
    assert second["sender"] is None and second["fcmStatus"] == "NOT_REQUIRED"
    assert danger["analysisId"] != warning["analysisId"]
    passed("actual-analysis-link-and-url-less-message-events")
    payload = {"childId": child, "url": danger["finalUrl"], "sender": "test-sender",
               "riskLevel": "DANGER", "analysisId": danger["analysisId"]}
    with ThreadPoolExecutor(max_workers=8) as pool:
        replies = list(pool.map(lambda _: servers.post_event(payload), range(24)))
    assert all(r.status_code == 200 for r in replies)
    assert {r.json()["eventId"] for r in replies} == {first["eventId"]}
    with sqlite3.connect(servers.database) as conn:
        assert conn.execute("SELECT count(*) FROM events WHERE analysis_id=?", (danger["analysisId"],)).fetchone()[0] == 1
    passed("24-concurrent-duplicates-one-row")
    for field in ("childId", "riskLevel", "analysisId"):
        invalid = dict(payload)
        invalid.pop(field)
        assert servers.post_event(invalid).status_code == 422
    assert servers.post_event(payload, {}).status_code == 401
    assert servers.post_event(payload, {"X-Api-Key": "wrong"}).status_code == 401
    assert servers.post_event(payload, {"X-Api-Key": "\xff"}).status_code == 401
    assert servers.post_event({**payload, "eventType": "MESSAGE_SMISHING"}).status_code == 422
    passed("required-fields-and-invalid-key-401")
    listing = servers.events(child)
    assert all(e["childId"] == child for e in listing)
    assert [e["createdAt"] for e in listing] == sorted((e["createdAt"] for e in listing), reverse=True)
    assert servers.events(child + "-other") == []
    passed("child-filter-newest-first")
    for domain, expected in (("bad.github.io", 200), ("github.io", 422), ("co.kr", 422)):
        response = requests.post(servers.urls["core"] + "/v1/guardian/block",
            json={"guardianId": "e2e-guardian", "childId": child, "domain": domain},
            headers={"X-Api-Key": servers.app_key}, timeout=5)
        assert response.status_code == expected, (domain, response.status_code)
    policy = requests.get(servers.urls["core"] + f"/v1/policy/{child}",
                          headers={"X-Api-Key": servers.app_key}, timeout=5).json()
    assert policy["blockedDomains"] == ["bad.github.io"]
    passed("private-suffix-policy-boundary")
    schema = requests.get(servers.urls["core"] + "/openapi.json", timeout=5).json()["components"]["schemas"]
    assert set(schema["EventRequest"]["required"]) == {"childId", "riskLevel", "analysisId"}
    assert {"eventId", "fcmStatus"} <= set(schema["EventResponse"]["required"])
    passed("openapi")
    servers.stop("core")
    queued = servers.analyze(child, danger=True)
    # Stop/restart Analysis while Core remains unavailable; the event must survive.
    servers.stop("analysis")
    servers.start("analysis")
    servers.start("core")
    recovered = servers.wait_event(queued["analysisId"], child)
    assert recovered["riskLevel"] == "DANGER"
    assert servers.wait_event(danger["analysisId"], child)["eventId"] == first["eventId"]
    with sqlite3.connect(servers.database) as conn:
        assert conn.execute("SELECT count(*) FROM events WHERE analysis_id=?", (queued["analysisId"],)).fetchone()[0] == 1
    passed("core-outage-analysis-restart-durable-recovery")
    passed("core-restart-data-preserved")
    return checks


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--analysis-server-dir", type=Path, required=True)
    parser.add_argument("--python", default=sys.executable)
    parser.add_argument("--core-port", type=int, default=0)
    parser.add_argument("--analysis-port", type=int, default=0)
    args = parser.parse_args()
    core = Path(__file__).resolve().parents[1]
    analysis = args.analysis_server_dir.resolve()
    if analysis == core or not (analysis / "app/event_outbox.py").is_file():
        parser.error("Specify the patched Analysis server/ directory, distinct from Core")
    core_port, analysis_port = args.core_port or free_port(), args.analysis_port or free_port()
    if core_port == analysis_port:
        parser.error("Core and Analysis ports must differ")
    # Windows may keep a just-closed SQLite handle briefly after the spawned
    # server exits.  Do not turn a passed HTTP integration run into a failure
    # solely because that disposable directory needs delayed OS cleanup.
    with tempfile.TemporaryDirectory(
        prefix="meomchit-integration-", ignore_cleanup_errors=(os.name == "nt")
    ) as directory:
        servers = TestServers(core, analysis, Path(directory), args.python, core_port, analysis_port)
        try:
            checks = run(servers)
            print(json.dumps({"ok": True, "checks": checks}))
        except Exception:
            # These logs belong to our generated test processes, never real credentials.
            for role in ("core", "analysis"):
                log = Path(directory) / f"{role}.log"
                if log.exists():
                    print(f"{role} test log:\n{log.read_text()[-8000:]}", file=sys.stderr)
            raise
        finally:
            servers.close()


if __name__ == "__main__":
    main()
