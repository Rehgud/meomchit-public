from argparse import Namespace
from dataclasses import replace
import json
from pathlib import Path
import sqlite3
from unittest.mock import Mock

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi.testclient import TestClient
import pytest
import requests

from app.config import Settings
from app.database import SqliteStore
from app.main import create_app
from app.notifications import NotificationResult
from app.schemas import FcmTokenRequest
from tools import fcm_device_check as check


@pytest.fixture
def setup(tmp_path):
    # Disposable test key, never used for Google authentication or network sends.
    private_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    credential = tmp_path / "synthetic-service-account.json"
    credential.write_text(json.dumps({
        "type": "service_account", "project_id": "synthetic-project",
        "private_key": private_key.private_bytes(serialization.Encoding.PEM,
            serialization.PrivateFormat.PKCS8, serialization.NoEncryption()).decode(),
        "client_email": "synthetic@synthetic-project.iam.gserviceaccount.com",
        "token_uri": "https://oauth2.googleapis.com/token",
    }))
    settings = Settings(tmp_path / "demo.db", "synthetic-server-key", "synthetic-app-key",
                        credential, enable_demo_registration=True)
    sender = Mock()
    sender.send_danger.return_value = NotificationResult(1, "SENT")
    app = create_app(settings, sender)
    with TestClient(app) as client:
        store = app.state.event_store
        store.seed_demo_link("guardian", "child")
        store.register_device_token(FcmTokenRequest(userId="guardian", role="guardian", fcmToken="synthetic-token"))

        class Session:
            def __init__(self):
                self.calls = []

            def request(self, method, url, **kwargs):
                assert kwargs.pop("allow_redirects") is False
                assert kwargs.pop("timeout") == 5  # in-process TestClient has no socket timeout
                self.calls.append((method, url))
                return client.request(method, url.replace("http://127.0.0.1:8000", ""),
                                      follow_redirects=False, **kwargs)

        yield settings, store, sender, Session()


def args(**kwargs):
    return Namespace(**dict({"base_url": "http://127.0.0.1:8000", "guardian_id": "guardian",
        "child_id": "child", "project_id": "synthetic-project", "android_config": None,
        "send_test": False, "wait_seconds": 2}, **kwargs))


def report():
    return {"checks": [], "status": "BLOCKED", "realDeviceVerified": False,
            "firebaseAcceptanceReported": False}


def test_preflight_never_writes_or_sends(setup):
    settings, store, sender, session = setup
    before = store.demo_registration_status()
    result = report()
    assert check.run(args(), settings, session, result) == 0
    assert result["status"] == "PREFLIGHT_PASSED"
    assert len(result["checks"]) == 4 and all(c["ok"] for c in result["checks"])
    assert not result["realDeviceVerified"] and not result["firebaseAcceptanceReported"]
    assert store.count_events() == 0 and store.demo_registration_status() == before
    assert all(method == "GET" for method, _ in session.calls)
    sender.send_danger.assert_not_called()
    for secret in ("synthetic-token", "synthetic-server-key", "synthetic-app-key", "PRIVATE KEY"):
        assert secret not in json.dumps(result)


def test_send_creates_warning_probe_and_one_danger_with_duplicate(setup):
    settings, store, sender, session = setup
    result, checkpoints = report(), []
    assert check.run(args(send_test=True), settings, session, result,
                     lambda: checkpoints.append(json.loads(json.dumps(result)))) == 0
    assert result["status"] == "AWAITING_DEVICE_CONFIRMATION"
    assert result["firebaseAcceptanceReported"] is True and result["realDeviceVerified"] is False
    assert result["idempotencyVerified"] is True
    assert store.count_events() == 2
    sender.send_danger.assert_called_once()
    assert any("analysisId" in saved and "eventId" not in saved for saved in checkpoints)
    with sqlite3.connect(store.path) as db:
        assert db.execute("SELECT count(*) FROM events WHERE analysis_id = ?", (result["analysisId"],)).fetchone()[0] == 1


@pytest.mark.parametrize("change,code", [
    ({"firebase_credentials_path": None}, "FIREBASE_MISSING"),
    ({"firebase_credentials_path": Path("/no/such/credential")}, "CREDENTIAL_INVALID"),
    ({"enable_demo_registration": False}, "REGISTRATION_DISABLED"),
    ({"server_to_server_api_key": "synthetic-app-key"}, "SETTINGS_INVALID"),
    ({"app_api_key": "wrong"}, "HTTP_REJECTED"),
])
def test_failed_preflight_never_posts(setup, change, code):
    settings, store, sender, session = setup
    result = report()
    assert check.run(args(send_test=True), replace(settings, **change), session, result) == 2
    assert code in [c.get("code") for c in result["checks"]]
    assert store.count_events() == 0
    sender.send_danger.assert_not_called()
    assert all(method == "GET" for method, _ in session.calls)


@pytest.mark.parametrize("state", ["disabled-guardian", "disabled-child", "unlinked", "missing-token", "extra-destination"])
def test_missing_or_nonexclusive_target_is_blocked(setup, state):
    settings, store, sender, session = setup
    if state == "disabled-guardian":
        store.set_demo_device_enabled("guardian", False)
    elif state == "disabled-child":
        store.set_demo_device_enabled("child", False)
    elif state == "unlinked":
        store.unlink_demo_devices("guardian", "child")
    elif state == "missing-token":
        store.set_demo_device_enabled("guardian", False)
        store.set_demo_device_enabled("guardian", True)
    else:
        store.seed_demo_link("extra-guardian", "child")
        store.register_device_token(FcmTokenRequest(userId="extra-guardian", role="guardian", fcmToken="synthetic-extra"))
    assert check.run(args(send_test=True), settings, session, report()) == 2
    assert store.count_events() == 0
    sender.send_danger.assert_not_called()


def test_missing_db_not_created_and_existing_db_read_only(setup, tmp_path):
    settings, store, _, session = setup
    missing = tmp_path / "never-created.db"
    assert check.run(args(), replace(settings, database_path=missing), session, report()) == 2
    assert not missing.exists()
    with check.ReadOnlyStore(store.path)._connection() as db:
        with pytest.raises(sqlite3.OperationalError):
            db.execute("DELETE FROM demo_devices")


@pytest.mark.parametrize("project,android_project,code", [
    ("wrong-project", None, "PROJECT_MISMATCH"),
    ("synthetic-project", "other-project", "ANDROID_PROJECT_MISMATCH"),
])
def test_project_mismatch(setup, tmp_path, project, android_project, code):
    settings, store, _, session = setup
    android = tmp_path / "google-services.json"
    android.write_text(json.dumps({"project_info": {"project_id": android_project}}))
    result = report()
    assert check.run(args(project_id=project, android_config=android if android_project else None),
                     settings, session, result) == 2
    assert code in [c.get("code") for c in result["checks"]]
    assert store.count_events() == 0


def test_wrong_http_database_cannot_send_danger(setup, tmp_path):
    settings, live_store, sender, session = setup
    other = SqliteStore(tmp_path / "other.db")
    other.initialize()
    other.seed_demo_link("guardian", "child")
    other.register_device_token(FcmTokenRequest(userId="guardian", role="guardian", fcmToken="synthetic-other"))
    result = report()
    with pytest.raises(check.CheckFailure, match="HTTP event and selected local DB"):
        check.run(args(send_test=True), replace(settings, database_path=other.path), session, result)
    assert live_store.count_events() == 1 and other.count_events() == 0
    assert live_store.list_events("child", 1)[0].risk_level == "WARNING"
    sender.send_danger.assert_not_called()


@pytest.mark.parametrize("status", ["FAILED", "PARTIAL", "NOT_CONFIGURED", "UNKNOWN"])
def test_send_failure_preserves_ids_and_no_resend(setup, status):
    settings, store, sender, session = setup
    sender.send_danger.return_value = NotificationResult(0, status)
    result = report()
    with pytest.raises(check.CheckFailure) as error:
        check.run(args(send_test=True), settings, session, result)
    assert error.value.code == "FCM_NOT_SENT"
    assert result["analysisId"] and result["eventId"] and result["fcmStatus"] == status
    assert result["realDeviceVerified"] is False and store.count_events() == 2
    sender.send_danger.assert_called_once()


@pytest.mark.parametrize("url", ["https://example.com", "http://192.168.1.2:8000", "http://localhost:8000",
    "http://user:secret@127.0.0.1", "http://127.0.0.1/a", "http://127.0.0.1?key=secret",
    "http://127.0.0.1#secret", "ftp://127.0.0.1", "http://127.0.0.1:0", "http://127.0.0.1:99999"])
def test_remote_or_credential_bearing_url_rejected(url):
    with pytest.raises(check.CheckFailure):
        check.local_base_url(url)


@pytest.mark.parametrize("url", ["http://127.0.0.1:8000/", "http://[::1]:8000/"])
def test_loopback_allowed(url):
    assert check.local_base_url(url) == url.rstrip("/")


def test_redirect_and_network_errors_not_followed_or_echoed():
    session = Mock()
    session.request.return_value.status_code = 307
    with pytest.raises(check.CheckFailure) as error:
        check.http_json(session, "http://127.0.0.1:8000", "GET", "/health", "synthetic-key")
    assert error.value.code == "HTTP_REJECTED"
    assert session.request.call_args.kwargs["allow_redirects"] is False
    session.request.side_effect = requests.ConnectionError("sensitive-key-and-token")
    with pytest.raises(check.CheckFailure) as error:
        check.http_json(session, "http://127.0.0.1:8000", "GET", "/health")
    assert "sensitive" not in str(error.value)


def cli_args(path):
    return ["--guardian-id", "guardian", "--child-id", "child", "--project-id", "synthetic-project", "--report", str(path)]


def test_report_not_overwritten_and_no_configuration_read(tmp_path, monkeypatch, capsys):
    path = tmp_path / "old.json"
    path.write_text("preserve old report")
    load = Mock()
    monkeypatch.setattr(check.Settings, "from_env", load)
    assert check.main(cli_args(path) + ["--send-test"]) == 2
    assert path.read_text() == "preserve old report"
    assert "REPORT_UNAVAILABLE" in capsys.readouterr().out
    load.assert_not_called()


def test_cli_errors_redacted_and_report_saved(tmp_path, monkeypatch, capsys):
    path = tmp_path / "report.json"
    monkeypatch.setattr(check.Settings, "from_env", Mock(side_effect=ValueError("PRIVATE KEY sensitive-token")))
    assert check.main(cli_args(path)) == 2
    result = json.loads(path.read_text())
    assert result["error"]["code"] == "SETTINGS_INVALID"
    assert not result["realDeviceVerified"]
    output = capsys.readouterr().out + path.read_text()
    assert "PRIVATE KEY" not in output and "sensitive-token" not in output


def test_send_requires_report():
    with pytest.raises(SystemExit) as error:
        check.main(["--guardian-id", "guardian", "--child-id", "child", "--project-id", "synthetic-project", "--send-test"])
    assert error.value.code == 2


def test_uncertain_post_preserves_analysis_id_without_retry(setup):
    settings, store, sender, session = setup
    request = session.request
    def uncertain(method, url, **kwargs):
        response = request(method, url, **kwargs)
        if method == "POST" and kwargs["json"]["riskLevel"] == "DANGER":
            raise requests.Timeout("sensitive upstream text")
        return response
    session.request = uncertain
    result, checkpoints = report(), []
    with pytest.raises(check.CheckFailure) as error:
        check.run(args(send_test=True), settings, session, result,
                  lambda: checkpoints.append(json.loads(json.dumps(result))))
    assert error.value.code == "HTTP_UNAVAILABLE"
    assert result["analysisId"] in [event.analysis_id for event in store.list_events("child", 10)]
    assert any(saved.get("analysisId") == result["analysisId"] for saved in checkpoints)
    assert store.count_events() == 2
    assert len([method for method, _ in session.calls if method == "POST"]) == 2


def test_legacy_additional_destination_is_blocked(setup):
    settings, store, sender, session = setup
    with sqlite3.connect(store.path) as db:
        db.execute("INSERT INTO guardian_fcm_tokens VALUES (?, ?, ?, 1)",
                   ("legacy-guardian", "child", "synthetic-legacy-token"))
    result = report()
    assert check.run(args(send_test=True), settings, session, result) == 2
    assert "TARGET_NOT_EXCLUSIVE" in [c.get("code") for c in result["checks"]]
    sender.send_danger.assert_not_called()
