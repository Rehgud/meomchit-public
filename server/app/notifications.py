"""FCM 발송 인터페이스와 Firebase Admin 구현."""
from __future__ import annotations

from dataclasses import dataclass, field
import hashlib
import json
import logging
import math
from pathlib import Path
import threading
from typing import Mapping, Protocol, Sequence

from app.database import EventRecord, GuardianDestination, PolicyRecord


_FIREBASE_INIT_LOCK = threading.Lock()
logger = logging.getLogger(__name__)
FCM_DATA_LIMIT_BYTES = 4096


@dataclass(frozen=True)
class NotificationResult:
    # For POLICY_UPDATE this counts accepted child tokens, not guardians.
    notified_guardians: int
    status: str
    invalid_tokens: tuple[str, ...] = field(default=(), repr=False)


class FcmSender(Protocol):
    def send_danger(
        self, event: EventRecord, destinations: Sequence[GuardianDestination]
    ) -> NotificationResult: ...

    def send_policy_update(
        self, child_id: str, data: Mapping[str, str], tokens: Sequence[str]
    ) -> NotificationResult: ...


class DisabledFcmSender:
    def send_danger(
        self, event: EventRecord, destinations: Sequence[GuardianDestination]
    ) -> NotificationResult:
        return NotificationResult(notified_guardians=0, status="NOT_CONFIGURED")

    def send_policy_update(
        self, child_id: str, data: Mapping[str, str], tokens: Sequence[str]
    ) -> NotificationResult:
        return NotificationResult(0, "NOT_CONFIGURED")


def _data_size(data: Mapping[str, str]) -> int:
    return sum(len(key.encode("utf-8")) + len(value.encode("utf-8")) for key, value in data.items())


def build_policy_update_data(policy: PolicyRecord) -> dict[str, str]:
    """Child POLICY_UPDATE data message (API_CONTRACT 5절). FCM data is strings only."""
    def encode(values: list[str]) -> str:
        return json.dumps(values, ensure_ascii=False, separators=(",", ":"))

    data = {
        "type": "POLICY_UPDATE",
        "blockedDomains": encode(policy.blocked_domains),
        "blockedSenders": encode(policy.blocked_senders),
        "strictMode": "true" if policy.strict_mode else "false",
    }
    if _data_size(data) > FCM_DATA_LIMIT_BYTES:
        # 목록이 커도 푸시는 "정책이 바뀌었다"는 신호로 충분하다. 앱은 적용 뒤
        # GET /v1/policy 로 다시 받으므로 빈 목록만 보내고 실제 목록은 그쪽에 맡긴다.
        logger.info("POLICY_UPDATE lists omitted child_id=%s reason=PAYLOAD_TOO_LARGE",
                    policy.child_id)
        data.update(blockedDomains="[]", blockedSenders="[]")
    return data


class FirebaseAdminFcmSender:
    def __init__(
        self, credentials_path: Path, *, http_timeout_seconds: float = 2.0
    ) -> None:
        if not math.isfinite(http_timeout_seconds) or not 0 < http_timeout_seconds <= 30:
            raise ValueError("FCM HTTP timeout must be finite and between 0 and 30 seconds")
        self.credentials_path = credentials_path
        self.http_timeout_seconds = http_timeout_seconds
        self._firebase_app = None
        # Different credentials/timeouts must not silently reuse another sender's
        # global Firebase app. Neither paths nor credentials are exposed in its name.
        identity = f"{credentials_path.resolve()}:{http_timeout_seconds}".encode()
        self._app_name = "meomchit-core-" + hashlib.sha256(identity).hexdigest()[:20]

    def _get_app(self):
        if self._firebase_app is not None:
            return self._firebase_app

        import firebase_admin
        from firebase_admin import credentials

        with _FIREBASE_INIT_LOCK:
            if self._firebase_app is not None:
                return self._firebase_app
            try:
                self._firebase_app = firebase_admin.get_app(self._app_name)
            except ValueError:
                credential = credentials.Certificate(str(self.credentials_path))
                self._firebase_app = firebase_admin.initialize_app(
                    credential,
                    options={"httpTimeout": self.http_timeout_seconds},
                    name=self._app_name,
                )
        return self._firebase_app

    def send_danger(
        self, event: EventRecord, destinations: Sequence[GuardianDestination]
    ) -> NotificationResult:
        from firebase_admin import messaging

        firebase_app = self._get_app()
        # The app inserts the push into its local inbox before fetching the list.
        # Include existing metadata now so that first insert is not incomplete.
        data = {
            # Existing URL-risk notifications retain their app-consumed type;
            # text-only smishing has its own route in the receiver.
            "type": "MESSAGE_SMISHING" if event.event_type == "MESSAGE_SMISHING" else "DANGER_DETECTED",
            "eventId": event.event_id,
            "analysisId": event.analysis_id,
            "childId": event.child_id,
            "riskLevel": event.risk_level,
            "eventType": event.event_type,
        }
        if event.url is not None:
            data["url"] = event.url
        if event.sender is not None:
            data["sender"] = event.sender
        if event.source is not None:
            # QR 코드면 보호자 앱이 "문자가 왔어요" 대신 "QR 코드를 찍었어요"라고 쓴다. 문자는 싣지 않는다(옛 앱과 같은 모양).
            data["source"] = event.source
        notified_guardians: set[str] = set()
        failed = 0
        invalid_tokens: list[str] = []
        if _data_size(data) > FCM_DATA_LIMIT_BYTES:
            logger.warning("FCM send rejected event_id=%s reason=PAYLOAD_TOO_LARGE", event.event_id)
            return NotificationResult(0, "FAILED")
        for destination in destinations:
            message = messaging.Message(
                data=data.copy(),
                token=destination.token,
                android=messaging.AndroidConfig(priority="high"),
            )
            try:
                messaging.send(message, app=firebase_app)
                notified_guardians.add(destination.guardian_id)
            except messaging.UnregisteredError:
                failed += 1
                invalid_tokens.append(destination.token)
                logger.warning("FCM send failed event_id=%s reason=UNREGISTERED", event.event_id)
            except Exception as exc:
                failed += 1
                # Upstream exception text may contain request data or a token.
                # INVALID_ARGUMENT can also mean a bad payload: do not revoke it.
                logger.warning("FCM send failed event_id=%s error_type=%s", event.event_id, type(exc).__name__)

        if failed == 0:
            status = "SENT"
        elif notified_guardians:
            status = "PARTIAL"
        else:
            status = "FAILED"
        return NotificationResult(len(notified_guardians), status, tuple(invalid_tokens))

    def send_policy_update(
        self, child_id: str, data: Mapping[str, str], tokens: Sequence[str]
    ) -> NotificationResult:
        from firebase_admin import messaging

        firebase_app = self._get_app()
        sent = 0
        invalid_tokens: list[str] = []
        for token in tokens:
            message = messaging.Message(
                data=dict(data), token=token,
                android=messaging.AndroidConfig(priority="high"),
            )
            try:
                messaging.send(message, app=firebase_app)
                sent += 1
            except messaging.UnregisteredError:
                invalid_tokens.append(token)
                logger.warning("POLICY_UPDATE send failed child_id=%s reason=UNREGISTERED", child_id)
            except Exception as exc:
                # Same rule as send_danger: no upstream text, no token revocation.
                logger.warning("POLICY_UPDATE send failed child_id=%s error_type=%s",
                               child_id, type(exc).__name__)
        status = "SENT" if sent == len(tokens) else "PARTIAL" if sent else "FAILED"
        return NotificationResult(sent, status, tuple(invalid_tokens))


def build_fcm_sender(
    credentials_path: Path | None, *, http_timeout_seconds: float = 2.0
) -> FcmSender:
    if credentials_path is None:
        return DisabledFcmSender()
    return FirebaseAdminFcmSender(
        credentials_path, http_timeout_seconds=http_timeout_seconds
    )
