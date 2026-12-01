"""엔진 오프라인 스모크 테스트 (네트워크 없이 휴리스틱만 검증).

실행:  PYTHONPATH=server python server/smoke_test.py
"""
from app.analysis.engine import analyze

CASES = [
    ("피싱 · 은행 사칭",      None, "고객님 국민은행 계정이 정지되었습니다. 긴급 확인 http://kbstarr-security.tk/login"),
    ("피싱 · IP 직접접속(URL만)", "http://123.45.67.89/event?id=victim", None),
    ("피싱 · 단축+지원금",     None, "정부지원금 환급 대상입니다 지금 신청 https://bit.ly/abc123"),
    ("정상 · 네이버 안내",     None, "내일 회의 자료 https://naver.com 에 올렸어요"),
    ("정상 · 지인 문자",       None, "엄마 지금 어디야? 확인하고 연락줘"),
]

for name, url, text in CASES:
    r = analyze(url=url, text=text, do_network=False)
    print(f"\n[{name}]")
    print(f"  => {r['riskLevel']} (score={r['score']}) {r['color']} — {r['title']}")
    for reason in r["detailReasons"]:
        print(f"     · {reason}")
