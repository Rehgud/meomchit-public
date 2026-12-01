from __future__ import annotations

import logging
import unittest
from uuid import UUID
from unittest.mock import Mock, patch

import app.analysis.engine as engine
from app.analysis.engine import analyze
from app.analysis.gsb import GsbConfigurationError, GsbLookupError
from app.analysis.text_model import TextModelPrediction


class EngineMetadataSignalTests(unittest.TestCase):
    def test_url_less_high_risk_message_is_analyzed_without_network(self) -> None:
        # 모델이 없으면 키워드뿐이라 🟡 까지만 — 🔴 이면 서버1이 보호자에게 푸시한다.
        result = analyze(text="긴급 계정 정지 비밀번호 확인", do_network=False)

        self.assertEqual("WARNING", result["riskLevel"])
        self.assertEqual("확인이 필요한 문자예요", result["title"])
        self.assertIsNone(result["finalUrl"])
        self.assertEqual([], result["redirectChain"])

    def _url_less_with_model(self, text: str, positive: bool) -> dict:
        class FakeModel:
            def predict(self, text: str) -> TextModelPrediction:
                return TextModelPrediction("CB", 0.9 if positive else 0.01, 0.5, int(positive))

        previous = engine._text_model
        engine._text_model = FakeModel()
        try:
            return analyze(text=text, do_network=False)
        finally:
            engine._text_model = previous

    def test_url_less_keywords_alone_do_not_flag_when_model_says_normal(self) -> None:
        # 쿠팡 인증번호 문자 — 키워드만으로는 0.8 🔴 이었다(팀 실수집 정상 2,579건 중 🔴 53건의 대표).
        result = self._url_less_with_model("[쿠팡] 인증번호는 123456 입니다. 요청한 적이 없다면 즉시 비밀번호를 변경해주세요.", positive=False)

        self.assertEqual("SAFE", result["riskLevel"])
        self.assertEqual([], result["detailReasons"])

    def test_url_less_model_positive_is_warning_and_keywords_can_raise_it(self) -> None:
        plain = self._url_less_with_model("엄마 나 폰 고장나서 이 번호로 문자해", positive=True)
        self.assertEqual("WARNING", plain["riskLevel"])
        self.assertEqual(0.4, plain["score"])
        self.assertEqual(["위험한 문자와 비슷한 내용이에요."], plain["detailReasons"])

        strong = self._url_less_with_model("긴급 계정 정지 비밀번호 확인", positive=True)
        self.assertEqual("DANGER", strong["riskLevel"])
        self.assertIn("위험한 문자와 비슷한 내용이에요.", strong["detailReasons"])

    def test_negative_model_prediction_is_returned_without_changing_policy_score(self) -> None:
        import app.analysis.engine as engine

        class FakeModel:
            def predict(self, text: str) -> TextModelPrediction:
                return TextModelPrediction("B0", 0.25, 0.5, 0)

        previous = engine._text_model
        engine._text_model = FakeModel()
        try:
            result = analyze(url="https://example.test", text="계정 확인", do_network=False)
        finally:
            engine._text_model = previous

        self.assertEqual("SAFE", result["riskLevel"])
        self.assertEqual(0, result["textModel"]["prediction"])

    def test_positive_model_prediction_raises_result_to_warning(self) -> None:
        import app.analysis.engine as engine

        class FakeModel:
            def predict(self, text: str) -> TextModelPrediction:
                return TextModelPrediction("KcELECTRA-base", 0.75, 0.5, 1)

        previous = engine._text_model
        engine._text_model = FakeModel()
        try:
            result = analyze(url="https://example.test", text="평범한 문장", do_network=False)
        finally:
            engine._text_model = previous

        self.assertEqual("WARNING", result["riskLevel"])
        self.assertEqual(0.4, result["score"])
        self.assertIn("위험한 문자와 비슷한 내용이에요.", result["detailReasons"])
    def test_each_analysis_issues_a_uuid_analysis_id(self) -> None:
        first = analyze(url="https://example.test", do_network=False)
        second = analyze(url="https://example.test", do_network=False)

        UUID(first["analysisId"])
        UUID(second["analysisId"])
        self.assertNotEqual(first["analysisId"], second["analysisId"])

    def test_insecure_password_form_adds_m2_reason_and_warning_score(self) -> None:
        with patch(
            "app.analysis.engine.fetch_isolated_signals",
            return_value={
                "has_password_input": True,
                "final_scheme": "http",
                "form_posts_external": False,
                "final_url": "http://login.example.test",
                "redirect_chain": ["http://login.example.test"],
            },
        ):
            result = analyze(url="http://login.example.test", do_network=True)

        self.assertEqual(result["riskLevel"], "WARNING")
        self.assertEqual(result["score"], 0.4)
        self.assertIn("비밀번호를 입력하게 하는 화면이 있어요.", result["detailReasons"])
        self.assertIn("로그인 정보를 암호화하지 않은 채 보낼 수 있어요.", result["detailReasons"])

    def test_external_form_post_adds_m3_reason_and_warning_score(self) -> None:
        with patch(
            "app.analysis.engine.fetch_isolated_signals",
            return_value={
                "has_password_input": False,
                "final_scheme": "https",
                "form_posts_external": True,
                "final_url": "https://login.example.test",
                "redirect_chain": ["https://login.example.test"],
            },
        ):
            result = analyze(url="https://login.example.test", do_network=True)

        self.assertEqual(result["riskLevel"], "WARNING")
        self.assertEqual(result["score"], 0.4)
        self.assertIn("입력한 정보가 다른 사이트로 전송돼요.", result["detailReasons"])

    def test_auto_redirect_adds_m6_reason_and_score(self) -> None:
        with patch(
            "app.analysis.engine.fetch_isolated_signals",
            return_value={
                "has_password_input": False,
                "final_scheme": "https",
                "form_posts_external": False,
                "auto_redirect": True,
                "final_url": "https://landing.example.test",
                "redirect_chain": ["https://landing.example.test"],
            },
        ):
            result = analyze(url="https://landing.example.test", do_network=True)

        # 점수에는 들어가지만 SAFE 라서 근거로는 싣지 않는다(test_safe_verdict_carries_no_reasons).
        self.assertEqual(result["riskLevel"], "SAFE")
        self.assertEqual(result["score"], 0.1)
        self.assertEqual([], result["detailReasons"])

    def test_brand_impersonation_adds_m4_reason_and_warning_score(self) -> None:
        with patch(
            "app.analysis.engine.fetch_isolated_signals",
            return_value={
                "has_password_input": True,
                "final_scheme": "https",
                "form_posts_external": False,
                "auto_redirect": False,
                "final_url": "https://login.example.test",
                "redirect_chain": ["https://login.example.test"],
                "page_text": "kbstar login verification",
            },
        ):
            result = analyze(url="https://login.example.test", do_network=True)

        self.assertEqual(result["riskLevel"], "WARNING")
        self.assertEqual(result["score"], 0.55)
        self.assertIn("국민은행 공식 주소를 흉내 낸 화면일 수 있어요.", result["detailReasons"])

    def test_sandbox_final_url_replaces_static_final_url(self) -> None:
        with patch(
            "app.analysis.engine.fetch_isolated_signals",
            return_value={
                "has_password_input": False,
                "final_scheme": "https",
                "form_posts_external": False,
                "auto_redirect": False,
                "final_url": "https://rendered.example.test/login",
                "redirect_chain": [
                    "https://shell.example.test",
                    "https://rendered.example.test/login",
                ],
            },
        ), patch("app.analysis.engine.is_safe_url", return_value=True):
            result = analyze(url="https://shell.example.test", do_network=True)

        self.assertEqual("https://rendered.example.test/login", result["finalUrl"])
        self.assertEqual(
            ["https://shell.example.test", "https://rendered.example.test/login"],
            result["redirectChain"],
        )

    def test_known_gsb_url_is_not_opened_in_the_sandbox(self) -> None:
        with patch("app.analysis.engine.is_safe_url", return_value=True), patch(
            "app.analysis.engine.fetch_isolated_signals"
        ) as isolated:
            result = analyze(
                url="https://known-bad.example.test",
                gsb_checker=lambda *_args, **_kwargs: True,
            )

        isolated.assert_not_called()
        self.assertEqual("DANGER", result["riskLevel"])

    def test_unavailable_sandbox_is_warning_not_safe(self) -> None:
        with patch("app.analysis.engine.fetch_isolated_signals", return_value=None):
            result = analyze(url="https://example.test", do_network=True)

        self.assertEqual("WARNING", result["riskLevel"])
        self.assertTrue(result["analysisPending"])
        self.assertEqual("링크를 열면 나오는 화면을 아직 확인하지 못했어요.", result["detailReasons"][0])

    def test_danger_from_other_evidence_is_not_pending_even_without_sandbox(self) -> None:
        # 격리 분석이 없어도 문자·주소 근거만으로 DANGER 가 났으면 확정 판정이다.
        with patch("app.analysis.engine.fetch_isolated_signals", return_value=None):
            result = analyze(url="http://123.45.67.89/login", text="긴급 계정 정지 비밀번호 확인")

        self.assertEqual("DANGER", result["riskLevel"])
        self.assertFalse(result["analysisPending"])

    def test_sandbox_result_is_not_pending(self) -> None:
        with patch("app.analysis.engine.fetch_isolated_signals", return_value={
            "final_url": "https://example.test", "redirect_chain": ["https://example.test"],
        }):
            result = analyze(url="https://example.test")

        self.assertEqual("SAFE", result["riskLevel"])
        self.assertFalse(result["analysisPending"])
        self.assertEqual([], result["detailReasons"])


class EngineGsbLoggingTests(unittest.TestCase):
    def setUp(self) -> None:
        engine._gsb_missing_logged = False

    def test_missing_gsb_key_is_logged_once_per_process(self) -> None:
        checker = Mock(side_effect=GsbConfigurationError("GOOGLE_SAFE_BROWSING_API_KEY is not configured"))
        with patch("app.analysis.engine.is_safe_url", return_value=True), patch(
            "app.analysis.engine.fetch_isolated_signals", return_value=None
        ), self.assertLogs("app.analysis.engine", logging.WARNING) as logs:
            analyze(url="https://first.example.test/a", gsb_checker=checker)
            analyze(url="https://second.example.test/b", gsb_checker=checker)

        self.assertEqual(2, checker.call_count)
        self.assertEqual(1, sum("not configured" in line for line in logs.output))

    def test_lookup_failure_is_logged_without_url(self) -> None:
        def failing(url, timeout):
            try:
                raise TimeoutError(f"{url}?key=secret-key")
            except TimeoutError as exc:
                raise GsbLookupError("Google Safe Browsing lookup failed") from exc

        with patch("app.analysis.engine.is_safe_url", return_value=True), patch(
            "app.analysis.engine.fetch_isolated_signals", return_value=None
        ), self.assertLogs("app.analysis.engine", logging.WARNING) as logs:
            result = analyze(url="https://private.example.test/path", gsb_checker=failing)

        text = "\n".join(logs.output)
        self.assertIn("TimeoutError", text)
        self.assertNotIn("private.example.test", text)
        self.assertNotIn("secret-key", text)
        # 조회 실패는 운영 로그의 일이다. 사용자에게 보일 근거에 기술 문장을 넣지 않는다.
        self.assertEqual(["링크를 열면 나오는 화면을 아직 확인하지 못했어요."], result["detailReasons"])


class EngineWritingTests(unittest.TestCase):
    """서버 문장은 앱이 그대로 보여준다. APP_WRITING 3·4·5절을 코드로 지킨다."""

    _BANNED = ("URL", "url", "도메인", "링크 주소", "서버", "리디렉션", "리다이렉트", "스미싱", "피싱",
               "큐싱", "악성", "인증", "검증", "권한", "캐시", "동기화", "정책", "온디바이스", "로컬",
               "폼", "하이픈", "감지", "습니다", "합니다", "!", "/", "(")

    def _texts(self) -> list[str]:
        class PositiveModel:
            def predict(self, text: str) -> TextModelPrediction:
                return TextModelPrediction("B0", 0.9, 0.5, 1)

        # 근거는 6줄에서 잘리므로 가지마다 따로 돌려 모든 문장이 한 번씩은 나오게 한다.
        page_signals = {
            "has_password_input": True, "final_scheme": "http", "form_posts_external": True,
            "auto_redirect": True, "final_url": "http://example.test/x",
            "redirect_chain": ["http://example.test/x"], "page_text": "kbstar",
        }
        results = [
            analyze(text="긴급 당첨 계정 환불 국민은행", do_network=False),
            analyze(text="안녕하세요", do_network=False),
        ]
        with patch("app.analysis.engine.fetch_isolated_signals", return_value=None):
            results.append(analyze(url="http://user@kbstar-a-b-c.tk/" + "x" * 100))
            results.append(analyze(url="http://123.45.67.89/"))
        with patch("app.analysis.engine.is_safe_url", return_value=True):
            results.append(analyze(url="https://known-bad.example.test", gsb_checker=lambda *_a, **_k: True))
        with patch("app.analysis.engine.fetch_isolated_signals", return_value={
            "final_url": "https://example.test", "redirect_chain": ["https://example.test"],
        }):
            results.append(analyze(url="https://example.test"))
        previous = engine._text_model
        engine._text_model = PositiveModel()
        try:
            results.append(analyze(text="안녕하세요", do_network=False))
            with patch("app.analysis.engine.fetch_isolated_signals", return_value=page_signals):
                results.append(analyze(url="http://example.test/x", text="안녕하세요"))
        finally:
            engine._text_model = previous
        self.assertEqual({"DANGER", "WARNING", "SAFE"}, {r["riskLevel"] for r in results})
        return [t for r in results for t in (r["title"], r["summaryMessage"], *r["detailReasons"])]

    def test_user_facing_sentences_follow_app_writing(self) -> None:
        texts = self._texts()
        self.assertGreater(len(texts), 20)
        for text in texts:
            for word in self._BANNED:
                self.assertNotIn(word, text, text)
            # 3절: 모든 문장은 ~어요/~예요 체. 제목은 마침표 없이, 나머지는 마침표로 끝난다.
            self.assertRegex(text, r"요\.?$", text)

    def test_every_keyword_category_has_a_reason(self) -> None:
        # 엔진이 REASONS[cat] 로 꺼내므로 분류만 늘리고 문장을 빼먹으면 그 문자마다 500 이 난다.
        from app.analysis.keyword_filter import CATEGORIES, REASONS
        self.assertEqual(set(CATEGORIES), set(REASONS))

    def test_safe_verdict_carries_no_reasons(self) -> None:
        # 약한 키워드 신호(문턱 미만)가 "특별한 문제를 찾지 못했어요" 아래 근거로 붙으면 판정과 부딪힌다.
        result = analyze(text="고객님 계좌가 정지되었습니다. 아래 번호로 연락 바랍니다.")
        self.assertEqual("SAFE", result["riskLevel"])
        self.assertEqual([], result["detailReasons"])

    def test_danger_without_sandbox_does_not_promise_a_recheck(self) -> None:
        with patch("app.analysis.engine.is_safe_url", return_value=True), \
                patch("app.analysis.engine.fetch_isolated_signals", return_value=None):
            result = analyze(url="https://known-bad.example.test", gsb_checker=lambda *_a, **_k: True)
        self.assertEqual("DANGER", result["riskLevel"])
        self.assertFalse(result["analysisPending"])
        self.assertNotIn(engine._PENDING_REASON, result["detailReasons"])

    def test_link_titles_are_the_standard_sentences(self) -> None:
        with patch("app.analysis.engine.is_safe_url", return_value=True):
            danger = analyze(url="https://known-bad.example.test", gsb_checker=lambda *_a, **_k: True)
        with patch("app.analysis.engine.fetch_isolated_signals", return_value=None):
            warning = analyze(url="https://example.test")
        self.assertEqual(("위험한 링크예요", "이 링크를 열지 마세요."),
                         (danger["title"], danger["summaryMessage"]))
        self.assertEqual(("확인이 필요한 링크예요", "열기 전에 한 번 더 확인해 주세요."),
                         (warning["title"], warning["summaryMessage"]))
