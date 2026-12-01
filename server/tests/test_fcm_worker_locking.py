"""Exercise Windows error handling on every host; real locks use native tests."""
from __future__ import annotations

import builtins
import errno
import importlib.util
import os
from types import SimpleNamespace
from unittest.mock import Mock

import pytest

from app import fcm_worker


@pytest.fixture
def windows_locks(monkeypatch):
    backend = SimpleNamespace(LK_NBLCK=2, LK_UNLCK=0, locking=Mock())
    monkeypatch.setattr(fcm_worker, "fcntl", None)
    monkeypatch.setattr(fcm_worker, "msvcrt", backend, raising=False)
    return backend


def test_module_imports_windows_backend_when_fcntl_is_unavailable(monkeypatch):
    backend = SimpleNamespace(LK_NBLCK=2, LK_UNLCK=0, locking=Mock())
    original_import = builtins.__import__

    def import_on_windows(name, *args, **kwargs):
        if name == "fcntl":
            raise ModuleNotFoundError("fcntl unavailable", name="fcntl")
        if name == "msvcrt":
            return backend
        return original_import(name, *args, **kwargs)

    spec = importlib.util.spec_from_file_location("windows_worker_test", fcm_worker.__file__)
    module = importlib.util.module_from_spec(spec)
    with monkeypatch.context() as importing:
        importing.setattr(builtins, "__import__", import_on_windows)
        spec.loader.exec_module(module)
    assert module.fcntl is None
    assert module.msvcrt is backend


@pytest.mark.parametrize("initial", [b"", b"existing-lock-file"])
def test_windows_acquire_and_release_use_same_byte_without_truncating(
    tmp_path, windows_locks, initial
):
    lock_path = tmp_path / "worker.lock"
    lock_path.write_bytes(initial)
    offsets = []
    windows_locks.locking.side_effect = lambda fd, mode, size: offsets.append(
        (mode, size, os.lseek(fd, 0, os.SEEK_CUR))
    )
    with lock_path.open("a+b") as handle:
        fcm_worker._try_lock(handle)
        handle.seek(0, 2)
        fcm_worker._unlock(handle)
    assert offsets == [(windows_locks.LK_NBLCK, 1, 0), (windows_locks.LK_UNLCK, 1, 0)]
    assert lock_path.read_bytes() == (initial or b"\0")


def test_windows_conflicting_lock_is_retryable_with_original_cause(tmp_path, windows_locks):
    failure = OSError(errno.EACCES, "synthetic lock conflict")
    windows_locks.locking.side_effect = failure
    with (tmp_path / "worker.lock").open("a+b") as handle:
        with pytest.raises(BlockingIOError) as caught:
            fcm_worker._try_lock(handle)
    assert caught.value.errno == errno.EACCES
    assert caught.value.__cause__ is failure


@pytest.mark.parametrize("error_number", [errno.EBADF, errno.EINVAL, errno.EIO])
def test_windows_other_lock_errors_propagate_unchanged(tmp_path, windows_locks, error_number):
    failure = OSError(error_number, "synthetic non-contention failure")
    windows_locks.locking.side_effect = failure
    with (tmp_path / "worker.lock").open("a+b") as handle:
        with pytest.raises(OSError) as caught:
            fcm_worker._try_lock(handle)
    assert caught.value is failure
    assert not isinstance(caught.value, BlockingIOError)


def test_windows_worker_retries_contention_before_processing(tmp_path, windows_locks):
    store = Mock(path=tmp_path / "core.db")
    worker = fcm_worker.FcmWorker(store, Mock(), poll_interval=0.001)
    worker._process_pending = Mock()
    windows_locks.locking.side_effect = [OSError(errno.EACCES, "synthetic conflict"), None, None]

    worker._run()

    store.mark_interrupted_notifications_unknown.assert_called_once_with()
    worker._process_pending.assert_called_once_with()
    assert [call.args[1] for call in windows_locks.locking.call_args_list] == [
        windows_locks.LK_NBLCK, windows_locks.LK_NBLCK, windows_locks.LK_UNLCK
    ]


def test_windows_worker_logs_non_contention_error_without_processing_or_retrying(
    tmp_path, monkeypatch, windows_locks, caplog
):
    failure = OSError(errno.EBADF, "synthetic invalid descriptor")
    windows_locks.locking.side_effect = failure
    store = Mock(path=tmp_path / "core.db")
    worker = fcm_worker.FcmWorker(store, Mock())
    # Bound the old buggy retry loop so this regression test never hangs.
    wait = Mock(side_effect=lambda timeout: worker._stop.set())
    monkeypatch.setattr(worker._stop, "wait", wait)
    worker._process_pending = Mock()

    worker._run()

    wait.assert_not_called()
    windows_locks.locking.assert_called_once()
    store.mark_interrupted_notifications_unknown.assert_not_called()
    worker._process_pending.assert_not_called()
    errors = [record for record in caplog.records if record.name == fcm_worker.__name__]
    assert len(errors) == 1
    assert "FCM worker stopped" in errors[0].message
    assert errors[0].exc_info[1] is failure
