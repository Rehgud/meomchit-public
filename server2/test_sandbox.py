from __future__ import annotations

import os
import unittest
from types import SimpleNamespace
from unittest.mock import patch

from app.analysis.brand_rules import find_page_brand_impersonation, official_group
from app.analysis.sandbox import fetch_isolated_signals, should_render


def _external(page_url: str, *, link: str | None = None, via: tuple[str, ...] = (), **form_signals) -> bool:
    """M3 for a link that ended at page_url, given the worker's form signals.

    ``link`` is the address in the SMS (the page itself unless given) and ``via`` what lay between.
    """
    link = link or page_url
    chain = [page_url] if link == page_url and not via else [link, *via, page_url]
    response = SimpleNamespace(
        status_code=200,
        json=lambda: {"signals": {"finalUrl": page_url, "redirectChain": chain, **form_signals}},
    )
    with patch.dict(os.environ, {
        "SANDBOX_ANALYZER_URL": "http://127.0.0.1:3010",
        "SANDBOX_ANALYZER_TOKEN": "test-token",
    }, clear=False):
        signals = fetch_isolated_signals(link, timeout=10, post=lambda *_, **__: response)
    return signals["form_posts_external"]


class SandboxClientTests(unittest.TestCase):
    def test_renderer_is_only_selected_for_a_static_shell(self) -> None:
        self.assertTrue(should_render({"title": None, "has_login_form": False}))
        self.assertFalse(should_render({"title": "로그인", "has_login_form": False}))
        self.assertFalse(should_render({"error": "TimeoutError"}))

    def test_valid_response_is_bounded_and_normalized(self) -> None:
        response = SimpleNamespace(
            status_code=200,
            json=lambda: {
                "signals": {
                    "title": "  로그인  ",
                    "hasPasswordInput": True,
                    "hasLoginForm": True,
                    "formPostsExternal": False,
                    "pageText": "x" * 60_000,
                    "finalUrl": "https://example.test/login",
                    "redirectChain": ["https://example.test", "https://example.test/login"],
                    "autoRedirect": True,
                }
            },
        )
        with patch.dict(os.environ, {
            "SANDBOX_ANALYZER_URL": "http://127.0.0.1:3010",
            "SANDBOX_ANALYZER_TOKEN": "test-token",
        }, clear=False):
            result = fetch_isolated_signals(
                "https://example.test", timeout=10, post=lambda *_, **__: response
            )

        self.assertEqual("로그인", result["title"])
        self.assertEqual(50_000, len(result["page_text"]))
        self.assertTrue(result["has_password_input"])
        self.assertTrue(result["auto_redirect"])
        self.assertEqual(["https://example.test", "https://example.test/login"], result["redirect_chain"])

    def test_a_form_within_an_official_domain_is_not_external_when_the_link_never_left_it(self) -> None:
        sibling = {"formPostsExternal": True, "formActionTargets": ["m.search.naver.com"]}
        # 포털 검색 폼이 이렇게 간다. 호스트 이름만 비교하던 때는 외부 전송이었다.
        self.assertFalse(_external("https://m.naver.com/", **sibling))
        self.assertFalse(_external("https://m.daum.net/", formPostsExternal=True, formActionTargets=["m.search.daum.net"]))
        self.assertFalse(_external("https://www.coupang.com/", formPostsExternal=True, formActionTargets=["login.coupang.com"]))
        self.assertFalse(_external(
            "https://obank.kbstar.com/quics", formPostsExternal=True, formActionTargets=["www.kbstar.com", "omoney.kbstar.com"],
        ))
        # 도메인 자체도, 하이픈·밑줄이 든 이름도 그 도메인의 호스트다. 대상이 8개까지는 다 확인한다.
        self.assertFalse(_external(
            "https://m.naver.com/", formPostsExternal=True, formActionTargets=["naver.com", "my-page.naver.com", "a_b.naver.com"],
        ))
        self.assertFalse(_external(
            "https://m.naver.com/", formPostsExternal=True, formActionTargets=[f"a{n}.naver.com" for n in range(8)],
        ))
        # 같은 브랜드의 공식 도메인을 거쳐 온 링크도 그 안에서만 움직인 것이다.
        self.assertFalse(_external("https://m.naver.com/", link="http://naver.com", via=("https://www.naver.com/",), **sibling))
        self.assertFalse(_external("https://m.naver.com/", link="https://naver.me/abc", **sibling))

    def test_every_other_form_to_another_host_is_still_external(self) -> None:
        naver = "https://m.naver.com/"
        sibling = {"formPostsExternal": True, "formActionTargets": ["m.search.naver.com"]}
        # 공식 도메인 밖에서는 같은 도메인의 다른 호스트도 남의 것일 수 있다.
        for page, target in (
            ("https://login.evil.tk/", "api.evil.tk"),           # 공격자의 다른 호스트
            ("https://aaa.kro.kr/", "bbb.kro.kr"),               # 무료 하위 주소의 다른 계정
            ("https://evil.github.io/", "collector.github.io"),
            ("https://www.example.com/", "search.example.com"),  # 모르는 사이트는 전과 같다
            ("http://203.0.113.7/", "198.51.113.7"),
        ):
            self.assertTrue(_external(page, formPostsExternal=True, formActionTargets=[target]), page)
        # 다른 도메인에서 넘어온 링크. 피싱 사이트가 검사 도구를 포털로 돌려보내는 수법이 이렇게 보인다.
        for link, via in (
            ("https://parcel-check.example/t/abc", ()),
            ("https://bit.ly/abc", ()),
            ("https://naver.me/abc", ("https://evil.example/hop",)),  # 중간에 한 번 나갔다 왔다
            ("https://www.kakao.com/x", ()),                          # 다른 브랜드의 공식 도메인
        ):
            self.assertTrue(_external(naver, link=link, via=via, **sibling), link)
        # 공식 도메인의 페이지라도 다른 사이트로 가면 외부 전송이다 — 섞여 있어도, 이름이 닮아도.
        for targets in (["evil.example"], ["m.search.naver.com", "evil.example"], ["evil.example", "m.search.naver.com"],
                        ["a.naver.com", "b.naver.com", "evil.example", "c.naver.com", "d.naver.com"],
                        ["evilnaver.com"], ["m.naver.com.evil.example"], ["m.search.daum.net"], ["naver.me"]):
            self.assertTrue(_external(naver, formPostsExternal=True, formActionTargets=targets), targets)
        # 호스트 이름이 아닌 대상. 스킴은 "naver.com:" 처럼 이 도메인을 닮게 지을 수 있다.
        for target in ("javascript:", "invalid:", "ftp:", "naver.com:", "m.search.naver.com:", "m.search.naver.com:8080",
                       "evil.example@m.naver.com", "https://m.naver.com/", " m.naver.com", "M.NAVER.COM",
                       None, 7, "", "x" * 300):
            self.assertTrue(_external(naver, formPostsExternal=True, formActionTargets=[target]), target)
        # 같은 도메인 대상을 여럿 깔아 진짜 대상을 목록 밖으로 밀어내도 숨겨지지 않는다.
        self.assertTrue(_external(naver, formPostsExternal=True, formActionTargets=[f"a{n}.naver.com" for n in range(9)]))
        # 목록이 없거나(예전 워커 이미지) 목록이 아니거나 비어 있으면 워커의 불리언 그대로다.
        self.assertTrue(_external(naver, formPostsExternal=True))
        self.assertTrue(_external(naver, formPostsExternal=True, formActionTargets="naver.com"))
        self.assertTrue(_external(naver, formPostsExternal=True, formActionTargets={"m.search.naver.com": 1}))
        self.assertTrue(_external(naver, formPostsExternal=True, formActionTargets=[]))
        # 워커가 외부 전송이 아니라고 하면 목록이 무엇이든 아니다.
        self.assertFalse(_external(naver, formPostsExternal=False, formActionTargets=["evil.example"]))
        self.assertFalse(_external(naver, formPostsExternal=False, formActionTargets="m.search.naver.com"))
        self.assertFalse(_external("https://www.example.com/"))

    def test_daum_is_official_for_forms_but_not_for_impersonation(self) -> None:
        self.assertEqual(frozenset({"daum.net"}), official_group("daum.net"))
        self.assertEqual(frozenset({"naver.com", "naver.me"}), official_group("naver.com"))
        self.assertEqual(frozenset(), official_group("evil.example"))
        # 사칭 규칙(M4)은 그대로다 — 다음 카페에 올라온 글이 카카오를 말하면 전처럼 잡힌다.
        self.assertEqual("카카오", find_page_brand_impersonation("https://cafe.daum.net/x", "카카오계정으로 로그인", True))

    def test_unavailable_renderer_does_not_fail_analysis(self) -> None:
        with patch.dict(os.environ, {
            "SANDBOX_ANALYZER_URL": "",
            "SANDBOX_ANALYZER_TOKEN": "",
        }, clear=False):
            self.assertIsNone(fetch_isolated_signals("https://example.test", timeout=1))

        with patch.dict(os.environ, {
            "SANDBOX_ANALYZER_URL": "http://127.0.0.1:3010",
            "SANDBOX_ANALYZER_TOKEN": "test-token",
        }, clear=False):
            self.assertIsNone(
                fetch_isolated_signals(
                    "https://example.test", timeout=1,
                    post=lambda *_, **__: SimpleNamespace(status_code=503),
                )
            )

    def test_waits_for_the_worker_past_its_render_budget_when_the_caller_has_time_left(self) -> None:
        # 워커는 렌더 예산이 끝난 뒤에 답한다. 예산만큼만 기다리면 그 답을 못 받는다.
        # 더 기다리는 시간은 호출자에게 남은 시간에서만 나온다 — 렌더 예산은 전과 같다.
        calls: list[dict] = []

        def post(*_, **kwargs):
            calls.append(kwargs)
            return SimpleNamespace(status_code=503)

        with patch.dict(os.environ, {
            "SANDBOX_ANALYZER_URL": "http://127.0.0.1:3010",
            "SANDBOX_ANALYZER_TOKEN": "test-token",
        }, clear=False):
            for allowance in (10, 3.2, 3, 1, 0.2, 0.05):
                fetch_isolated_signals("https://example.test", timeout=allowance, post=post)

        # (워커에 주는 렌더 예산 ms, 답을 기다리는 초)
        self.assertEqual(
            [(3000, 3.3), (3000, 3.2), (3000, 3), (1000, 1), (200, 0.2), (100, 0.1)],
            [(call["json"]["timeoutMs"], call["timeout"]) for call in calls],
        )
