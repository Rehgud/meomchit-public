from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
import sqlite3

from app.database import SqliteStore
from app.schemas import EventRequest


def test_guardian_token_can_link_to_multiple_children_independently(tmp_path):
    store = SqliteStore(tmp_path / "tokens.db")
    store.initialize()
    store.upsert_guardian_token("guardian", "child-1", "shared-token")
    store.upsert_guardian_token("guardian", "child-2", "shared-token")
    store.upsert_guardian_token("guardian", "child-2", "shared-token")
    assert [d.token for d in store.get_guardian_destinations("child-1")] == ["shared-token"]
    assert [d.token for d in store.get_guardian_destinations("child-2")] == ["shared-token"]
    store.upsert_guardian_token("guardian", "child-2", "shared-token", active=False)
    assert store.get_guardian_destinations("child-2") == []
    assert len(store.get_guardian_destinations("child-1")) == 1


def test_legacy_token_migration_preserves_data_and_is_repeatable(tmp_path):
    path = tmp_path / "legacy.db"
    with sqlite3.connect(path) as connection:
        connection.execute(
            """
            CREATE TABLE guardian_fcm_tokens (
                guardian_id TEXT NOT NULL,
                child_id TEXT NOT NULL,
                token TEXT NOT NULL UNIQUE,
                active INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1)),
                PRIMARY KEY (guardian_id, child_id, token)
            )
            """
        )
        connection.executemany(
            "INSERT INTO guardian_fcm_tokens VALUES (?, ?, ?, ?)",
            [("guardian-a", "child-a", "token-a", 1),
             ("guardian-b", "child-b", "token-b", 0)],
        )
    store = SqliteStore(path)
    store.initialize()
    store.block_domain("child-a", "demo.example")
    event, _ = store.create_or_get_event(EventRequest(
        childId="child-a", url="https://demo.example", riskLevel="WARNING", analysisId="old-event"
    ))
    store.initialize()
    with sqlite3.connect(path) as connection:
        rows = connection.execute("SELECT * FROM guardian_fcm_tokens ORDER BY guardian_id").fetchall()
    assert rows == [("guardian-a", "child-a", "token-a", 1),
                    ("guardian-b", "child-b", "token-b", 0)]
    store.upsert_guardian_token("guardian-a", "child-c", "token-a")
    assert len(store.get_guardian_destinations("child-a")) == 1
    assert len(store.get_guardian_destinations("child-c")) == 1
    assert store.get_guardian_destinations("child-b") == []
    assert store.list_events("child-a", 20)[0].event_id == event.event_id
    assert store.get_policy("child-a").blocked_domains == ["demo.example"]


def test_legacy_events_migrate_to_nullable_urls_and_keep_existing_rows(tmp_path):
    path = tmp_path / "legacy-events.db"
    with sqlite3.connect(path) as connection:
        connection.execute("""
            CREATE TABLE events (
                event_id TEXT PRIMARY KEY, analysis_id TEXT NOT NULL UNIQUE,
                child_id TEXT NOT NULL, url TEXT NOT NULL, sender TEXT,
                risk_level TEXT NOT NULL, created_at TEXT NOT NULL, status TEXT NOT NULL,
                notified_guardians INTEGER NOT NULL DEFAULT 0, fcm_status TEXT NOT NULL
            )
        """)
        connection.execute("""
            INSERT INTO events VALUES ('legacy-event', 'legacy-analysis', 'child',
            'https://legacy.example', NULL, 'WARNING', '2026-01-01T00:00:00Z',
            'OPEN', 0, 'NOT_REQUIRED')
        """)
    store = SqliteStore(path)
    store.initialize()
    events = store.list_events("child", 20)
    assert events[0].url == "https://legacy.example"
    assert events[0].event_type == "URL_RISK"
    message, _ = store.create_or_get_event(EventRequest(
        childId="child", riskLevel="DANGER", analysisId="message-analysis",
        eventType="MESSAGE_SMISHING",
    ))
    assert message.url is None


def test_events_without_source_column_gain_it_and_keep_rows(tmp_path):
    # 10/15~10/24 배포 서버의 표(event_type 있음·url NULL 허용·source 없음). 열만 붙이고 행은 그대로다.
    path = tmp_path / "before-qr.db"
    with sqlite3.connect(path) as connection:
        connection.execute("""
            CREATE TABLE events (
                event_id TEXT PRIMARY KEY, analysis_id TEXT NOT NULL UNIQUE,
                child_id TEXT NOT NULL, url TEXT, sender TEXT,
                risk_level TEXT NOT NULL CHECK (risk_level IN ('WARNING', 'DANGER')),
                event_type TEXT NOT NULL DEFAULT 'URL_RISK'
                    CHECK (event_type IN ('URL_RISK', 'MESSAGE_SMISHING')),
                created_at TEXT NOT NULL, status TEXT NOT NULL,
                notified_guardians INTEGER NOT NULL DEFAULT 0, fcm_status TEXT NOT NULL
            )
        """)
        connection.execute("""
            INSERT INTO events VALUES ('old-event', 'old-analysis', 'child', NULL, '010', 'DANGER',
            'MESSAGE_SMISHING', '2026-10-20T00:00:00Z', 'OPEN', 1, 'SENT')
        """)
    store = SqliteStore(path)
    store.initialize()
    store.initialize()
    qr, _ = store.create_or_get_event(EventRequest(
        childId="child", url="https://qr.example", riskLevel="WARNING", analysisId="qr", source="QR",
    ))
    old = next(e for e in store.list_events("child", 20) if e.event_id == "old-event")
    assert (old.source, old.fcm_status, old.event_type) == (None, "SENT", "MESSAGE_SMISHING")
    assert (qr.source, qr.fcm_status) == ("QR", "PENDING")


def test_concurrent_initialize_migrates_legacy_events_once(tmp_path):
    rebuilds = []

    class TracedStore(SqliteStore):
        def _connect(self):
            connection = super()._connect()
            connection.set_trace_callback(
                lambda sql: rebuilds.append(sql) if "CREATE TABLE events_migrating" in sql else None
            )
            return connection

    # 서버1 프로세스 여럿이 같은 옛 DB 를 동시에 열어도 표 교체는 한 번이어야 한다. 스키마를
    # 쓰기 트랜잭션 밖에서 읽으면 늦게 온 쪽이 이미 바뀐 표를 다시 만들며 event_type 을 덮는다.
    # 경합은 타이밍에 달려 있어 여러 번 돌린다.
    for trial in range(4):
        rebuilds.clear()
        path = tmp_path / f"legacy-concurrent-{trial}.db"
        with sqlite3.connect(path) as connection:
            # 옛 서버1도 WAL 로 만들었다. 저널 모드 전환이 아니라 표 교체 경합만 본다.
            connection.execute("PRAGMA journal_mode = WAL")
            connection.execute("""
                CREATE TABLE events (
                    event_id TEXT PRIMARY KEY, analysis_id TEXT NOT NULL UNIQUE,
                    child_id TEXT NOT NULL, url TEXT NOT NULL, sender TEXT,
                    risk_level TEXT NOT NULL, created_at TEXT NOT NULL, status TEXT NOT NULL,
                    notified_guardians INTEGER NOT NULL DEFAULT 0, fcm_status TEXT NOT NULL
                )
            """)
            connection.execute("""
                INSERT INTO events VALUES ('legacy-event', 'legacy-analysis', 'child',
                'https://legacy.example', NULL, 'WARNING', '2026-01-01T00:00:00Z',
                'OPEN', 0, 'NOT_REQUIRED')
            """)
        with ThreadPoolExecutor(max_workers=8) as executor:
            list(executor.map(lambda _: TracedStore(path).initialize(), range(8)))
        assert len(rebuilds) == 1
        events = SqliteStore(path).list_events("child", 20)
        assert [(event.event_id, event.event_type) for event in events] == [("legacy-event", "URL_RISK")]


def test_only_one_concurrent_worker_can_claim_a_pending_event(tmp_path):
    store = SqliteStore(tmp_path / "claim.db")
    store.initialize()
    event, _ = store.create_or_get_event(EventRequest(
        childId="child", url="https://demo.example", riskLevel="DANGER", analysisId="claim-once"
    ))
    with ThreadPoolExecutor(max_workers=8) as executor:
        claims = list(executor.map(lambda _: store.claim_next_notification(), range(20)))
    winners = [item for item in claims if item is not None]
    assert len(winners) == 1
    assert winners[0].event_id == event.event_id
    assert winners[0].fcm_status == "SENDING"
