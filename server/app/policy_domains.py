"""Policy-only domain parsing, including tenants in the PSL private section.

Analysis heuristics deliberately retain their own parser: a block rule must not
turn one hosted site (bad.github.io) into a rule for every tenant (github.io).
"""
from __future__ import annotations

import ipaddress
import re
from urllib.parse import urlsplit

import tldextract


_POLICY_EXTRACT = tldextract.TLDExtract(
    suffix_list_urls=(), cache_dir=None, include_psl_private_domains=True
)
_HOST_LABEL = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\Z")


def normalize_policy_domain(value: str) -> str:
    """Return a safe policy target, or an empty string for an invalid target.

    IPv4/IPv6, localhost and unlisted development suffixes remain exact-host
    rules. URLs may use HTTP(S); public/private suffixes alone are never rules.
    """
    value = value.strip()
    if not value or any(
        character.isspace() or ord(character) < 32 for character in value
    ):
        return ""

    # Bare IPv6 contains colons but is not a URL authority with a port.
    try:
        address = ipaddress.ip_address(value)
    except ValueError:
        pass
    else:
        return address.compressed if "%" not in value else ""

    try:
        parsed = urlsplit(
            value if "://" in value or value.startswith("//") else f"//{value}"
        )
        if parsed.scheme and parsed.scheme.lower() not in {"http", "https"}:
            return ""
        if parsed.username is not None or parsed.password is not None:
            return ""
        _ = parsed.port  # Reject malformed/out-of-range ports before accepting the host.
        host = (parsed.hostname or "").lower()
    except ValueError:
        return ""

    if not host or "%" in host:
        return ""
    host = host.removesuffix(".")
    try:
        return ipaddress.ip_address(host).compressed
    except ValueError:
        pass

    try:
        host = host.encode("idna").decode("ascii")
    except UnicodeError:
        return ""
    if len(host) > 253 or not all(
        _HOST_LABEL.fullmatch(label) for label in host.split(".")
    ):
        return ""

    extracted = _POLICY_EXTRACT(host)
    if extracted.suffix:
        return f"{extracted.domain}.{extracted.suffix}" if extracted.domain else ""
    return host
