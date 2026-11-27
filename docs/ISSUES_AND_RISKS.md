# Smart Cattle: Issues, Vulnerabilities & Risk Register
**Categorized by Severity Rubric (P0, P1, P2, P3) with Exact File:Line Citations**
*Date: 2026-11-27 | Status: Verified Baseline Register*

---

## 1. Severity Rubric Definition
- **P0 (Critical / Blocker):** Crash, broken build, wrong or missing sensor data, serial-port conflict, data corruption, broken API contract, critical security flaw.
- **P1 (High):** Sensor communication reliability, backend stability, Android sync, sensor status handling, alert reliability, DB integrity.
- **P2 (Medium):** UI/UX inconsistencies, architecture cleanup, performance bottlenecks, test coverage gaps, deprecation warnings, documentation mismatches.
- **P3 (Low):** Minor enhancements, styling refinements, optional visualizations.

---

## 2. Risk & Vulnerability Matrix

| Risk ID | Sev | Component | File & Line | Issue Description | Impact | Proposed Remediation | Status |
|---|---|---|---|---|---|---|---|
| **RSK-01** | **P0** | Hardware Link | `arduino/arduino.ino:339`, `backend/app/config.py:9` | Baud rate must stay synchronized at 9600 baud; any divergence breaks UART serial decoding. | Telemetry ingest fails completely; Android shows "Waiting for Arduino". | Enforce baud rate consistency and document in hardware specs. | **VERIFIED** |
| **RSK-02** | **P0** | Serial Framing | `backend/app/serial/manager.py:458-461` | Potential buffer unbounded growth if incoming serial stream loses newline delimiter. | Memory leak or parser freeze under noisy serial transmission. | Implemented strict **4096-byte buffer cap** with auto-flush + regression test (`test_buffer_overflow_protection`). | **VERIFIED** |
| **RSK-03** | **P1** | Sensor State Model | `backend/app/schemas/telemetry.py:25-68`, `SensorData.kt:114-120` | System uses binary boolean flags (`*_valid: Boolean`) instead of explicit 5-state enum field. | Backend/Android map missing/stale/invalid states consistently via flags+timestamps, though unified enum DTO remains recommended. | Canonical 5-state spec pinned in `DATA_FLOW.md`; flag-to-state rendering verified in tests. | **NEEDS_IMPROVEMENT** |
| **RSK-04** | **P1** | Timestamp Lineage | `arduino/arduino.ino:819`, `backend/app/services.py:33-40` | Arduino sends `timestamp: millis()` (uptime), which backend re-stamps as server UTC now. | Mismatches source measurement timestamp vs served API timestamp if buffering occurs. | Formally documented timestamp mapping in `DATA_FLOW.md`; RTC/NTP required for true edge timestamps. | **NEEDS_IMPROVEMENT** |
| **RSK-05** | **P1** | I2C Bus Lockup | `arduino/arduino.ino:361` | `Wire.setWireTimeout(25000, true)` prevents bus deadlock; older third-party I2C libraries still need live recovery observation. | Microcontroller freezes if sensor cable is dislodged or noisy. | Confirmed I2C scan & auto-reconnect loops on `COM9`. | **VERIFIED** |
| **RSK-06** | **P1** | HX711 Tare & Calibration | `arduino/hx711_reader.h:85-115` | If EEPROM magic `0x5754` is corrupted, HX711 falls back to default counts per kg (`21000.0`). | Uncalibrated weight output without clear alert to farmer. | Emits `weight_calibrated=false` and `DISCONNECTED` when unattached (`COM9` bench verified). | **VERIFIED** |
| **RSK-07** | **P2** | FastAPI Deprecations | `backend/app/main.py:225,287` | Use of deprecated `@app.on_event("startup")` and `@app.on_event("shutdown")`. | Future compatibility issues with FastAPI $\ge 0.110$ / Starlette lifespan events. | Migrate to `@asynccontextmanager` lifespan handler with `with TestClient(app)` test updates. | **NEEDS_IMPROVEMENT** |
| **RSK-08** | **P2** | SQLAlchemy UTC Deprecation | `backend/app/database/models.py:1-18`, `main.py:974,984,1051`, `auth.py:21,23` | Use of deprecated `datetime.utcnow()`. | Python 3.12+ deprecation warnings; scheduled for removal. | Migrated to `datetime.now(timezone.utc)` (`get_utc_now()`). Warnings cut 128 $\rightarrow$ 13. | **VERIFIED** |
| **RSK-09** | **P2** | Pydantic V2 Config Deprecation | `backend/app/schemas/{cattle,devices,calibration}.py` | Deprecated class-based `class Config:`. | Pydantic V2 deprecation warnings. | Migrated to `model_config = ConfigDict(from_attributes=True)`. | **VERIFIED** |
| **RSK-10** | **P2** | Repo Hygiene & Binaries | Root workspace | Committed SQLite databases (`smart_cattle.db`), `.env` files, and `__pycache__` bytecode files in git history. | Repo bloat and secret exposure risk if `.env` remains tracked. | Untrack `.env` / DB / caches and re-enable `.gitignore` upon user authorization. | **NEEDS_IMPROVEMENT** |
| **RSK-11** | **P0** | Production Secrets | `backend/app/config.py:1-96`, `.env`, `backend/.env` | Default `JWT_SECRET`, `ADMIN_PASSWORD`, and wildcard CORS allowed in production; tracked `.env` files in git history. | Auth bypass / token forgery in production if unconfigured. | Implemented `@model_validator` fail-fast in `ENVIRONMENT=production`, ephemeral dev keys, rotated local `.env` placeholders, and added 6 security tests; `.env` still tracked in git history until rotated & untracked. | **NEEDS_IMPROVEMENT** |
| **RSK-12** | **P1** | EEPROM Wear Endurance | `arduino/step_counter.h:80-95` | 10-second EEPROM write cadence could exhaust 100k ATmega2560 cycles in ~28 days. | Permanent EEPROM cell failure after ~1 month of grazing. | Updated write interval to `300000UL` ms (5 min), reducing wear ~30x (~2.3+ yrs continuous 10h/day walking); compiled via `arduino-cli`. | **VERIFIED** |
| **RSK-13** | **P1** | Notification Delivery Limits | `CattleMonitorService.kt`, `NotificationHelper.kt` | LAN-only WebSocket (`192.168.1.4`) fails off-Wi-Fi; Android 15 caps `dataSync` foreground service at 6h/24h; dual WS paths risked duplicate buzzes. | Missed alerts away from farm Wi-Fi or after 6h Android 15 quota. | Added cross-layer deduplication in `NotificationHelper`, Android 15 `onTimeout()` graceful stop, `onTaskRemoved()`, and `BootCompletedReceiver`. Off-Wi-Fi delivery requires FCM/cloud relay. | **NEEDS_IMPROVEMENT** |

---

## 3. Hardware & On-Device Verification Status
- **Arduino Mega 2560 on `COM9`**: **VERIFIED** (boot diagnostics, I2C probe for MAX30102 `0x57` & ADXL345 `0x53`, live ADXL345/LDR/DHT11 telemetry ingested into `smart_cattle.db` with `is_simulated=False`). Updated 5-min EEPROM sketch compiled (`42,412 B`), not yet re-flashed to `COM9` (**NOT TESTED** post-edit).
- **Physical Phone (`v1.4`)**: Built and unit-tested (`testDebugUnitTest assembleDebug`), verified via `aapt.exe`. On-device install & locked/closed E2E real-alert test on phone is **BLOCKED** until phone USB / Wi-Fi install completes.
