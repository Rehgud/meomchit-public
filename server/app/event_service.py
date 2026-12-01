"""이벤트 저장과 알림 오케스트레이션."""
from __future__ import annotations

from app.database import EventRecord, SqliteStore
from app.notifications import DisabledFcmSender, FcmSender
from app.schemas import EventRequest, needs_guardian_push

class EventService:
    def __init__(self, store: SqliteStore, fcm_sender: FcmSender) -> None:
        self.store = store
        self.fcm_sender = fcm_sender

    def create_event(self, request: EventRequest) -> EventRecord:
        if not needs_guardian_push(request):
            initial_status = "NOT_REQUIRED"
        elif not self.store.get_guardian_destinations(request.childId):
            initial_status = "NO_GUARDIAN_TOKENS"
        elif isinstance(self.fcm_sender, DisabledFcmSender):
            initial_status = "NOT_CONFIGURED"
        else:
            initial_status = "PENDING"

        # A pending event is the durable notification queue. The worker observes it
        # after commit; no Firebase call or in-memory-only enqueue delays this POST.
        event, _ = self.store.create_or_get_event(
            request, initial_fcm_status=initial_status
        )
        return event
