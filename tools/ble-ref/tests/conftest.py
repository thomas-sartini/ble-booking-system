import json
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

VECTOR_FILE = ROOT.parents[1] / "docs" / "api" / "ble-test-vectors.json"


@pytest.fixture(scope="session")
def vectors() -> dict:
    return json.loads(VECTOR_FILE.read_text(encoding="utf-8"))
