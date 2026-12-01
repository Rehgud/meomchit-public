from __future__ import annotations

import asyncio
import importlib.util
import unittest
from pathlib import Path

# sandbox/app 과 서버2 app 은 패키지 이름이 같아서 파일 경로로 불러온다.
_spec = importlib.util.spec_from_file_location(
    "sandbox_egress", Path(__file__).parent / "sandbox" / "app" / "egress.py"
)
egress = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(egress)


async def _exchange(proxy_port: int, request: bytes, then: bytes = b"") -> bytes:
    reader, writer = await asyncio.open_connection("127.0.0.1", proxy_port)
    writer.write(request)
    if then:
        await reader.readuntil(b"\r\n\r\n")
        writer.write(then)
    await writer.drain()
    data = await asyncio.wait_for(reader.read(), 3)
    writer.close()
    return data


class EgressProxyTests(unittest.IsolatedAsyncioTestCase):
    async def test_only_global_addresses_on_web_ports_resolve(self) -> None:
        self.assertEqual(await egress.resolve_public("8.8.8.8", 443), "8.8.8.8")
        for host in ("127.0.0.1", "localhost", "10.0.0.1", "169.254.169.254", "::1", "::ffff:127.0.0.1", "0.0.0.0"):
            self.assertIsNone(await egress.resolve_public(host, 443), host)
        self.assertIsNone(await egress.resolve_public("8.8.8.8", 22))
        # NAT64 은 Python 이 global 로 보지만 사설 IPv4 로 이어질 수 있다 — IPv4 만 푼다.
        self.assertIsNone(await egress.resolve_public("64:ff9b::a00:1", 443))

    async def test_private_targets_are_refused_before_connecting(self) -> None:
        proxy = await egress.start_proxy()
        port = proxy.sockets[0].getsockname()[1]
        try:
            for request in (
                b"CONNECT 127.0.0.1:443 HTTP/1.1\r\nHost: 127.0.0.1:443\r\n\r\n",
                b"CONNECT [::1]:443 HTTP/1.1\r\n\r\n",
                b"GET http://169.254.169.254/latest/meta-data/ HTTP/1.1\r\nHost: 169.254.169.254\r\n\r\n",
                b"CONNECT 8.8.8.8:22 HTTP/1.1\r\n\r\n",
            ):
                self.assertTrue((await _exchange(port, request)).startswith(b"HTTP/1.1 403"), request)
            # 절대 URL 이 아닌 요청은 응답 없이 끊는다.
            self.assertEqual(await _exchange(port, b"GET / HTTP/1.1\r\nHost: x\r\n\r\n"), b"")
        finally:
            proxy.close()

    async def test_connects_to_the_resolved_address_and_rewrites_http(self) -> None:
        received: list[bytes] = []

        async def origin(reader, writer) -> None:
            received.append(await reader.readuntil(b"\r\n\r\n"))
            if received[-1].startswith(b"PING"):
                writer.write(b"PONG")
            else:
                writer.write(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok")
            await writer.drain()
            writer.close()

        origin_server = await asyncio.start_server(origin, "127.0.0.1", 0)
        origin_port = origin_server.sockets[0].getsockname()[1]
        resolved: list[tuple[str, int]] = []

        async def pinned(host: str, port: int) -> str:
            resolved.append((host, port))
            return "127.0.0.1"

        proxy = await egress.start_proxy(resolve=pinned)
        port = proxy.sockets[0].getsockname()[1]
        try:
            reply = await _exchange(
                port,
                f"GET http://shop.example:{origin_port}/a?b=1 HTTP/1.1\r\nHost: shop.example\r\n"
                "Proxy-Connection: keep-alive\r\nConnection: keep-alive\r\n\r\n".encode(),
            )
            self.assertTrue(reply.endswith(b"ok"))
            self.assertTrue(received[0].startswith(b"GET /a?b=1 HTTP/1.1\r\n"))
            self.assertIn(b"Host: shop.example\r\n", received[0])
            self.assertIn(b"Connection: close\r\n", received[0])
            self.assertNotIn(b"keep-alive", received[0].lower())

            tunneled = await _exchange(
                port, f"CONNECT shop.example:{origin_port} HTTP/1.1\r\n\r\n".encode(), then=b"PING\r\n\r\n"
            )
            self.assertEqual(tunneled, b"PONG")
            self.assertEqual(resolved, [("shop.example", origin_port)] * 2)
        finally:
            proxy.close()
            origin_server.close()


if __name__ == "__main__":
    unittest.main()
