"""Checks what main.py reads from a page against real Chromium, so it runs in the image:

    docker compose --env-file .env -f sandbox/compose.yml run --rm --build browser-sandbox python -m app.selfcheck

Whatever the route guard would send to the network is answered from _PAGES
instead, so no page request leaves the container.
"""
from __future__ import annotations

import asyncio
from urllib.parse import urlparse

from . import main

_SITE = "http://www.selfcheck.test"
_BASE = "<head><base href='http://base.example/'></head>"
# The longest name that still counts as a host name, and one character more.
_HOST_253 = ".".join(("a" * 63, "b" * 63, "c" * 63, "d" * 61))
# path -> (page, expected formActionTargets).  formPostsExternal must be true
# exactly when there is a target: that is what it meant before the list existed.
_PAGES = {
    # One form per kind of destination: a host name for http(s), the scheme
    # otherwise (even when that action names a host), "invalid:" for an action
    # that is not a URL.  No duplicates.
    "/forms": (
        "<form></form>"
        "<form action='/same'></form>"
        "<form action='http://search.selfcheck.test/q'></form>"
        "<form action='https://collector.example/x'></form>"
        "<form action='https://collector.example:8443/y'></form>"
        "<form action='javascript:void(0)'></form>"
        "<form action='mailto:a@b.example'></form>"
        "<form action='ftp://files.selfcheck.test/x'></form>"
        "<form action='http://'></form>",
        ["search.selfcheck.test", "collector.example", "javascript:", "mailto:", "ftp:", "invalid:"],
    ),
    # Hosts above and below the page's own, or merely ending like it, are other hosts.
    "/sibling": (
        "<form action='http://search.selfcheck.test/q'></form>"
        "<form action='http://sub.www.selfcheck.test/q'></form>"
        "<form action='http://selfcheck.test/q'></form>"
        "<form action='http://evilwww.selfcheck.test/q'></form>",
        ["search.selfcheck.test", "sub.www.selfcheck.test", "selfcheck.test", "evilwww.selfcheck.test"],
    ),
    "/length": (
        f"<form action='http://{_HOST_253}/'></form><form action='http://{_HOST_253}d/'></form>",
        [_HOST_253, "invalid:"],
    ),
    "/scheme": ("<form action='javascript:void(0)'></form>", ["javascript:"]),
    # The page's own host on another path, port or scheme is not a target.
    "/same": (
        "<form action='/same'></form><form action='#'></form>"
        "<form action='http://www.selfcheck.test:8080/x'></form>"
        "<form action='https://www.selfcheck.test/x'></form>",
        [],
    ),
    # A relative action follows <base>; a form without one posts to the page itself.
    "/base": (_BASE + "<form action='rel'></form>", ["base.example"]),
    "/base-none": (_BASE + "<form></form><form action=''></form>", []),
    # More targets than server2 accepts: one extra arrives so it can tell.
    "/many": ("".join(f"<form action='http://h{n}.selfcheck.test/'></form>" for n in range(12)),
              [f"h{n}.selfcheck.test" for n in range(9)]),
    # Every form is read, however many stay on the page's own host before it.
    "/decoys": ("<form action='/same'></form>" * 9 + "<form action='https://collector.example/x'></form>",
                ["collector.example"]),
    # Controls named like form members must neither break the read nor hide the action.
    "/clobber": (
        "<form action='https://collector.example/x'><input name='getAttribute'><input name='action'></form>"
        "<form action='https://collector2.example/x'><object name='getAttribute'></object></form>",
        ["collector.example", "collector2.example"],
    ),
    # Nor may a page-level Element, which is ordinary page code.
    "/own-element": (
        "<script>class Element {}</script>"
        "<form action='/same'></form><form action='https://collector.example/x'></form>",
        ["collector.example"],
    ),
    # A form that cannot be read at all counts as going elsewhere; the render does not fail.
    "/unreadable": (
        "<script>HTMLFormElement.prototype.getAttribute = () => { throw new Error('no'); };</script>"
        "<form action='/same'></form>",
        ["invalid:"],
    ),
}


class _Offline:
    """A route whose continue_() answers from _PAGES (404 otherwise)."""

    def __init__(self, route) -> None:
        self._route = route

    def __getattr__(self, name: str):
        return getattr(self._route, name)

    async def continue_(self) -> None:
        path = urlparse(self._route.request.url).path
        if path in _PAGES:
            await self._route.fulfill(content_type="text/html", body=_PAGES[path][0])
        else:
            await self._route.fulfill(status=404)


async def _check() -> None:
    guard = main._guard_route

    async def offline_guard(route, request) -> None:
        await guard(_Offline(route), request)

    main._guard_route = offline_guard
    # The service's own startup, so Chromium runs with the flags it has in production.
    async with main.app.router.lifespan_context(main.app):
        for path, (_, targets) in _PAGES.items():
            context = await main._new_context(main.app.state.browser)
            try:
                signals = (await main._render(context, _SITE + path, main.MAX_TIMEOUT_MS))["signals"]
            finally:
                await context.close()
            got = (signals["formActionTargets"], signals["formPostsExternal"])
            assert got == (targets, bool(targets)), (path, got)
    print("ok")


if __name__ == "__main__":
    asyncio.run(_check())
