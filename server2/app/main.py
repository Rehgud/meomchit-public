"""Analysis Backend only. Run from this checkout's server directory on :8001."""
from __future__ import annotations

import logging
import os
import sqlite3
from contextlib import asynccontextmanager

from dotenv import load_dotenv
from fastapi import FastAPI, HTTPException, status

from app.analysis import engine, gsb, sandbox
from app.analysis.gsb import GsbConfigurationError, GsbLookupError, lookup_url
from app.analysis.safe_http import is_safe_url
from app.event_outbox import SERVER_DIR, EventOutbox, OutboxWorker
from app.schemas import AnalyzeRequest, AnalyzeResponse, GsbCheckRequest, GsbCheckResponse, RiskLevel

logger = logging.getLogger(__name__)
VERSION = "0.2.0"
load_dotenv(SERVER_DIR / ".env")


def _analysis_time_budget() -> float:
    """Keep synchronous URL analysis below the app's five-second deadline."""
    try:
        configured = float(os.getenv("ANALYSIS_MAX_SECONDS", "4.0"))
    except ValueError:
        configured = 4.0
    return min(4.0, max(0.5, configured))


def analyze(req: AnalyzeRequest, outbox: EventOutbox) -> AnalyzeResponse:
    text = req.context.smsBody if req.context else None
    result = engine.analyze(
        url=req.url,
        text=text,
        do_network=True,
        gsb_checker=lookup_url,
        time_budget=_analysis_time_budget(),
    )
    if req.analysisId:
        # 앱이 준 ID 가 곧 outbox·서버1 이벤트의 멱등키다. 앱 폴백 보고와 늦게 도착한
        # outbox 보고가 서버1에서 한 건으로 합쳐진다.
        result["analysisId"] = req.analysisId
    delivery = "NOT_REQUIRED"
    if result["riskLevel"] != RiskLevel.SAFE.value:
        if not req.childId or not req.childId.strip():
            delivery = "MISSING_CHILD_ID"
            logger.warning("Risk event not queued: MISSING_CHILD_ID")
        else:
            is_message_smishing = req.url is None and result.get("finalUrl") is None
            payload = {"childId": req.childId, "riskLevel": result["riskLevel"],
                       "analysisId": result["analysisId"]}
            if is_message_smishing:
                payload["eventType"] = "MESSAGE_SMISHING"
            else:
                payload["url"] = result.get("finalUrl") or req.url
            if req.context and req.context.sender is not None:
                payload["sender"] = req.context.sender
            try:
                outbox.enqueue(payload)
                delivery = "QUEUED"
            except (sqlite3.Error, OSError, ValueError):
                logger.error("Risk event could not be saved to outbox: QUEUE_FAILED")
                delivery = "QUEUE_FAILED"
    return AnalyzeResponse(**result, eventDelivery=delivery)


def create_app(outbox: EventOutbox | None = None, *, start_worker: bool = True) -> FastAPI:
    queue = outbox or EventOutbox.from_env()
    worker = OutboxWorker(queue)

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        engine.configure_text_model_from_env()
        queue.initialize()
        if start_worker:
            worker.start()
        try:
            yield
        finally:
            if start_worker:
                worker.stop()

    app = FastAPI(title="멈칫 Analysis API", version=VERSION, lifespan=lifespan)
    app.state.outbox = queue
    app.state.outbox_worker = worker

    @app.get("/health")
    def health() -> dict:
        # 설정 여부만 알린다(키·주소 같은 값은 넣지 않는다). GSB·격리 워커가 빠지면
        # 판정이 조용히 약해지므로 운영자가 여기서 먼저 알아챌 수 있게 한다.
        return {"status": "ok", "service": "analysis", "version": VERSION, "checks": {
            "gsb": "configured" if gsb.configured() else "not_configured",
            "sandbox": "configured" if sandbox.configured() else "not_configured",
            "textModel": engine.text_model_status,
        }}

    @app.post("/v1/gsb-check", response_model=GsbCheckResponse)
    def gsb_check(req: GsbCheckRequest) -> GsbCheckResponse:
        if not is_safe_url(req.url):
            return GsbCheckResponse(
                safe=False,
                riskLevel=RiskLevel.DANGER,
                code="NOT_PUBLIC_URL",
                reason="HTTP/HTTPS 공용 URL만 검사할 수 있습니다.",
            )
        try:
            is_threat = lookup_url(req.url)
        except GsbConfigurationError as exc:
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail="Google Safe Browsing API key is not configured.",
            ) from exc
        except GsbLookupError as exc:
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail="Google Safe Browsing lookup failed.",
            ) from exc
        if is_threat:
            return GsbCheckResponse(
                safe=False,
                riskLevel=RiskLevel.DANGER,
                code="GSB_LISTED",
                reason="Google Safe Browsing 악성 URL 데이터베이스에 등록된 주소입니다.",
            )
        return GsbCheckResponse(
            safe=True,
            riskLevel=RiskLevel.SAFE,
            code="NOT_LISTED",
            reason="Google Safe Browsing에서 알려진 위협을 찾지 못했습니다.",
        )

    @app.post("/v1/analyze", response_model=AnalyzeResponse)
    def analyze_request(req: AnalyzeRequest) -> AnalyzeResponse:
        return analyze(req, queue)

    return app


app = create_app()
