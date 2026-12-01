import pytest

from app.policy_domains import normalize_policy_domain


@pytest.mark.parametrize(
    "value,expected",
    [
        ("https://a.bad.github.io/path", "bad.github.io"),
        ("BAD.GITHUB.IO", "bad.github.io"),
        ("https://a.bad.blogspot.com", "bad.blogspot.com"),
        ("https://a.example.co.kr/path", "example.co.kr"),
        ("https://a.example.co.uk/path", "example.co.uk"),
        ("https://Example.COM./path", "example.com"),
        ("127.0.0.1", "127.0.0.1"),
        ("http://127.0.0.1:8000/path", "127.0.0.1"),
        ("::1", "::1"),
        ("[::1]", "::1"),
        ("http://[2001:db8::1]:8000/path", "2001:db8::1"),
        ("http://localhost:8000", "localhost"),
        ("LOCALHOST", "localhost"),
        ("evil-demo.example", "evil-demo.example"),
        ("https://a.integration.example/path", "a.integration.example"),
    ],
)
def test_policy_domain_keeps_hosting_tenants_and_development_hosts(value, expected):
    assert normalize_policy_domain(value) == expected


@pytest.mark.parametrize(
    "value",
    [
        "github.io", "https://github.io/path", "blogspot.com", "appspot.com",
        "co.kr", "com", "https://co.kr/path", "", "  ", "bad host.example",
        "https://", "https://[broken", "https://example.com:bad",
        "https://example.com:70000", "https://user:password@example.com",
        "ftp://example.com/file", "fe80::1%en0", "https://[fe80::1%en0]",
        "evil_example.com", "example..com", "-evil.example", "example.com..",
        "a" * 64 + ".com",
    ],
)
def test_policy_domain_rejects_bare_suffixes_and_malformed_hosts(value):
    assert normalize_policy_domain(value) == ""


def test_policy_keeps_subdomains_of_private_suffixes():
    # github.io 는 PSL 의 사설 접미사라 bad.github.io 가 하나의 등록도메인이다 — 접미사(github.io)로 줄이면 남의 페이지까지 막힌다.
    assert normalize_policy_domain("bad.github.io") == "bad.github.io"
