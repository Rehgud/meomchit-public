"""
API 요청/응답 스키마 — docs/API_CONTRACT.md 와 1:1 대응.
계약을 바꿀 때는 반드시 API_CONTRACT.md 를 먼저 고치고 여기 반영할 것.
"""
from __future__ import annotations

from enum import Enum
from typing import Literal, Optional
from uuid import UUID

from pydantic import BaseModel, Field, field_validator, model_validator


# --- 공통 enum ---
class RiskLevel(str, Enum):
    SAFE = "SAFE"
    WARNING = "WARNING"
    DANGER = "DANGER"


class Color(str, Enum):
    GREEN = "GREEN"
    YELLOW = "YELLOW"
    RED = "RED"


class Action(str, Enum):
    ALLOW = "ALLOW"
    CAUTION = "CAUTION"
    BLOCK = "BLOCK"


# --- 1. 분석 ---
class GsbCheckRequest(BaseModel):
    url: str


class GsbCheckResponse(BaseModel):
    safe: bool
    riskLevel: RiskLevel
    # 앱이 reason 문장을 문자열 비교로 해석하지 않도록 판정 사유를 코드로도 준다.
    code: Literal["GSB_LISTED", "NOT_PUBLIC_URL", "NOT_LISTED"]
    source: str = "GSB"
    reason: Optional[str] = None


class AnalyzeContext(BaseModel):
    smsBody: Optional[str] = Field(default=None, max_length=10000)
    sender: Optional[str] = Field(default=None, max_length=256)
    source: Optional[str] = None  # "SMS" | "QR" | "MESSENGER" | "MANUAL"

    @field_validator("sender")
    @classmethod
    def normalize_sender(cls, value: str | None) -> str | None:
        return value.strip() or None if value is not None else None


class AnalyzeRequest(BaseModel):
    # A message-only request is valid when smsBody is present.  Keep URL
    # validation strict when supplied so the existing link-analysis contract
    # remains unchanged.
    url: Optional[str] = Field(default=None, min_length=1, max_length=8192)
    context: Optional[AnalyzeContext] = None
    childId: Optional[str] = Field(default=None, min_length=1, max_length=256)
    # 앱이 링크마다(이 요청 한 번마다) 만든 UUID. 앱의 폴백 이벤트와 서버2 outbox 이벤트가 같은
    # 키를 쓰게 해서 서버1 analysisId UNIQUE 가 둘을 한 건으로 합치게 한다. 문자 한 통에 하나로
    # 쓰면 링크가 둘일 때 outbox 가 같은 키의 다른 판정을 QUEUE_FAILED 로 거절한다.
    analysisId: Optional[str] = None

    @field_validator("analysisId")
    @classmethod
    def canonical_uuid(cls, value: str | None) -> str | None:
        if value is None:
            return None
        try:
            # 대소문자·표기가 달라도 같은 UUID 면 같은 멱등키가 되도록 정규형으로 바꾼다.
            return str(UUID(value))
        except ValueError:
            raise ValueError("analysisId 는 UUID 여야 합니다.") from None

    @field_validator("url", "childId")
    @classmethod
    def reject_blank_or_padded(cls, value: str | None) -> str | None:
        if value is not None and (not value.strip() or value != value.strip()):
            raise ValueError("앞뒤 공백 또는 공백만 있는 값은 허용하지 않습니다.")
        return value

    @model_validator(mode="after")
    def require_url_or_message(self) -> "AnalyzeRequest":
        if self.url is None and not (self.context and self.context.smsBody and self.context.smsBody.strip()):
            raise ValueError("url 또는 context.smsBody 중 하나는 필요합니다.")
        return self


class AnalyzeResponse(BaseModel):
    riskLevel: RiskLevel
    score: float
    color: Color
    title: str
    summaryMessage: str
    detailReasons: list[str]
    recommendedAction: Action
    redirectChain: list[str] = []
    finalUrl: Optional[str] = None
    analysisId: Optional[str] = None
    # 격리 분석을 하지 못해 내린 '분석 보류' WARNING. 앱은 이 판정을 서버 확정으로 보지 않고 재검사한다.
    analysisPending: bool = False
    eventDelivery: Optional[Literal["QUEUED", "NOT_REQUIRED", "MISSING_CHILD_ID", "QUEUE_FAILED"]] = None
    textModel: Optional[dict] = None
