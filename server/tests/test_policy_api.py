from __future__ import annotations

from contextlib import contextmanager
import json
import logging
from pathlib import Path
import sqlite3
from unittest.mock import Mock

from firebase_admin import messaging
import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.database import PolicyRecord
from app.main import create_app
from app.notifications import (
    DisabledFcmSender, FirebaseAdminFcmSender, NotificationResult, build_policy_update_data,
)
from app.schemas import FcmTokenRequest


SERVER_KEY = "test-server-key"
APP_KEY = "test-app-key"


def make_settings(database_path: Path) -> Settings:
    return Settings(
        database_path=database_path,
        server_to_server_api_key=SERVER_KEY,
        app_api_key=APP_KEY,
    )


@pytest.fixture
def api(tmp_path):
    app = create_app(make_settings(tmp_path / "policy.db"), DisabledFcmSender())
    with TestClient(app) as client:
        yield client


def app_headers() -> dict[str, str]:
    return {"X-Api-Key": APP_KEY}


def get_policy(client: TestClient, child_id: str = "child-1"):
    return client.get(f"/v1/policy/{child_id}", headers=app_headers())


def block(client: TestClient, **overrides):
    payload = {
        "guardianId": "guardian-1",
        "childId": "child-1",
        "domain": "evil-demo.example",
        "action": "BLOCK_DOMAIN",
    }
    payload.update(overrides)
    return client.post("/v1/guardian/block", json=payload, headers=app_headers())


def test_empty_policy_is_returned_for_unknown_child(api):
    response = get_policy(api)

    assert response.status_code == 200
    assert response.json() == {
        "childId": "child-1",
        "blockedDomains": [],
        "blockedSenders": [],
        "whitelistDomains": [],
        "strictMode": False,
        "alwaysCheckServer": False,
        "updatedAt": None,
    }


@pytest.mark.parametrize("headers", [{}, {"X-Api-Key": SERVER_KEY}])
def test_policy_endpoints_require_app_key(api, headers):
    get_response = api.get("/v1/policy/child-1", headers=headers)
    block_response = api.post(
        "/v1/guardian/block",
        json={
            "guardianId": "guardian-1",
            "childId": "child-1",
            "domain": "evil.example",
            "action": "BLOCK_DOMAIN",
        },
        headers=headers,
    )

    assert get_response.status_code == 401
    assert block_response.status_code == 401


def test_block_domain_is_reflected_in_policy(api):
    response = block(api, domain="https://login.example.co.kr/path")
    policy = get_policy(api).json()

    assert response.status_code == 200
    assert response.json() == {"ok": True, "policyPush": "NOT_CONFIGURED"}
    assert policy["blockedDomains"] == ["example.co.kr"]
    assert policy["updatedAt"].endswith("Z")


def test_duplicate_domain_block_is_idempotent(api):
    assert block(api).status_code == 200
    assert block(api).status_code == 200
    assert get_policy(api).json()["blockedDomains"] == ["evil-demo.example"]


def test_block_sender_is_reflected_in_policy(api):
    response = block(
        api,
        domain=None,
        sender="  010-9999-8888  ",
        action="BLOCK_SENDER",
    )

    assert response.status_code == 200
    assert get_policy(api).json()["blockedSenders"] == ["010-9999-8888"]


@pytest.mark.parametrize(
    "domain", ["co.kr", "com", "https://co.kr/path", "github.io", "blogspot.com"]
)
def test_public_suffix_cannot_be_saved_as_block_rule(api, domain):
    response = block(api, domain=domain)

    assert response.status_code == 422
    assert get_policy(api).json()["blockedDomains"] == []


def test_block_request_requires_target_for_action(api):
    response = block(api, domain=None)
    assert response.status_code == 422


def test_hosted_site_does_not_block_sibling_tenants(api):
    assert block(api, domain="https://sub.bad.github.io/path").status_code == 200
    assert get_policy(api).json()["blockedDomains"] == ["bad.github.io"]


def test_unsafe_existing_policy_rows_are_suppressed_but_preserved(api, caplog):
    store = api.app.state.event_store
    store.block_domain("child-1", "github.io")
    store.block_domain("child-1", "safe.github.io")
    store.block_domain("child-1", "::1")
    store.block_domain("child-1", "localhost")
    store.block_domain("child-1", "evil-demo.example")
    with sqlite3.connect(store.path) as connection:
        connection.executemany(
            "INSERT INTO whitelist_domains (child_id, domain, created_at) VALUES (?, ?, ?)",
            [("child-1", domain, "2026-09-09T00:00:00Z") for domain in ("co.kr", "safe.example")],
        )

    policy = get_policy(api).json()
    assert policy["blockedDomains"] == [
        "::1", "evil-demo.example", "localhost", "safe.github.io"
    ]
    assert policy["whitelistDomains"] == ["safe.example"]
    assert "Suppressed 2 unsafe stored policy domain rules" in caplog.text
    assert "github.io" not in caplog.text
    assert "github.io" in store.get_policy("child-1").blocked_domains
    assert "co.kr" in store.get_policy("child-1").whitelist_domains


def test_policy_persists_after_restart(tmp_path):
    database_path = tmp_path / "persistent-policy.db"
    settings = make_settings(database_path)

    first_app = create_app(settings, DisabledFcmSender())
    with TestClient(first_app) as client:
        assert block(client).status_code == 200

    second_app = create_app(settings, DisabledFcmSender())
    with TestClient(second_app) as client:
        assert get_policy(client).json()["blockedDomains"] == ["evil-demo.example"]


# --- 자녀 POLICY_UPDATE 푸시 (API_CONTRACT 4-3·5절) ---

class RecordingPolicySender:
    """Firebase 대신 자녀에게 갈 payload 를 기록한다."""

    def __init__(self, fail=False):
        self.calls = []
        self.fail = fail

    def send_danger(self, event, destinations):  # pragma: no cover - 이 파일은 정책만 본다
        return NotificationResult(0, "SENT")

    def send_policy_update(self, child_id, data, tokens):
        self.calls.append((child_id, dict(data), list(tokens)))
        if self.fail:
            raise RuntimeError("synthetic transport failure child-token-secret")
        return NotificationResult(len(tokens), "SENT")


@contextmanager
def push_client(tmp_path, sender, *, child_token="child-token-secret"):
    app = create_app(make_settings(tmp_path / "push.db"), sender)
    with TestClient(app) as client:
        store = app.state.event_store
        store.seed_demo_link("guardian-1", "child-1")
        store.register_device_token(FcmTokenRequest(
            userId="guardian-1", role="guardian", fcmToken="guardian-token-secret"))
        if child_token:
            store.register_device_token(FcmTokenRequest(
                userId="child-1", role="child", fcmToken=child_token))
        yield client, store


def test_block_pushes_current_policy_to_child_device_only(tmp_path, caplog):
    caplog.set_level(logging.INFO)
    sender = RecordingPolicySender()
    with push_client(tmp_path, sender) as (client, _):
        assert block(client).json() == {"ok": True, "policyPush": "SCHEDULED"}
        response = block(client, domain=None, sender="010-9999-8888", action="BLOCK_SENDER")
        assert response.json()["policyPush"] == "SCHEDULED"

    assert len(sender.calls) == 2
    child_id, data, tokens = sender.calls[-1]
    assert child_id == "child-1" and tokens == ["child-token-secret"]
    # 두 번째 푸시는 그 시점의 전체 정책을 싣는다 — 앱이 합집합으로 적용해도 빠짐이 없다.
    assert data == {
        "type": "POLICY_UPDATE",
        "blockedDomains": '["evil-demo.example"]',
        "blockedSenders": '["010-9999-8888"]',
        "strictMode": "false",
    }
    assert "POLICY_UPDATE child_id=child-1 tokens=1 sent=1 status=SENT" in caplog.text
    assert "token-secret" not in caplog.text and "evil-demo" not in caplog.text


def test_block_without_child_token_or_sender_skips_push(tmp_path):
    sender = RecordingPolicySender()
    with push_client(tmp_path, sender, child_token=None) as (client, store):
        assert block(client).json()["policyPush"] == "NO_CHILD_TOKEN"
        store.register_device_token(FcmTokenRequest(
            userId="child-1", role="child", fcmToken="child-token-secret"))
        store.set_demo_device_enabled("child-1", False)
        assert block(client).json()["policyPush"] == "NO_CHILD_TOKEN"
    assert sender.calls == []

    with push_client(tmp_path / "disabled", DisabledFcmSender()) as (disabled, _):
        assert block(disabled).json() == {"ok": True, "policyPush": "NOT_CONFIGURED"}


def test_push_failure_does_not_fail_block_or_leak(tmp_path, caplog):
    sender = RecordingPolicySender(fail=True)
    with push_client(tmp_path, sender) as (client, _):
        response = block(client)
        assert response.status_code == 200 and response.json()["policyPush"] == "SCHEDULED"
        assert get_policy(client).json()["blockedDomains"] == ["evil-demo.example"]
    assert "error_type=RuntimeError" in caplog.text
    assert "token-secret" not in caplog.text


def test_oversized_policy_push_sends_empty_lists_and_keeps_policy(tmp_path):
    sender = RecordingPolicySender()
    with push_client(tmp_path, sender) as (client, store):
        for number in range(200):
            store.block_domain("child-1", f"blocked-domain-{number:03}.example")
        assert block(client).json()["policyPush"] == "SCHEDULED"
        assert len(get_policy(client).json()["blockedDomains"]) == 201
    data = sender.calls[-1][1]
    assert data["blockedDomains"] == "[]" and data["blockedSenders"] == "[]"
    assert data["type"] == "POLICY_UPDATE"


def test_policy_update_payload_limit_counts_utf8_bytes():
    def data(domains):
        return build_policy_update_data(PolicyRecord("child-1", domains, [], [], True, False, None))

    small = data(["가.example"])
    assert json.loads(small["blockedDomains"]) == ["가.example"]
    assert small["strictMode"] == "true"
    # 2000자라도 한글은 UTF-8 로 6000바이트다. 글자 수로 재면 한도를 넘겨 보낸다.
    assert data(["가" * 2000])["blockedDomains"] == "[]"


def test_real_sender_sends_high_priority_and_deactivates_unregistered_child(tmp_path, monkeypatch, caplog):
    sender = FirebaseAdminFcmSender(tmp_path / "unused.json")
    monkeypatch.setattr(sender, "_get_app", lambda: object())
    messages = []
    monkeypatch.setattr(messaging, "send", lambda message, app: messages.append(message))
    with push_client(tmp_path, sender) as (client, store):
        assert block(client).json()["policyPush"] == "SCHEDULED"
        message = messages[0]
        assert message.token == "child-token-secret"
        assert message.android.priority == "high" and message.notification is None
        assert message.data["type"] == "POLICY_UPDATE"
        assert all(isinstance(value, str) for value in message.data.values())

        monkeypatch.setattr(messaging, "send", Mock(
            side_effect=messaging.UnregisteredError("child-token-secret must not appear")))
        assert block(client, domain="second.example").json()["policyPush"] == "SCHEDULED"
        assert store.get_child_tokens("child-1") == []
        # 같은 이벤트 경로처럼 기기·연결 행은 남기고 토큰만 끈다. 보호자 토큰은 그대로다.
        assert store.get_guardian_destinations("child-1")[0].token == "guardian-token-secret"
        assert block(client, domain="third.example").json()["policyPush"] == "NO_CHILD_TOKEN"
    assert "UNREGISTERED" in caplog.text and "token-secret" not in caplog.text


def test_block_response_is_sent_before_child_push(tmp_path):
    # C2: 보호자의 차단 확인은 FCM 을 기다리지 않는다. TestClient 는 백그라운드 작업까지 끝나야
    # post 를 돌려주므로 걸린 시간으로는 못 잡는다. 그래서 ASGI 메시지 순서를 본다 — 누가
    # push_policy_update 를 guardian_block 안에서 바로 부르면 "push" 가 응답보다 먼저 온다.
    order = []

    class OrderSender(RecordingPolicySender):
        def send_policy_update(self, child_id, data, tokens):
            order.append("push")
            return super().send_policy_update(child_id, data, tokens)

    app = create_app(make_settings(tmp_path / "order.db"), OrderSender())

    async def recording_app(scope, receive, send):
        async def recording_send(message):
            if message["type"] == "http.response.body" and not message.get("more_body"):
                order.append("response")
            await send(message)
        await app(scope, receive, recording_send)

    with TestClient(recording_app) as client:
        store = app.state.event_store
        store.seed_demo_link("guardian-1", "child-1")
        store.register_device_token(FcmTokenRequest(
            userId="child-1", role="child", fcmToken="child-token-secret"))
        assert block(client).json()["policyPush"] == "SCHEDULED"
    assert order == ["response", "push"]
