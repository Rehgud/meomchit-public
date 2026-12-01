from pathlib import Path

import pytest
from fastapi import HTTPException
from fastapi.testclient import TestClient

from app.auth import require_any_api_key, require_api_key
from app.config import Settings
from app.main import create_app
from app.notifications import DisabledFcmSender


SERVER_KEY = "validation-server-key"
APP_KEY = "validation-app-key"


@pytest.fixture
def api(tmp_path: Path):
    application = create_app(
        Settings(
            database_path=tmp_path / "validation.db",
            server_to_server_api_key=SERVER_KEY,
            app_api_key=APP_KEY,
        ),
        DisabledFcmSender(),
    )
    with TestClient(application) as client:
        yield client, application.state.event_store


def event_payload(**overrides):
    payload = {
        "childId": "validation-child",
        "url": "https://validation.example/path",
        "riskLevel": "WARNING",
        "analysisId": "validation-analysis",
    }
    payload.update(overrides)
    return payload


def post_event(client, payload):
    return client.post(
        "/v1/events", json=payload, headers={"X-Api-Key": SERVER_KEY}
    )


@pytest.mark.parametrize("provided", ["é", "한글", "\u00ff", ""])
def test_malformed_keys_are_authentication_errors(provided):
    for authenticate in (
        lambda: require_api_key(provided, APP_KEY),
        lambda: require_any_api_key(provided, (SERVER_KEY, APP_KEY)),
    ):
        with pytest.raises(HTTPException) as error:
            authenticate()
        assert error.value.status_code == 401


@pytest.mark.parametrize("expected", [None, "", "é"])
def test_invalid_expected_keys_cannot_authenticate(expected):
    with pytest.raises(HTTPException) as error:
        require_api_key(expected, expected)
    assert error.value.status_code == 401


def test_valid_keys_are_accepted_by_the_matching_authenticator():
    require_api_key(APP_KEY, APP_KEY)
    require_any_api_key(APP_KEY, (None, SERVER_KEY, APP_KEY))
    require_any_api_key(SERVER_KEY, (SERVER_KEY, APP_KEY))


def test_non_ascii_header_bytes_return_401_across_core_routes(api):
    client, store = api
    headers = [(b"X-Api-Key", b"\xff")]
    responses = [
        client.post("/v1/events", json=event_payload(), headers=headers),
        client.get("/v1/events?childId=validation-child", headers=headers),
        client.get("/v1/policy/validation-child", headers=headers),
        client.post(
            "/v1/guardian/block",
            json={
                "childId": "validation-child", "guardianId": "guardian",
                "domain": "bad.example", "action": "BLOCK_DOMAIN",
            },
            headers=headers,
        ),
    ]
    assert [response.status_code for response in responses] == [401] * 4
    assert store.count_events() == 0
    assert store.get_policy("validation-child").blocked_domains == []


@pytest.mark.parametrize("field", ["childId", "url", "riskLevel", "analysisId"])
def test_each_required_field_is_enforced(api, field):
    client, store = api
    payload = event_payload()
    del payload[field]
    assert post_event(client, payload).status_code == 422
    assert store.count_events() == 0


@pytest.mark.parametrize("field", ["childId", "url", "analysisId"])
@pytest.mark.parametrize("value", [None, "", "  ", "\t\n", " value", "value "])
def test_blank_or_padded_required_fields_are_not_saved(api, field, value):
    client, store = api
    assert post_event(client, event_payload(**{field: value})).status_code == 422
    assert store.count_events() == 0


@pytest.mark.parametrize(
    "field,limit", [("childId", 256), ("analysisId", 256), ("url", 8192), ("sender", 256)]
)
def test_event_field_limits_reject_oversized_payloads(api, field, limit):
    client, store = api
    assert post_event(client, event_payload(**{field: "a" * (limit + 1)})).status_code == 422
    assert store.count_events() == 0
    assert post_event(client, event_payload(**{field: "a" * limit})).status_code == 200
    assert store.count_events() == 1


@pytest.mark.parametrize("sender", [None, "", "   ", "\t"])
def test_empty_optional_sender_is_stored_as_null(api, sender):
    client, store = api
    response = post_event(client, event_payload(sender=sender))
    assert response.status_code == 200
    assert store.list_events("validation-child", 20)[0].sender is None


def test_omitting_sender_and_safe_event_validation_are_preserved(api):
    client, store = api
    assert post_event(client, event_payload(riskLevel="SAFE")).status_code == 422
    assert store.count_events() == 0
    response = post_event(client, event_payload())
    assert response.status_code == 200
    assert response.json()["fcmStatus"] == "NOT_REQUIRED"
    assert store.list_events("validation-child", 20)[0].sender is None
