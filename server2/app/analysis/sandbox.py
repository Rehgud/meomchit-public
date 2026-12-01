"""Client for the separately-containerized untrusted-page analyzer.

No process in the Analysis API contacts an untrusted URL. URL navigation,
redirect following and DOM inspection are performed by the sandbox service,
which returns only a bounded summary. An unavailable sandbox is deliberately
unknown; it must never become SAFE through a host-process HTTP fallback.
"""
from __future__ import annotations

import os
import re
from typing import Any, Callable

import requests

from .brand_rules import official_group
from .url_utils import registered_domain

_TIMEOUT_CAP_SECONDS = 3.0
# The worker answers a little after its render budget ends: it closes the
# browser context first (0.04~0.16s on the deployed VM).  Waiting exactly as
# long as the budget meant its timeout answer never arrived, and a render that
# finished at the last moment was dropped.  The extra wait comes out of time
# the caller has left over, never out of the render budget.
_RESPONSE_MARGIN_SECONDS = 0.3
_TEXT_CAP = 50_000
_FORM_TARGETS_CAP = 8
_HOST_NAME_RE = re.compile(r"[a-z0-9._-]+")


def configured() -> bool:
    """True only when both the internal endpoint and its shared token exist."""
    return bool(
        os.getenv("SANDBOX_ANALYZER_URL", "").strip()
        and os.getenv("SANDBOX_ANALYZER_TOKEN", "").strip()
    )


def should_render(signals: dict[str, Any]) -> bool:
    """Use the expensive renderer only for a likely JavaScript-only page."""
    return not signals.get("error") and not any(
        (
            signals.get("title"),
            signals.get("has_password_input"),
            signals.get("has_login_form"),
            signals.get("form_posts_external"),
            signals.get("auto_redirect"),
        )
    )


def fetch_isolated_signals(
    url: str,
    *,
    timeout: float,
    post: Callable[..., Any] = requests.post,
) -> dict[str, Any] | None:
    """Return a validated sandbox-only page summary, or ``None`` on failure."""
    if not configured():
        return None

    endpoint = os.environ["SANDBOX_ANALYZER_URL"].rstrip("/") + "/v1/analyze-page"
    token = os.environ["SANDBOX_ANALYZER_TOKEN"].strip()
    bounded_timeout = min(_TIMEOUT_CAP_SECONDS, max(0.1, timeout))
    try:
        response = post(
            endpoint,
            json={"url": url, "timeoutMs": int(bounded_timeout * 1000)},
            headers={"X-Sandbox-Token": token},
            timeout=min(max(timeout, bounded_timeout), bounded_timeout + _RESPONSE_MARGIN_SECONDS),
            allow_redirects=False,
        )
        if response.status_code != 200:
            return None
        payload = response.json()
    except (requests.RequestException, ValueError, TypeError):
        return None

    if not isinstance(payload, dict) or not isinstance(payload.get("signals"), dict):
        return None
    raw = payload["signals"]
    final_url = raw.get("finalUrl")
    if not _is_allowed_http_url(final_url):
        return None
    raw_chain = raw.get("redirectChain")
    if not isinstance(raw_chain, list) or not raw_chain or not all(
        _is_allowed_http_url(item) for item in raw_chain
    ):
        return None
    title = raw.get("title")
    page_text = raw.get("pageText")
    return {
        "title": title.strip()[:200] if isinstance(title, str) else None,
        "has_password_input": bool(raw.get("hasPasswordInput")),
        "has_login_form": bool(raw.get("hasLoginForm")),
        "form_posts_external": (
            bool(raw.get("formPostsExternal"))
            and not _stays_on_official_domain([url, *raw_chain, final_url], raw.get("formActionTargets"))
        ),
        "auto_redirect": bool(raw.get("autoRedirect")),
        "page_text": page_text[:_TEXT_CAP] if isinstance(page_text, str) else "",
        "final_url": final_url,
        "redirect_chain": raw_chain[:8],
        "final_scheme": final_url.split(":", 1)[0],
        "rendered_in_sandbox": True,
    }


def _stays_on_official_domain(visited: list[str], targets: object) -> bool:
    """The one case where a form to another host is not M3.

    ``visited`` is the link as submitted followed by the addresses the worker
    recorded; the last one is the page.  None of them left one brand's official
    domains, and every form target is a host of the page's own domain.
    A portal's search form goes from m.naver.com to m.search.naver.com; counting
    that as external made naver.com a WARNING and, with another brand's name in
    its text, a DANGER.

    Anywhere else the worker's host-name comparison stands.  On another domain
    a second host may be someone else's (the attacker's, or another account of
    a free-subdomain service).  A link from another domain that ends on a
    portal is how a phishing site sends a scanner away, so it gets no exception
    either.  Nor does a target that is not a bare host name ("javascript:",
    "naver.com:") or a list too long to have arrived whole.

    The worker records the first document's HTTP redirects and every document
    that opened afterwards.  A 3xx hop inside a later, page-started navigation
    is not recorded, so a link that an official page forwards to another domain
    which answers 302 back to the portal still gets the exception
    (docs/METADATA_SCOPE.md).
    """
    domain = registered_domain(visited[-1])
    group = official_group(domain)
    return (
        bool(group)
        and all(registered_domain(address) in group for address in visited)
        and isinstance(targets, list)
        and 0 < len(targets) <= _FORM_TARGETS_CAP
        and all(
            isinstance(target, str)
            and _HOST_NAME_RE.fullmatch(target) is not None
            and registered_domain("//" + target) == domain
            for target in targets
        )
    )


def _is_allowed_http_url(value: object) -> bool:
    """Validate response shape without resolving or contacting its host."""
    if not isinstance(value, str) or len(value) > 8_192:
        return False
    from urllib.parse import urlsplit

    try:
        parsed = urlsplit(value)
        return (
            parsed.scheme in {"http", "https"}
            and bool(parsed.hostname)
            and not parsed.username
            and not parsed.password
            and parsed.port in {None, 80, 443}
        )
    except ValueError:
        return False


# Compatibility alias for callers of the original client API. The endpoint
# and semantics now perform full isolated page analysis.
fetch_rendered_signals = fetch_isolated_signals
