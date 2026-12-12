"""Fixtures compartidas de pytest para Clinerya Antifraud."""

from __future__ import annotations

import pytest

from app.config import Settings

TEST_CURRENT_TOKEN = "local-unit-test-current-token-k1"
TEST_PREVIOUS_TOKEN = "local-unit-test-previous-token-k1"


@pytest.fixture()
def base_settings() -> Settings:
    """Configuración base de pruebas con token vigente y token previo de rotación."""
    return Settings(
        service_token=TEST_CURRENT_TOKEN,
        service_token_previous=TEST_PREVIOUS_TOKEN,
        policy_version="v1.0.0",
        log_level="INFO",
    )
