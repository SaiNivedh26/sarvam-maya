"""No test reads or changes the owner's own voice settings."""
import pytest


@pytest.fixture(autouse=True)
def own_settings_untouched(monkeypatch, tmp_path):
    import delivery
    import rhythm
    monkeypatch.setattr(rhythm, "STORE", tmp_path / "rhythm.json")
    monkeypatch.setattr(delivery, "SPEEDS", tmp_path / "speeds.json")
    monkeypatch.setattr(delivery, "speeds", {})
