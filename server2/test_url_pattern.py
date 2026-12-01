from __future__ import annotations

import unittest

from app.analysis.url_pattern import url_pattern_score
from app.analysis.url_utils import extract_urls, registered_domain


class UrlPatternRegressionTests(unittest.TestCase):
    def test_official_aliases_are_not_brand_impersonation(self) -> None:
        for url in (
            "https://naver.me/abc", "https://hanabank.me/abc",
            "https://coupa.ng/abc", "https://coupangeats.com/order",
            "https://tossbank.com/notice", "https://kbcard.com/home",
            "https://kbcard-ad.com/landingmanage/promo",
        ):
            score, reasons = url_pattern_score(url)
            self.assertEqual(score, 0, url)
            self.assertEqual(reasons, [], url)

    def test_free_short_url_is_not_a_scoring_signal(self) -> None:
        score, reasons = url_pattern_score("https://bit.ly/example")
        self.assertEqual(score, 0)
        self.assertEqual(reasons, [])

    def test_brand_claim_with_hyphen_is_still_detected(self) -> None:
        score, reasons = url_pattern_score("https://kbstar-login.com")
        self.assertEqual(score, 45)
        self.assertEqual(reasons, ["국민은행 공식 주소와 아주 비슷하게 흉내 냈어요."])

    def test_nfkc_normalizes_obfuscated_urls_before_extraction_and_scoring(self) -> None:
        self.assertEqual(extract_urls("확인 https://ⓘⓢ.gd/abc https://79ⓑⓔⓣ-a.com https://v𝘷𝘥.im"), [
            "https://is.gd/abc", "https://79bet-a.com", "https://vvd.im",
        ])
        self.assertEqual(url_pattern_score("https://ⓘⓢ.gd/abc"), (0, []))

    def test_public_suffix_is_never_returned_as_a_registered_domain(self) -> None:
        self.assertEqual(registered_domain("https://co.kr"), "")
        self.assertEqual(registered_domain("https://login.example.co.kr"), "example.co.kr")
