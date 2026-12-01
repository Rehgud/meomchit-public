from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
from dataclasses import replace
from pathlib import Path
import subprocess
import sys
import threading
import time
from unittest.mock import Mock

import firebase_admin
from firebase_admin import credentials, messaging
import pytest

from app.database import GuardianDestination, SqliteStore
from app.fcm_worker import FcmWorker
from app.notifications import FirebaseAdminFcmSender, NotificationResult
from app.schemas import EventRequest


class RecordingSender:
    def __init__(self):
        self.calls = []

    def send_danger(self, event, destinations):
        self.calls.append(event.event_id)
        return NotificationResult(len({d.guardian_id for d in destinations}), "SENT")


def make_pending(store, analysis_id="pending"):
    store.upsert_guardian_token("guardian", "child", "test-token")
    return store.create_or_get_event(EventRequest(
        childId="child", url="https://demo.example", riskLevel="DANGER", analysisId=analysis_id
    ))[0]


def message_event(store, risk, analysis_id="message"):
    return store.create_or_get_event(EventRequest(
        childId="child", riskLevel=risk, analysisId=analysis_id, eventType="MESSAGE_SMISHING",
    ))[0]


def test_unsent_message_warning_escalates_to_one_danger_push(tmp_path):
    store = SqliteStore(tmp_path / "message-escalate.db")
    store.initialize()
    store.upsert_guardian_token("guardian", "child", "test-token")
    warning = message_event(store, "WARNING")
    danger = message_event(store, "DANGER")

    assert warning.fcm_status == danger.fcm_status == "PENDING"
    assert danger.event_id == warning.event_id
    assert store.claim_next_notification().risk_level == "DANGER"
    assert store.claim_next_notification() is None


def test_sent_message_warning_is_not_pushed_again_as_danger(tmp_path):
    store = SqliteStore(tmp_path / "message-sent.db")
    store.initialize()
    store.upsert_guardian_token("guardian", "child", "test-token")
    warning = message_event(store, "WARNING")
    store.claim_next_notification()
    store.update_fcm_result(warning.event_id, 1, "SENT")
    later = message_event(store, "DANGER")

    assert (later.risk_level, later.fcm_status) == ("WARNING", "SENT")
    assert store.claim_next_notification() is None


def wait_until(predicate, timeout=3.0):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if predicate():
            return
        time.sleep(0.01)
    assert predicate(), "condition did not become true within the bounded timeout"


def test_firebase_initializes_once_across_concurrent_sender_instances(tmp_path, monkeypatch):
    path = tmp_path / "fake-credentials.json"
    senders = [FirebaseAdminFcmSender(path, http_timeout_seconds=1.5) for _ in range(12)]
    certificate = Mock(return_value=credentials.ApplicationDefault())
    monkeypatch.setattr(credentials, "Certificate", certificate)
    original_initialize = firebase_admin.initialize_app
    options_seen = []

    def initialize(credential, options, name):
        options_seen.append(options.copy())
        return original_initialize(credential, options=options | {"projectId": "test-project"}, name=name)

    monkeypatch.setattr(firebase_admin, "initialize_app", initialize)
    try:
        with ThreadPoolExecutor(max_workers=12) as executor:
            apps = list(executor.map(lambda sender: sender._get_app(), senders))
        assert len({id(app) for app in apps}) == 1
        assert certificate.call_count == 1
        assert options_seen == [{"httpTimeout": 1.5}]
    finally:
        firebase_admin.delete_app(firebase_admin.get_app(senders[0]._app_name))


@pytest.mark.parametrize("timeout", [0, -1, float("inf"), float("nan"), 31])
def test_firebase_rejects_unbounded_timeout(timeout):
    with pytest.raises(ValueError):
        FirebaseAdminFcmSender(Path("unused.json"), http_timeout_seconds=timeout)


def test_firebase_partial_delivery_counts_guardians_not_tokens(tmp_path, monkeypatch):
    store = SqliteStore(tmp_path / "partial.db")
    store.initialize()
    event = make_pending(store)
    sender = FirebaseAdminFcmSender(tmp_path / "unused.json")
    monkeypatch.setattr(sender, "_get_app", lambda: object())
    sent_tokens = []

    def send(message, app):
        sent_tokens.append(message.token)
        assert message.data["eventId"] == event.event_id
        assert message.data["type"] == "DANGER_DETECTED"
        if message.token == "invalid-token":
            raise ValueError("synthetic token failure")
        return "synthetic-message-id"

    monkeypatch.setattr(messaging, "send", send)
    result = sender.send_danger(event, [
        GuardianDestination("guardian-1", "token-a"),
        GuardianDestination("guardian-1", "token-b"),
        GuardianDestination("guardian-2", "invalid-token"),
    ])
    assert result == NotificationResult(1, "PARTIAL")
    assert sent_tokens == ["token-a", "token-b", "invalid-token"]


def test_pending_notifications_are_recovered_after_restart(tmp_path):
    path = tmp_path / "restart.db"
    before = SqliteStore(path)
    before.initialize()
    pending = make_pending(before)
    # A new store/worker represents a fresh process seeing already committed work.
    after = SqliteStore(path)
    after.initialize()
    sender = RecordingSender()
    worker = FcmWorker(after, sender, poll_interval=0.01)
    worker.start()
    try:
        wait_until(lambda: after.list_events("child", 20)[0].fcm_status == "SENT")
        assert sender.calls == [pending.event_id]
        assert after.list_events("child", 20)[0].notified_guardians == 1
    finally:
        worker.stop()


@pytest.mark.parametrize("event_sender", [None, "integration-sender"])
def test_fcm_payload_matches_latest_app_inbox_metadata(tmp_path, monkeypatch, event_sender):
    store = SqliteStore(tmp_path / "metadata.db")
    store.initialize()
    event = replace(make_pending(store), sender=event_sender)
    sender = FirebaseAdminFcmSender(tmp_path / "unused.json")
    monkeypatch.setattr(sender, "_get_app", lambda: object())
    messages = []
    monkeypatch.setattr(messaging, "send", lambda message, app: messages.append(message))
    assert sender.send_danger(event, [GuardianDestination("guardian", "test-token")]).status == "SENT"
    data = messages[0].data
    assert data["eventId"] == event.event_id
    assert data["analysisId"] == event.analysis_id
    assert data["childId"] == event.child_id
    assert data.get("sender") == event_sender
    assert all(isinstance(value, str) for value in data.values())
    if event_sender is None:
        assert "sender" not in data


@pytest.mark.parametrize("source", [None, "QR"])
def test_fcm_payload_carries_qr_source_only(tmp_path, monkeypatch, source):
    store = SqliteStore(tmp_path / "source.db")
    store.initialize()
    event, _ = store.create_or_get_event(EventRequest(
        childId="child", url="https://qr.example", riskLevel="WARNING", analysisId="qr-analysis", source=source,
    ))
    sender = FirebaseAdminFcmSender(tmp_path / "unused.json")
    monkeypatch.setattr(sender, "_get_app", lambda: object())
    messages = []
    monkeypatch.setattr(messaging, "send", lambda message, app: messages.append(message))

    assert sender.send_danger(event, [GuardianDestination("guardian", "test-token")]).status == "SENT"
    assert messages[0].data.get("source") == source
    assert messages[0].data["type"] == "DANGER_DETECTED"


def test_message_smishing_fcm_payload_has_its_own_type_and_no_url(tmp_path, monkeypatch):
    store = SqliteStore(tmp_path / "message-metadata.db")
    store.initialize()
    event, _ = store.create_or_get_event(EventRequest(
        childId="child", riskLevel="DANGER", analysisId="message-analysis",
        eventType="MESSAGE_SMISHING",
    ))
    sender = FirebaseAdminFcmSender(tmp_path / "unused.json")
    monkeypatch.setattr(sender, "_get_app", lambda: object())
    messages = []
    monkeypatch.setattr(messaging, "send", lambda message, app: messages.append(message))

    assert sender.send_danger(event, [GuardianDestination("guardian", "test-token")]).status == "SENT"
    assert messages[0].data["type"] == "MESSAGE_SMISHING"
    assert messages[0].data["eventType"] == "MESSAGE_SMISHING"
    assert "url" not in messages[0].data


def test_interrupted_send_is_unknown_and_is_never_repeated(tmp_path):
    store = SqliteStore(tmp_path / "interrupted.db")
    store.initialize()
    event = make_pending(store)
    assert store.claim_next_notification().event_id == event.event_id
    sender = RecordingSender()
    worker = FcmWorker(store, sender, poll_interval=0.01)
    worker.start()
    try:
        wait_until(lambda: store.list_events("child", 20)[0].fcm_status == "UNKNOWN")
        duplicate = make_pending(store)
        assert duplicate.event_id == event.event_id
        assert duplicate.fcm_status == "UNKNOWN"
        assert store.count_events() == 1
        assert sender.calls == []
    finally:
        worker.stop()


def test_second_worker_does_not_recover_active_send_and_takes_over_after_stop(tmp_path):
    store = SqliteStore(tmp_path / "ownership.db")
    store.initialize()
    event = make_pending(store)
    entered = threading.Event()
    release = threading.Event()

    class GatedSender(RecordingSender):
        def send_danger(self, event, destinations):
            entered.set()
            assert release.wait(timeout=4)
            return super().send_danger(event, destinations)

    first_sender = GatedSender()
    second_sender = RecordingSender()
    first = FcmWorker(store, first_sender, poll_interval=0.01)
    second = FcmWorker(store, second_sender, poll_interval=0.01)
    first.start()
    try:
        assert entered.wait(timeout=2)
        second.start()
        first.stop(timeout=0.01)
        next_event = make_pending(store, "next-event")
        # The stopped-but-still-sending worker keeps its flock. The follower must
        # not mark that send UNKNOWN or claim another event until it is released.
        time.sleep(0.05)
        states = {e.event_id: e.fcm_status for e in store.list_events("child", 20)}
        assert states[event.event_id] == "SENDING"
        assert states[next_event.event_id] == "PENDING"
        assert second_sender.calls == []
        release.set()
        wait_until(lambda: all(e.fcm_status == "SENT" for e in store.list_events("child", 20)))
        assert first_sender.calls == [event.event_id]
        assert second_sender.calls == [next_event.event_id]
    finally:
        release.set()
        first.stop()
        second.stop()


def test_fcm_result_database_failure_does_not_repeat_delivery(tmp_path, monkeypatch):
    store = SqliteStore(tmp_path / "result-retry.db")
    store.initialize()
    event = make_pending(store)
    sender = RecordingSender()
    original = store.update_fcm_result
    calls = []

    def fail_once(*args):
        calls.append(args)
        if len(calls) == 1:
            raise RuntimeError("simulated transient result write failure")
        return original(*args)

    monkeypatch.setattr(store, "update_fcm_result", fail_once)
    worker = FcmWorker(store, sender, poll_interval=0.01)
    worker.start()
    try:
        wait_until(lambda: store.list_events("child", 20)[0].fcm_status == "SENT")
        assert sender.calls == [event.event_id]
        assert len(calls) == 2
    finally:
        worker.stop()


def test_process_crash_releases_worker_lock_without_repeating_ambiguous_send(tmp_path):
    path = tmp_path / "process-crash.db"
    ready = tmp_path / "sender-entered"
    store = SqliteStore(path)
    store.initialize()
    interrupted = make_pending(store)
    script = """
from pathlib import Path
import sys
import threading
from app.database import SqliteStore
from app.fcm_worker import FcmWorker

class BlockedSender:
    def send_danger(self, event, destinations):
        Path(sys.argv[2]).touch()
        threading.Event().wait()

worker = FcmWorker(SqliteStore(Path(sys.argv[1])), BlockedSender(), poll_interval=0.01)
worker.start()
threading.Event().wait()
"""
    process = subprocess.Popen(
        [sys.executable, "-c", script, str(path), str(ready)],
        cwd=Path(__file__).resolve().parents[1],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.PIPE,
    )
    follower_sender = RecordingSender()
    follower = FcmWorker(store, follower_sender, poll_interval=0.01)
    try:
        wait_until(ready.exists)
        assert store.list_events("child", 20)[0].fcm_status == "SENDING"
        follower.start()
        process.terminate()
        process.wait(timeout=3)
        wait_until(lambda: store.list_events("child", 20)[0].fcm_status == "UNKNOWN")
        assert follower_sender.calls == []
        queued = make_pending(store, "after-crash")
        wait_until(lambda: store.list_events("child", 20)[0].fcm_status == "SENT")
        assert follower_sender.calls == [queued.event_id]
        states = {e.event_id: e.fcm_status for e in store.list_events("child", 20)}
        assert states[interrupted.event_id] == "UNKNOWN"
    finally:
        if process.poll() is None:
            process.terminate()
            process.wait(timeout=3)
        if process.stderr is not None:
            process.stderr.close()
        follower.stop()
