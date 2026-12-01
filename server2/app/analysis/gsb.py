"""Google Safe Browsing lookup adapter for the analysis service."""
from __future__ import annotations

import os


class GsbConfigurationError(RuntimeError):
    pass


class GsbLookupError(RuntimeError):
    pass


_ENDPOINT = "https://safebrowsing.googleapis.com/v4/threatMatches:find"
_THREAT_TYPES = ["MALWARE", "SOCIAL_ENGINEERING", "UNWANTED_SOFTWARE"]


def configured() -> bool:
    """True when a GSB key exists. /health reports only this flag, never the key."""
    return bool(os.getenv("GOOGLE_SAFE_BROWSING_API_KEY", "").strip())


def lookup_url(url: str, timeout: float = 3, post=None) -> bool:
    """Return True only when GSB reports a known threat for this public URL."""
    api_key = os.getenv("GOOGLE_SAFE_BROWSING_API_KEY", "").strip()
    if not api_key:
        raise GsbConfigurationError("GOOGLE_SAFE_BROWSING_API_KEY is not configured")
    payload = {
        "client": {"clientId": "meomchit", "clientVersion": "0.2"},
        "threatInfo": {
            "threatTypes": _THREAT_TYPES,
            "platformTypes": ["ANY_PLATFORM"],
            "threatEntryTypes": ["URL"],
            "threatEntries": [{"url": url}],
        },
    }
    try:
        if post is None:
            import requests

            post = requests.post
        response = post(
            _ENDPOINT,
            params={"key": api_key},
            json=payload,
            timeout=timeout,
        )
        response.raise_for_status()
        data = response.json()
    except Exception as exc:
        raise GsbLookupError("Google Safe Browsing lookup failed") from exc
    if not isinstance(data, dict):
        raise GsbLookupError("Google Safe Browsing returned an invalid response")
    return bool(data.get("matches"))
