from dataclasses import replace
import time
from unittest.mock import Mock

from firebase_admin import messaging
import pytest

from app.database import SqliteStore
from app.fcm_worker import FcmWorker
from app.notifications import FirebaseAdminFcmSender, NotificationResult
from app.schemas import EventRequest, FcmTokenRequest


def register(store, token="fake-old", user="guardian"):
    store.register_device_token(FcmTokenRequest(
        userId=user, role="guardian", fcmToken=token, platform="Android"
    ))


@pytest.fixture
def setup(tmp_path, monkeypatch):
    store = SqliteStore(tmp_path / "delivery.db")
    store.initialize()
    store.seed_demo_link("guardian", "child")
    register(store)
    event, _ = store.create_or_get_event(EventRequest(
        childId="child", url="https://example.test", riskLevel="DANGER", analysisId="new-analysis"
    ))
    sender = FirebaseAdminFcmSender(tmp_path / "unused.json")
    monkeypatch.setattr(sender, "_get_app", lambda: object())
    return store, event, sender


def run_worker(store, sender):
    worker = FcmWorker(store, sender, poll_interval=.01)
    worker.start()
    try:
        deadline = time.monotonic() + 3
        while time.monotonic() < deadline:
            event = store.list_events("child", 1)[0]
            if event.fcm_status not in {"PENDING", "SENDING"}:
                return event
            time.sleep(.01)
        raise AssertionError("FCM worker did not finish")
    finally:
        worker.stop()


def test_real_sender_builds_high_priority_data_message(setup, monkeypatch):
    store, event, sender = setup
    send = Mock(return_value="synthetic-message-id")
    monkeypatch.setattr(messaging, "send", send)
    result = run_worker(store, sender)
    assert result.fcm_status == "SENT" and result.notified_guardians == 1
    message = send.call_args.args[0]
    assert message.android.priority == "high"
    assert message.notification is None
    assert message.token == "fake-old"
    assert message.data["eventId"] == event.event_id
    assert all(isinstance(value, str) for value in message.data.values())


def test_unregistered_token_is_deactivated_without_leaking_details(setup, monkeypatch, caplog):
    store, event, sender = setup
    send = Mock(side_effect=messaging.UnregisteredError("sensitive-token-must-not-appear"))
    monkeypatch.setattr(messaging, "send", send)
    result = run_worker(store, sender)
    assert result.fcm_status == "FAILED"
    assert store.get_guardian_destinations("child") == []
    assert store.count_events() == 1
    assert "UNREGISTERED" in caplog.text and "sensitive-token" not in caplog.text
    assert "fake-old" not in repr(NotificationResult(0, "FAILED", ("fake-old",)))
    register(store, "fake-new")
    assert store.get_guardian_destinations("child")[0].token == "fake-new"


@pytest.mark.parametrize("error", [
    ValueError("sensitive-token-must-not-appear"),
    messaging.SenderIdMismatchError("sensitive-token-must-not-appear"),
    TimeoutError("sensitive-token-must-not-appear"),
])
def test_other_errors_keep_token_and_do_not_leak_exception_text(setup, monkeypatch, caplog, error):
    store, _, sender = setup
    monkeypatch.setattr(messaging, "send", Mock(side_effect=error))
    assert run_worker(store, sender).fcm_status == "FAILED"
    assert store.get_guardian_destinations("child")[0].token == "fake-old"
    assert "sensitive-token" not in caplog.text


def test_inflight_expired_old_token_cannot_disable_new_registration(setup, monkeypatch):
    store, _, sender = setup
    def send(message, app):
        assert message.token == "fake-old"
        register(store, "fake-new")  # rotation while the old attempt is in flight
        raise messaging.UnregisteredError("synthetic expired old token")
    monkeypatch.setattr(messaging, "send", send)
    assert run_worker(store, sender).fcm_status == "FAILED"
    assert store.get_guardian_destinations("child")[0].token == "fake-new"


def test_partial_send_preserves_valid_guardian_and_multiple_child_links(setup, monkeypatch):
    store, _, sender = setup
    store.seed_demo_link("guardian", "child-2")
    store.seed_demo_link("other-guardian", "child")
    register(store, "fake-good", "other-guardian")
    def send(message, app):
        if message.token == "fake-old":
            raise messaging.UnregisteredError("synthetic")
        return "synthetic-id"
    monkeypatch.setattr(messaging, "send", send)
    result = run_worker(store, sender)
    assert result.fcm_status == "PARTIAL" and result.notified_guardians == 1
    assert [d.guardian_id for d in store.get_guardian_destinations("child")] == ["other-guardian"]
    assert store.get_guardian_destinations("child-2") == []
    assert len(store.demo_registration_status()["links"]) == 3


def test_result_persistence_retry_does_not_repeat_external_send(setup, monkeypatch):
    store, _, sender = setup
    send = Mock(side_effect=messaging.UnregisteredError("synthetic"))
    monkeypatch.setattr(messaging, "send", send)
    original = store.update_fcm_result
    attempts = []
    def update(*args, **kwargs):
        attempts.append(1)
        if len(attempts) == 1:
            raise RuntimeError("synthetic transient DB error")
        return original(*args, **kwargs)
    monkeypatch.setattr(store, "update_fcm_result", update)
    assert run_worker(store, sender).fcm_status == "FAILED"
    assert len(attempts) == 2 and send.call_count == 1
    assert store.get_guardian_destinations("child") == []


def test_oversized_utf8_payload_fails_without_disabling_token(setup, monkeypatch):
    store, event, sender = setup
    send = Mock()
    monkeypatch.setattr(messaging, "send", send)
    result = sender.send_danger(replace(event, url="https://example.test/" + "가" * 2000),
                                store.get_guardian_destinations("child"))
    assert result == NotificationResult(0, "FAILED")
    assert store.get_guardian_destinations("child") and send.call_count == 0
