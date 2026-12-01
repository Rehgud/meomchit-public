"""서버1 정책 조회와 원격 차단 처리."""
from __future__ import annotations

import logging
from dataclasses import replace

from app.database import PolicyRecord, SqliteStore
from app.notifications import DisabledFcmSender, FcmSender, build_policy_update_data
from app.policy_domains import normalize_policy_domain
from app.schemas import BlockAction, BlockRequest


logger = logging.getLogger(__name__)


class InvalidPolicyTarget(ValueError):
    pass


class PolicyService:
    def __init__(self, store: SqliteStore, fcm_sender: FcmSender) -> None:
        self.store = store
        self.fcm_sender = fcm_sender

    def get_policy(self, child_id: str) -> PolicyRecord:
        policy = self.store.get_policy(child_id)
        # Older builds could have persisted a shared hosting suffix such as
        # github.io. Suppress unsafe rules when serving a policy, retaining the
        # database rows for explicit diagnosis and correction by its owner.
        blocked = [
            value for value in policy.blocked_domains if normalize_policy_domain(value)
        ]
        allowed = [
            value for value in policy.whitelist_domains if normalize_policy_domain(value)
        ]
        suppressed = (
            len(policy.blocked_domains) + len(policy.whitelist_domains)
            - len(blocked) - len(allowed)
        )
        if suppressed:
            logger.warning(
                "Suppressed %d unsafe stored policy domain rules; database unchanged",
                suppressed,
            )
        return replace(policy, blocked_domains=blocked, whitelist_domains=allowed)

    def block(self, request: BlockRequest) -> PolicyRecord:
        if request.action == BlockAction.BLOCK_DOMAIN:
            domain = normalize_policy_domain(request.domain or "")
            if not domain:
                raise InvalidPolicyTarget(
                    "등록 가능한 도메인이 필요합니다. 공개 접미사 자체는 차단할 수 없습니다."
                )
            return self.store.block_domain(request.childId, domain)

        sender = (request.sender or "").strip()
        if not sender:
            raise InvalidPolicyTarget("차단할 발신자가 필요합니다.")
        return self.store.block_sender(request.childId, sender)

    def plan_policy_push(self, child_id: str) -> str:
        """Decide the block response's policyPush; the send itself runs after it."""
        if isinstance(self.fcm_sender, DisabledFcmSender):
            return "NOT_CONFIGURED"
        if not self.store.get_child_tokens(child_id):
            return "NO_CHILD_TOKEN"
        return "SCHEDULED"

    def push_policy_update(self, child_id: str) -> None:
        """Best-effort POLICY_UPDATE to the child device (background task).

        The policy row is already committed, so any failure here only delays
        the child until its next GET /v1/policy sync; it must never raise.
        """
        try:
            tokens = self.store.get_child_tokens(child_id)
            if not tokens:
                return
            # 발송 시점의 정책을 읽는다. 연달아 차단하면 마지막 푸시가 전체 목록을 싣는다.
            data = build_policy_update_data(self.get_policy(child_id))
            result = self.fcm_sender.send_policy_update(child_id, data, tokens)
            if result.invalid_tokens:
                self.store.deactivate_fcm_tokens(result.invalid_tokens)
            logger.info("POLICY_UPDATE child_id=%s tokens=%d sent=%d status=%s",
                        child_id, len(tokens), result.notified_guardians, result.status)
        except Exception as exc:
            logger.warning("POLICY_UPDATE failed child_id=%s error_type=%s",
                           child_id, type(exc).__name__)
