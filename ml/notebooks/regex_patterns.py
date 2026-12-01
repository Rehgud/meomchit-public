from __future__ import annotations

import re
from typing import List


# ==========================================================
# 정규표현식
# ==========================================================

# URL
URL_PATTERN = re.compile(
    r"(https?://[^\s]+|www\.[^\s]+|bit\.ly/[^\s]+)",
    re.IGNORECASE,
)

# 전화번호
PHONE_PATTERN = re.compile(
    r"\b(?:01[016789]|02|0[3-9]\d)"
    r"[-.\s]?"
    r"\d{3,4}"
    r"[-.\s]?"
    r"\d{4}\b"
)

# 이메일
EMAIL_PATTERN = re.compile(
    r"[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}"
)

# 주민등록번호
RRN_PATTERN = re.compile(
    r"\d{6}-?[1-4]\d{6}"
)

# 숫자 6자리 OTP
OTP_PATTERN = re.compile(
    r"\b\d{6}\b"
)

# 국내 은행 계좌번호(범용 패턴)
ACCOUNT_PATTERN = re.compile(
    r"\b\d{2,6}-\d{2,6}-\d{2,8}\b"
)


# ==========================================================
# 탐지 함수
# ==========================================================

def find_urls(text: str) -> List[str]:
    """URL 목록 반환"""
    return URL_PATTERN.findall(text)


def find_phones(text: str) -> List[str]:
    """전화번호 목록 반환"""
    return PHONE_PATTERN.findall(text)


def find_emails(text: str) -> List[str]:
    """이메일 목록 반환"""
    return EMAIL_PATTERN.findall(text)


def find_accounts(text: str) -> List[str]:
    """계좌번호 목록 반환"""
    return ACCOUNT_PATTERN.findall(text)


def find_rrn(text: str) -> List[str]:
    """주민등록번호 패턴 반환"""
    return RRN_PATTERN.findall(text)


def find_otp(text: str) -> List[str]:
    """OTP(6자리 숫자) 반환"""
    return OTP_PATTERN.findall(text)


# ==========================================================
# 존재 여부
# ==========================================================

def has_url(text: str) -> bool:
    return bool(URL_PATTERN.search(text))


def has_phone(text: str) -> bool:
    return bool(PHONE_PATTERN.search(text))


def has_email(text: str) -> bool:
    return bool(EMAIL_PATTERN.search(text))


def has_account(text: str) -> bool:
    return bool(ACCOUNT_PATTERN.search(text))


def has_rrn(text: str) -> bool:
    return bool(RRN_PATTERN.search(text))


def has_otp(text: str) -> bool:
    return bool(OTP_PATTERN.search(text))


# ==========================================================
# 치환 함수
# ==========================================================

def replace_urls(text: str) -> str:
    """URL → <URL>"""
    return URL_PATTERN.sub("<URL>", text)


def replace_phones(text: str) -> str:
    """전화번호 → <PHONE>"""
    return PHONE_PATTERN.sub("<PHONE>", text)


def replace_emails(text: str) -> str:
    """이메일 → <EMAIL>"""
    return EMAIL_PATTERN.sub("<EMAIL>", text)


def replace_accounts(text: str) -> str:
    """계좌번호 → <ACCOUNT>"""
    return ACCOUNT_PATTERN.sub("<ACCOUNT>", text)


def replace_rrn(text: str) -> str:
    """주민등록번호 → <RRN>"""
    return RRN_PATTERN.sub("<RRN>", text)


def replace_otp(text: str) -> str:
    """OTP → <OTP>"""
    return OTP_PATTERN.sub("<OTP>", text)