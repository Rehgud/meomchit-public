"""Preflight a local Core server; --send-test explicitly enables one test alert.

Default: no API writes, DB initialization, token registration or Firebase call.
Keys/settings come from the existing server configuration, never CLI arguments.
Run on the Core host, using a dedicated demo child linked to ONE guardian.
"""
from __future__ import annotations

import argparse
from contextlib import contextmanager
from datetime import datetime, timezone
import ipaddress
import json
import os
from pathlib import Path
import sqlite3
import sys
import time
from urllib.parse import urlsplit
import uuid

import requests

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.config import Settings
from app.database import SqliteStore
from app.schemas import FcmTokenRequest


class CheckFailure(Exception):
    """Only fixed, non-sensitive messages may cross the CLI boundary."""

    def __init__(self, code: str, message: str):
        self.code = code
        super().__init__(message)


class ReadOnlyStore(SqliteStore):
    def _connect(self):
        # mode=ro fails if absent and cannot create/migrate/update a service DB.
        connection = sqlite3.connect(self.path.resolve().as_uri() + "?mode=ro", uri=True, timeout=5)
        connection.row_factory = sqlite3.Row
        connection.execute("PRAGMA query_only = ON")
        return connection


def local_base_url(value: str) -> str:
    try:
        parsed = urlsplit(value)
        address = ipaddress.ip_address(parsed.hostname or "")
        valid = (parsed.scheme in {"http", "https"} and address.is_loopback
                 and parsed.username is None and parsed.password is None
                 and not parsed.query and not parsed.fragment and parsed.path in {"", "/"}
                 and parsed.port != 0)
        if valid:
            return value.rstrip("/")
    except ValueError:
        pass
    raise CheckFailure("LOCAL_URL_REQUIRED", "Use a numeric loopback Core URL, e.g. http://127.0.0.1:8000.")


def check_credentials(settings: Settings, project_id: str, android_config: Path | None) -> None:
    if settings.firebase_credentials_path is None:
        raise CheckFailure("FIREBASE_MISSING", "Set FIREBASE_CREDENTIALS_PATH to the server service-account file.")
    try:
        from firebase_admin import credentials
        # Parses the private key locally. No initialization, token refresh or send.
        credential = credentials.Certificate(str(settings.firebase_credentials_path))
        if not project_id or credential.project_id != project_id:
            raise CheckFailure("PROJECT_MISMATCH", "Server credential project differs from the agreed project ID.")
        if android_config is not None:
            data = json.loads(android_config.read_text(encoding="utf-8"))
            if data.get("project_info", {}).get("project_id") != project_id:
                raise CheckFailure("ANDROID_PROJECT_MISMATCH", "Android config differs from the agreed project ID.")
    except CheckFailure:
        raise
    except Exception:
        # SDK errors can contain credential contents; do not echo exception text.
        raise CheckFailure("CREDENTIAL_INVALID", "Cannot parse the service account or optional Android config.") from None


def check_destination(store: ReadOnlyStore, guardian_id: str, child_id: str) -> None:
    with store._connection() as db:
        enabled = db.execute("""
            SELECT 1 FROM demo_guardian_links AS l
            JOIN demo_devices AS g ON g.user_id = l.guardian_id
            JOIN demo_devices AS c ON c.user_id = l.child_id
            WHERE l.guardian_id = ? AND l.child_id = ? AND l.active = 1
              AND g.role = 'guardian' AND c.role = 'child'
              AND g.enabled = 1 AND c.enabled = 1
              AND g.token_active = 1 AND g.fcm_token IS NOT NULL
        """, (guardian_id, child_id)).fetchone()
    if not enabled:
        raise CheckFailure("DEVICE_NOT_READY", "Seed/enable the demo link and register the guardian token via the app API.")
    targets = store.get_guardian_destinations(child_id)
    if len(targets) != 1 or targets[0].guardian_id != guardian_id:
        raise CheckFailure("TARGET_NOT_EXCLUSIVE", "Use a dedicated demo child with exactly one active guardian destination.")


def http_json(session, base_url, method, path, key=None, body=None, params=None):
    try:
        response = session.request(method, base_url + path, json=body, params=params,
                                   headers={"X-Api-Key": key} if key else {},
                                   timeout=5, allow_redirects=False)
        if response.status_code != 200:
            raise CheckFailure("HTTP_REJECTED", "Core returned a non-200 status; check address, API key and server logs.")
        data = response.json()
        if not isinstance(data, dict):
            raise ValueError()
        return data
    except CheckFailure:
        raise
    except (requests.RequestException, ValueError):
        raise CheckFailure("HTTP_UNAVAILABLE", "Core request failed or returned invalid JSON; inspect local server health.") from None


def check_http(session, base_url, settings, child_id):
    health = http_json(session, base_url, "GET", "/health")
    if health.get("service") != "core" or health.get("status") != "ok":
        raise CheckFailure("WRONG_SERVICE", "The selected endpoint is not a healthy Core server.")
    schema = http_json(session, base_url, "GET", "/openapi.json")
    paths = schema.get("paths", {})
    if (not {"get", "post"}.issubset(paths.get("/v1/events", {}))
            or "post" not in paths.get("/v1/devices/fcm-token", {})):
        raise CheckFailure("ROUTES_MISSING", "Core does not expose the event and FCM registration routes.")
    listing = http_json(session, base_url, "GET", "/v1/events", settings.app_api_key,
                        params={"childId": child_id, "limit": 1})
    if not isinstance(listing.get("events"), list):
        raise CheckFailure("LIST_INVALID", "Core event-list response does not match the contract.")


def verify_stored(store, analysis_id, event_id, child_id, risk):
    with store._connection() as db:
        rows = db.execute("""
            SELECT event_id, child_id, risk_level FROM events WHERE analysis_id = ?
        """, (analysis_id,)).fetchall()
    if len(rows) != 1 or tuple(rows[0]) != (event_id, child_id, risk):
        raise CheckFailure("DATABASE_MISMATCH", "HTTP event and selected local DB differ. No further test alert will be created.")


def send_test(session, base_url, settings, store, args, report, checkpoint):
    # A no-push WARNING first proves that this HTTP process uses our selected DB.
    # IDs are checkpointed BEFORE any writes, including timeout/ambiguous outcomes.
    report["probeAnalysisId"] = str(uuid.uuid4())
    report["analysisId"] = str(uuid.uuid4())
    checkpoint()

    def create(analysis_id, risk):
        payload = {"childId": args.child_id, "url": "https://example.test/fcm-device-check",
                   "riskLevel": risk, "analysisId": analysis_id}
        result = http_json(session, base_url, "POST", "/v1/events", settings.server_to_server_api_key,
                           body=payload)
        event_id = result.get("eventId")
        if result.get("ok") is not True or not isinstance(event_id, str) or not event_id:
            raise CheckFailure("CREATE_INVALID", "Event response lacks ok=true or a valid eventId; inspect the recorded analysisId.")
        # UUID validation prevents reflecting arbitrary upstream text into reports.
        try:
            uuid.UUID(event_id)
        except ValueError:
            raise CheckFailure("CREATE_INVALID", "Core returned an invalid eventId.") from None
        verify_stored(store, analysis_id, event_id, args.child_id, risk)
        return event_id

    report["probeEventId"] = create(report["probeAnalysisId"], "WARNING")
    checkpoint()
    check_destination(store, args.guardian_id, args.child_id)
    report["eventId"] = create(report["analysisId"], "DANGER")
    checkpoint()
    if create(report["analysisId"], "DANGER") != report["eventId"]:
        raise CheckFailure("DUPLICATE_MISMATCH", "Duplicate analysisId returned a different eventId.")
    report["idempotencyVerified"] = True
    deadline = time.monotonic() + args.wait_seconds
    while time.monotonic() < deadline:
        listing = http_json(session, base_url, "GET", "/v1/events", settings.app_api_key,
                            params={"childId": args.child_id, "limit": 100})
        event = next((e for e in listing.get("events", []) if e.get("eventId") == report["eventId"]), None)
        if event is not None:
            status = event.get("fcmStatus")
            if status in {"SENT", "PARTIAL", "FAILED", "UNKNOWN", "NOT_CONFIGURED", "NO_GUARDIAN_TOKENS", "NOT_REQUIRED"}:
                report["fcmStatus"] = status
                report["firebaseAcceptanceReported"] = status == "SENT" and event.get("notifiedGuardians") == 1
                if not report["firebaseAcceptanceReported"]:
                    raise CheckFailure("FCM_NOT_SENT", "Event persisted but FCM was not accepted for exactly one guardian. Inspect eventId/server logs; do not create a new test blindly.")
                report["status"] = "AWAITING_DEVICE_CONFIRMATION"
                return
        time.sleep(.1)
    raise CheckFailure("FCM_PENDING", "Timed out waiting for FCM. Event may still send; inspect the recorded analysisId before another run.")


def run(args, settings, session, report, checkpoint=lambda: None):
    base_url = local_base_url(args.base_url)
    try:
        for user_id, role in ((args.guardian_id, "guardian"), (args.child_id, "child")):
            FcmTokenRequest(userId=user_id, role=role, fcmToken="validation-placeholder")
    except ValueError:
        raise CheckFailure("INVALID_DEVICE_ID", "Use valid development device IDs.") from None
    store = ReadOnlyStore(settings.database_path)

    def settings_check():
        try:
            settings.validate()
        except RuntimeError:
            raise CheckFailure("SETTINGS_INVALID", "Check both distinct API keys and timeout settings; values are not printed.") from None
        if not settings.enable_demo_registration:
            raise CheckFailure("REGISTRATION_DISABLED", "Enable CORE_ENABLE_DEMO_REGISTRATION for this restricted demo.")

    checks = [
        ("settings", settings_check),
        ("firebase-local-file", lambda: check_credentials(settings, args.project_id, args.android_config)),
        ("exclusive-destination", lambda: check_destination(store, args.guardian_id, args.child_id)),
        ("core-http-app-auth", lambda: check_http(session, base_url, settings, args.child_id)),
    ]
    for name, check in checks:
        try:
            check()
            report["checks"].append({"name": name, "ok": True})
        except CheckFailure as exc:
            report["checks"].append({"name": name, "ok": False, "code": exc.code, "message": str(exc)})
        except sqlite3.Error:
            report["checks"].append({"name": name, "ok": False, "code": "DATABASE_UNAVAILABLE",
                                     "message": "Check existing DB path/schema and read permission. The tool never initializes it."})
    report["localChecksPassed"] = all(c["ok"] for c in report["checks"])
    checkpoint()
    if not report["localChecksPassed"]:
        return 2
    report["status"] = "PREFLIGHT_PASSED"
    if args.send_test:
        send_test(session, base_url, settings, store, args, report, checkpoint)
    return 0


@contextmanager
def report_output(path):
    if path is None:
        yield None
        return
    # Reserve exclusively before any HTTP write. Never overwrite an old report.
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as output:
        yield output


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8000")
    parser.add_argument("--guardian-id", required=True)
    parser.add_argument("--child-id", required=True)
    parser.add_argument("--project-id", required=True, help="Agreed Firebase project ID (not a secret)")
    parser.add_argument("--android-config", type=Path, help="Optional local google-services.json to compare project IDs")
    parser.add_argument("--send-test", action="store_true", help="Creates a WARNING probe + one DANGER; may alert the real guardian")
    parser.add_argument("--wait-seconds", type=int, choices=range(1, 31), default=15, metavar="1..30")
    parser.add_argument("--report", type=Path, help="New JSON report path; required for --send-test; never overwritten")
    args = parser.parse_args(argv)
    if args.send_test and args.report is None:
        parser.error("--send-test requires --report with a new path to preserve event IDs before sending")
    report = {"startedAt": datetime.now(timezone.utc).isoformat(),
              "mode": "send-test" if args.send_test else "preflight", "status": "BLOCKED",
              "localChecksPassed": False, "realDeviceVerified": False,
              "firebaseAcceptanceReported": False, "checks": []}
    result = 2
    try:
        with report_output(args.report) as output:
            def checkpoint():
                if output is not None:
                    output.seek(0)
                    json.dump(report, output, ensure_ascii=False, indent=2)
                    output.truncate()
                    output.flush()
                    os.fsync(output.fileno())
            try:
                checkpoint()
                try:
                    settings = Settings.from_env()
                except (ValueError, RuntimeError, OSError):
                    raise CheckFailure("SETTINGS_INVALID", "Cannot load Core configuration; check .env without sharing secrets.") from None
                with requests.Session() as session:
                    session.trust_env = False  # never send local API keys through environment proxies
                    result = run(args, settings, session, report, checkpoint)
            except CheckFailure as exc:
                report.update(status="BLOCKED", error={"code": exc.code, "message": str(exc)})
            except Exception:
                report.update(status="BLOCKED", error={"code": "CHECK_FAILED", "message": "Check could not finish; inspect configuration locally. Raw errors are suppressed to protect secrets."})
            finally:
                checkpoint()
    except OSError:
        report.update(status="BLOCKED", error={"code": "REPORT_UNAVAILABLE", "message": "Cannot create/write report; choose a new path in an existing writable directory. Never repeat an uncertain send without checking analysisId."})
        result = 2
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return result


if __name__ == "__main__":
    raise SystemExit(main())
