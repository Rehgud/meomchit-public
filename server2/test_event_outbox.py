from __future__ import annotations

import sqlite3
import json
import subprocess
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from unittest.mock import Mock, patch

import pytest
import requests
from fastapi.testclient import TestClient

from app.event_outbox import SERVER_DIR, EventOutbox, OutboxWorker
from app.event_reporter import DeliveryResult, deliver_event
from app.main import create_app


@pytest.fixture
def queue(tmp_path):
    outbox = EventOutbox(tmp_path / "outbox.db")
    outbox.initialize()
    return outbox


@pytest.fixture
def payload():
    return {"childId": "child", "url": "https://example.test/path", "riskLevel": "DANGER",
            "analysisId": "90588350-c7ed-41e9-95f3-4c260612e12e", "sender": "sender"}


@pytest.fixture(autouse=True)
def delivery_config(monkeypatch):
    monkeypatch.setenv("CORE_SERVER_BASE_URL", "http://127.0.0.1:8000/")
    monkeypatch.setenv("SERVER_TO_SERVER_API_KEY", "test-only-server-key")


def test_commit_before_response_and_restart_recovery(queue, payload):
    result = dict(riskLevel="DANGER", score=0.8, color="RED", title="위험", summaryMessage="주의해요",
                  detailReasons=[], recommendedAction="BLOCK", finalUrl=payload["url"],
                  analysisId=payload["analysisId"])
    with TestClient(create_app(queue, start_worker=False)) as client:
        with patch("app.main.engine.analyze", return_value=result):
            response = client.post("/v1/analyze", json={"childId": "child", "url": payload["url"],
                                                        "context": {"sender": "sender"}})
        assert response.status_code == 200
        assert response.json()["eventDelivery"] == "QUEUED"
        fresh = EventOutbox(queue.path)
        assert fresh.status()[0]["state"] == "pending"
    restarted = EventOutbox(queue.path)
    restarted.initialize()
    deliver = Mock(return_value=DeliveryResult(True, event_id="event-1"))
    assert restarted.process_one(deliver)
    deliver.assert_called_once_with(payload)
    assert restarted.status()[0]["state"] == "delivered"
    assert not restarted.process_one(deliver)


def test_queue_failure_preserves_verdict_and_exposes_failure(queue):
    result = dict(riskLevel="WARNING", score=0.5, color="YELLOW", title="주의", summaryMessage="주의해요",
                  detailReasons=[], recommendedAction="CAUTION", analysisId="analysis-id")
    with TestClient(create_app(queue, start_worker=False)) as client:
        with patch("app.main.engine.analyze", return_value=result), patch.object(
            queue, "enqueue", side_effect=sqlite3.OperationalError("private details")
        ):
            response = client.post("/v1/analyze", json={"childId": "child", "url": "https://example.test"})
    assert response.status_code == 200
    assert response.json()["riskLevel"] == "WARNING"
    assert response.json()["eventDelivery"] == "QUEUE_FAILED"
    assert "private details" not in response.text


def test_role_health_and_removed_core_routes(queue):
    with TestClient(create_app(queue, start_worker=False)) as client:
        health = client.get("/health").json()
        assert {k: health[k] for k in ("status", "service", "version")} == {
            "status": "ok", "service": "analysis", "version": "0.2.0"}
        assert set(health["checks"]) == {"gsb", "sandbox", "textModel"}
        for method, path in [("post", "/v1/events"), ("get", "/v1/events"),
                             ("get", "/v1/policy/child"), ("post", "/v1/guardian/block")]:
            assert getattr(client, method)(path).status_code == 404
        properties = client.get("/openapi.json").json()["components"]["schemas"]["AnalyzeResponse"]["properties"]
        assert "eventDelivery" in properties


def test_duplicate_enqueue_keeps_payload_and_single_row(queue, payload):
    queue.enqueue(payload)
    queue.enqueue(payload)
    assert len(queue.status()) == 1
    with pytest.raises(ValueError, match="conflict"):
        queue.enqueue({**payload, "childId": "another-child"})
    assert queue.claim().payload == payload


def test_concurrent_workers_claim_once(queue, payload):
    queue.enqueue(payload)
    with ThreadPoolExecutor(max_workers=8) as executor:
        claims = list(executor.map(lambda _: EventOutbox(queue.path).claim(), range(8)))
    assert sum(claim is not None for claim in claims) == 1


def test_crashed_worker_lease_recovers_and_old_ack_cannot_overwrite(queue, payload):
    queue.enqueue(payload)
    now = time.time() + 1
    old = queue.claim(now=now, lease_seconds=30)
    restarted = EventOutbox(queue.path)
    assert restarted.claim(now=now + 29) is None
    new = restarted.claim(now=now + 31)
    assert new.payload == old.payload == payload
    assert new.analysis_id == old.analysis_id
    assert new.token != old.token
    assert not queue.finish(old, DeliveryResult(True, event_id="stale"))
    assert restarted.finish(new, DeliveryResult(True, event_id="new"))
    assert queue.status()[0]["event_id"] == "new"


def test_backoff_and_retry_preserve_uuid_payload(queue, payload):
    queue.enqueue(payload)
    now = time.time() + 1
    deliver = Mock(side_effect=[DeliveryResult(False, retryable=True, error="HTTP_503"),
                               DeliveryResult(False, retryable=True, error="NETWORK_ERROR"),
                               DeliveryResult(True, event_id="event-1")])
    assert queue.process_one(deliver, now=now)
    assert not queue.process_one(deliver, now=now + 0.5)
    assert queue.process_one(deliver, now=now + 1)
    assert not queue.process_one(deliver, now=now + 2)
    assert queue.process_one(deliver, now=now + 3)
    assert [call.args[0] for call in deliver.call_args_list] == [payload, payload, payload]
    assert queue.status()[0]["attempts"] == 3
    assert queue.status()[0]["state"] == "delivered"


def test_ack_loss_retries_same_id_and_restores_event_id(queue, payload):
    queue.enqueue(payload)
    remote_rows = {}
    calls = []
    def deliver(body):
        calls.append(body.copy())
        event_id = remote_rows.setdefault(body["analysisId"], "one-core-event")
        if len(calls) == 1:
            return DeliveryResult(False, retryable=True, error="NETWORK_ERROR")
        return DeliveryResult(True, event_id=event_id)
    now = time.time() + 1
    assert queue.process_one(deliver, now=now)
    restarted = EventOutbox(queue.path)
    assert restarted.process_one(deliver, now=now + 1)
    assert len(remote_rows) == 1
    assert calls == [payload, payload]
    assert restarted.status()[0]["event_id"] == "one-core-event"


@pytest.mark.parametrize("error", ["HTTP_401", "HTTP_422", "INVALID_RESPONSE", "CONFIGURATION_ERROR"])
def test_permanent_failure_stays_visible_until_manual_replay(queue, payload, error):
    queue.enqueue(payload)
    deliver = Mock(return_value=DeliveryResult(False, error=error))
    assert queue.process_one(deliver)
    assert not queue.process_one(deliver, now=time.time() + 100000)
    assert queue.status()[0]["state"] == "failed"
    assert queue.status()[0]["last_error"] == error
    assert queue.replay(payload["analysisId"])
    assert not queue.replay(payload["analysisId"])
    success = Mock(return_value=DeliveryResult(True, event_id="event-1"))
    assert queue.process_one(success)
    success.assert_called_once_with(payload)


def test_worker_flush_and_clean_stop(queue, payload):
    queue.enqueue(payload)
    sent = threading.Event()
    def deliver(body):
        assert body == payload
        sent.set()
        return DeliveryResult(True, event_id="event-1")
    worker = OutboxWorker(queue, deliver)
    worker.start()
    assert sent.wait(3)
    worker.stop()
    assert not worker.thread.is_alive()
    assert queue.status()[0]["state"] == "delivered"


@pytest.mark.parametrize("status,retryable", [(408, True), (429, True), (500, True), (503, True),
                                               (401, False), (422, False), (404, False), (307, False)])
def test_http_failure_classification(payload, status, retryable):
    response = Mock(status_code=status)
    result = deliver_event(payload, post=Mock(return_value=response))
    assert not result.delivered
    assert result.retryable == retryable
    assert result.error == f"HTTP_{status}"
    response.close.assert_called_once()


@pytest.mark.parametrize("body", [{"ok": True, "notifiedGuardians": 0}, {"ok": False, "eventId": "a"},
    {"ok": True, "eventId": " "}, {"ok": True, "eventId": "a", "notifiedGuardians": True}, [], None])
def test_invalid_success_is_not_acknowledged(payload, body):
    response = Mock(status_code=200)
    response.json.return_value = body
    result = deliver_event(payload, post=Mock(return_value=response))
    assert result == DeliveryResult(False, error="INVALID_RESPONSE")


def test_valid_ack_and_trailing_slash(payload):
    response = Mock(status_code=200)
    response.json.return_value = {"ok": True, "eventId": "event-1", "notifiedGuardians": 0}
    post = Mock(return_value=response)
    result = deliver_event(payload, post=post)
    assert result == DeliveryResult(True, event_id="event-1")
    assert post.call_args.args == ("http://127.0.0.1:8000/v1/events",)
    assert post.call_args.kwargs["json"] == payload
    assert post.call_args.kwargs["allow_redirects"] is False


@pytest.mark.parametrize("error", [requests.Timeout, requests.ConnectionError])
def test_network_errors_are_retryable(payload, error):
    assert deliver_event(payload, post=Mock(side_effect=error)).retryable


def test_no_secrets_or_urls_in_failure_logs(queue, payload, caplog):
    queue.enqueue(payload)
    queue.process_one(Mock(side_effect=RuntimeError("test-only-server-key https://private.test")))
    assert "test-only-server-key" not in caplog.text
    assert "https://private.test" not in caplog.text
    assert queue.status()[0]["last_error"] == "DELIVERY_EXCEPTION"


def test_relative_outbox_path_is_server_based(monkeypatch, tmp_path):
    monkeypatch.chdir(tmp_path)
    monkeypatch.setenv("ANALYSIS_OUTBOX_PATH", "./data/analysis-outbox.db")
    assert EventOutbox.from_env().path == SERVER_DIR / "data/analysis-outbox.db"


def test_cli_status_and_replay_do_not_print_payloads(queue, payload, monkeypatch):
    queue.enqueue(payload)
    queue.process_one(lambda _: DeliveryResult(False, error="HTTP_401"))
    monkeypatch.setenv("ANALYSIS_OUTBOX_PATH", str(queue.path))
    result = subprocess.run([sys.executable, "-m", "app.event_outbox", "status"],
                            cwd=SERVER_DIR, capture_output=True, text=True, check=True)
    assert json.loads(result.stdout)[0]["state"] == "failed"
    assert payload["url"] not in result.stdout
    assert payload["sender"] not in result.stdout
    assert "test-only-server-key" not in result.stdout
    subprocess.run([sys.executable, "-m", "app.event_outbox", "replay", "--analysis-id", payload["analysisId"]],
                   cwd=SERVER_DIR, capture_output=True, text=True, check=True)
    assert queue.status()[0]["state"] == "pending"


@pytest.mark.parametrize("changes", [{"childId": " child"}, {"childId": " "}, {"childId": "x" * 257},
                                     {"url": "https://example.test "}, {"url": "x" * 8193},
                                     {"context": {"sender": "x" * 257}}, {"analysisId": "app-1234"},
                                     {"analysisId": ""}, {"analysisId": 12345}])
def test_analyze_input_bounds_match_core(queue, changes):
    with TestClient(create_app(queue, start_worker=False)) as client:
        with patch("app.main.engine.analyze") as engine:
            response = client.post("/v1/analyze", json={"url": "https://example.test", "childId": "child", **changes})
        assert response.status_code == 422
        engine.assert_not_called()


def test_sender_normalization():
    from app.schemas import AnalyzeContext
    assert AnalyzeContext(sender="  sender  ").sender == "sender"
    assert AnalyzeContext(sender="  ").sender is None


def test_url_less_smishing_queues_message_event(queue):
    result = dict(riskLevel="DANGER", score=0.8, color="RED", title="위험 문자",
                  summaryMessage="이 문자는 믿지 않는 게 좋아요.", detailReasons=[],
                  recommendedAction="BLOCK", redirectChain=[], finalUrl=None,
                  analysisId="message-analysis")
    with TestClient(create_app(queue, start_worker=False)) as client:
        with patch("app.main.engine.analyze", return_value=result):
            response = client.post("/v1/analyze", json={
                "childId": "child", "context": {"smsBody": "긴급 계정 정지", "sender": "sender"},
            })
    assert response.status_code == 200
    assert response.json()["eventDelivery"] == "QUEUED"
    claim = queue.claim()
    assert claim.payload == {
        "childId": "child", "eventType": "MESSAGE_SMISHING", "riskLevel": "DANGER",
        "analysisId": "message-analysis", "sender": "sender",
    }


def test_analyze_rejects_request_without_url_or_message(queue):
    with TestClient(create_app(queue, start_worker=False)) as client:
        assert client.post("/v1/analyze", json={"childId": "child"}).status_code == 422


def test_health_reports_configuration_flags_without_values(queue, monkeypatch):
    monkeypatch.setenv("GOOGLE_SAFE_BROWSING_API_KEY", "gsb-secret-key")
    monkeypatch.setenv("SANDBOX_ANALYZER_URL", "")
    monkeypatch.setenv("SANDBOX_ANALYZER_TOKEN", "sandbox-secret-token")
    monkeypatch.delenv("KCELECTRA_MODEL_DIR", raising=False)
    with TestClient(create_app(queue, start_worker=False)) as client:
        response = client.get("/health")
    assert response.json()["checks"] == {"gsb": "configured", "sandbox": "not_configured",
                                         "textModel": "disabled"}
    assert "secret" not in response.text


def test_broken_text_model_is_reported_instead_of_blocking_startup(queue, monkeypatch, tmp_path):
    monkeypatch.setenv("KCELECTRA_MODEL_DIR", str(tmp_path / "missing-model"))
    with TestClient(create_app(queue, start_worker=False)) as client:
        assert client.get("/health").json()["checks"]["textModel"] == "error"
        # 모델이 없어도 규칙 기반 문자 분석은 계속 돈다. 링크 없는 문자는 키워드만으로는 🟡 까지다(engine).
        response = client.post("/v1/analyze", json={"context": {"smsBody": "긴급 계정 정지 비밀번호 확인"}})
    assert response.status_code == 200
    assert response.json()["riskLevel"] == "WARNING"


@pytest.mark.parametrize("listed,code", [(True, "GSB_LISTED"), (False, "NOT_LISTED")])
def test_gsb_check_returns_machine_readable_code(queue, listed, code):
    with TestClient(create_app(queue, start_worker=False)) as client:
        with patch("app.main.is_safe_url", return_value=True), patch("app.main.lookup_url", return_value=listed):
            body = client.post("/v1/gsb-check", json={"url": "https://example.test"}).json()
    assert body["code"] == code
    assert body["safe"] is (not listed)


def test_gsb_check_marks_non_public_url_without_lookup(queue):
    with TestClient(create_app(queue, start_worker=False)) as client:
        with patch("app.main.lookup_url") as lookup:
            body = client.post("/v1/gsb-check", json={"url": "http://127.0.0.1/admin"}).json()
    lookup.assert_not_called()
    # reason 문장은 그대로 둔다 — 옛 앱은 아직 이 문장으로 판별한다.
    assert body == {"safe": False, "riskLevel": "DANGER", "code": "NOT_PUBLIC_URL", "source": "GSB",
                    "reason": "HTTP/HTTPS 공용 URL만 검사할 수 있습니다."}


def test_client_analysis_id_is_the_outbox_idempotency_key(queue):
    client_id = "5A8F0C1E-2B3D-4E5F-8A9B-0C1D2E3F4A5B"
    result = dict(riskLevel="DANGER", score=0.8, color="RED", title="위험한 링크예요",
                  summaryMessage="이 링크를 열지 마세요.", detailReasons=[], recommendedAction="BLOCK",
                  finalUrl="https://example.test", analysisId="server-generated")
    with TestClient(create_app(queue, start_worker=False)) as client:
        with patch("app.main.engine.analyze", side_effect=lambda **_: dict(result)):
            responses = [client.post("/v1/analyze", json={
                "childId": "child", "url": "https://example.test", "analysisId": client_id,
            }).json() for _ in range(2)]
    # 같은 문자를 다시 물어도(재시도) outbox 는 한 줄이고 둘 다 QUEUED 다.
    assert [r["analysisId"] for r in responses] == [client_id.lower()] * 2
    assert [r["eventDelivery"] for r in responses] == ["QUEUED", "QUEUED"]
    assert [row["analysis_id"] for row in queue.status()] == [client_id.lower()]
    assert queue.claim().payload["analysisId"] == client_id.lower()


def test_unavailable_sandbox_is_reported_as_pending(queue, monkeypatch):
    monkeypatch.setenv("SANDBOX_ANALYZER_URL", "")
    with TestClient(create_app(queue, start_worker=False)) as client:
        body = client.post("/v1/analyze", json={"url": "http://127.0.0.1/local-test"}).json()
    assert body["riskLevel"] == "WARNING"
    assert body["analysisPending"] is True
