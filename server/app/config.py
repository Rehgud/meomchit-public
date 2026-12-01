"""서버1 런타임 설정."""
from __future__ import annotations

import os
import math
from dataclasses import dataclass
from pathlib import Path

from dotenv import load_dotenv

SERVER_DIRECTORY = Path(__file__).resolve().parents[1]


def _server_path(value: str) -> Path:
    path = Path(value)
    return path if path.is_absolute() else SERVER_DIRECTORY / path


@dataclass(frozen=True)
class Settings:
    database_path: Path
    server_to_server_api_key: str | None
    app_api_key: str | None
    firebase_credentials_path: Path | None = None
    fcm_http_timeout_seconds: float = 2.0
    enable_demo_registration: bool = False

    @classmethod
    def from_env(cls) -> "Settings":
        load_dotenv(SERVER_DIRECTORY / ".env")
        credentials = os.getenv("FIREBASE_CREDENTIALS_PATH", "").strip()
        demo_registration = os.getenv("CORE_ENABLE_DEMO_REGISTRATION", "false").lower()
        if demo_registration not in {"true", "false"}:
            raise RuntimeError("CORE_ENABLE_DEMO_REGISTRATION은 true 또는 false여야 합니다.")
        return cls(
            database_path=_server_path(os.getenv("CORE_DATABASE_PATH", "./data/core.db")),
            server_to_server_api_key=os.getenv("SERVER_TO_SERVER_API_KEY"),
            app_api_key=os.getenv("APP_API_KEY"),
            firebase_credentials_path=_server_path(credentials) if credentials else None,
            fcm_http_timeout_seconds=float(os.getenv("FCM_HTTP_TIMEOUT_SECONDS", "2")),
            enable_demo_registration=demo_registration == "true",
        )

    def validate(self) -> None:
        missing = [
            name
            for name, value in (
                ("SERVER_TO_SERVER_API_KEY", self.server_to_server_api_key),
                ("APP_API_KEY", self.app_api_key),
            )
            if not value
        ]
        if missing:
            raise RuntimeError(f"필수 환경변수가 없습니다: {', '.join(missing)}")
        for name, value in (
            ("SERVER_TO_SERVER_API_KEY", self.server_to_server_api_key),
            ("APP_API_KEY", self.app_api_key),
        ):
            if not value or not value.isascii() or any(c.isspace() or not c.isprintable() for c in value):
                raise RuntimeError(f"{name}는 공백 없는 출력 가능한 ASCII 문자열이어야 합니다.")
        if self.server_to_server_api_key == self.app_api_key:
            raise RuntimeError(
                "SERVER_TO_SERVER_API_KEY와 APP_API_KEY는 서로 다른 값이어야 합니다."
            )
        if not math.isfinite(self.fcm_http_timeout_seconds) or not 0 < self.fcm_http_timeout_seconds <= 30:
            raise RuntimeError("FCM_HTTP_TIMEOUT_SECONDS는 0보다 크고 30 이하인 유한한 값이어야 합니다.")
