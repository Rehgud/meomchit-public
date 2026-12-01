"""Manage isolated development device identities/links; never accepts or prints tokens.

Run from any working directory. --database is mandatory to avoid changing the
normal service DB by accident. The target may be the explicitly chosen demo DB.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import sqlite3
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.database import DeviceConflict, DeviceNotAllowed, SqliteStore


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--database", type=Path, required=True, help="Explicit development SQLite path")
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("link", "unlink"):
        command = commands.add_parser(name)
        command.add_argument("--guardian-id", required=True)
        command.add_argument("--child-id", required=True)
    for name in ("enable-device", "disable-device"):
        commands.add_parser(name).add_argument("--user-id", required=True)
    commands.add_parser("status")
    args = parser.parse_args(argv)
    store = SqliteStore(args.database.expanduser().resolve())
    if args.command != "link" and not store.path.is_file():
        parser.error("The explicit database does not exist; use link to initialize a demo DB.")
    try:
        store.initialize()
        if args.command == "link":
            store.seed_demo_link(args.guardian_id, args.child_id)
        elif args.command == "unlink":
            store.unlink_demo_devices(args.guardian_id, args.child_id)
        elif args.command in {"enable-device", "disable-device"}:
            store.set_demo_device_enabled(args.user_id, args.command == "enable-device")
        print(json.dumps(store.demo_registration_status(), ensure_ascii=False, indent=2))
    except (DeviceConflict, DeviceNotAllowed) as exc:
        parser.exit(2, f"{exc}\n")
    except ValueError:
        parser.exit(2, "Invalid device ID: use 1-256 printable ASCII characters without whitespace.\n")
    except sqlite3.Error:
        parser.exit(2, "Database operation failed. Check the selected path, schema and write permission.\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
