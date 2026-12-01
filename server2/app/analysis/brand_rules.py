"""URL·페이지 분석에서 함께 쓰는 브랜드 사칭 규칙."""
from __future__ import annotations

from dataclasses import dataclass

from .url_utils import registered_domain


@dataclass(frozen=True)
class BrandRule:
    token: str
    display_name: str
    official_domains: tuple[str, ...]
    page_terms: tuple[str, ...]


BRAND_RULES = (
    BrandRule("kbstar", "국민은행", ("kbstar.com",), ("국민은행", "kb국민은행", "kbstar")),
    BrandRule("kbcard", "KB국민카드", ("kbcard.com", "kbcard-ad.com"), ("국민카드", "kb국민카드", "kbcard")),
    BrandRule("shinhan", "신한은행", ("shinhan.com",), ("신한은행", "shinhan")),
    BrandRule("wooribank", "우리은행", ("wooribank.com",), ("우리은행", "wooribank")),
    BrandRule("hanabank", "하나은행", ("hanabank.com", "hanabank.me"), ("하나은행", "hanabank")),
    BrandRule("nhbank", "농협은행", ("nhbank.com",), ("농협은행", "nhbank")),
    BrandRule("naver", "네이버", ("naver.com", "naver.me"), ("네이버", "naver")),
    BrandRule("kakao", "카카오", ("kakao.com", "kakaobank.com", "kakaopay.com"), ("카카오", "kakao")),
    BrandRule("coupang", "쿠팡", ("coupang.com", "coupa.ng", "coupangeats.com"), ("쿠팡", "coupang")),
    BrandRule("toss", "토스", ("toss.im", "tossbank.com"), ("토스", "toss")),
    BrandRule("paypal", "PayPal", ("paypal.com",), ("paypal",)),
)

# 공식 도메인 묶음. 링크가 한 묶음 안에서만 움직였으면 착지 도메인의 다른 호스트로 가는 폼은 외부 전송(M3)이
# 아니다(sandbox._stays_on_official_domain). 같은 묶음이라도 다른 도메인으로 가는 폼은 전처럼 외부 전송이다. daum.net 은 이 용도로만 둔다. 사칭 규칙(M4)의 공식 도메인에
# 넣으면 다음 카페처럼 남이 쓴 글이 올라오는 곳에서 카카오 사칭 판정까지 꺼진다.
_OFFICIAL_GROUPS = tuple(frozenset(rule.official_domains) for rule in BRAND_RULES) + (frozenset({"daum.net"}),)


def official_group(domain: str) -> frozenset[str]:
    """``domain`` 과 같은 묶음의 공식 도메인들. 공식 도메인이 아니면 빈 집합."""
    return next((group for group in _OFFICIAL_GROUPS if domain in group), frozenset())


def find_page_brand_impersonation(url: str, page_text: str, has_credential_form: bool) -> str | None:
    """비공식 도메인의 자격증명 입력 화면에서만 사칭 브랜드를 반환한다.

    일반 뉴스·검색 페이지의 브랜드 언급은 피싱 신호가 아니므로, 로그인 또는
    외부 전송 폼이 동반된 경우에만 탐지한다.
    """
    if not has_credential_form:
        return None
    domain = registered_domain(url)
    normalized_text = page_text.casefold()
    for rule in BRAND_RULES:
        if domain in rule.official_domains:
            continue
        if any(term.casefold() in normalized_text for term in rule.page_terms):
            return rule.display_name
    return None
