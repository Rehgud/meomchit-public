"""서버1 이벤트와 보호자 FCM 토큰의 SQLite 저장소."""
from __future__ import annotations

import sqlite3
import uuid
from collections.abc import Iterator
from contextlib import contextmanager
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path

from app.schemas import EventRequest, FcmTokenRequest, needs_guardian_push


class DeviceNotAllowed(ValueError):
    """The development operator has not enabled this device."""


class DeviceConflict(ValueError):
    """The requested registration conflicts with an existing identity."""

    def __init__(self, message: str, code: str = "DEVICE_CONFLICT") -> None:
        super().__init__(message)
        # 앱은 409 의 code 로만 토큰 재발급 여부를 정한다(API_CONTRACT 2-1).
        # 문구는 사람이 읽는 용도라 바뀔 수 있으므로 분기 기준으로 쓰지 않는다.
        self.code = code


@dataclass(frozen=True)
class EventRecord:
    event_id: str
    analysis_id: str
    child_id: str
    url: str | None
    sender: str | None
    risk_level: str
    event_type: str
    created_at: str
    status: str
    notified_guardians: int
    fcm_status: str
    # None = 문자. "QR" = QR 코드 속 링크(EventRequest.source).
    source: str | None = None


@dataclass(frozen=True)
class GuardianDestination:
    guardian_id: str
    token: str


@dataclass(frozen=True)
class PolicyRecord:
    child_id: str
    blocked_domains: list[str]
    blocked_senders: list[str]
    whitelist_domains: list[str]
    strict_mode: bool
    always_check_server: bool
    updated_at: str | None


class SqliteStore:
    def __init__(self, path: Path) -> None:
        self.path = path

    def _connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(self.path, timeout=5)
        connection.row_factory = sqlite3.Row
        connection.execute("PRAGMA foreign_keys = ON")
        return connection

    @contextmanager
    def _connection(self) -> Iterator[sqlite3.Connection]:
        connection = self._connect()
        try:
            with connection:
                yield connection
        finally:
            connection.close()

    def initialize(self) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        with self._connection() as connection:
            connection.executescript(
                """
                PRAGMA journal_mode = WAL;

                CREATE TABLE IF NOT EXISTS events (
                    event_id TEXT PRIMARY KEY,
                    analysis_id TEXT NOT NULL UNIQUE,
                    child_id TEXT NOT NULL,
                    url TEXT,
                    sender TEXT,
                    risk_level TEXT NOT NULL CHECK (risk_level IN ('WARNING', 'DANGER')),
                    event_type TEXT NOT NULL DEFAULT 'URL_RISK'
                        CHECK (event_type IN ('URL_RISK', 'MESSAGE_SMISHING')),
                    created_at TEXT NOT NULL,
                    status TEXT NOT NULL,
                    notified_guardians INTEGER NOT NULL DEFAULT 0,
                    fcm_status TEXT NOT NULL,
                    source TEXT CHECK (source IN ('SMS', 'QR'))
                );

                CREATE TABLE IF NOT EXISTS guardian_fcm_tokens (
                    guardian_id TEXT NOT NULL,
                    child_id TEXT NOT NULL,
                    token TEXT NOT NULL,
                    active INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1)),
                    PRIMARY KEY (guardian_id, child_id, token)
                );

                CREATE INDEX IF NOT EXISTS idx_guardian_tokens_child
                    ON guardian_fcm_tokens (child_id, active);

                CREATE TABLE IF NOT EXISTS demo_devices (
                    user_id TEXT PRIMARY KEY,
                    role TEXT NOT NULL CHECK (role IN ('child', 'guardian')),
                    platform TEXT NOT NULL DEFAULT 'Android' CHECK (platform = 'Android'),
                    fcm_token TEXT UNIQUE,
                    enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
                    token_active INTEGER NOT NULL DEFAULT 0 CHECK (token_active IN (0, 1)),
                    updated_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS demo_guardian_links (
                    guardian_id TEXT NOT NULL REFERENCES demo_devices(user_id),
                    child_id TEXT NOT NULL REFERENCES demo_devices(user_id),
                    active INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1)),
                    PRIMARY KEY (guardian_id, child_id),
                    CHECK (guardian_id != child_id)
                );

                CREATE TABLE IF NOT EXISTS policies (
                    child_id TEXT PRIMARY KEY,
                    strict_mode INTEGER NOT NULL DEFAULT 0 CHECK (strict_mode IN (0, 1)),
                    always_check_server INTEGER NOT NULL DEFAULT 0
                        CHECK (always_check_server IN (0, 1)),
                    updated_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS blocked_domains (
                    child_id TEXT NOT NULL,
                    domain TEXT NOT NULL,
                    created_at TEXT NOT NULL,
                    PRIMARY KEY (child_id, domain),
                    FOREIGN KEY (child_id) REFERENCES policies(child_id) ON DELETE CASCADE
                );

                CREATE TABLE IF NOT EXISTS blocked_senders (
                    child_id TEXT NOT NULL,
                    sender TEXT NOT NULL,
                    created_at TEXT NOT NULL,
                    PRIMARY KEY (child_id, sender),
                    FOREIGN KEY (child_id) REFERENCES policies(child_id) ON DELETE CASCADE
                );

                CREATE TABLE IF NOT EXISTS whitelist_domains (
                    child_id TEXT NOT NULL,
                    domain TEXT NOT NULL,
                    created_at TEXT NOT NULL,
                    PRIMARY KEY (child_id, domain),
                    FOREIGN KEY (child_id) REFERENCES policies(child_id) ON DELETE CASCADE
                );
                """
            )
            self._migrate_events(connection)
            connection.execute(
                "CREATE INDEX IF NOT EXISTS idx_events_child_created ON events (child_id, created_at DESC)"
            )
            connection.execute(
                "CREATE INDEX IF NOT EXISTS idx_events_fcm_pending ON events (fcm_status, created_at)"
            )
            # _migrate_events may have rebuilt the table inside BEGIN IMMEDIATE.
            # Finish that transaction before the independent token migration
            # acquires its own write transaction.
            connection.commit()
            self._migrate_guardian_tokens(connection)

    @staticmethod
    def _migrate_events(connection: sqlite3.Connection) -> None:
        """Make legacy URL-only event rows compatible with message-only events.

        Like _migrate_guardian_tokens, inspect the schema inside the write
        transaction: two processes initializing one legacy database must not both
        decide to rebuild it. The caller commits after creating the indexes.
        """
        connection.execute("BEGIN IMMEDIATE")
        columns = {
            row["name"]: row for row in connection.execute("PRAGMA table_info(events)")
        }
        if "event_type" in columns and not columns["url"]["notnull"]:
            if "source" not in columns:
                # QR 코드 이벤트의 출처(2026-10-25). 기존 행은 전부 문자라 NULL 이 맞아서 표를 다시 만들지 않고 열만 붙인다.
                # 같은 쓰기 트랜잭션 안이라 두 프로세스가 같은 열을 두 번 붙이지 않는다. 아래 재구성 경로는 새 표에 열이 있다.
                connection.execute("ALTER TABLE events ADD COLUMN source TEXT CHECK (source IN ('SMS', 'QR'))")
            return
        event_type = "event_type" if "event_type" in columns else "'URL_RISK'"
        connection.execute("""
            CREATE TABLE events_migrating (
                event_id TEXT PRIMARY KEY,
                analysis_id TEXT NOT NULL UNIQUE,
                child_id TEXT NOT NULL,
                url TEXT,
                sender TEXT,
                risk_level TEXT NOT NULL CHECK (risk_level IN ('WARNING', 'DANGER')),
                event_type TEXT NOT NULL DEFAULT 'URL_RISK'
                    CHECK (event_type IN ('URL_RISK', 'MESSAGE_SMISHING')),
                created_at TEXT NOT NULL,
                status TEXT NOT NULL,
                notified_guardians INTEGER NOT NULL DEFAULT 0,
                fcm_status TEXT NOT NULL,
                source TEXT CHECK (source IN ('SMS', 'QR'))
            )
        """)
        connection.execute(f"""
            INSERT INTO events_migrating (
                event_id, analysis_id, child_id, url, sender, risk_level, event_type,
                created_at, status, notified_guardians, fcm_status
            ) SELECT event_id, analysis_id, child_id, url, sender, risk_level, {event_type},
                created_at, status, notified_guardians, fcm_status FROM events
        """)
        connection.execute("DROP TABLE events")
        connection.execute("ALTER TABLE events_migrating RENAME TO events")

    @staticmethod
    def _migrate_guardian_tokens(connection: sqlite3.Connection) -> None:
        """Remove the legacy global token uniqueness without losing existing links.

        The schema inspection and table swap share a write transaction, so another
        process initializing this same database cannot run a competing migration.
        """
        connection.execute("BEGIN IMMEDIATE")
        indexes = connection.execute(
            "SELECT name FROM pragma_index_list('guardian_fcm_tokens') WHERE \"unique\" = 1"
        ).fetchall()
        token_is_unique = any(
            [row["name"] for row in connection.execute(
                "SELECT name FROM pragma_index_info(?) ORDER BY seqno", (index["name"],)
            )] == ["token"]
            for index in indexes
        )
        if not token_is_unique:
            return
        connection.execute(
            """
            CREATE TABLE guardian_fcm_tokens_migrating (
                guardian_id TEXT NOT NULL,
                child_id TEXT NOT NULL,
                token TEXT NOT NULL,
                active INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1)),
                PRIMARY KEY (guardian_id, child_id, token)
            )
            """
        )
        connection.execute(
            """
            INSERT INTO guardian_fcm_tokens_migrating (guardian_id, child_id, token, active)
            SELECT guardian_id, child_id, token, active FROM guardian_fcm_tokens
            """
        )
        connection.execute("DROP TABLE guardian_fcm_tokens")
        connection.execute(
            "ALTER TABLE guardian_fcm_tokens_migrating RENAME TO guardian_fcm_tokens"
        )
        connection.execute(
            "CREATE INDEX idx_guardian_tokens_child ON guardian_fcm_tokens (child_id, active)"
        )

    def create_or_get_event(
        self, request: EventRequest, *, initial_fcm_status: str | None = None
    ) -> tuple[EventRecord, bool]:
        event_id = str(uuid.uuid4())
        created_at = datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")
        initial_fcm_status = initial_fcm_status or (
            "PENDING" if needs_guardian_push(request) else "NOT_REQUIRED"
        )

        with self._connection() as connection:
            connection.execute("BEGIN IMMEDIATE")
            cursor = connection.execute(
                """
                INSERT INTO events (
                    event_id, analysis_id, child_id, url, sender, risk_level, event_type,
                    created_at, status, notified_guardians, fcm_status, source
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'OPEN', 0, ?, ?)
                ON CONFLICT(analysis_id) DO NOTHING
                """,
                (
                    event_id,
                    request.analysisId,
                    request.childId,
                    request.url,
                    request.sender,
                    request.riskLevel.value,
                    request.eventType.value,
                    created_at,
                    initial_fcm_status,
                    request.source.value if request.source else None,
                ),
            )
            created = cursor.rowcount == 1
            if not created and request.riskLevel.value == "DANGER":
                # 앱 폴백(시간 초과·기기 판정)과 서버2 outbox 가 한 메시지에 같은 analysisId 를
                # 쓴다(C4). 앱의 WARNING 이 먼저 들어오고 서버2 의 DANGER 가 늦게 오면, 먼저 온 쪽을
                # 그대로 돌려주는 것만으로는 보호자 푸시가 영영 나가지 않는다. 그래서 같은 id 는
                # 위험도가 오르는 쪽으로만 바뀐다. 알림 내용도 DANGER 보고(서버2 는 finalUrl)를
                # 따른다. 아직 알림을 시작하지 않은 WARNING 행만 올리므로(링크 WARNING 은 NOT_REQUIRED,
                # 링크 없는 WARNING 은 발송 전 상태) 발송 중·발송된 알림을 다시 보내는 일은 없다.
                # DANGER→WARNING·같은 등급은 그대로 둔다.
                # ponytail: WARNING 푸시가 이미 나간 링크 없는 문자는 같은 id 로 DANGER 가 와도 WARNING 에
                # 머문다 — 보호자 앱이 같은 eventId 를 다시 울리지 않는다(insertIfAbsent). 다시 보내려면 앱도 고쳐야 한다.
                # initial_fcm_status 는 요청의 childId 보호자 기준이라 childId 가 같을 때만 올린다.
                connection.execute(
                    """
                    UPDATE events
                    SET risk_level = 'DANGER', event_type = ?, url = ?,
                        sender = COALESCE(?, sender), fcm_status = ?
                    WHERE analysis_id = ? AND child_id = ? AND risk_level = 'WARNING'
                        AND fcm_status IN ('NOT_REQUIRED', 'PENDING', 'NO_GUARDIAN_TOKENS', 'NOT_CONFIGURED')
                    """,
                    (
                        request.eventType.value,
                        request.url,
                        request.sender,
                        initial_fcm_status,
                        request.analysisId,
                        request.childId,
                    ),
                )
            row = connection.execute(
                "SELECT * FROM events WHERE analysis_id = ?", (request.analysisId,)
            ).fetchone()

        if row is None:  # pragma: no cover - SQLite 불변식 방어
            raise RuntimeError("이벤트 저장 후 행을 찾을 수 없습니다.")
        return self._to_event(row), created

    def claim_next_notification(self) -> EventRecord | None:
        """Durably claim one pending event before any external send is attempted."""
        with self._connection() as connection:
            connection.execute("BEGIN IMMEDIATE")
            row = connection.execute(
                """
                SELECT * FROM events WHERE fcm_status = 'PENDING'
                ORDER BY created_at, rowid LIMIT 1
                """
            ).fetchone()
            if row is None:
                return None
            claimed = connection.execute(
                """
                UPDATE events SET fcm_status = 'SENDING'
                WHERE event_id = ? AND fcm_status = 'PENDING'
                """,
                (row["event_id"],),
            ).rowcount
            if claimed != 1:  # pragma: no cover - guarded by BEGIN IMMEDIATE
                return None
            row = connection.execute(
                "SELECT * FROM events WHERE event_id = ?", (row["event_id"],)
            ).fetchone()
        return self._to_event(row)

    def mark_interrupted_notifications_unknown(self) -> int:
        """Only the holder of the database's worker lock may perform recovery.

        A crash after sending but before persisting the result is ambiguous. Never
        retry SENDING automatically: doing so could notify the same guardian twice.
        """
        with self._connection() as connection:
            cursor = connection.execute(
                "UPDATE events SET fcm_status = 'UNKNOWN' WHERE fcm_status = 'SENDING'"
            )
        return cursor.rowcount

    def update_fcm_result(
        self, event_id: str, notified_guardians: int, fcm_status: str,
        *, invalid_tokens: tuple[str, ...] = (),
    ) -> EventRecord:
        with self._connection() as connection:
            self._deactivate_tokens(connection, invalid_tokens)
            connection.execute(
                """
                UPDATE events
                SET notified_guardians = ?, fcm_status = ?
                WHERE event_id = ?
                """,
                (notified_guardians, fcm_status, event_id),
            )
            row = connection.execute(
                "SELECT * FROM events WHERE event_id = ?", (event_id,)
            ).fetchone()
        if row is None:  # pragma: no cover - SQLite 불변식 방어
            raise RuntimeError("FCM 결과를 갱신할 이벤트가 없습니다.")
        return self._to_event(row)

    def deactivate_fcm_tokens(self, tokens: tuple[str, ...]) -> None:
        """UNREGISTERED from a non-event send (the child POLICY_UPDATE push)."""
        with self._connection() as connection:
            self._deactivate_tokens(connection, tokens)

    @staticmethod
    def _deactivate_tokens(connection: sqlite3.Connection, tokens: tuple[str, ...]) -> None:
        for token in tokens:
            # Compare the exact failed token: a concurrent rotation must not
            # disable a newly registered token. Do not delete device/link data.
            connection.execute(
                "UPDATE demo_devices SET token_active = 0 WHERE fcm_token = ?", (token,)
            )
            connection.execute(
                "UPDATE guardian_fcm_tokens SET active = 0 WHERE token = ?", (token,)
            )

    def list_events(self, child_id: str, limit: int) -> list[EventRecord]:
        with self._connection() as connection:
            rows = connection.execute(
                """
                SELECT * FROM events
                WHERE child_id = ?
                ORDER BY created_at DESC, rowid DESC
                LIMIT ?
                """,
                (child_id, limit),
            ).fetchall()
        return [self._to_event(row) for row in rows]

    def get_guardian_destinations(self, child_id: str) -> list[GuardianDestination]:
        with self._connection() as connection:
            rows = connection.execute(
                """
                SELECT guardian_id, token
                FROM guardian_fcm_tokens
                WHERE child_id = ? AND active = 1
                UNION
                SELECT links.guardian_id, guardian.fcm_token AS token
                FROM demo_guardian_links AS links
                JOIN demo_devices AS guardian ON guardian.user_id = links.guardian_id
                JOIN demo_devices AS child ON child.user_id = links.child_id
                WHERE links.child_id = ? AND links.active = 1
                    AND guardian.role = 'guardian' AND child.role = 'child'
                    AND guardian.enabled = 1 AND child.enabled = 1
                    AND guardian.token_active = 1 AND guardian.fcm_token IS NOT NULL
                ORDER BY guardian_id, token
                """,
                (child_id, child_id),
            ).fetchall()
        return [GuardianDestination(row["guardian_id"], row["token"]) for row in rows]

    def get_child_tokens(self, child_id: str) -> list[str]:
        """Current token of the child device itself, for POLICY_UPDATE only.

        Legacy guardian_fcm_tokens rows are guardian destinations, never child
        devices, so only a registered, enabled child device qualifies.
        """
        with self._connection() as connection:
            rows = connection.execute(
                "SELECT fcm_token FROM demo_devices WHERE user_id = ? AND role = 'child' "
                "AND enabled = 1 AND token_active = 1 AND fcm_token IS NOT NULL",
                (child_id,),
            ).fetchall()
        return [row["fcm_token"] for row in rows]

    def upsert_guardian_token(
        self, guardian_id: str, child_id: str, token: str, *, active: bool = True
    ) -> None:
        """Legacy internal fixture; new development devices use register_device_token."""
        with self._connection() as connection:
            connection.execute("BEGIN IMMEDIATE")
            if connection.execute(
                "SELECT 1 FROM demo_devices WHERE user_id IN (?, ?) OR fcm_token = ?",
                (guardian_id, child_id, token),
            ).fetchone():
                raise DeviceConflict("개발용 기기는 토큰 등록 API와 연결 도구를 사용하세요.")
            connection.execute(
                """
                INSERT INTO guardian_fcm_tokens (guardian_id, child_id, token, active)
                VALUES (?, ?, ?, ?)
                ON CONFLICT(guardian_id, child_id, token) DO UPDATE SET
                    active = excluded.active
                """,
                (guardian_id, child_id, token, int(active)),
            )

    def seed_demo_link(self, guardian_id: str, child_id: str) -> None:
        """Local operator action, not an HTTP pairing endpoint.

        Never silently adopt legacy identities/tokens. This is additive and does
        not migrate, rewrite, or reactivate existing legacy destinations.
        """
        if guardian_id == child_id:
            raise DeviceConflict("보호자와 자녀 ID는 달라야 합니다.")
        for user_id, role in ((guardian_id, "guardian"), (child_id, "child")):
            FcmTokenRequest(
                userId=user_id, role=role, fcmToken="validation-only", platform="Android"
            )
        now = datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")
        with self._connection() as connection:
            connection.execute("BEGIN IMMEDIATE")
            for user_id, role in ((guardian_id, "guardian"), (child_id, "child")):
                if connection.execute(
                    "SELECT 1 FROM guardian_fcm_tokens WHERE guardian_id = ? OR child_id = ?",
                    (user_id, user_id),
                ).fetchone():
                    raise DeviceConflict("기존 내부 토큰 데이터와 ID가 겹칩니다. 별도 시험 ID를 사용하세요.")
                connection.execute(
                    "INSERT INTO demo_devices (user_id, role, updated_at) VALUES (?, ?, ?) "
                    "ON CONFLICT(user_id) DO NOTHING", (user_id, role, now),
                )
                device = connection.execute(
                    "SELECT role, enabled FROM demo_devices WHERE user_id = ?", (user_id,)
                ).fetchone()
                if device["role"] != role:
                    raise DeviceConflict("기기에 이미 지정된 역할과 다릅니다.")
                if not device["enabled"]:
                    raise DeviceNotAllowed("비활성 기기입니다. 운영자가 먼저 활성화해야 합니다.")
            connection.execute(
                "INSERT INTO demo_guardian_links (guardian_id, child_id) VALUES (?, ?) "
                "ON CONFLICT(guardian_id, child_id) DO UPDATE SET active = 1",
                (guardian_id, child_id),
            )

    def unlink_demo_devices(self, guardian_id: str, child_id: str) -> None:
        with self._connection() as connection:
            connection.execute(
                "UPDATE demo_guardian_links SET active = 0 WHERE guardian_id = ? AND child_id = ?",
                (guardian_id, child_id),
            )

    def set_demo_device_enabled(self, user_id: str, enabled: bool) -> None:
        with self._connection() as connection:
            changed = connection.execute(
                "UPDATE demo_devices SET enabled = ?, "
                "token_active = CASE WHEN ? = 0 THEN 0 ELSE token_active END WHERE user_id = ?",
                (int(enabled), int(enabled), user_id),
            ).rowcount
            if not changed:
                raise DeviceNotAllowed("등록되지 않은 기기입니다.")

    def register_device_token(self, request: FcmTokenRequest) -> None:
        now = datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")
        with self._connection() as connection:
            connection.execute("BEGIN IMMEDIATE")
            device = connection.execute(
                "SELECT role, enabled FROM demo_devices WHERE user_id = ?", (request.userId,)
            ).fetchone()
            if device is None or not device["enabled"]:
                raise DeviceNotAllowed("서버에 사전 등록된 활성 기기만 사용할 수 있습니다.")
            if device["role"] != request.role:
                raise DeviceConflict("기기에 사전 지정된 역할과 다릅니다.", "ROLE_MISMATCH")
            if connection.execute(
                "SELECT 1 FROM demo_devices WHERE fcm_token = ? AND user_id != ?",
                (request.fcmToken, request.userId),
            ).fetchone() or connection.execute(
                "SELECT 1 FROM guardian_fcm_tokens WHERE token = ?", (request.fcmToken,)
            ).fetchone():
                raise DeviceConflict("다른 기기에 연결된 토큰은 등록할 수 없습니다.", "TOKEN_IN_USE")
            connection.execute(
                "UPDATE demo_devices SET fcm_token = ?, token_active = 1, updated_at = ? "
                "WHERE user_id = ?", (request.fcmToken, now, request.userId),
            )

    def demo_registration_status(self) -> dict:
        """Operator diagnostics with no token values, keys, or credentials."""
        with self._connection() as connection:
            devices = connection.execute(
                "SELECT user_id, role, platform, enabled, token_active, "
                "fcm_token IS NOT NULL AS has_token, updated_at FROM demo_devices ORDER BY user_id"
            ).fetchall()
            links = connection.execute(
                "SELECT guardian_id, child_id, active FROM demo_guardian_links "
                "ORDER BY guardian_id, child_id"
            ).fetchall()
        return {"devices": [dict(row) for row in devices], "links": [dict(row) for row in links]}

    def count_events(self) -> int:
        with self._connection() as connection:
            row = connection.execute("SELECT COUNT(*) AS count FROM events").fetchone()
        return int(row["count"])

    def get_policy(self, child_id: str) -> PolicyRecord:
        with self._connection() as connection:
            policy = connection.execute(
                "SELECT * FROM policies WHERE child_id = ?", (child_id,)
            ).fetchone()
            blocked_domains = self._policy_values(
                connection, "blocked_domains", "domain", child_id
            )
            blocked_senders = self._policy_values(
                connection, "blocked_senders", "sender", child_id
            )
            whitelist_domains = self._policy_values(
                connection, "whitelist_domains", "domain", child_id
            )

        return PolicyRecord(
            child_id=child_id,
            blocked_domains=blocked_domains,
            blocked_senders=blocked_senders,
            whitelist_domains=whitelist_domains,
            strict_mode=bool(policy["strict_mode"]) if policy else False,
            always_check_server=bool(policy["always_check_server"]) if policy else False,
            updated_at=policy["updated_at"] if policy else None,
        )

    def block_domain(self, child_id: str, domain: str) -> PolicyRecord:
        self._insert_policy_value(child_id, "blocked_domains", "domain", domain)
        return self.get_policy(child_id)

    def block_sender(self, child_id: str, sender: str) -> PolicyRecord:
        self._insert_policy_value(child_id, "blocked_senders", "sender", sender)
        return self.get_policy(child_id)

    def _insert_policy_value(
        self, child_id: str, table: str, column: str, value: str
    ) -> None:
        if (table, column) not in {
            ("blocked_domains", "domain"),
            ("blocked_senders", "sender"),
        }:
            raise ValueError("허용되지 않은 정책 저장 대상입니다.")
        now = datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")
        with self._connection() as connection:
            connection.execute(
                """
                INSERT INTO policies (child_id, strict_mode, always_check_server, updated_at)
                VALUES (?, 0, 0, ?)
                ON CONFLICT(child_id) DO UPDATE SET updated_at = excluded.updated_at
                """,
                (child_id, now),
            )
            connection.execute(
                f"""
                INSERT INTO {table} (child_id, {column}, created_at)
                VALUES (?, ?, ?)
                ON CONFLICT(child_id, {column}) DO NOTHING
                """,
                (child_id, value, now),
            )

    @staticmethod
    def _policy_values(
        connection: sqlite3.Connection, table: str, column: str, child_id: str
    ) -> list[str]:
        allowed = {
            ("blocked_domains", "domain"),
            ("blocked_senders", "sender"),
            ("whitelist_domains", "domain"),
        }
        if (table, column) not in allowed:
            raise ValueError("허용되지 않은 정책 조회 대상입니다.")
        rows = connection.execute(
            f"SELECT {column} FROM {table} WHERE child_id = ? ORDER BY {column}",
            (child_id,),
        ).fetchall()
        return [str(row[column]) for row in rows]

    @staticmethod
    def _to_event(row: sqlite3.Row) -> EventRecord:
        return EventRecord(
            event_id=row["event_id"],
            analysis_id=row["analysis_id"],
            child_id=row["child_id"],
            url=row["url"],
            sender=row["sender"],
            risk_level=row["risk_level"],
            event_type=row["event_type"],
            created_at=row["created_at"],
            status=row["status"],
            notified_guardians=row["notified_guardians"],
            fcm_status=row["fcm_status"],
            source=row["source"],
        )
