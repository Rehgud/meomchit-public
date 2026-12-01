"""
preprocess.py

스미싱 데이터 전처리 파이프라인

역할
-----
1. 텍스트 정규화
2. 개인정보/URL 치환
3. Rule Engine 라벨 생성
4. 전처리 결과 반환
"""

from __future__ import annotations

from typing import Dict

from label_generator import generate_labels
from normalizer import normalize
from regex_patterns import (
    replace_accounts,
    replace_emails,
    replace_otp,
    replace_phones,
    replace_rrn,
    replace_urls,
)


# ==========================================================
# 텍스트 치환
# ==========================================================

def replace_patterns(text: str) -> str:
    """
    개인정보 및 URL을 토큰으로 치환
    """

    text = replace_urls(text)

    text = replace_phones(text)

    text = replace_accounts(text)

    text = replace_rrn(text)

    text = replace_emails(text)

    text = replace_otp(text)

    return text


# ==========================================================
# 단일 문장 전처리
# ==========================================================

def preprocess_text(text: str) -> Dict:
    """
    하나의 문장을 전처리한다.

    Returns
    -------
    {
        "original_text": "...",
        "processed_text": "...",
        "intent": "...",
        "attack_tags": [...],
        "reason": [...],
        "features": {...}
    }
    """

    # 원본 저장
    original_text = text

    # 1. 정규화
    normalized_text = normalize(text)

    # 2. 패턴 치환
    processed_text = replace_patterns(normalized_text)

    # 3. Rule Engine
    labels = generate_labels(processed_text)

    return {

        "original_text": original_text,

        "processed_text": processed_text,

        "intent": labels["intent"],

        "attack_tags": labels["attack_tags"],

        "reason": labels["reason"],

        "features": labels["features"]
    }


# ==========================================================
# 테스트
# ==========================================================

if __name__ == "__main__":

    sample = """
    KB 국민은행입니다.

    고객님의 카드 정보가 유출되었습니다.

    즉시 https://abc.com 접속하여

    비밀번호를 변경하세요.

    문의 : 010-1234-5678
    """

    result = preprocess_text(sample)

    print("=" * 60)
    print("원본")
    print(result["original_text"])
    print()
    print("=" * 60)
    print("전처리")
    print(result["processed_text"])
    print()
    print("=" * 60)
    print("Intent")
    print(result["intent"])
    print()
    print("=" * 60)
    print("Attack Tags")

    for tag in result["attack_tags"]:
        print("-", tag)

    print()
    print("=" * 60)
    print("Reason")

    for reason in result["reason"]:
        print("-", reason)

    print()
    print("=" * 60)
    print("Features")

    for key, value in result["features"].items():
        print(f"{key:30} : {value}")