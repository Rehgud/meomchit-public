"""Loopback-only forward proxy that pins every browser connection to a checked public IP.

The route guard in main.py resolves a host name and then lets Chromium resolve
it again, so a DNS-rebinding name can pass the check and still connect to a
private address.  Chromium is launched with this proxy instead: the host is
resolved here exactly once, every address must be global, and the socket is
opened to that same address.  Kept free of Playwright/FastAPI imports so it can
be tested with the standard library only.
"""
from __future__ import annotations

import asyncio
import ipaddress
import socket
from urllib.parse import urlsplit

ALLOWED_PORTS = {80, 443}
_HEAD_LIMIT = 64 * 1024
_TIMEOUT_S = 3
_FORBIDDEN = b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
_DROP_HEADERS = {b"proxy-connection", b"connection", b"keep-alive", b"proxy-authorization"}


async def resolve_public(host: str, port: int) -> str | None:
    """Return one address to connect to, or None unless every resolved address is global."""
    if port not in ALLOWED_PORTS:
        return None
    try:
        # IPv4 only: the container has no IPv6 route, and Python counts NAT64
        # (64:ff9b::/96) and some legacy IPv6 ranges as global, which would reach
        # private IPv4 hosts on an IPv6/NAT64 network.
        infos = await asyncio.get_running_loop().getaddrinfo(
            host, port, family=socket.AF_INET, type=socket.SOCK_STREAM
        )
        addresses = [info[4][0] for info in infos]
        if not addresses or not all(ipaddress.ip_address(a).is_global for a in addresses):
            return None
    except (OSError, ValueError):
        return None
    return addresses[0]


def _parse_head(head: bytes) -> tuple[str, int, bytes | None]:
    """Return (host, port, bytes to send upstream first); None means CONNECT tunnel."""
    request_line, _, header_block = head.partition(b"\r\n")
    method, target, _version = request_line.decode("latin-1").split(" ", 2)
    if method.upper() == "CONNECT":
        host, _, port = target.rpartition(":")
        return host.strip("[]"), int(port), None
    url = urlsplit(target)
    if url.scheme != "http" or not url.hostname:
        raise ValueError("absolute http URL required")
    path = (url.path or "/") + (f"?{url.query}" if url.query else "")
    headers = [
        line for line in header_block.split(b"\r\n")
        if line and line.split(b":", 1)[0].strip().lower() not in _DROP_HEADERS
    ]
    # One upstream request per proxy connection: a reused browser connection
    # could otherwise carry a request for a different host to this pinned IP.
    upstream = b"\r\n".join(
        [f"{method} {path} HTTP/1.1".encode("latin-1"), *headers, b"Connection: close", b"", b""]
    )
    return url.hostname, url.port or 80, upstream


async def _pipe(reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
    try:
        while data := await reader.read(65536):
            writer.write(data)
            await writer.drain()
    except (ConnectionError, asyncio.CancelledError):
        pass
    finally:
        writer.close()


async def _handle(reader: asyncio.StreamReader, writer: asyncio.StreamWriter, resolve) -> None:
    upstream_writer = None
    try:
        # readuntil raises LimitOverrunError past _HEAD_LIMIT (the stream limit).
        head = await asyncio.wait_for(reader.readuntil(b"\r\n\r\n"), _TIMEOUT_S)
        host, port, first_bytes = _parse_head(head)
        # getaddrinfo runs on executor threads; a black-holed name must not hold one forever.
        address = await asyncio.wait_for(resolve(host, port), _TIMEOUT_S)
        if address is None:
            writer.write(_FORBIDDEN)
            await writer.drain()
            return
        upstream_reader, upstream_writer = await asyncio.wait_for(
            asyncio.open_connection(address, port), _TIMEOUT_S
        )
        if first_bytes is None:
            writer.write(b"HTTP/1.1 200 Connection Established\r\n\r\n")
            await writer.drain()
        else:
            upstream_writer.write(first_bytes)
            await upstream_writer.drain()
        await asyncio.gather(_pipe(reader, upstream_writer), _pipe(upstream_reader, writer))
    except (OSError, ValueError, asyncio.TimeoutError, asyncio.IncompleteReadError, asyncio.LimitOverrunError):
        pass
    finally:
        if upstream_writer is not None:
            upstream_writer.close()
        writer.close()


async def start_proxy(resolve=resolve_public) -> asyncio.Server:
    """Listen on an ephemeral loopback port; the caller reads it from server.sockets."""
    return await asyncio.start_server(
        lambda r, w: _handle(r, w, resolve), "127.0.0.1", 0, limit=_HEAD_LIMIT
    )
