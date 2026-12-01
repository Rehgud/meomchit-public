"""한국어 스미싱 키워드 점수.

⚠️ 오탐(정상 문자를 위험으로) 방지를 위해 흔한 단어("확인","지금")는 제외.
실제 수집 데이터로 가중치·목록을 튜닝할 것. (docs/DATA_COLLECTION.md)
"""
from __future__ import annotations

# 카테고리: (키워드 목록, 카테고리 가중치)
CATEGORIES: dict[str, tuple[list[str], int]] = {
    "긴급/협박": (["긴급", "즉시", "서둘러", "당장", "마감", "만료", "마지막 기회"], 15),
    "유인/당첨": (["당첨", "무료", "공짜", "경품", "사은품", "지원금", "환급"], 15),
    "계정/보안": (["계정", "정지", "차단", "해지", "명의도용", "비밀번호", "본인인증"], 25),
    "금융": (["환불", "미납", "연체", "대출", "송금", "입금", "세금"], 20),
    "사칭": ([
        "국민은행", "신한", "우리은행", "하나은행", "농협", "카카오뱅크", "토스",
        "쿠팡", "관세청", "경찰", "검찰", "국세청", "건강보험", "법원", "택배",
    ], 25),
}

# 사용자에게 보일 문장. 위 분류명("긴급/협박" 등)은 코드 식별자라 화면에 내보내지 않는다
# (APP_WRITING ⑦). 앱 온디바이스 판정(OnDeviceHeuristic)과 같은 문장이라 어느 쪽이 판정해도 말이 같다.
REASONS: dict[str, str] = {
    "긴급/협박": "급하게 서두르라고 재촉하는 문자예요.",
    "유인/당첨": "공짜나 당첨을 미끼로 쓰는 문자예요.",
    "계정/보안": "계정이 잠겼다며 겁을 주는 문자예요.",
    "금융": "돈 문제로 불안하게 만드는 문자예요.",
    "사칭": "은행이나 기관을 사칭하는 문자에서 자주 보이는 말투예요.",
}


def keyword_score(text: str) -> tuple[int, list[tuple[str, list[str]]]]:
    """(점수 0~100, [(카테고리, 매칭단어들), ...]) 반환."""
    if not text:
        return 0, []
    total = 0
    hits: list[tuple[str, list[str]]] = []
    for cat, (words, weight) in CATEGORIES.items():
        matched = [w for w in words if w in text]
        if matched:
            total += weight * min(len(matched), 2)  # 카테고리당 최대 2개까지 가산
            hits.append((cat, matched))
    # 위험 조합 보너스 (협박 + 계정/금융 = 전형적 스미싱)
    cats = {c for c, _ in hits}
    if "긴급/협박" in cats and ({"계정/보안", "금융"} & cats):
        total += 15
    return min(total, 100), hits
