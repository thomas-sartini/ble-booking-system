import json

import pytest

from bleref import testkeys as tk
from bleref.cli import ATTACKS, main
from bleref.protocol import TYP_TICKET, TYP_UPDATE, jws_verify

BACKEND = {tk.TEST_KID: tk.key("backend").public_key()}


def test_mint_ticket(capsys):
    assert main(["mint-ticket", "--bid", "1234", "--rid", "3", "--tid", "7", "--iat", "1795697700", "--bend", "1795701600", "--json"]) == 0
    out = json.loads(capsys.readouterr().out)
    _, claims = jws_verify(out["ticket"], TYP_TICKET, BACKEND)
    assert claims == out["claims"]
    assert claims["exp"] == min(1795697700 + 1800, 1795701600 - 600)


def test_mint_update(capsys):
    assert main(["mint-update", "--tid", "7", "--ack", "4", "--iat", "1795698000"]) == 0
    _, claims = jws_verify(capsys.readouterr().out.strip(), TYP_UPDATE, BACKEND)
    assert claims == {"tid": 7, "iat": 1795698000, "ack": 4}


def test_mint_with_pem_key(tmp_path, capsys):
    from bleref.crypto import private_key_pem

    pem = tmp_path / "k.pem"
    pem.write_text(private_key_pem(tk.key("backend")))
    assert main(["mint-update", "--key", str(pem), "--tid", "7"]) == 0
    jws_verify(capsys.readouterr().out.strip(), TYP_UPDATE, BACKEND)


@pytest.mark.parametrize("attack", sorted(ATTACKS))
def test_attack_structure_only(attack):
    assert main(["attack", attack]) == 2


def test_ble_modules_import():
    import bleref.ble_client  # noqa: F401
    import bleref.fake_terminal  # noqa: F401
