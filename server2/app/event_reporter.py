"""One bounded Core delivery attempt; durable retries live in event_outbox."""
from __future__ import annotations

import logging
import os
from dataclasses import dataclass
from typing import Callable
from urllib.parse import urlsplit

import requests

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class DeliveryResult:
    delivered: bool
    retryable: bool = False
    error: str | None = None
    event_id: str | None = None


def deliver_event(payload: dict, *, post: Callable | None = None) -> DeliveryResult:
    """Validate Core's acknowledgement, never log payloads or credentials."""
    base_url = os.getenv("CORE_SERVER_BASE_URL", "").strip().rstrip("/")
    api_key = os.getenv("SERVER_TO_SERVER_API_KEY", "").strip()
    try:
        parsed = urlsplit(base_url)
        valid_url = parsed.scheme in {"http", "https"} and parsed.hostname and not (
            parsed.username or parsed.password or parsed.query or parsed.fragment
        )
    except ValueError:
        valid_url = False
    if not valid_url or not api_key:
        return DeliveryResult(False, error="CONFIGURATION_ERROR")
    try:
        response = (post or requests.post)(
            f"{base_url}/v1/events", json=payload,
            headers={"X-Api-Key": api_key}, timeout=(2, 2), allow_redirects=False,
        )
    except (requests.Timeout, requests.ConnectionError, TimeoutError, ConnectionError):
        return DeliveryResult(False, retryable=True, error="NETWORK_ERROR")
    except requests.RequestException:
        return DeliveryResult(False, error="REQUEST_ERROR")
    try:
        status = response.status_code
        if status in {408, 429} or 500 <= status < 600:
            return DeliveryResult(False, retryable=True, error=f"HTTP_{status}")
        if not 200 <= status < 300:
            return DeliveryResult(False, error=f"HTTP_{status}")
        try:
            body = response.json()
        except (ValueError, TypeError):
            return DeliveryResult(False, error="INVALID_RESPONSE")
        if not isinstance(body, dict) or body.get("ok") is not True:
            return DeliveryResult(False, error="INVALID_RESPONSE")
        event_id = body.get("eventId")
        notified = body.get("notifiedGuardians")
        if not isinstance(event_id, str) or not event_id.strip() or (
            not isinstance(notified, int) or isinstance(notified, bool) or notified < 0
        ):
            return DeliveryResult(False, error="INVALID_RESPONSE")
        return DeliveryResult(True, event_id=event_id)
    finally:
        response.close()


def report_risk_event(
    *, child_id: str, url: str, risk_level: str, analysis_id: str,
    sender: str | None = None, post: Callable | None = None,
) -> bool:
    """Compatibility helper for a single attempt; production uses the outbox."""
    payload = {"childId": child_id, "url": url, "riskLevel": risk_level,
               "analysisId": analysis_id}
    if sender:
        payload["sender"] = sender
    result = deliver_event(payload, post=post)
    if not result.delivered:
        logger.warning("Risk event delivery failed: %s", result.error)
    return result.delivered
