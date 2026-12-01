"""
label_generator.py

Rule Engine 핵심 모듈

역할
-----
1. Feature 생성
2. Intent 점수 계산
3. Attack Tag 생성
4. Reason 생성
"""

from __future__ import annotations

from collections import Counter
from typing import Dict, List

from keyword_rules import (
    ACTION_KEYWORDS,
    ATTACK_TAG_KEYWORDS,
    INTENT_KEYWORDS,
    PERSONAL_INFO_KEYWORDS,
    URGENCY_KEYWORDS,
)

from regex_patterns import (
    has_account,
    has_email,
    has_otp,
    has_phone,
    has_rrn,
    has_url,
)


# ==========================================================
# Helper
# ==========================================================

def contains_keyword(text: str, keywords: List[str]) -> bool:
    """
    문자열 안에 키워드가 하나라도 존재하는지 확인
    """

    return any(keyword in text for keyword in keywords)


def count_keywords(text: str, keywords: List[str]) -> int:
    """
    문자열에 포함된 키워드 개수 반환
    """

    return sum(keyword in text for keyword in keywords)


# ==========================================================
# Feature 생성
# ==========================================================

def extract_features(text: str) -> Dict[str, bool]:
    """
    문장에서 Feature 추출

    Returns
    -------
    dict
    """

    features = {}

    # ------------------------------------------------------
    # Intent Feature
    # ------------------------------------------------------

    for intent, keywords in INTENT_KEYWORDS.items():

        features[f"has_{intent}"] = contains_keyword(
            text,
            keywords
        )

    # ------------------------------------------------------
    # 행동
    # ------------------------------------------------------

    features["has_action"] = contains_keyword(
        text,
        ACTION_KEYWORDS
    )

    # ------------------------------------------------------
    # 긴급성
    # ------------------------------------------------------

    features["has_urgency"] = contains_keyword(
        text,
        URGENCY_KEYWORDS
    )

    # ------------------------------------------------------
    # 개인정보
    # ------------------------------------------------------

    features["has_personal_info"] = contains_keyword(
        text,
        PERSONAL_INFO_KEYWORDS
    )

    # ------------------------------------------------------
    # Regex Feature
    # ------------------------------------------------------

    features["has_url"] = has_url(text)

    features["has_phone"] = has_phone(text)

    features["has_email"] = has_email(text)

    features["has_account"] = has_account(text)

    features["has_rrn"] = has_rrn(text)

    features["has_otp"] = has_otp(text)

    return features


# ==========================================================
# Intent 점수 계산
# ==========================================================

def calculate_intent_scores(text: str) -> Counter:
    """
    Intent별 점수 계산

    Returns
    -------
    Counter
    """

    scores = Counter()

    for intent, keywords in INTENT_KEYWORDS.items():

        scores[intent] = count_keywords(
            text,
            keywords
        )

    return scores


# ==========================================================
# Attack Tag 점수 계산
# ==========================================================

def calculate_attack_scores(text: str) -> Counter:
    """
    Attack Tag 점수 계산
    """

    scores = Counter()

    for tag, keywords in ATTACK_TAG_KEYWORDS.items():

        scores[tag] = count_keywords(
            text,
            keywords
        )

    return scores


# ==========================================================
# Intent 우선순위
# ==========================================================

INTENT_PRIORITY = [
    "card_leak",
    "tax_refund",
    "government_impersonation",
    "bank_impersonation",
    "account_lock",
    "payment_issue",
    "parcel_delivery",
    "investment_scam",
    "recruitment_scam",
    "malware_install",
    "coupon_event",
    "adult_verification",
    "wedding_invitation",
    "obituary",
]


# ==========================================================
# Attack Tag 생성
# ==========================================================

def generate_attack_tags(
    text: str,
    features: Dict[str, bool]
) -> List[str]:
    """
    Attack Tag 생성
    """

    tags = set()

    # -------------------------
    # 키워드 기반
    # -------------------------

    attack_scores = calculate_attack_scores(text)

    for tag, score in attack_scores.items():

        if score > 0:
            tags.add(tag)

    # -------------------------
    # Feature 기반
    # -------------------------

    if features["has_url"]:
        tags.add("링크클릭유도")

    if features["has_phone"]:
        tags.add("전화유도")

    if features["has_account"]:
        tags.add("송금유도")

    if features["has_personal_info"]:
        tags.add("개인정보입력")

    if features["has_urgency"]:
        tags.add("긴급행동유도")

    if features["has_otp"]:
        tags.add("OTP요구")

    if features["has_rrn"]:
        tags.add("개인정보입력")

    return sorted(tags)


# ==========================================================
# Intent 결정
# ==========================================================

def determine_intent(
    text: str,
    features: Dict[str, bool]
) -> str:
    """
    Feature + 점수를 이용하여
    최종 Intent 결정
    """

    # --------------------------------------------------
    # Feature 기반 Rule
    # --------------------------------------------------

    if (
        features["has_card_leak"]
        and features["has_bank_impersonation"]
    ):
        return "card_leak"

    if (
        features["has_tax_refund"]
        and features["has_government_impersonation"]
    ):
        return "tax_refund"

    if (
        features["has_parcel_delivery"]
        and features["has_url"]
    ):
        return "parcel_delivery"

    if (
        features["has_malware_install"]
        and features["has_url"]
    ):
        return "malware_install"

    if (
        features["has_investment_scam"]
        and features["has_url"]
    ):
        return "investment_scam"

    # --------------------------------------------------
    # 점수 기반
    # --------------------------------------------------

    scores = calculate_intent_scores(text)

    if not scores:
        return "other"

    highest = max(scores.values())

    if highest == 0:
        return "other"

    candidates = []

    for intent, score in scores.items():

        if score == highest:
            candidates.append(intent)

    # --------------------------------------------------
    # 우선순위
    # --------------------------------------------------

    for intent in INTENT_PRIORITY:

        if intent in candidates:
            return intent

    return "other"


# ==========================================================
# Reason 생성
# ==========================================================

def generate_reason(
    features: Dict[str, bool]
) -> List[str]:
    """
    탐지 근거 생성
    """

    reason = []

    if features["has_url"]:
        reason.append("URL 포함")

    if features["has_phone"]:
        reason.append("전화번호 포함")

    if features["has_account"]:
        reason.append("계좌번호 포함")

    if features["has_rrn"]:
        reason.append("주민등록번호 패턴 포함")

    if features["has_otp"]:
        reason.append("OTP 포함")

    if features["has_personal_info"]:
        reason.append("개인정보 요구")

    if features["has_action"]:
        reason.append("행동 요구")

    if features["has_urgency"]:
        reason.append("긴급 표현")

    return reason


# ==========================================================
# Main
# ==========================================================

def generate_labels(
    text: str
) -> Dict:
    """
    Rule Engine 메인 함수

    Returns
    -------
    {
        "intent": "...",
        "attack_tags": [...],
        "reason": [...],
        "features": {...}
    }
    """

    features = extract_features(text)

    intent = determine_intent(
        text,
        features
    )

    attack_tags = generate_attack_tags(
        text,
        features
    )

    reason = generate_reason(
        features
    )

    return {

        "intent": intent,

        "attack_tags": attack_tags,

        "reason": reason,

        "features": features
    }


# ==========================================================
# TEST
# ==========================================================

if __name__ == "__main__":

    sample = """
    KB국민은행입니다.

    고객님의 카드 정보가 유출되었습니다.

    즉시 https://abc.com 접속하여

    비밀번호를 변경하세요.

    문의 : 01012345678
    """

    result = generate_labels(sample)

    print()

    print("=" * 60)

    print("INTENT")

    print(result["intent"])

    print()

    print("=" * 60)

    print("ATTACK TAG")

    for tag in result["attack_tags"]:
        print("-", tag)

    print()

    print("=" * 60)

    print("REASON")

    for r in result["reason"]:
        print("-", r)

    print()

    print("=" * 60)

    print("FEATURE")

    for key, value in result["features"].items():
        print(f"{key:30} : {value}")