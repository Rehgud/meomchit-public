"""MVP API 키 인증."""
from __future__ import annotations

import secrets
from collections.abc import Iterable

from fastapi import HTTPException, status


def _matches(provided: str | None, expected: str | None) -> bool:
    # compare_digest(str, str) rejects non-ASCII text with TypeError. Malformed
    # header bytes must remain an authentication failure, not a server error.
    return bool(
        provided
        and expected
        and provided.isascii()
        and expected.isascii()
        and secrets.compare_digest(provided, expected)
    )


def require_api_key(provided: str | None, expected: str | None) -> None:
    if not _matches(provided, expected):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail={"code": "UNAUTHORIZED", "message": "유효한 API 키가 필요합니다."},
        )


def require_any_api_key(provided: str | None, expected: Iterable[str | None]) -> None:
    if not any(_matches(provided, candidate) for candidate in expected):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail={"code": "UNAUTHORIZED", "message": "유효한 API 키가 필요합니다."},
        )
