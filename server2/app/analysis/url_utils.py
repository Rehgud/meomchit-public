"""URL 추출 및 도메인 파싱 유틸.

정확한 등록도메인 추출은 tldextract 로 개선 가능(현재는 경량 구현).
"""
from __future__ import annotations

import re
import unicodedata
from urllib.parse import urlparse

try:
    import tldextract
except ImportError:  # pragma: no cover - only for a partially installed dev venv
    tldextract = None

# http(s):// 또는 www. 로 시작하는 URL
_URL_RE = re.compile(
    r"(?i)\b((?:https?://|www\.)[a-z0-9\-._~%]+\.[a-z]{2,}(?:[:/?#][^\s<>\"'\]]*)?)"
)

# Public Suffix List is bundled with tldextract.  Disable runtime downloads so
# an analysis request never depends on a third-party network call.
# Use tldextract's bundled snapshot only.  It avoids an outbound refresh and
# also keeps the virtualenv's site-packages directory read-only at runtime.
_TLD_EXTRACT = tldextract.TLDExtract(suffix_list_urls=(), cache_dir=None) if tldextract else None
_FALLBACK_PUBLIC_SUFFIXES = {"co.kr", "or.kr", "go.kr", "ne.kr", "re.kr", "pe.kr", "ac.kr", "com", "net", "org"}


def normalize_text(value: str) -> str:
    """Normalize compatibility Unicode before URL/text heuristics.

    SMS senders sometimes use compatibility glyphs (for example ``ⓘⓢ.gd``)
    to avoid literal URL filters.  NFKC turns those glyphs into their plain
    counterparts while leaving ordinary Korean text intact.
    """
    return unicodedata.normalize("NFKC", value or "")


def normalize_url(url: str) -> str:
    """Return the NFKC-normalized URL used by every analysis stage."""
    return normalize_text(url).strip()


def extract_urls(text: str) -> list[str]:
    """문자 본문에서 URL 목록 추출 (중복 제거, 순서 유지)."""
    if not text:
        return []
    text = normalize_text(text)
    out: list[str] = []
    seen: set[str] = set()
    for m in _URL_RE.finditer(text):
        url = m.group(1).rstrip(".,!?;:)]}'\"")
        if url.lower().startswith("www."):
            url = "https://" + url
        if url not in seen:
            seen.add(url)
            out.append(url)
    return out


def get_host(url: str) -> str:
    """URL의 호스트(소문자). 파싱 실패 시 빈 문자열."""
    try:
        return (urlparse(normalize_url(url)).hostname or "").lower()
    except ValueError:
        return ""


def registered_domain(url: str) -> str:
    """Return the registrable domain, never a public suffix.

    Returning ``co.kr`` for a URL such as ``https://co.kr`` is dangerous:
    downstream subdomain matching could treat every Korean domain as blocked.
    """
    host = get_host(url)
    if not host:
        return ""
    if _TLD_EXTRACT is not None:
        extracted = _TLD_EXTRACT(host)
        return extracted.top_domain_under_public_suffix or ""

    # Keep development safe if dependencies have not been installed yet: do
    # not return a known public suffix as a registrable domain. Production
    # uses tldextract above and its full Public Suffix List.
    parts = host.split(".")
    if ".".join(parts) in _FALLBACK_PUBLIC_SUFFIXES:
        return ""
    if len(parts) >= 3 and ".".join(parts[-2:]) in _FALLBACK_PUBLIC_SUFFIXES:
        return ".".join(parts[-3:])
    return ".".join(parts[-2:]) if len(parts) >= 2 else ""


def sld_label(url: str) -> str:
    """등록도메인의 핵심 라벨 (예: kbstarr-security.tk -> kbstarr-security)."""
    rd = registered_domain(url)
    return rd.split(".")[0] if rd else ""
