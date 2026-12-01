"""공용 주소만 받는 URL 검사 — 분석 서버는 링크에 직접 접속하지 않는다.

호스트를 한 번 풀어 공용이 아닌 주소(루프백·사설망·링크로컬·CGNAT·예약 대역)가 하나라도 나오면 거절한다.
페이지는 격리 브라우저(sandbox)만 연다. 예전에 이 모듈에 있던 고정 주소 HTTP 요청(PinnedResponse·request)과
그것을 쓰던 리디렉션 추적·페이지 읽기는 격리 분석으로 옮긴 뒤 부르는 곳이 없어 지웠다(2026-10-25).
"""
from __future__ import annotations

import ipaddress
import socket
from urllib.parse import urlsplit

from .url_utils import normalize_url

ALLOWED_PORTS = {80, 443}


class UnsafeUrlError(ValueError):
    """The URL could reach a local, reserved, or otherwise unsafe network."""


def _resolve_public_addresses(hostname: str, port: int) -> list[str]:
    try:
        infos = socket.getaddrinfo(hostname, port, type=socket.SOCK_STREAM)
    except OSError as exc:
        raise UnsafeUrlError("hostname could not be resolved") from exc

    addresses: list[str] = []
    for info in infos:
        try:
            address = str(ipaddress.ip_address(info[4][0]))
        except ValueError as exc:
            raise UnsafeUrlError("hostname resolved to an invalid address") from exc
        # ``is_global`` rejects loopback, RFC1918, link-local, CGNAT
        # 100.64.0.0/10, multicast, documentation, and reserved ranges.
        if not ipaddress.ip_address(address).is_global:
            raise UnsafeUrlError("hostname resolved to a non-public address")
        if address not in addresses:
            addresses.append(address)
    if not addresses:
        raise UnsafeUrlError("hostname did not resolve to an address")
    return addresses


def validate_public_url(url: str) -> None:
    """Raise UnsafeUrlError unless the URL is HTTP(S) on 80/443 and resolves only to public addresses."""
    try:
        parsed = urlsplit(normalize_url(url))
        port = parsed.port
    except ValueError as exc:
        raise UnsafeUrlError("invalid URL") from exc
    if parsed.scheme not in {"http", "https"} or not parsed.hostname:
        raise UnsafeUrlError("only HTTP(S) URLs with a hostname are allowed")
    if parsed.username or parsed.password:
        raise UnsafeUrlError("userinfo URLs are not allowed")
    port = port or (443 if parsed.scheme == "https" else 80)
    if port not in ALLOWED_PORTS:
        raise UnsafeUrlError("only ports 80 and 443 are allowed")
    hostname = parsed.hostname.rstrip(".").lower()
    _resolve_public_addresses(hostname, port)


def is_public_url(url: str) -> bool:
    try:
        validate_public_url(url)
    except UnsafeUrlError:
        return False
    return True


def is_safe_url(url: str) -> bool:
    """http/https + 외부 호스트만 허용."""
    return is_public_url(normalize_url(url))
