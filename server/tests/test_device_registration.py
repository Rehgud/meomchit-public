from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
import sqlite3
import subprocess
import sys
import time

from fastapi.testclient import TestClient
import pytest

from app.config import Settings
from app.database import DeviceConflict, DeviceNotAllowed, SqliteStore
from app.main import create_app
from app.notifications import NotificationResult
from app.schemas import EventRequest, FcmTokenRequest


APP_KEY = "device-test-app"
SERVER_KEY = "device-test-server"


def settings(path, enabled=True):
    return Settings(path, SERVER_KEY, APP_KEY, enable_demo_registration=enabled)


def registration(**overrides):
    return dict(userId="guardian", role="guardian", fcmToken="fake-token-a",
                platform="Android") | overrides


def register(client, **overrides):
    return client.post("/v1/devices/fcm-token", json=registration(**overrides),
                       headers={"X-Api-Key": APP_KEY})


class RecordingSender:
    def __init__(self, fail=False):
        self.calls = []
        self.fail = fail

    def send_danger(self, event, destinations):
        self.calls.append((event, list(destinations)))
        if self.fail:
            raise RuntimeError("synthetic send failure")
        return NotificationResult(len({d.guardian_id for d in destinations}), "SENT")


@pytest.fixture
def api(tmp_path):
    sender = RecordingSender()
    app = create_app(settings(tmp_path / "devices.db"), sender)
    with TestClient(app) as client:
        store = app.state.event_store
        store.seed_demo_link("guardian", "child")
        yield client, store, sender


def danger(client, analysis_id="analysis-1", child_id="child", risk="DANGER"):
    return client.post("/v1/events", headers={"X-Api-Key": SERVER_KEY}, json={
        "childId": child_id, "url": "https://example.test/fcm-check",
        "riskLevel": risk, "analysisId": analysis_id,
    })


def wait_event(store, event_id, child_id="child", status="SENT"):
    deadline = time.monotonic() + 3
    while time.monotonic() < deadline:
        for event in store.list_events(child_id, 100):
            if event.event_id == event_id and event.fcm_status == status:
                return event
        time.sleep(.01)
    raise AssertionError(f"Event did not reach {status}")


def test_registration_rotation_idempotency_and_restart(api):
    client, store, _ = api
    for _ in range(2):
        response = register(client)
        assert response.status_code == 200
        assert response.json() == {"ok": True}
    store.seed_demo_link("guardian", "child-2")
    assert register(client, fcmToken="fake-token-b").status_code == 200
    with sqlite3.connect(store.path) as db:
        assert db.execute("SELECT count(*) FROM demo_devices WHERE role='guardian'").fetchone()[0] == 1
    restarted = SqliteStore(store.path)
    restarted.initialize()
    for child in ("child", "child-2"):
        assert [d.token for d in restarted.get_guardian_destinations(child)] == ["fake-token-b"]
    assert "fake-token" not in json.dumps(restarted.demo_registration_status())
    assert "fake-token" not in repr(FcmTokenRequest(**registration()))


@pytest.mark.parametrize("key", [None, "wrong", SERVER_KEY])
def test_registration_requires_app_key(api, key):
    client, store, _ = api
    response = client.post("/v1/devices/fcm-token", json=registration(),
                           headers={"X-Api-Key": key} if key else {})
    assert response.status_code == 401
    assert store.get_guardian_destinations("child") == []


@pytest.mark.parametrize("field", ["userId", "role", "fcmToken"])
def test_all_fields_are_required_and_error_is_redacted(api, field):
    client, _, _ = api
    body = registration()
    del body[field]
    result = client.post("/v1/devices/fcm-token", json=body, headers={"X-Api-Key": APP_KEY})
    assert result.status_code == 422
    assert "fake-token" not in result.text
    assert all("input" not in error for error in result.json()["detail"])


def test_android_dto_may_omit_default_platform(api):
    body = registration()
    del body["platform"]
    result = api[0].post("/v1/devices/fcm-token", json=body, headers={"X-Api-Key": APP_KEY})
    assert result.status_code == 200
    assert api[1].get_guardian_destinations("child")[0].token == body["fcmToken"]


@pytest.mark.parametrize("overrides", [
    {"userId": ""}, {"userId": " guardian"}, {"userId": "a" * 257},
    {"role": "admin"}, {"platform": "iOS"}, {"childId": "untrusted-link"},
    {"fcmToken": ""}, {"fcmToken": "hidden-token\n"}, {"fcmToken": "a" * 4097},
    {"fcmToken": 123}, {"fcmToken": None}, {"fcmToken": "비밀"},
])
def test_invalid_input_is_rejected_without_echoing_token(api, overrides):
    response = register(api[0], **overrides)
    assert response.status_code == 422
    assert "fake-token" not in response.text and "hidden-token" not in response.text


def test_malformed_json_does_not_echo_token(api):
    response = api[0].post("/v1/devices/fcm-token", content='{"fcmToken":"hidden-token",',
                          headers={"X-Api-Key": APP_KEY, "Content-Type": "application/json"})
    assert response.status_code == 422 and "hidden-token" not in response.text


def test_unknown_disabled_device_and_role_conflict(api):
    client, store, _ = api
    assert register(client, userId="unknown").status_code == 403
    conflict = register(client, role="child")
    assert conflict.status_code == 409
    # 역할 불일치는 토큰을 새로 받아도 풀리지 않는다 — 앱이 재발급하지 않도록 code 로 구분한다.
    assert conflict.json() == {"detail": {
        "code": "ROLE_MISMATCH", "message": "기기에 사전 지정된 역할과 다릅니다."}}
    assert register(client).status_code == 200
    store.set_demo_device_enabled("guardian", False)
    assert register(client).status_code == 403
    assert store.get_guardian_destinations("child") == []
    store.set_demo_device_enabled("guardian", True)
    assert store.get_guardian_destinations("child") == []  # must re-register
    assert register(client).status_code == 200
    assert len(store.get_guardian_destinations("child")) == 1


def test_registration_disabled_by_default(tmp_path):
    app = create_app(Settings(tmp_path / "disabled.db", SERVER_KEY, APP_KEY))
    with TestClient(app) as client:
        app.state.event_store.seed_demo_link("guardian", "child")
        assert register(client).status_code == 403


@pytest.mark.parametrize("value, expected", [("true", True), ("false", False), ("TRUE", True)])
def test_registration_flag_parsing(monkeypatch, value, expected):
    monkeypatch.setenv("CORE_ENABLE_DEMO_REGISTRATION", value)
    assert Settings.from_env().enable_demo_registration is expected


def test_invalid_registration_flag_fails_closed(monkeypatch):
    monkeypatch.setenv("CORE_ENABLE_DEMO_REGISTRATION", "maybe")
    with pytest.raises(RuntimeError, match="CORE_ENABLE_DEMO_REGISTRATION"):
        Settings.from_env()


def test_token_cannot_be_assigned_to_another_device(api):
    client, store, _ = api
    store.seed_demo_link("guardian-2", "child")
    assert register(client).status_code == 200
    for response in (register(client, userId="guardian-2"),
                     register(client, userId="child", role="child")):
        assert response.status_code == 409
        assert response.json()["detail"]["code"] == "TOKEN_IN_USE"
        assert "fake-token" not in response.text
    assert [d.guardian_id for d in store.get_guardian_destinations("child")] == ["guardian"]


def test_child_registration_and_unlinked_guardian_are_not_destinations(api):
    client, store, _ = api
    assert register(client, userId="child", role="child", fcmToken="child-token").status_code == 200
    store.seed_demo_link("other-guardian", "other-child")
    assert register(client, userId="other-guardian", fcmToken="other-token").status_code == 200
    assert store.get_guardian_destinations("child") == []


def test_unlink_and_child_disable_preserve_other_child(api):
    client, store, _ = api
    store.seed_demo_link("guardian", "child-2")
    register(client)
    store.unlink_demo_devices("guardian", "child")
    assert store.get_guardian_destinations("child") == []
    assert len(store.get_guardian_destinations("child-2")) == 1
    store.seed_demo_link("guardian", "child")
    store.set_demo_device_enabled("child", False)
    assert store.get_guardian_destinations("child") == []
    assert len(store.get_guardian_destinations("child-2")) == 1


def test_existing_legacy_data_is_unchanged_and_collisions_rejected(api):
    client, store, _ = api
    store.upsert_guardian_token("legacy-guardian", "legacy-child", "legacy-token")
    store.block_domain("legacy-child", "example.test")
    old = danger(client, child_id="legacy-child", risk="WARNING").json()
    store.initialize()
    legacy = register(client, fcmToken="legacy-token")
    assert legacy.status_code == 409 and legacy.json()["detail"]["code"] == "TOKEN_IN_USE"
    with pytest.raises(DeviceConflict) as conflict:
        store.seed_demo_link("legacy-guardian", "new-child")
    assert conflict.value.code == "DEVICE_CONFLICT"
    with pytest.raises(DeviceConflict):
        store.upsert_guardian_token("guardian", "child", "bypass-token")
    assert store.get_guardian_destinations("legacy-child")[0].token == "legacy-token"
    assert store.get_policy("legacy-child").blocked_domains == ["example.test"]
    assert store.list_events("legacy-child", 1)[0].event_id == old["eventId"]


def test_seed_is_atomic_idempotent_and_does_not_revive_disabled_device(api):
    _, store, _ = api
    before = store.demo_registration_status()
    store.seed_demo_link("guardian", "child")
    assert store.demo_registration_status() == before
    with pytest.raises(DeviceConflict):
        store.seed_demo_link("new-guardian", "guardian")
    assert store.demo_registration_status() == before
    store.set_demo_device_enabled("child", False)
    with pytest.raises(DeviceNotAllowed):
        store.seed_demo_link("guardian", "child")
    with pytest.raises(DeviceConflict):
        store.seed_demo_link("same", "same")


def test_concurrent_registration_stays_single_current_token(api):
    _, store, _ = api
    def save(number):
        store.register_device_token(FcmTokenRequest(**registration(fcmToken=f"fake-{number}")))
    with ThreadPoolExecutor(max_workers=8) as pool:
        list(pool.map(save, range(24)))
    assert len(store.get_guardian_destinations("child")) == 1
    with sqlite3.connect(store.path) as db:
        assert db.execute("SELECT count(*) FROM demo_devices WHERE role='guardian'").fetchone()[0] == 1


def test_concurrent_token_claim_has_only_one_owner(api):
    _, store, _ = api
    store.seed_demo_link("guardian-2", "child")
    def claim(user_id):
        try:
            store.register_device_token(FcmTokenRequest(**registration(userId=user_id)))
            return "accepted"
        except DeviceConflict:
            return "conflict"
    with ThreadPoolExecutor(max_workers=2) as pool:
        assert sorted(pool.map(claim, ["guardian", "guardian-2"])) == ["accepted", "conflict"]
    assert len(store.get_guardian_destinations("child")) == 1


def test_registration_does_not_restore_unlinked_relationship(api):
    client, store, _ = api
    store.unlink_demo_devices("guardian", "child")
    assert register(client).status_code == 200
    assert store.get_guardian_destinations("child") == []


def test_registration_event_worker_query_and_duplicate_chain(api):
    client, store, sender = api
    assert register(client).status_code == 200
    first = danger(client).json()
    event = wait_event(store, first["eventId"])
    assert event.notified_guardians == 1
    with ThreadPoolExecutor(max_workers=8) as pool:
        results = list(pool.map(lambda _: danger(client).json(), range(16)))
    assert {r["eventId"] for r in results} == {first["eventId"]}
    assert store.count_events() == 1 and len(sender.calls) == 1
    assert sender.calls[0][1][0].token == "fake-token-a"
    response = client.get("/v1/events", params={"childId": "child"}, headers={"X-Api-Key": APP_KEY})
    assert response.json()["events"][0]["fcmStatus"] == "SENT"
    assert "fake-token" not in response.text
    assert register(client, fcmToken="fake-token-b").status_code == 200
    second = danger(client, "analysis-2").json()
    wait_event(store, second["eventId"])
    assert sender.calls[-1][1][0].token == "fake-token-b"
    assert danger(client, "warning", risk="WARNING").json()["fcmStatus"] == "NOT_REQUIRED"
    assert len(sender.calls) == 2


def test_late_token_registration_does_not_resend_old_event(api):
    client, store, sender = api
    first = danger(client).json()
    assert first["fcmStatus"] == "NO_GUARDIAN_TOKENS"
    register(client)
    assert danger(client).json()["eventId"] == first["eventId"]
    assert sender.calls == []
    wait_event(store, danger(client, "new-analysis").json()["eventId"])
    assert len(sender.calls) == 1


def test_send_failure_preserves_event_and_does_not_retry(api):
    client, store, sender = api
    sender.fail = True
    register(client)
    first = danger(client)
    assert first.status_code == 200
    wait_event(store, first.json()["eventId"], status="FAILED")
    assert danger(client).json()["eventId"] == first.json()["eventId"]
    assert store.count_events() == 1 and len(sender.calls) == 1


def test_no_firebase_configuration_is_still_storage_success(tmp_path):
    app = create_app(settings(tmp_path / "no-firebase.db"))
    with TestClient(app) as client:
        app.state.event_store.seed_demo_link("guardian", "child")
        register(client)
        response = danger(client)
        assert response.status_code == 200
        assert response.json()["fcmStatus"] == "NOT_CONFIGURED"
        assert response.json()["notifiedGuardians"] == 0
        assert app.state.event_store.count_events() == 1


def test_api_registration_persists_across_app_restart(tmp_path):
    config = settings(tmp_path / "restart.db")
    before = create_app(config, RecordingSender())
    with TestClient(before) as client:
        before.state.event_store.seed_demo_link("guardian", "child")
        register(client)
    sender = RecordingSender()
    after = create_app(config, sender)
    with TestClient(after) as client:
        wait_event(after.state.event_store, danger(client).json()["eventId"])
        assert sender.calls[0][1][0].token == "fake-token-a"


def test_openapi_matches_app_contract(api):
    schema = api[0].get("/openapi.json").json()
    assert "/v1/devices/fcm-token" in schema["paths"]
    request = schema["components"]["schemas"]["FcmTokenRequest"]
    assert set(request["required"]) == {"userId", "role", "fcmToken"}
    assert request["properties"]["platform"]["default"] == "Android"
    assert request["additionalProperties"] is False


def test_cli_setup_disable_and_status_without_secrets(tmp_path):
    tool = Path(__file__).resolve().parents[1] / "tools" / "demo_devices.py"
    path = tmp_path / "demo.db"
    def cli(*args):
        return subprocess.run([sys.executable, str(tool), "--database", str(path), *args],
                              cwd=tmp_path, capture_output=True, text=True, timeout=10)
    result = cli("link", "--guardian-id", "guardian", "--child-id", "child")
    assert result.returncode == 0, result.stderr
    store = SqliteStore(path)
    store.register_device_token(FcmTokenRequest(**registration()))
    assert "fake-token" not in cli("status").stdout
    assert cli("disable-device", "--user-id", "guardian").returncode == 0
    assert store.get_guardian_destinations("child") == []
    assert cli("enable-device", "--user-id", "missing").returncode == 2
