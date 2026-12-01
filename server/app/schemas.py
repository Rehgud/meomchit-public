"""
API 요청/응답 스키마 — docs/API_CONTRACT.md 와 1:1 대응.
계약을 바꿀 때는 반드시 API_CONTRACT.md 를 먼저 고치고 여기 반영할 것.
"""
from __future__ import annotations

from datetime import datetime
from enum import Enum
from typing import Literal, Optional

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator


# --- 공통 enum ---
class EventRiskLevel(str, Enum):
    WARNING = "WARNING"
    DANGER = "DANGER"


class EventType(str, Enum):
    URL_RISK = "URL_RISK"
    MESSAGE_SMISHING = "MESSAGE_SMISHING"


class EventSource(str, Enum):
    """링크가 어디서 왔나. 없으면 문자(SMS) — 앱의 문자 보고와 서버2 outbox 는 이 필드를 싣지 않는다."""
    SMS = "SMS"
    QR = "QR"


class EventStatus(str, Enum):
    OPEN = "OPEN"


class FcmStatus(str, Enum):
    PENDING = "PENDING"
    SENDING = "SENDING"
    UNKNOWN = "UNKNOWN"
    NOT_REQUIRED = "NOT_REQUIRED"
    NO_GUARDIAN_TOKENS = "NO_GUARDIAN_TOKENS"
    NOT_CONFIGURED = "NOT_CONFIGURED"
    SENT = "SENT"
    PARTIAL = "PARTIAL"
    FAILED = "FAILED"


class PolicyPushStatus(str, Enum):
    SCHEDULED = "SCHEDULED"
    NOT_CONFIGURED = "NOT_CONFIGURED"
    NO_CHILD_TOKEN = "NO_CHILD_TOKEN"


class BlockAction(str, Enum):
    BLOCK_DOMAIN = "BLOCK_DOMAIN"
    BLOCK_SENDER = "BLOCK_SENDER"


# --- 2. 개발용 기기 토큰 등록 ---
class FcmTokenRequest(BaseModel):
    """A deliberately constrained registration surface for development devices."""

    model_config = ConfigDict(extra="forbid")

    userId: str = Field(strict=True, min_length=1, max_length=256)
    role: Literal["child", "guardian"]
    fcmToken: str = Field(strict=True, min_length=1, max_length=4096, repr=False)
    # Kotlin serialization omits FcmTokenRequest.platform when it is the default.
    platform: Literal["Android"] = "Android"

    @field_validator("userId", "fcmToken")
    @classmethod
    def validate_opaque_value(cls, value: str) -> str:
        if not value.isascii() or any(char.isspace() or not char.isprintable() for char in value):
            raise ValueError("공백 없는 출력 가능한 ASCII 문자열이어야 합니다.")
        return value


# --- 4. 이벤트 & 보호자 ---
class EventRequest(BaseModel):
    childId: str = Field(min_length=1, max_length=256)
    # Legacy URL events keep their established shape.  MESSAGE_SMISHING is a
    # text-only analysis result and intentionally has no URL to persist.
    url: Optional[str] = Field(default=None, min_length=1, max_length=8192)
    sender: Optional[str] = Field(default=None, max_length=256)
    riskLevel: EventRiskLevel
    analysisId: str = Field(min_length=1, max_length=256)
    eventType: EventType = EventType.URL_RISK
    # QR = 자녀가 QR 코드 속 링크를 확인했다(앱이 직접 보고, 2026-10-25). 보호자 알림이 "문자가 왔어요"라고 말하지 않게 싣는다.
    source: Optional[EventSource] = None

    @field_validator("childId", "analysisId")
    @classmethod
    def require_unpadded_value(cls, value: str) -> str:
        # IDs are opaque: rejecting padding avoids silently changing an
        # idempotency key or looking up a different child's events.
        if not value.strip() or value != value.strip():
            raise ValueError("빈 값이나 앞뒤 공백이 있는 값은 사용할 수 없습니다.")
        return value

    @field_validator("url")
    @classmethod
    def require_unpadded_url(cls, value: str | None) -> str | None:
        if value is not None and (not value.strip() or value != value.strip()):
            raise ValueError("빈 값이나 앞뒤 공백이 있는 값은 사용할 수 없습니다.")
        return value

    @field_validator("sender")
    @classmethod
    def normalize_sender(cls, value: str | None) -> str | None:
        if value is None:
            return None
        return value.strip() or None

    @model_validator(mode="after")
    def validate_event_target(self) -> "EventRequest":
        if self.eventType == EventType.URL_RISK and self.url is None:
            raise ValueError("URL_RISK 이벤트에는 url이 필요합니다.")
        if self.eventType == EventType.MESSAGE_SMISHING and self.url is not None:
            raise ValueError("MESSAGE_SMISHING 이벤트에는 url을 넣을 수 없습니다.")
        if self.source == EventSource.QR and self.eventType != EventType.URL_RISK:
            raise ValueError("QR 이벤트는 링크가 있는 URL_RISK 여야 합니다.")
        return self


def needs_guardian_push(request: EventRequest) -> bool:
    # DANGER 는 늘, WARNING 은 링크 없는 문자와 QR 코드만 보호자에게 보낸다(2026-10-24·25 팀장 결정).
    # 문자 속 링크 WARNING 에는 격리 분석을 못 해 내린 '분석 보류'가 섞여 있어 목록에만 둔다.
    # 링크 없는 문자는 막을 링크가 없어서, 보호자가 자녀에게 전하는 것이 유일한 대응이다.
    # QR 코드는 자녀가 직접 비춘 것이라 드물어 🟡 도 알린다("모두 보호자에게 알린다" — 팀장, 2026-10-25).
    return (request.riskLevel == EventRiskLevel.DANGER
            or request.eventType == EventType.MESSAGE_SMISHING
            or request.source == EventSource.QR)


class EventResponse(BaseModel):
    ok: bool = True
    notifiedGuardians: int = 0
    eventId: str
    fcmStatus: FcmStatus


class EventItem(BaseModel):
    eventId: str
    analysisId: str
    childId: str
    url: Optional[str] = None
    sender: Optional[str] = None
    riskLevel: EventRiskLevel
    eventType: EventType
    source: Optional[EventSource] = None
    createdAt: datetime
    status: EventStatus
    notifiedGuardians: int
    fcmStatus: FcmStatus


class EventListResponse(BaseModel):
    events: list[EventItem]


class BlockRequest(BaseModel):
    guardianId: str = Field(min_length=1)
    childId: str = Field(min_length=1)
    domain: Optional[str] = None
    sender: Optional[str] = None
    action: BlockAction = BlockAction.BLOCK_DOMAIN

    @model_validator(mode="after")
    def validate_target(self) -> "BlockRequest":
        if self.action == BlockAction.BLOCK_DOMAIN and not self.domain:
            raise ValueError("BLOCK_DOMAIN에는 domain이 필요합니다.")
        if self.action == BlockAction.BLOCK_SENDER and not self.sender:
            raise ValueError("BLOCK_SENDER에는 sender가 필요합니다.")
        return self


# --- 3. 정책 ---
class PolicyResponse(BaseModel):
    childId: str
    blockedDomains: list[str] = Field(default_factory=list)
    blockedSenders: list[str] = Field(default_factory=list)
    whitelistDomains: list[str] = Field(default_factory=list)
    strictMode: bool = False
    alwaysCheckServer: bool = False
    updatedAt: Optional[str] = None


class OkResponse(BaseModel):
    ok: bool = True


class BlockResponse(OkResponse):
    # SCHEDULED 는 발송 예약이지 자녀 휴대폰 도착이 아니다(4-3). 앱은 모르는 필드를 무시한다.
    policyPush: PolicyPushStatus
