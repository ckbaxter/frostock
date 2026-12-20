"""Kommandozeile für den Container: `python -m frostock.cli new-code` erzeugt einen Kopplungscode."""

from __future__ import annotations

import argparse
import sys

from . import auth, config
from .db import Database


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="frostock")
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("new-code", help="Kopplungscode für ein neues Gerät erzeugen (gültig 5 Minuten)")
    args = parser.parse_args(argv)

    if args.command == "new-code":
        db = Database(config.DATA_DIR / "frostock.db")
        code = auth.create_pairing_code(db)
        print(f"Kopplungscode: {code['code']} (gültig bis {code['expiresAt']})")
        return 0
    return 1


if __name__ == "__main__":
    sys.exit(main())
