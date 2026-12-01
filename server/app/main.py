"""
멈칫 Core Backend — 서버1.

이벤트 저장·조회·FCM 연동은 서버1(Core Backend · 이미르)의 실제 구현.
분석 계열은 별도 서버2 프로세스(:8001)에서 제공한다.
역할 기준: ../docs/TEAM_ROLES.md (2026-09-01 확정)

실행:  cd server && uvicorn app.main:app --host 0.0.0.0 --port 8000
문서:  http://127.0.0.1:8000/docs
계약:  ../docs/API_CONTRACT.md
"""
from __future__ import annotations

from contextlib import asynccontextmanager
from typing import Annotated

from fastapi import BackgroundTasks, Depends, FastAPI, Header, HTTPException, Query, Request
from fastapi.exception_handlers import request_validation_exception_handler
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from app.auth import require_any_api_key, require_api_key
from app.config import Settings
from app.database import DeviceConflict, DeviceNotAllowed, EventRecord, SqliteStore
from app.event_service import EventService
from app.fcm_worker import FcmWorker
from app.notifications import FcmSender, build_fcm_sender
from app.policy_service import InvalidPolicyTarget, PolicyService
from app.schemas import (
    BlockRequest,
    BlockResponse,
    EventItem,
    EventListResponse,
    EventRequest,
    EventResponse,
    FcmTokenRequest,
    OkResponse,
    PolicyResponse,
)

VERSION = "0.4.0"


def _event_item(event: EventRecord) -> EventItem:
    return EventItem(
        eventId=event.event_id,
        analysisId=event.analysis_id,
        childId=event.child_id,
        url=event.url,
        sender=event.sender,
        riskLevel=event.risk_level,
        eventType=event.event_type,
        source=event.source,
        createdAt=event.created_at,
        status=event.status,
        notifiedGuardians=event.notified_guardians,
        fcmStatus=event.fcm_status,
    )


def create_app(
    settings: Settings | None = None, fcm_sender: FcmSender | None = None
) -> FastAPI:
    core_settings = settings or Settings.from_env()
    store = SqliteStore(core_settings.database_path)
    sender = fcm_sender if fcm_sender is not None else build_fcm_sender(
        core_settings.firebase_credentials_path,
        http_timeout_seconds=core_settings.fcm_http_timeout_seconds,
    )
    event_service = EventService(store, sender)
    fcm_worker = FcmWorker(store, sender)
    policy_service = PolicyService(store, sender)

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        core_settings.validate()
        store.initialize()
        fcm_worker.start()
        try:
            yield
        finally:
            fcm_worker.stop()

    application = FastAPI(title="멈칫 Core API", version=VERSION, lifespan=lifespan)
    application.state.settings = core_settings
    application.state.event_store = store
    application.state.fcm_sender = sender
    application.state.fcm_worker = fcm_worker

    @application.exception_handler(RequestValidationError)
    async def validation_error(request: Request, exc: RequestValidationError):
        # FastAPI's default detail can echo a rejected FCM token.
        if request.url.path == "/v1/devices/fcm-token":
            return JSONResponse(status_code=422, content={"detail": [
                {key: error[key] for key in ("loc", "msg", "type")}
                for error in exc.errors()
            ]})
        return await request_validation_exception_handler(request, exc)

    def require_demo_app(
        x_api_key: Annotated[str | None, Header(alias="X-Api-Key")] = None,
    ) -> None:
        require_api_key(x_api_key, core_settings.app_api_key)
        if not core_settings.enable_demo_registration:
            raise HTTPException(status_code=403, detail="개발용 기기 등록이 비활성화되어 있습니다.")

    @application.post(
        "/v1/devices/fcm-token", response_model=OkResponse,
        dependencies=[Depends(require_demo_app)],
    )
    def register_fcm_token(req: FcmTokenRequest) -> OkResponse:
        try:
            store.register_device_token(req)
        except DeviceNotAllowed as exc:
            raise HTTPException(status_code=403, detail=str(exc)) from None
        except DeviceConflict as exc:
            raise HTTPException(
                status_code=409, detail={"code": exc.code, "message": str(exc)}
            ) from None
        return OkResponse(ok=True)

    @application.get("/health")
    def health() -> dict:
        return {"status": "ok", "service": "core", "version": VERSION}

    # -----------------------------------------------------------------------
    # 3. 정책 (서버1 실제 구현)
    # -----------------------------------------------------------------------
    @application.get("/v1/policy/{child_id}", response_model=PolicyResponse)
    def get_policy(
        child_id: str,
        x_api_key: Annotated[str | None, Header(alias="X-Api-Key")] = None,
    ) -> PolicyResponse:
        require_api_key(x_api_key, core_settings.app_api_key)
        policy = policy_service.get_policy(child_id)
        return PolicyResponse(
            childId=policy.child_id,
            blockedDomains=policy.blocked_domains,
            blockedSenders=policy.blocked_senders,
            whitelistDomains=policy.whitelist_domains,
            strictMode=policy.strict_mode,
            alwaysCheckServer=policy.always_check_server,
            updatedAt=policy.updated_at,
        )

    # -----------------------------------------------------------------------
    # 4. 이벤트 (서버1 실제 구현)
    # -----------------------------------------------------------------------
    @application.post("/v1/events", response_model=EventResponse)
    def report_event(
        req: EventRequest,
        x_api_key: Annotated[str | None, Header(alias="X-Api-Key")] = None,
    ) -> EventResponse:
        require_any_api_key(
            x_api_key,
            (core_settings.server_to_server_api_key, core_settings.app_api_key),
        )
        event = event_service.create_event(req)
        return EventResponse(
            ok=True,
            notifiedGuardians=event.notified_guardians,
            eventId=event.event_id,
            fcmStatus=event.fcm_status,
        )

    @application.get("/v1/events", response_model=EventListResponse)
    def list_events(
        childId: Annotated[str, Query(min_length=1)],
        limit: Annotated[int, Query(ge=1, le=100)] = 20,
        x_api_key: Annotated[str | None, Header(alias="X-Api-Key")] = None,
    ) -> EventListResponse:
        require_api_key(x_api_key, core_settings.app_api_key)
        events = store.list_events(childId, limit)
        return EventListResponse(events=[_event_item(event) for event in events])

    @application.post("/v1/guardian/block", response_model=BlockResponse)
    def guardian_block(
        req: BlockRequest,
        background_tasks: BackgroundTasks,
        x_api_key: Annotated[str | None, Header(alias="X-Api-Key")] = None,
    ) -> BlockResponse:
        require_api_key(x_api_key, core_settings.app_api_key)
        try:
            policy_service.block(req)
        except InvalidPolicyTarget as exc:
            raise HTTPException(status_code=422, detail=str(exc)) from exc
        policy_push = policy_service.plan_policy_push(req.childId)
        if policy_push == "SCHEDULED":
            # 차단은 이미 저장됐다. FCM 왕복을 기다리면 보호자 화면의 차단 확인이 늦어지므로
            # 응답을 보낸 뒤 자녀 기기에 알린다. 실패해도 자녀는 다음 정책 동기화에서 받는다.
            background_tasks.add_task(policy_service.push_policy_update, req.childId)
        return BlockResponse(ok=True, policyPush=policy_push)

    return application


app = create_app()
