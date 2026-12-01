"""Internal-only Playwright renderer for untrusted pages.

This process has no repository mount, no Firebase/GSB credentials, a read-only
root filesystem, a small PID/memory budget, and an unprivileged browser user.
It returns only a bounded DOM summary; downloads, dialogs, popups, and private
network targets are rejected.  Chromium runs with its own sandbox and reaches
the network only through the IP-pinning proxy in egress.py.
"""
from __future__ import annotations

import asyncio
import os
import re
from urllib.parse import urlparse

from fastapi import FastAPI, Header, HTTPException, status
from pydantic import BaseModel, Field
from playwright.async_api import (
    Browser,
    BrowserContext,
    Error as PlaywrightError,
    Page,
    Request,
    Route,
    async_playwright,
)

from .egress import resolve_public, start_proxy

MAX_TIMEOUT_MS = 3_000
MAX_PAGE_TEXT = 50_000
# One CPU and 128 PIDs (compose.yml) fit about two pages at once; with more,
# every render missed the 3s budget together and PIDs ran out.  Waiting for a
# slot counts against the same budget.
MAX_CONCURRENT_RENDERS = 2
_JS_REDIRECT_RE = re.compile(
    r"(?:window\.)?location(?:\.href)?\s*=|(?:window\.)?location\.(?:assign|replace)\s*\(",
    re.IGNORECASE,
)


class RenderRequest(BaseModel):
    url: str = Field(min_length=1, max_length=8_192)
    timeoutMs: int = Field(default=2_000, ge=100, le=MAX_TIMEOUT_MS)


def _web_target(url: str) -> tuple[str, int] | None:
    """(host, port) for a plain http(s) URL on 80/443 without userinfo; no DNS here."""
    try:
        parsed = urlparse(url)
        if parsed.scheme not in {"http", "https"} or not parsed.hostname:
            return None
        if parsed.username or parsed.password or parsed.port not in {None, 80, 443}:
            return None
        return parsed.hostname, parsed.port or (443 if parsed.scheme == "https" else 80)
    except ValueError:
        return None


async def _guard_route(route: Route, request: Request) -> None:
    # Applied to navigations, redirects, iframes, scripts, images and XHR (not
    # WebSockets).  No DNS here: a blocking lookup would stall the event loop
    # that also runs the egress proxy.  Address checks happen in egress.py,
    # which every browser connection, WebSockets included, goes through.
    if _web_target(request.url) is None:
        await route.abort("blockedbyclient")
        return
    await route.continue_()


async def _dismiss_dialog(dialog) -> None:
    await dialog.dismiss()


async def _close_popup(page: Page) -> None:
    await page.close()


async def _cancel_download(download) -> None:
    await download.cancel()


async def _new_context(browser: Browser) -> BrowserContext:
    return await browser.new_context(
        accept_downloads=False,
        service_workers="block",
        user_agent=(
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
            "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
        ),
    )


async def _render(context: BrowserContext, url: str, timeout_ms: int) -> dict:
    page: Page = await context.new_page()
    navigations: list[str] = []

    def record_main_frame_navigation(frame) -> None:
        if frame == page.main_frame and frame.url and frame.url not in navigations:
            navigations.append(frame.url)

    page.on("framenavigated", record_main_frame_navigation)
    page.on("dialog", _dismiss_dialog)
    page.on("download", _cancel_download)
    context.on("page", _close_popup)
    await page.route("**/*", _guard_route)
    response = await page.goto(url, wait_until="domcontentloaded", timeout=timeout_ms)
    # A short bounded settle allows client-rendered login forms to appear.
    await page.wait_for_timeout(min(400, timeout_ms // 4))
    final_url = page.url
    if _web_target(final_url) is None:
        raise ValueError("rendered page ended at a non-public URL")
    redirect_chain = _redirect_chain(response, url)
    for navigated_url in navigations:
        if navigated_url not in redirect_chain:
            redirect_chain.append(navigated_url)
    if final_url not in redirect_chain:
        redirect_chain.append(final_url)
    if len(redirect_chain) > 8:
        raise ValueError("too many page navigations")
    # `external` keeps its meaning: some action's host name differs from the
    # page's.  server2 makes one exception, a form that stays within an official
    # brand domain (m.naver.com -> m.search.naver.com), and the brand list lives
    # there, so the targets cross over: the host name of an http(s) action, the
    # scheme of any other ("javascript:"), "invalid:" for what is not a URL or
    # too long to be a host name.  One more than server2 accepts is sent so it
    # can tell that the list was cut.
    #
    # The page shares this JS world.  `action` comes through the form's
    # prototype: a control named "getAttribute" shadows form.getAttribute, and a
    # page may declare its own `Element`.  A form that still cannot be read
    # counts as going elsewhere instead of failing the render.  The page's own
    # `Object.getPrototypeOf`, `URL` and array methods are still used: a page
    # that replaces them by script can change what is read (as it always could
    # through `URL`), and where a page declares its own `URL`, every form with an
    # action counts as going elsewhere.
    forms = await page.locator("form").evaluate_all(
        """forms => {
            const targets = [];
            for (const form of forms) {
                let target;
                try {
                    const action = Object.getPrototypeOf(form).getAttribute.call(form, 'action');
                    if (!action) continue;
                    const url = new URL(action, document.baseURI);
                    if (url.hostname === location.hostname) continue;
                    target = /^https?:$/.test(url.protocol) ? url.hostname : url.protocol;
                } catch (_) {}
                if (typeof target !== 'string' || target.length > 253) target = 'invalid:';
                if (!targets.includes(target)) targets.push(target);
            }
            return { external: targets.length > 0, targets: targets.slice(0, 9) };
        }"""
    )
    has_meta_refresh = await page.locator("meta[http-equiv]").evaluate_all(
        """metas => metas.some(meta =>
            (meta.getAttribute('http-equiv') || '').trim().toLowerCase() === 'refresh'
        )"""
    )
    script_text = await page.locator("script").all_text_contents()
    body_text = await page.locator("body").inner_text(timeout=timeout_ms)
    return {
        "signals": {
            "title": await page.title(),
            "hasPasswordInput": await page.locator("input[type=password]").count() > 0,
            "hasLoginForm": await page.locator("form").count() > 0,
            "formPostsExternal": bool(forms["external"]),
            "formActionTargets": forms["targets"],
            "pageText": body_text[:MAX_PAGE_TEXT],
            "finalUrl": final_url,
            "redirectChain": redirect_chain,
            # HTTP redirects are reported in redirectChain but are not a
            # suspicious client-side auto-redirect by themselves. Static
            # markup inspection also remains inside the sandbox.
            "autoRedirect": bool(has_meta_refresh)
            or bool(_JS_REDIRECT_RE.search("\n".join(script_text)))
            or len(navigations) > 1,
        }
    }


def _redirect_chain(response, initial_url: str) -> list[str]:
    """Build the main-document redirect chain without returning HTTP headers."""
    chain: list[str] = []
    request = response.request if response is not None else None
    while request is not None:
        chain.append(request.url)
        request = request.redirected_from
    chain.reverse()
    return chain or [initial_url]


def create_app() -> FastAPI:
    app = FastAPI(title="멈칫 Isolated Browser Renderer")
    render_slots = asyncio.Semaphore(MAX_CONCURRENT_RENDERS)

    @app.on_event("startup")
    async def start_browser() -> None:
        # Every browser connection goes through the pinning proxy (egress.py);
        # Playwright also routes loopback through it (<-loopback>).
        app.state.egress = await start_proxy()
        proxy_port = app.state.egress.sockets[0].getsockname()[1]
        app.state.playwright = await async_playwright().start()
        app.state.browser = await app.state.playwright.chromium.launch(
            headless=True,
            # Playwright defaults to --no-sandbox. The Chromium sandbox needs the
            # namespace syscalls allowed by sandbox/chromium-seccomp.json.
            chromium_sandbox=True,
            proxy={"server": f"http://127.0.0.1:{proxy_port}"},
            # WebRTC UDP would bypass the proxy.
            args=["--force-webrtc-ip-handling-policy=disable_non_proxied_udp"],
        )

    @app.on_event("shutdown")
    async def stop_browser() -> None:
        await app.state.browser.close()
        await app.state.playwright.stop()
        app.state.egress.close()

    @app.get("/health")
    async def health() -> dict[str, str]:
        return {"status": "ok", "service": "browser-sandbox"}

    async def analyze_page(
        req: RenderRequest,
        x_sandbox_token: str | None = Header(default=None),
    ) -> dict:
        expected = os.getenv("SANDBOX_ANALYZER_TOKEN", "")
        if not expected or x_sandbox_token != expected:
            raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="invalid sandbox token")
        loop = asyncio.get_running_loop()
        deadline = loop.time() + req.timeoutMs / 1000
        target = _web_target(req.url)
        try:
            address = target and await asyncio.wait_for(resolve_public(*target), req.timeoutMs / 1000)
        except TimeoutError:
            address = None
        if not address:
            raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail="public HTTP(S) URL required")
        unrendered = HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail="page could not be rendered")
        try:
            await asyncio.wait_for(render_slots.acquire(), timeout=max(0.0, deadline - loop.time()))
        except TimeoutError:
            raise unrendered
        try:
            # The context is opened and closed outside the cancellable budget: a
            # timeout inside new_context() used to orphan it, and leaked renderers
            # filled the PID limit until every render failed.
            context = await _new_context(app.state.browser)
            try:
                return await asyncio.wait_for(
                    _render(context, req.url, req.timeoutMs), timeout=max(0.0, deadline - loop.time())
                )
            except (TimeoutError, ValueError, PlaywrightError):
                raise unrendered
            finally:
                await context.close()
        finally:
            render_slots.release()

    app.add_api_route("/v1/analyze-page", analyze_page, methods=["POST"])
    # Existing deployments may still call the old internal endpoint. Both
    # routes have identical isolation and response semantics.
    app.add_api_route("/v1/render", analyze_page, methods=["POST"], include_in_schema=False)

    return app


app = create_app()
