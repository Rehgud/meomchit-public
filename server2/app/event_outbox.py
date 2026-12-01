"""SQLite delivery outbox, with leased claims and restart-safe retries."""
from __future__ import annotations

import argparse
import json
import logging
import os
import sqlite3
import threading
import time
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import Callable
from uuid import uuid4

from dotenv import load_dotenv

from app.event_reporter import DeliveryResult, deliver_event

logger = logging.getLogger(__name__)
SERVER_DIR = Path(__file__).resolve().parents[1]


@dataclass(frozen=True)
class Claim:
    analysis_id: str
    payload: dict
    attempts: int
    token: str


class EventOutbox:
    def __init__(self, path: str | Path):
        self.path = Path(path)

    @classmethod
    def from_env(cls) -> "EventOutbox":
        path = Path(os.getenv("ANALYSIS_OUTBOX_PATH", "./data/analysis-outbox.db"))
        return cls(path if path.is_absolute() else SERVER_DIR / path)

    @contextmanager
    def connect(self):
        connection = sqlite3.connect(self.path, timeout=5)
        connection.row_factory = sqlite3.Row
        try:
            with connection:
                yield connection
        finally:
            connection.close()

    def initialize(self) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        with self.connect() as db:
            db.execute("PRAGMA journal_mode=WAL")
            db.executescript("""
                CREATE TABLE IF NOT EXISTS event_outbox (
                    analysis_id TEXT PRIMARY KEY,
                    payload TEXT NOT NULL,
                    state TEXT NOT NULL CHECK (state IN
                        ('pending', 'processing', 'delivered', 'failed')),
                    attempts INTEGER NOT NULL DEFAULT 0,
                    next_attempt_at REAL NOT NULL,
                    lease_until REAL,
                    lease_token TEXT,
                    created_at REAL NOT NULL,
                    updated_at REAL NOT NULL,
                    last_error TEXT,
                    event_id TEXT
                );
                CREATE INDEX IF NOT EXISTS outbox_due
                    ON event_outbox(state, next_attempt_at);
            """)

    def enqueue(self, payload: dict) -> None:
        analysis_id = payload["analysisId"]
        encoded = json.dumps(payload, ensure_ascii=False, sort_keys=True)
        now = time.time()
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            existing = db.execute(
                "SELECT payload FROM event_outbox WHERE analysis_id = ?", (analysis_id,)
            ).fetchone()
            if existing:
                if existing["payload"] != encoded:
                    raise ValueError("Outbox analysisId payload conflict")
                return
            db.execute("""INSERT INTO event_outbox
                (analysis_id, payload, state, next_attempt_at, created_at, updated_at)
                VALUES (?, ?, 'pending', ?, ?, ?)""",
                (analysis_id, encoded, now, now, now))

    def claim(self, *, now: float | None = None, lease_seconds: float = 30) -> Claim | None:
        now = time.time() if now is None else now
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute("""SELECT * FROM event_outbox
                WHERE (state = 'pending' AND next_attempt_at <= ?)
                   OR (state = 'processing' AND lease_until <= ?)
                ORDER BY created_at, analysis_id LIMIT 1""", (now, now)).fetchone()
            if row is None:
                return None
            token = str(uuid4())
            db.execute("""UPDATE event_outbox SET state = 'processing', attempts = attempts + 1,
                lease_token = ?, lease_until = ?, updated_at = ? WHERE analysis_id = ?""",
                (token, now + lease_seconds, now, row["analysis_id"]))
            return Claim(row["analysis_id"], json.loads(row["payload"]), row["attempts"] + 1, token)

    def finish(self, claim: Claim, result: DeliveryResult, *, now: float | None = None) -> bool:
        now = time.time() if now is None else now
        state = "delivered" if result.delivered else ("pending" if result.retryable else "failed")
        delay = min(300, 2 ** min(claim.attempts - 1, 9)) if result.retryable else 0
        with self.connect() as db:
            changed = db.execute("""UPDATE event_outbox SET state = ?, next_attempt_at = ?,
                lease_token = NULL, lease_until = NULL, last_error = ?, event_id = ?, updated_at = ?
                WHERE analysis_id = ? AND state = 'processing' AND lease_token = ?""",
                (state, now + delay, result.error, result.event_id, now, claim.analysis_id, claim.token))
            return changed.rowcount == 1

    def process_one(self, deliver: Callable = deliver_event, *, now: float | None = None) -> bool:
        claim = self.claim(now=now)
        if claim is None:
            return False
        try:
            result = deliver(claim.payload)
        except Exception:
            # Preserve unexpected delivery failures for explicit inspection/replay.
            logger.error("Event delivery failed unexpectedly; outbox retained")
            result = DeliveryResult(False, error="DELIVERY_EXCEPTION")
        self.finish(claim, result, now=now)
        if not result.delivered:
            logger.warning("Outbox delivery %s: %s", "retry scheduled" if result.retryable else "failed", result.error)
        return True

    def status(self) -> list[dict]:
        with self.connect() as db:
            rows = db.execute("""SELECT analysis_id, state, attempts, last_error, event_id,
                next_attempt_at FROM event_outbox ORDER BY created_at DESC""").fetchall()
            return [dict(row) for row in rows]

    def replay(self, analysis_id: str) -> bool:
        now = time.time()
        with self.connect() as db:
            updated = db.execute("""UPDATE event_outbox SET state = 'pending',
                next_attempt_at = ?, updated_at = ?, last_error = NULL
                WHERE analysis_id = ? AND state = 'failed'""", (now, now, analysis_id))
            return updated.rowcount == 1


class OutboxWorker:
    def __init__(self, outbox: EventOutbox, deliver: Callable = deliver_event):
        self.outbox = outbox
        self.deliver = deliver
        self.stop_event = threading.Event()
        self.thread = threading.Thread(target=self.run, name="analysis-event-outbox", daemon=True)

    def start(self) -> None:
        self.thread.start()

    def stop(self) -> None:
        self.stop_event.set()
        self.thread.join(timeout=10)
        if self.thread.is_alive():
            logger.warning("Outbox worker still stopping; unfinished lease will recover on restart")

    def run(self) -> None:
        while not self.stop_event.is_set():
            try:
                processed = self.outbox.process_one(self.deliver)
            except sqlite3.Error:
                logger.error("Outbox database operation failed; retrying later")
                processed = False
            if not processed:
                self.stop_event.wait(0.5)


def main() -> None:
    load_dotenv(SERVER_DIR / ".env")
    parser = argparse.ArgumentParser(description="Inspect delivery metadata, or replay one failed event")
    parser.add_argument("command", choices=("status", "replay"))
    parser.add_argument("--analysis-id")
    args = parser.parse_args()
    outbox = EventOutbox.from_env()
    if not outbox.path.is_file():
        parser.error("Outbox database does not exist; start the analysis server first")
    if args.command == "status":
        print(json.dumps(outbox.status(), ensure_ascii=False, indent=2))
    elif not args.analysis_id:
        parser.error("replay requires --analysis-id")
    elif not outbox.replay(args.analysis_id):
        parser.error("No failed event matched the analysisId")
    else:
        print("Failed event requeued with its original analysisId and payload")


if __name__ == "__main__":
    main()
