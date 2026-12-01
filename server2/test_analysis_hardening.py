from __future__ import annotations

import socket
import unittest
from unittest.mock import Mock, patch

from app.analysis.engine import analyze
from app.analysis.gsb import GsbConfigurationError, GsbLookupError, lookup_url
from app.analysis.safe_http import UnsafeUrlError, validate_public_url


class AnalysisHardeningTests(unittest.TestCase):
    def _clean_signals(self) -> dict:
        return {
            "has_password_input": False,
            "final_scheme": "https",
            "form_posts_external": False,
            "auto_redirect": False,
            "brand_impersonation": None,
        }

    def test_http_to_https_redirect_has_no_hidden_url_reason_or_score(self) -> None:
        with patch(
            "app.analysis.engine.fetch_isolated_signals",
            return_value={
                **self._clean_signals(),
                "final_url": "https://example.test/login",
                "redirect_chain": ["http://example.test", "https://example.test/login"],
                "page_text": "",
            },
        ):
            result = analyze(url="http://example.test", do_network=True)
        self.assertEqual(result["score"], 0.0)
        self.assertNotIn("짧게 줄인 주소로 진짜 주소를 숨기고 있어요.", result["detailReasons"])

    def test_gsb_threat_is_decisive_and_skips_page_fetch(self) -> None:
        checker = Mock(return_value=True)
        with patch("app.analysis.engine.is_safe_url", return_value=True), patch(
            "app.analysis.engine.fetch_isolated_signals"
        ) as fetch:
            result = analyze(url="https://example.test/login", do_network=True, gsb_checker=checker)
        self.assertEqual(result["riskLevel"], "DANGER")
        self.assertEqual(result["score"], 1.0)
        self.assertIn("이미 위험하다고 신고된 주소예요.", result["detailReasons"])
        fetch.assert_not_called()

    def test_cgnat_address_is_not_allowed_for_url_fetching(self) -> None:
        info = (socket.AF_INET, socket.SOCK_STREAM, 6, "", ("100.64.0.1", 443))
        with patch("app.analysis.safe_http.socket.getaddrinfo", return_value=[info]):
            with self.assertRaises(UnsafeUrlError):
                validate_public_url("https://example.test")

    def test_non_standard_port_is_not_allowed(self) -> None:
        with self.assertRaises(UnsafeUrlError):
            validate_public_url("https://example.test:8443/path")


class GsbLookupTests(unittest.TestCase):
    def test_gsb_match_is_reported_as_threat(self) -> None:
        response = Mock()
        response.raise_for_status.return_value = None
        response.json.return_value = {"matches": [{"threatType": "SOCIAL_ENGINEERING"}]}
        with patch.dict("os.environ", {"GOOGLE_SAFE_BROWSING_API_KEY": "test-key"}):
            self.assertTrue(lookup_url("https://example.test/login", post=Mock(return_value=response)))

    def test_gsb_requires_key_and_wraps_network_failure(self) -> None:
        with patch.dict("os.environ", {"GOOGLE_SAFE_BROWSING_API_KEY": ""}):
            with self.assertRaises(GsbConfigurationError):
                lookup_url("https://example.test")
        with patch.dict("os.environ", {"GOOGLE_SAFE_BROWSING_API_KEY": "test-key"}):
            with self.assertRaises(GsbLookupError):
                lookup_url("https://example.test", post=Mock(side_effect=TimeoutError))
