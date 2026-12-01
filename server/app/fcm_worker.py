"""SQLite-backed notification worker for local Core servers.

The file lock is held for the entire worker lifetime, including a slow send. Only
the lock owner recovers interrupted SENDING rows; another process must not mistake
an active sender for a crashed one. Pending rows survive restarts automatically.
"""
from __future__ import annotations

import errno
import logging
from pathlib import Path
import threading

try:  # POSIX (macOS/Linux)
    import fcntl
except ModuleNotFoundError:  # Windows
    fcntl = None
    import msvcrt

from app.database import EventRecord, SqliteStore
from app.notifications import FcmSender, NotificationResult

logger = logging.getLogger(__name__)


def _try_lock(lock_file) -> None:
    """Acquire the worker lock without blocking."""
    if fcntl is not None:
        fcntl.flock(lock_file.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        return

    lock_file.seek(0, 2)
    if lock_file.tell() == 0:
        lock_file.write(b"\0")
        lock_file.flush()
    lock_file.seek(0)
    try:
        msvcrt.locking(lock_file.fileno(), msvcrt.LK_NBLCK, 1)
    except OSError as exc:
        # The Windows CRT reports lock contention as EACCES. Other errors
        # must reach the worker's error log rather than silently retry forever.
        if exc.errno != errno.EACCES:
            raise
        raise BlockingIOError(exc.errno, exc.strerror) from exc


def _unlock(lock_file) -> None:
    if fcntl is not None:
        fcntl.flock(lock_file.fileno(), fcntl.LOCK_UN)
        return

    lock_file.seek(0)
    msvcrt.locking(lock_file.fileno(), msvcrt.LK_UNLCK, 1)


class FcmWorker:
    def __init__(
        self, store: SqliteStore, sender: FcmSender, *, poll_interval: float = 0.1
    ) -> None:
        if poll_interval <= 0:
            raise ValueError("poll_interval must be positive")
        self.store = store
        self.sender = sender
        self.poll_interval = poll_interval
        self.lock_path = Path(str(store.path.resolve()) + ".fcm-worker.lock")
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None

    def start(self) -> None:
        if self._thread is not None and self._thread.is_alive():
            return
        self._stop.clear()
        self._thread = threading.Thread(
            target=self._run, name="meomchit-fcm-worker", daemon=True
        )
        self._thread.start()

    def stop(self, timeout: float = 5.0) -> None:
        self._stop.set()
        if self._thread is not None:
            self._thread.join(timeout=timeout)
            if self._thread.is_alive():
                # Keep ownership until the in-flight sender really exits. Releasing
                # here would let another worker mark its live SENDING row UNKNOWN.
                logger.warning("FCM worker is still finishing an in-flight send.")

    def _run(self) -> None:
        try:
            self.lock_path.parent.mkdir(parents=True, exist_ok=True)
            with self.lock_path.open("a+b") as lock_file:
                while not self._stop.is_set():
                    try:
                        _try_lock(lock_file)
                    except BlockingIOError:
                        self._stop.wait(self.poll_interval)
                        continue
                    try:
                        while not self._stop.is_set():
                            try:
                                self.store.mark_interrupted_notifications_unknown()
                                break
                            except Exception:
                                logger.exception("FCM recovery failed; retaining ownership and retrying.")
                                self._stop.wait(self.poll_interval)
                        if not self._stop.is_set():
                            self._process_pending()
                    finally:
                        _unlock(lock_file)
                    break
        except Exception:
            logger.exception("FCM worker stopped; stored events remain available.")

    def _process_pending(self) -> None:
        while not self._stop.is_set():
            try:
                event = self.store.claim_next_notification()
                if event is None:
                    self._stop.wait(self.poll_interval)
                    continue
                self._send_claimed(event)
            except Exception:
                # A transient database error must not kill queue processing. A
                # claimed event is never put back into PENDING after an attempt.
                logger.exception("FCM worker processing failed; will check the queue again.")
                self._stop.wait(self.poll_interval)

    def _send_claimed(self, event: EventRecord) -> None:
        try:
            destinations = self.store.get_guardian_destinations(event.child_id)
            result = (
                self.sender.send_danger(event, destinations)
                if destinations
                else NotificationResult(0, "NO_GUARDIAN_TOKENS")
            )
        except Exception as exc:
            logger.warning("FCM send failed event_id=%s error_type=%s; event remains saved.",
                           event.event_id, type(exc).__name__)
            result = NotificationResult(0, "FAILED")

        # Persist retries never repeat the external send. Keep the process lock
        # while retrying, so another worker cannot recover this live attempt.
        while True:
            try:
                if result.invalid_tokens:
                    self.store.update_fcm_result(
                        event.event_id, result.notified_guardians, result.status,
                        invalid_tokens=result.invalid_tokens,
                    )
                else:
                    self.store.update_fcm_result(
                        event.event_id, result.notified_guardians, result.status
                    )
                return
            except Exception:
                logger.exception("Could not persist FCM result; delivery will not be repeated.")
                if self._stop.wait(self.poll_interval):
                    return
