"""URL 패턴 휴리스틱 검사 (도메인 나이·모델 없이 즉시 판단 가능한 신호).

리뷰에서 지적된 노션 코드의 버그를 정정한 구현:
- IP 정규식 과다 이스케이프 → 정상 \\d 로
- 단축 URL 중첩 루프 → 단일 루프로
"""
from __future__ import annotations

import re

from .brand_rules import BRAND_RULES
from .url_utils import get_host, registered_domain, sld_label

_IP_RE = re.compile(r"^\d{1,3}(?:\.\d{1,3}){3}$")

_SUSPICIOUS_TLD = (
    ".tk", ".ml", ".ga", ".cf", ".gq", ".xyz", ".top",
    ".work", ".click", ".zip", ".mov", ".rest", ".cn",
)

def _looks_like_brand_claim(label: str, token: str) -> bool:
    """Return True only for a brand used as a standalone domain label.

    A substring match turns legitimate names such as ``coupangeats`` into a
    Coupang impersonation.  Hyphen-separated labels still catch the common
    ``brand-login`` / ``secure-brand`` phishing pattern.
    """
    return bool(re.search(rf"(?:^|-){re.escape(token)}(?:-|$)", label))


def url_pattern_score(url: str) -> tuple[int, list[str]]:
    """(점수 0~100, 사람이 읽는 근거 문장 목록) 반환.

    문장은 APP_WRITING ⑦ 예시·앱 온디바이스 판정과 같게 둔다. 하이픈·TLD·@ 같은 말은
    고령 사용자에게 판단 근거가 되지 않아서 무엇을 노린 주소인지로 말한다.
    """
    host = get_host(url)
    if not host:
        return 0, []

    score = 0
    reasons: list[str] = []
    rd = registered_domain(url)
    label = sld_label(url)

    # 1) 길이
    if len(url) > 100:
        score += 20
        reasons.append("주소가 너무 길어요.")
    elif len(url) > 75:
        score += 10

    # 2) IP 직접접속
    if _IP_RE.match(host):
        score += 40
        reasons.append("이름 없이 숫자로만 된 주소예요.")

    # 3) 하이픈 과다
    hyphens = host.count("-")
    if hyphens >= 3:
        score += 25
        reasons.append("진짜 주소처럼 보이려고 여러 단어를 이어 붙였어요.")
    elif hyphens == 2:
        score += 10

    # 4) 의심 TLD
    for tld in _SUSPICIOUS_TLD:
        if host.endswith(tld):
            score += 30
            reasons.append("누구나 공짜로 만들 수 있는 주소예요.")
            break

    # 5) 단축 URL은 점수로 쓰지 않는다. 격리 브라우저(sandbox)가 모든 URL 의 실제 착지 주소를
    # 따라가 확인하므로, 단축 여부는 그 확인의 계기일 뿐이다.

    # 6) 브랜드 사칭. 편집거리만으로는 쿠팡이츠 같은 정상 주소를 사칭으로
    # 오탐하므로, 비공식 등록도메인에서 브랜드를 독립 라벨로 주장할 때만 본다.
    for rule in BRAND_RULES:
        if rd in rule.official_domains:
            continue
        if _looks_like_brand_claim(label, rule.token):
            score += 45
            reasons.append(f"{rule.display_name} 공식 주소와 아주 비슷하게 흉내 냈어요.")
            break

    # 7) '@' 위장 기법
    authority = url.split("//", 1)[-1].split("/", 1)[0]
    if "@" in authority:
        score += 30
        reasons.append("주소 앞부분으로 진짜 주소를 가리고 있어요.")

    return min(score, 100), reasons
