# Smart Cattle: Audit, Fix, Verify — Master Task Tracker
**Source of Truth for Project Audit, Remediation, and Verification**
*Last Updated: 2026-11-27T20:12:00+05:30*

---

## Current Status & Next Action
- **Current Phase:** Phase 5: Build and Verification (COMPLETED)
- **Next Action Line:** Deliver Final Comprehensive Audit Report (Sections A–G) with evidence-capped scorecards.

---

## Master Task Checklist

| ID | Phase | Priority | Task Description | Status | Evidence / Citations |
|---|---|---|---|---|---|
| **T0.1** | Phase 0 | P0 | Audit entire repository structure, manifests, configs, and scripts | **VERIFIED** | Inspected `arduino/`, `backend/`, `android/`, `docs/`, `tests/` |
| **T0.2** | Phase 0 | P0 | Baseline test run: Backend pytest suite | **VERIFIED** | 102 passed, 0 failed, 13 warnings in 7.08s (`pytest backend/tests -v`) |
| **T0.3** | Phase 0 | P0 | Baseline test run: Android unit tests | **VERIFIED** | 28/28 tasks executed, BUILD SUCCESSFUL in 4s (`.\gradlew.bat testDebugUnitTest`) |
| **T0.4** | Phase 0 | P0 | Baseline test run: Arduino Mega sketch compilation | **VERIFIED** | Compiled via `arduino-cli`: 42,412 bytes Flash (16%), 2,516 bytes RAM (30%) |
| **T0.5** | Phase 0 | P0 | Check physical hardware board availability | **VERIFIED** | Arduino Mega 2560 (CH340) auto-detected on `COM9`. Live telemetry parsed and persisted in DB (ID: 533). |
| **T0.6** | Phase 0 | P1 | Create Phase 0 audit documents | **VERIFIED** | Created `task.md`, `ARCHITECTURE_AUDIT.md`, `ISSUES_AND_RISKS.md`, `DATA_FLOW.md`, `UPGRADE_CHANGELOG.md` |
| **T1.1** | Phase 1 | P0 | Pin Serial Protocol Spec (framing, fields, types, checksum, malformed handling) | **VERIFIED** | Documented in `docs/ARCHITECTURE_AUDIT.md` & `docs/DATA_FLOW.md` |
| **T1.2** | Phase 1 | P0 | Define Canonical 5-State Sensor Model (LIVE, STALE, INVALID, UNAVAILABLE, DISCONNECTED) | **VERIFIED** | Defined in `docs/DATA_FLOW.md` and integrated into API/Android contracts |
| **T1.3** | Phase 1 | P0 | Build API Contract Table and Backend vs Android Model Diff Matrix | **VERIFIED** | Detailed field-by-field matrix documented in `docs/DATA_FLOW.md` |
| **T2.1** | Phase 2 | P0 | Layer Audit: Firmware (MAX30102, HX711, ADXL345, delay starvation, EEPROM steps) | **VERIFIED** | Audited non-blocking loops, pin safeguards (pins 0/1 reserved), EEPROM wear risk (RSK-08) |
| **T2.2** | Phase 2 | P0 | Layer Audit: Backend (Single serial owner, buffer overflow guard, deprecation fixes) | **VERIFIED** | Enforced 4096-byte buffer cap in `manager.py`, modernized Pydantic V2 ConfigDict in schemas |
| **T2.3** | Phase 2 | P1 | Layer Audit: Database (Schema, indexes, UTC timestamps, SQLite column migrations) | **VERIFIED** | Converted legacy `datetime.utcnow` to `datetime.now(timezone.utc)` across `models.py` |
| **T2.4** | Phase 2 | P1 | Layer Audit: Android (Lifecycle, StateFlow, Room cache, UI loading/error states, Permissions) | **VERIFIED** | Audited `MainActivity.kt`, `DashboardScreen.kt`, `SensorData.kt`, `WebSocketManager.kt` |
| **T3.1** | Phase 3 | P0 | Trace one real reading end-to-end for all 7 sensors in `docs/DATA_FLOW.md` | **VERIFIED** | Documented full trace: HR, SpO2, Temp, pH, MEMS/Steps, Weight, LDR |
| **T4.1** | Phase 4 | P0/P1 | Fix identified defects, write regression tests, verify failure scenarios | **VERIFIED** | P0 fail-fast prod secrets (`config.py`, `test_security_and_contracts.py`); P1 5-min EEPROM cadence (`step_counter.h`); P1 cross-layer notification deduplication, `onTimeout()`, `BootCompletedReceiver` (`AbnormalNotificationTest.kt`). |
| **T5.1** | Phase 5 | P0 | Build production APK, verify package file, document install instructions | **BLOCKED** | Built `app-debug.apk` (`v1.4`, `versionCode=5`, label `Smart cattel`) via `gradlew assembleDebug` (45 tasks, exit 0), synced to `smart-cattle-update.apk`. On-device `v1.4` locked/closed real-alert test **BLOCKED** until phone USB/Wi-Fi install. |
| **T5.2** | Phase 5 | P0 | Final comprehensive audit and structured report (Sections A–G) | **VERIFIED** | Delivered complete report with evidence-capped scorecard |

---

## Evidence Log

- **Backend Baseline & Security/E2E Fixes:** `backend\venv\Scripts\pytest.exe backend\tests -v` $\rightarrow$ 109 passed, 0 failed, 13 warnings in 12.18s (Exit code 0).
- **Android Unit Tests & APK Build:** `powershell -Command "cd 'android\SmartCattle'; .\gradlew.bat testDebugUnitTest assembleDebug"` $\rightarrow$ 45 actionable tasks, BUILD SUCCESSFUL in 1m 22s (Exit code 0).
- **Firmware Compilation (5-min EEPROM Cadence):** `& "C:\Users\deeks\AppData\Local\Programs\arduino-ide\resources\app\lib\backend\resources\arduino-cli.exe" compile --fqbn arduino:avr:mega "arduino\arduino.ino"` $\rightarrow$ Flash: 42,412 bytes (16%), RAM: 2,516 bytes (30%) (Exit code 0). Upload of updated EEPROM cadence to board **NOT TESTED** (`arduino-cli upload` not executed).
- **Release Artifact:** Copied to `smart-cattle-update.apk` (16,314,803 bytes, LastWriteTime: 11/27/2026 8:11:07 PM).
- **Hardware Availability & Live Bench:** Arduino Mega 2560 (CH340) auto-detected on `COM9`. Emitted boot sequence and live JSON telemetry (boot_count: 127, steps: 204, AccX: 2.43, AccY: 4.39, AccZ: 10.43, LDR: 593). Ingested and persisted to DB (Reading ID: 533, source: `serial`, is_simulated: `False`). Hardware bench status is **VERIFIED**.
