from dataclasses import replace

import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app


def settings(tmp_path):
    return Settings(tmp_path / "core.db", "runtime-server", "runtime-app")


def test_health_identifies_core_and_analysis_routes_are_absent(tmp_path):
    with TestClient(create_app(settings(tmp_path))) as client:
        health = client.get("/health").json()
        assert health["status"] == "ok"
        assert health["service"] == "core"
        assert health["version"]
        assert client.post("/v1/analyze", json={"url": "https://example.test"}).status_code == 404
        assert client.post("/v1/gsb-check", json={"url": "https://example.test"}).status_code == 404
        paths = client.get("/openapi.json").json()["paths"]
        assert "/v1/analyze" not in paths
        assert {"get", "post"} <= paths["/v1/events"].keys()


@pytest.mark.parametrize("value", [" ", " key", "key ", "key\n", "키", "key\x00"])
@pytest.mark.parametrize("field", ["server_to_server_api_key", "app_api_key"])
def test_invalid_configured_key_is_rejected_without_printing_value(tmp_path, field, value):
    with pytest.raises(RuntimeError, match="ASCII") as error:
        replace(settings(tmp_path), **{field: value}).validate()
    if len(value) > 1:
        assert value not in str(error.value)


@pytest.mark.parametrize("seconds", [0, -1, float("nan"), float("inf"), 31])
def test_invalid_fcm_http_timeout_is_rejected(tmp_path, seconds):
    with pytest.raises(RuntimeError, match="FCM_HTTP_TIMEOUT_SECONDS"):
        replace(settings(tmp_path), fcm_http_timeout_seconds=seconds).validate()


def test_config_paths_do_not_depend_on_shell_working_directory(tmp_path, monkeypatch):
    from app.config import SERVER_DIRECTORY

    monkeypatch.chdir(tmp_path)
    monkeypatch.setenv("SERVER_TO_SERVER_API_KEY", "runtime-server")
    monkeypatch.setenv("APP_API_KEY", "runtime-app")
    monkeypatch.setenv("CORE_DATABASE_PATH", "data/core.db")
    monkeypatch.setenv("FIREBASE_CREDENTIALS_PATH", "credentials/firebase.json")
    loaded = Settings.from_env()
    assert loaded.database_path == SERVER_DIRECTORY / "data/core.db"
    assert loaded.firebase_credentials_path == SERVER_DIRECTORY / "credentials/firebase.json"
