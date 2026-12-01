from __future__ import annotations

from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import threading
import time

import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.database import EventRecord, GuardianDestination
from app.main import create_app
from app.notifications import NotificationResult


SERVER_KEY = "test-server-key"
APP_KEY = "test-app-key"


class RecordingFcmSender:
    def __init__(self, *, fail: bool = False) -> None:
        self.fail = fail
        self.calls: list[tuple[EventRecord, list[GuardianDestination]]] = []

    def send_danger(self, event, destinations):
        copied = list(destinations)
        self.calls.append((event, copied))
        if self.fail:
            raise RuntimeError("simulated FCM failure")
        return NotificationResult(
            notified_guardians=len({item.guardian_id for item in copied}),
            status="SENT",
        )


def make_settings(database_path: Path) -> Settings:
    return Settings(
        database_path=database_path,
        server_to_server_api_key=SERVER_KEY,
        app_api_key=APP_KEY,
    )


@pytest.fixture
def api(tmp_path):
    sender = RecordingFcmSender()
    app = create_app(make_settings(tmp_path / "events.db"), sender)
    with TestClient(app) as client:
        yield client, app.state.event_store, sender


def event_payload(**overrides):
    payload = {
        "childId": "child-1",
        "url": "https://danger.example/login",
        "sender": "010-1234-5678",
        "riskLevel": "WARNING",
        "analysisId": "analysis-1",
    }
    payload.update(overrides)
    return payload


def post_event(client: TestClient, payload: dict):
    return client.post(
        "/v1/events", json=payload, headers={"X-Api-Key": SERVER_KEY}
    )


def get_events(client: TestClient, child_id: str = "child-1", limit: int = 20):
    return client.get(
        "/v1/events",
        params={"childId": child_id, "limit": limit},
        headers={"X-Api-Key": APP_KEY},
    )


def wait_for_fcm(client: TestClient, status: str, *, timeout: float = 3.0):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        response = get_events(client)
        assert response.status_code == 200
        events = response.json()["events"]
        if events and events[0]["fcmStatus"] == status:
            return events[0]
        time.sleep(0.01)
    raise AssertionError(f"FCM did not reach {status}: {events}")


def test_create_event_with_valid_server_key(api):
    client, store, _ = api
    response = post_event(client, event_payload())

    assert response.status_code == 200
    assert response.json()["ok"] is True
    assert response.json()["notifiedGuardians"] == 0
    assert response.json()["eventId"]
    assert store.count_events() == 1
    stored = get_events(client).json()["events"][0]
    assert set(stored) == {
        "eventId",
        "analysisId",
        "childId",
        "url",
        "sender",
        "riskLevel",
        "eventType",
        "source",
        "createdAt",
        "status",
        "notifiedGuardians",
        "fcmStatus",
    }
    assert stored["analysisId"] == "analysis-1"
    assert stored["eventType"] == "URL_RISK"
    assert stored["status"] == "OPEN"


def test_app_key_can_report_event_as_documented_fallback(api):
    client, store, _ = api
    response = client.post(
        "/v1/events",
        json=event_payload(analysisId="app-fallback-1"),
        headers={"X-Api-Key": APP_KEY},
    )

    assert response.status_code == 200
    assert response.json()["eventId"]
    assert store.count_events() == 1


@pytest.mark.parametrize("headers", [{}, {"X-Api-Key": "wrong-key"}])
def test_missing_or_wrong_server_key_returns_401(api, headers):
    client, _, _ = api
    response = client.post("/v1/events", json=event_payload(), headers=headers)
    assert response.status_code == 401


def test_missing_required_field_returns_validation_error(api):
    client, _, _ = api
    payload = event_payload()
    payload.pop("analysisId")
    response = post_event(client, payload)
    assert response.status_code == 422


def test_sender_is_optional(api):
    client, _, _ = api
    payload = event_payload()
    payload.pop("sender")
    assert post_event(client, payload).status_code == 200
    assert get_events(client).json()["events"][0]["sender"] is None


def test_message_smishing_event_has_no_url_and_is_notified(api):
    client, store, sender = api
    store.upsert_guardian_token("guardian-1", "child-1", "token-1")
    response = post_event(client, {
        "childId": "child-1", "sender": "message-sender", "riskLevel": "DANGER",
        "analysisId": "message-analysis-1", "eventType": "MESSAGE_SMISHING",
    })

    assert response.status_code == 200
    event = wait_for_fcm(client, "SENT")
    assert event["url"] is None
    assert event["eventType"] == "MESSAGE_SMISHING"
    assert sender.calls[0][0].event_type == "MESSAGE_SMISHING"


def test_message_smishing_warning_is_notified(api):
    # 링크 없는 WARNING 은 보호자에게 보낸다. 링크 WARNING 은 목록에만(test_warning_is_stored_without_fcm_call).
    client, store, sender = api
    store.upsert_guardian_token("guardian-1", "child-1", "token-1")
    response = post_event(client, {
        "childId": "child-1", "riskLevel": "WARNING",
        "analysisId": "message-warning-1", "eventType": "MESSAGE_SMISHING",
    })

    assert response.json()["fcmStatus"] == "PENDING"
    event = wait_for_fcm(client, "SENT")
    assert event["riskLevel"] == "WARNING"
    assert sender.calls[0][0].risk_level == "WARNING"


def test_qr_warning_is_notified_and_listed_with_its_source(api):
    # QR 코드는 🟡 도 보호자에게 보낸다. 출처가 목록·푸시에 실려야 보호자 앱이 "문자가 왔어요"라고 하지 않는다.
    client, store, sender = api
    store.upsert_guardian_token("guardian-1", "child-1", "token-1")
    response = post_event(client, event_payload(sender=None, analysisId="qr-warning-1", source="QR"))

    assert response.json()["fcmStatus"] == "PENDING"
    event = wait_for_fcm(client, "SENT")
    assert (event["riskLevel"], event["source"]) == ("WARNING", "QR")
    assert sender.calls[0][0].source == "QR"


def test_sms_events_keep_no_source(api):
    client, _, _ = api
    post_event(client, event_payload())
    assert get_events(client).json()["events"][0]["source"] is None


@pytest.mark.parametrize("payload", [
    {"childId": "child", "riskLevel": "DANGER", "analysisId": "missing-url"},
    {"childId": "child", "url": "https://example.test", "riskLevel": "DANGER",
     "analysisId": "message-has-url", "eventType": "MESSAGE_SMISHING"},
    {"childId": "child", "riskLevel": "DANGER", "analysisId": "qr-without-url",
     "eventType": "MESSAGE_SMISHING", "source": "QR"},
])
def test_event_type_target_validation(api, payload):
    client, _, _ = api
    assert post_event(client, payload).status_code == 422


def test_same_analysis_id_is_idempotent_and_not_renotified(api):
    client, store, sender = api
    store.upsert_guardian_token("guardian-1", "child-1", "token-1")
    payload = event_payload(riskLevel="DANGER")

    first = post_event(client, payload)
    second = post_event(client, payload)

    assert first.status_code == second.status_code == 200
    assert first.json()["eventId"] == second.json()["eventId"]
    assert store.count_events() == 1
    assert wait_for_fcm(client, "SENT")["notifiedGuardians"] == 1
    assert len(sender.calls) == 1


def test_same_analysis_id_escalates_warning_to_danger_once(api):
    # C4: 앱 폴백 WARNING 이 먼저, 같은 analysisId 의 서버2 DANGER 가 늦게 와도 보호자는
    # 한 번 알림을 받아야 한다. 알림 내용은 DANGER 보고(서버2 finalUrl)를 따른다.
    client, store, sender = api
    store.upsert_guardian_token("guardian-1", "child-1", "token-1")
    warning = post_event(client, event_payload(riskLevel="WARNING"))
    danger = post_event(client, event_payload(
        riskLevel="DANGER", url="https://final.example/login", sender=None,
    ))
    again = post_event(client, event_payload(riskLevel="DANGER"))

    assert warning.json()["fcmStatus"] == "NOT_REQUIRED"
    assert danger.json()["fcmStatus"] == "PENDING"
    assert warning.json()["eventId"] == danger.json()["eventId"] == again.json()["eventId"]
    assert store.count_events() == 1
    event = wait_for_fcm(client, "SENT")
    assert event["riskLevel"] == "DANGER"
    assert event["url"] == "https://final.example/login"
    assert event["sender"] == "010-1234-5678"
    assert len(sender.calls) == 1
    assert sender.calls[0][0].url == "https://final.example/login"


def test_same_analysis_id_never_downgrades_danger(api):
    client, store, sender = api
    store.upsert_guardian_token("guardian-1", "child-1", "token-1")
    post_event(client, event_payload(riskLevel="DANGER"))
    wait_for_fcm(client, "SENT")
    later = post_event(client, event_payload(riskLevel="WARNING"))

    assert later.json()["fcmStatus"] == "SENT"
    assert get_events(client).json()["events"][0]["riskLevel"] == "DANGER"
    assert len(sender.calls) == 1


def test_same_analysis_id_from_other_child_does_not_escalate(api):
    client, store, sender = api
    store.upsert_guardian_token("guardian-2", "child-2", "token-2")
    post_event(client, event_payload(riskLevel="WARNING"))
    other = post_event(client, event_payload(riskLevel="DANGER", childId="child-2"))

    assert other.json()["fcmStatus"] == "NOT_REQUIRED"
    assert get_events(client).json()["events"][0]["riskLevel"] == "WARNING"
    assert sender.calls == []


def test_different_analysis_ids_create_separate_rows(api):
    client, store, _ = api
    post_event(client, event_payload(analysisId="analysis-1"))
    post_event(client, event_payload(analysisId="analysis-2"))
    assert store.count_events() == 2


def test_get_events_filters_child_and_orders_newest_first(api):
    client, _, _ = api
    post_event(client, event_payload(analysisId="a-1", url="https://first.example"))
    post_event(client, event_payload(analysisId="a-other", childId="child-2"))
    post_event(client, event_payload(analysisId="a-2", url="https://second.example"))

    response = get_events(client, limit=2)
    assert response.status_code == 200
    events = response.json()["events"]
    assert [event["analysisId"] for event in events] == ["a-2", "a-1"]
    assert all(event["childId"] == "child-1" for event in events)


def test_get_events_requires_separate_app_key(api):
    client, _, _ = api
    response = client.get(
        "/v1/events",
        params={"childId": "child-1"},
        headers={"X-Api-Key": SERVER_KEY},
    )
    assert response.status_code == 401


def test_warning_is_stored_without_fcm_call(api):
    client, store, sender = api
    store.upsert_guardian_token("guardian-1", "child-1", "token-1")
    response = post_event(client, event_payload(riskLevel="WARNING"))
    event = get_events(client).json()["events"][0]

    assert response.status_code == 200
    assert event["riskLevel"] == "WARNING"
    assert event["fcmStatus"] == "NOT_REQUIRED"
    assert sender.calls == []


def test_danger_calls_fcm_when_guardian_token_exists(api):
    client, store, sender = api
    store.upsert_guardian_token("guardian-1", "child-1", "token-1")
    response = post_event(client, event_payload(riskLevel="DANGER"))
    event = wait_for_fcm(client, "SENT")

    assert response.status_code == 200
    # POST acknowledges the committed event before the worker finishes delivery.
    assert response.json()["notifiedGuardians"] == 0
    assert event["notifiedGuardians"] == 1
    assert len(sender.calls) == 1
    assert event["fcmStatus"] == "SENT"


def test_danger_without_token_still_succeeds(api):
    client, _, sender = api
    response = post_event(client, event_payload(riskLevel="DANGER"))
    event = get_events(client).json()["events"][0]

    assert response.status_code == 200
    assert response.json()["notifiedGuardians"] == 0
    assert event["fcmStatus"] == "NO_GUARDIAN_TOKENS"
    assert sender.calls == []


def test_danger_with_token_but_without_firebase_config_still_succeeds(tmp_path):
    app = create_app(make_settings(tmp_path / "no-firebase.db"))
    with TestClient(app) as client:
        app.state.event_store.upsert_guardian_token(
            "guardian-1", "child-1", "token-1"
        )
        response = post_event(client, event_payload(riskLevel="DANGER"))
        event = get_events(client).json()["events"][0]

        assert response.status_code == 200
        assert response.json()["notifiedGuardians"] == 0
        assert event["fcmStatus"] == "NOT_CONFIGURED"


def test_fcm_failure_does_not_rollback_event(tmp_path):
    sender = RecordingFcmSender(fail=True)
    app = create_app(make_settings(tmp_path / "fcm-failure.db"), sender)
    with TestClient(app) as client:
        app.state.event_store.upsert_guardian_token(
            "guardian-1", "child-1", "token-1"
        )
        response = post_event(client, event_payload(riskLevel="DANGER"))
        event = wait_for_fcm(client, "FAILED")

        assert response.status_code == 200
        assert response.json()["notifiedGuardians"] == 0
        assert app.state.event_store.count_events() == 1
        assert event["fcmStatus"] == "FAILED"


def test_slow_fcm_does_not_delay_post_or_duplicate_response(tmp_path):
    entered = threading.Event()
    release = threading.Event()

    class GatedSender(RecordingFcmSender):
        def send_danger(self, event, destinations):
            entered.set()
            assert release.wait(timeout=4)
            return super().send_danger(event, destinations)

    sender = GatedSender()
    app = create_app(make_settings(tmp_path / "slow-fcm.db"), sender)
    with TestClient(app) as client:
        store = app.state.event_store
        store.upsert_guardian_token("guardian-1", "child-1", "token-1")
        try:
            started = time.monotonic()
            first = post_event(client, event_payload(riskLevel="DANGER"))
            assert time.monotonic() - started < 1.0
            assert first.status_code == 200
            assert first.json()["notifiedGuardians"] == 0
            assert entered.wait(timeout=2)
            started = time.monotonic()
            duplicate = post_event(client, event_payload(riskLevel="DANGER"))
            assert time.monotonic() - started < 1.0
            assert duplicate.json()["eventId"] == first.json()["eventId"]
            assert store.count_events() == 1
            assert get_events(client).json()["events"][0]["fcmStatus"] == "SENDING"
        finally:
            release.set()
        assert wait_for_fcm(client, "SENT")["notifiedGuardians"] == 1
        assert len(sender.calls) == 1


def test_concurrent_duplicate_requests_store_and_notify_once(api):
    client, store, sender = api
    store.upsert_guardian_token("guardian-1", "child-1", "token-1")
    payload = event_payload(riskLevel="DANGER")
    with ThreadPoolExecutor(max_workers=12) as executor:
        responses = list(executor.map(lambda _: post_event(client, payload), range(30)))
    assert {response.status_code for response in responses} == {200}
    assert len({response.json()["eventId"] for response in responses}) == 1
    assert store.count_events() == 1
    assert wait_for_fcm(client, "SENT")["notifiedGuardians"] == 1
    assert len(sender.calls) == 1


def test_data_persists_after_app_restart(tmp_path):
    database_path = tmp_path / "persistent.db"
    settings = make_settings(database_path)

    first_app = create_app(settings, RecordingFcmSender())
    with TestClient(first_app) as client:
        created = post_event(client, event_payload())
        event_id = created.json()["eventId"]

    second_app = create_app(settings, RecordingFcmSender())
    with TestClient(second_app) as client:
        events = get_events(client).json()["events"]
        assert len(events) == 1
        assert events[0]["eventId"] == event_id


def test_openapi_exposes_event_contract(api):
    client, _, _ = api
    schema = client.get("/openapi.json").json()
    event_path = schema["paths"]["/v1/events"]

    assert {"get", "post"}.issubset(event_path)
    post_parameters = event_path["post"]["parameters"]
    get_parameters = event_path["get"]["parameters"]
    assert any(item["name"] == "X-Api-Key" for item in post_parameters)
    assert any(item["name"] == "X-Api-Key" for item in get_parameters)

    request_schema = schema["components"]["schemas"]["EventRequest"]
    assert set(request_schema["required"]) == {
        "childId",
        "riskLevel",
        "analysisId",
    }
    response_schema = schema["components"]["schemas"]["EventResponse"]
    assert "eventId" in response_schema["required"]


@pytest.mark.parametrize(
    "server_key,app_key",
    [(None, APP_KEY), (SERVER_KEY, None), ("same-key", "same-key")],
)
def test_startup_rejects_missing_or_shared_api_keys(
    tmp_path, server_key, app_key
):
    settings = Settings(
        database_path=tmp_path / "invalid-settings.db",
        server_to_server_api_key=server_key,
        app_api_key=app_key,
    )
    app = create_app(settings, RecordingFcmSender())

    with pytest.raises(RuntimeError):
        with TestClient(app):
            pass
