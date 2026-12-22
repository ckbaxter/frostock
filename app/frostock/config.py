"""Pfade und feste Werte. Der Datenordner kommt aus FROSTOCK_DATA_DIR (im Container: /data)."""

import os
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DATA_DIR = Path(os.environ.get("FROSTOCK_DATA_DIR", ROOT / "data"))
WEB_DIR = Path(os.environ.get("FROSTOCK_WEB_DIR", ROOT / "web"))

# Anbindung an die App „Einkaufsliste“, siehe einkaufsliste.py. Ohne beide Angaben ist sie aus.
EINKAUFSLISTE_URL = os.environ.get("EINKAUFSLISTE_URL", "").strip().rstrip("/")
EINKAUFSLISTE_TOKEN = os.environ.get("EINKAUFSLISTE_TOKEN", "").strip()
EINKAUFSLISTE_TIMEOUT_SECONDS = 3

PAIRING_TTL_SECONDS = 300
PAIRING_MAX_ATTEMPTS = 5
DEFAULT_SOON_DAYS = 30
DEFAULT_COLOR = "#6B7280"
KEEP_BACKUPS = 10
LAST_SEEN_INTERVAL_SECONDS = 300
MAX_BODY_BYTES = 64 * 1024
MAX_IMPORT_BYTES = 32 * 1024 * 1024
