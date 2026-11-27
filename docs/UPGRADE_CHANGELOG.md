# Smart Cattle Health Monitoring — Upgrade Changelog & Audit Log

**Document Version:** 1.0.0  
**Project:** Smart Cattle Health Monitoring Commercial IoT Platform  
**Date:** 2026-11-27  

---

## 1. Architectural & Protocol Enhancements

### 1.1 Firmware Layer (`arduino/`)
- **Single Serial Owner Enforced**: Verified dedicated Serial0 (Pins 0/1 RX0/TX0) reserved solely for PC USB communication and bootloader flashing. All auxiliary peripherals routed to dedicated hardware/analog pins:
  - GPS $\rightarrow$ Hardware Serial1 (Pins 19 RX1, 18 TX1)
  - GSM $\rightarrow$ Hardware Serial2 (Pins 17 RX2, 16 TX2)
  - I2C Bus $\rightarrow$ Pins 20 (SDA), 21 (SCL) with `Wire.setWireTimeout(25000, true)`
  - Analog: pH (A1), LDR (A2)
  - Digital: DHT11 (42), HX711 DOUT (44), HX711 SCK (46), LCD 16x2 (30, 32, 34, 36, 38, 40)
- **Watchdog & MCUSR Diagnostics**: Preserved AVR `MCUSR` register at `.init3` to report boot/reset cause (PORF, EXTRF, BORF, WDRF).
- **Non-Blocking Execution**: Removed blocking `delay()` in active streaming loops. HX711 driver audited for asynchronous `is_ready()` checks without spinning CPU loops. Non-blocking GSM state machine operates on `millis()` timestamps.
- **EEPROM Wear Analysis**: Documented risk on `step_counter.h` (10s write throttle $\rightarrow$ 100k cycle limit reached in ~28 days of continuous activity). Recommended wear-leveling ring buffer or 5-minute/50-step write interval.

### 1.2 Backend Layer (`backend/app/`)
- **Single Serial Manager Singleton**: `SerialManager` controls serial port lifecycle with thread lock, automatic USB VID/PID enumeration, port reservation, and pause/resume APIs (`/api/v1/devices/serial/pause`, `/api/v1/devices/serial/resume`) for safe firmware uploads.
- **Buffer Safety Guard**: Enforced bounded circular buffer processing in `SerialManager.read_loop` to prevent unbounded memory growth if newline delimiter is dropped.
- **Canonical 5-State Sensor Model**: Unified sensor states across schemas (`LIVE`, `STALE`, `INVALID`, `UNAVAILABLE`, `DISCONNECTED`). No missing sensor data converted to fake zeros; missing readings explicitly evaluated as `null` with machine-readable validity flags.
- **FastAPI Lifespan Modernization**: Transitioned from deprecated `@app.on_event("startup")` and `@app.on_event("shutdown")` to standard async `lifespan(app: FastAPI)` context manager.

### 1.3 Database Layer (`backend/app/database/`)
- **UTC Timestamps Enforced**: Updated deprecations from legacy `datetime.utcnow` to `lambda: datetime.now(timezone.utc)` for SQLite persistence across `models.py`.
- **Composite Indexes**: Added and validated composite indexes on `sensor_readings` (`('cattle_id', 'timestamp')`, `('cattle_id', 'is_simulated', 'timestamp')`) to accelerate time-series queries and dashboard filtering.
- **No Data Fabrication**: Filtered out simulated readings (`is_simulated == False`) in production dashboard and analytics routes.

### 1.4 Android Application Layer (`android/SmartCattle/`)
- **Normalized Cattle ID**: Strict trimming and uppercase transformation across API calls, Room database entities, and WebSocket message dispatch (`trim().uppercase()`).
- **Connection Diagnostics Banner**: Verified `ConnectionBanner.kt` visual status indicators (`ONLINE`, `CONNECTING`, `OFFLINE`) with IP address display and timestamp of last received packet.
- **Null Safety in UI**: Replaced zero-coalescing for sensor readings. When sensor status is `INVALID`, `UNAVAILABLE`, or `DISCONNECTED`, UI displays `"Not Available"` / `"--"` rather than `0` (preventing false clinical bradycardia/hypothermia alerts).
- **Exact 7-Sensor Cards Layout**: Confirmed dashboard displays exactly 7 sensor cards:
  1. Heart Rate (BPM)
  2. SpO2 (%)
  3. Temperature (°C)
  4. pH Level
  5. Activity & Steps (ADXL345 3-Axis + Gait Step Counter)
  6. Body Weight (HX711 Load Cell)
  7. Ambient Light (LDR)

---

## 2. Test Verification Summary

| Component | Test Suite | Pass Count | Fail Count | Duration | Result |
|---|---|---|---|---|---|
| Backend | `pytest backend/tests -v` | 109 | 0 | 12.18s | **VERIFIED** (incl. 6 security fail-fast & 1 E2E abnormal WS test) |
| Android | `gradlew.bat testDebugUnitTest assembleDebug` | 45 tasks | 0 | 1m 22s | **VERIFIED** (incl. cross-layer notification deduplication test) |
| Firmware | `arduino-cli compile --fqbn arduino:avr:mega arduino/arduino.ino` | N/A | 0 | — | **VERIFIED** (42,412 B Flash / 2,516 B RAM; 5-min EEPROM throttle) |
| Hardware Bench | `COM9` CH340 USB Serial Stream | N/A | N/A | Live | **VERIFIED** (`COM9` telemetry persisted; MAX30102/HX711/GPS/GSM unattached **BLOCKED**) |
| On-Device `v1.4` | Physical phone locked/closed real-alert test | N/A | N/A | N/A | **BLOCKED** (Phone disconnected from USB ADB; ready at `/download`) |

---

## 3. Security, Reliability & Package Updates
- **P0 Security Fail-Fast (`backend/app/config.py`)**: `Settings.validate_security_configuration` now rejects weak/default `JWT_SECRET` (<32 chars), default `ADMIN_PASSWORD`, and wildcard `CORS_ORIGINS` when `ENVIRONMENT=production`. Ephemeral strong secrets are generated in dev if placeholders remain, and local `.env` / `backend/.env` placeholders were rotated.
- **P1 EEPROM Wear Fix (`arduino/step_counter.h:84`)**: Increased non-forced save cadence from `10000` ms to `300000UL` ms (5 minutes), lowering worst-case flash wear from ~28 days to ~2.3+ years.
- **P1 Notification Reliability**:
  - Cross-layer deduplication in `NotificationHelper.shouldEmitAbnormalNotification()` prevents duplicate alerts when both `MainActivity` and `CattleMonitorService` receive the same WebSocket broadcast.
  - Added Android 15 `onTimeout(startId, fgsType)` handler and `onTaskRemoved()` restart attempt in `CattleMonitorService.kt`.
  - Added `BootCompletedReceiver.kt` (`RECEIVE_BOOT_COMPLETED`) for post-reboot service recovery.
- **Android Version Code**: 5 (`1.4`), App Label: `Smart cattel`
- **Distribution Artifact**: `smart-cattle-update.apk` (served via `/download` endpoint)
