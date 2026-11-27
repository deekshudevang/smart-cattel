import pytest
import json
from pydantic import ValidationError
from app.config import Settings
from app.services import SensorService, PredictionService
from app.websocket.manager import manager as ws_manager


def test_production_fails_fast_on_default_jwt_secret():
    with pytest.raises(ValidationError, match="JWT_SECRET"):
        Settings(
            ENVIRONMENT="production",
            JWT_SECRET="default_secret_key_smart_cattle",
            ADMIN_PASSWORD="StrongPassword123!",
            CORS_ORIGINS="https://farm.example.com",
        )


def test_production_fails_fast_on_short_jwt_secret():
    with pytest.raises(ValidationError, match="JWT_SECRET"):
        Settings(
            ENVIRONMENT="production",
            JWT_SECRET="too_short",
            ADMIN_PASSWORD="StrongPassword123!",
            CORS_ORIGINS="https://farm.example.com",
        )


def test_production_fails_fast_on_default_admin_password():
    with pytest.raises(ValidationError, match="ADMIN_PASSWORD"):
        Settings(
            ENVIRONMENT="production",
            JWT_SECRET="a" * 40,
            ADMIN_PASSWORD="admin",
            CORS_ORIGINS="https://farm.example.com",
        )


def test_production_fails_fast_on_wildcard_cors():
    with pytest.raises(ValidationError, match="CORS_ORIGINS"):
        Settings(
            ENVIRONMENT="production",
            JWT_SECRET="a" * 40,
            ADMIN_PASSWORD="StrongPassword123!",
            CORS_ORIGINS="*",
        )


def test_production_accepts_hardened_configuration():
    s = Settings(
        ENVIRONMENT="production",
        JWT_SECRET="x" * 48,
        ADMIN_PASSWORD="StrongFarmPassword!99",
        CORS_ORIGINS="https://farm.example.com",
    )
    assert s.ENVIRONMENT == "production"
    assert len(s.JWT_SECRET) >= 32


def test_development_replaces_placeholder_with_ephemeral_secret():
    s = Settings(
        ENVIRONMENT="development",
        JWT_SECRET="your_super_secret_jwt_key_here",
        ADMIN_PASSWORD="admin",
    )
    assert s.JWT_SECRET != "your_super_secret_jwt_key_here"
    assert len(s.JWT_SECRET) >= 32
    assert s.ADMIN_PASSWORD != "admin"


@pytest.mark.asyncio
async def test_e2e_abnormal_temperature_emits_websocket_alert_payload():
    """
    End-to-end backend -> WebSocket regression test (mocked WebSocket transport):
    Verifies a real out-of-range temperature (41.2 C) passes through SensorService
    and emits structured abnormal_events usable by Android NotificationHelper / CattleMonitorService.
    """
    class _MockWS:
        def __init__(self):
            self.messages = []
        async def accept(self): pass
        async def send_text(self, text: str):
            self.messages.append(text)

    ws = _MockWS()
    client_id = "test_notif_e2e_client"
    await ws_manager.connect(ws, client_id=client_id)
    ws_manager.subscribe(client_id, "CATTLE-ALL")

    try:
        svc = SensorService(PredictionService())
        packet = {
            "protocol_version": 1,
            "cattle_id": "CATTLE-TEST-TEMP",
            "device_id": "SC-TEST",
            "timestamp": 1718000100,
            "temperature": 41.2,
            "temperature_valid": True,
            "heart_rate": 72,
            "heart_rate_valid": True,
            "spo2": 98,
            "spo2_valid": True,
            "source": "serial",
            "is_simulated": False,
            "checksum_valid": True,
        }
        await svc.process_reading(packet, ws_manager)

        assert len(ws.messages) >= 1
        found_temp_alert = False
        for raw_msg in ws.messages:
            env = json.loads(raw_msg)
            payload = env.get("payload", {})
            events = payload.get("abnormal_events", [])
            for ev in events:
                if ev.get("sensor_key") == "temperature" and ev.get("severity") == "CRITICAL":
                    found_temp_alert = True
        assert found_temp_alert, f"Expected CRITICAL temperature abnormal_event in WS output: {ws.messages}"
    finally:
        ws_manager.disconnect(client_id, reason="test_cleanup")
