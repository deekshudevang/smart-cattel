# Smart Cattle Architecture Audit
**Comprehensive Engineering Review Across Firmware, Backend, Database, and Android**
*Date: 2026-11-27 | Status: Rigorous Technical Audit*

---

## 1. High-Level System Architecture

```mermaid
flowchart TD
    subgraph IoT_Edge["IoT Edge Node (Arduino Mega 2560)"]
        S_MAX["MAX30102 (I2C 0x57)\nHR & SpO2"]
        S_ADXL["ADXL345 (I2C 0x53/0x1D)\n3-Axis Acceleration & Steps"]
        S_DHT["DHT11 (D42)\nTemp & Humidity"]
        S_PH["pH Sensor (Serial3 RX15/TX14)\nUART Protocol"]
        S_HX["HX711 (D44 DOUT, D46 SCK)\nLoad Cell Weight"]
        S_LDR["LDR (A2 Analog)\nAmbient Illumination"]
        S_GPS["GPS NEO-6M (Serial1 RX19/TX18)\nNMEA Geolocation"]
        EEPROM["Internal EEPROM\nStep & Calibration Persistence"]
        
        S_MAX & S_ADXL & S_DHT & S_PH & S_HX & S_LDR & S_GPS --> Mega["Arduino Mega 2560 Controller\n(Non-blocking Loop, XOR Checksum)"]
        Mega <--> EEPROM
    end

    subgraph Serial_Transport["Hardware Communication Layer"]
        Mega -->|Single-line JSON + XOR Checksum\n115200 Baud UART (D0/D1)| USBCable["USB Serial Link"]
        USBCable --> SerialOwner["SerialManager (Singleton Port Owner)\nbackend/app/serial/manager.py"]
    end

    subgraph Backend_Processing["FastAPI Backend Server (0.0.0.0:8000)"]
        SerialOwner --> TelemetryVal["TelemetryValidator\n(Partial Nullification & Schema Check)"]
        TelemetryVal --> StepAuth["AuthoritativeStepManager\n(Timezone Rollover & Anomaly Detection)"]
        StepAuth --> DB_Store[(SQLite Database\nsmart_cattle.db)]
        TelemetryVal --> FallDet["FallDetector\n(Impact & Inverted Orientation)"]
        TelemetryVal --> BaselineEng["BaselineEngine\n(Personalized Rolling Windows)"]
        TelemetryVal --> ML_Pred["PredictionService / ML Pipeline"]
        TelemetryVal --> ThreshEval["Physiological Threshold Evaluator\nbackend/app/thresholds.py"]
        ThreshEval --> AlertEng["AlertEngine (Deduplication & Cooldown)"]
        AlertEng --> SMS_Disp["SmsAlertManager (Fast2SMS / Twilio)"]
        AlertEng --> WS_Hub["WebSocket Hub\n/ws/cattle/CATTLE-ALL"]
    end

    subgraph Android_Client["Android Client Application (Jetpack Compose)"]
        WS_Hub ==> WS_Client["CattleWebSocketClient (OkHttp)"]
        WS_Client --> VM["CattleViewModel (StateFlow)"]
        VM --> RoomCache[(Room Database\nOffline Cache)]
        VM --> M3_UI["Jetpack Compose UI\n(7 Sensor Cards, Material 3)"]
        VM --> M3_Alert["Abnormal Condition M3 Dialog\n(Warning/Critical Badges & Actions)"]
        VM --> SysNotif["NotificationHelper\n(High Priority Channel + Deep Linking)"]
        Backend_Processing -->|REST APIs| RetrofitClient["Retrofit CattleApi Client"]
        RetrofitClient --> VM
    end
```

---

## 2. Layer Audit & Component Breakdown

### 2.1 Firmware Layer (`arduino/`)
- **Target Hardware:** Arduino Mega 2560 (ATmega2560 @ 16 MHz, 256 KB Flash, 8 KB SRAM, 4 KB EEPROM).
- **Compile Verification:** Verified using `arduino-cli compile --fqbn arduino:avr:mega arduino/arduino.ino`. Output: 42,412 bytes Flash (16%), 2,516 bytes RAM (30%). Exit code: 0.
- **Pin Allocations (`arduino/config.h:4-16`):**
  - Pins 0 & 1: Strictly reserved for USB Serial (ATmega16U2/CH340 comms). Compile-time `#error` assertions protect these pins from being hijacked (`arduino/config.h:22-36`).
  - Pin 42: DHT11 temperature/humidity single-wire digital input.
  - Pin A2: LDR ambient light analog reading.
  - Pins 20 (SDA) & 21 (SCL): Hardware I2C bus for MAX30102 and ADXL345.
  - Serial1 (Pins 19 RX, 18 TX): NEO-6M GPS.
  - Serial2 (Pins 17 RX, 16 TX): GSM SIM900A module.
  - Serial3 (Pins 15 RX, 14 TX): pH UART sensor interface.
  - Pin 44 (DOUT), Pin 46 (SCK): HX711 Load Cell weight digitizer.
  - Pins 30, 32, 34, 36, 38, 40: 16x2 Hitachi HD44780-compatible LCD display.
- **MAX30102 Signal Quality & Contact Logic (`arduino/arduino.ino:550-610`):**
  - The firmware samples raw Red and IR values.
  - Distinguishes "No Contact" ($IR < 50,000$) from "Valid Contact" ($IR \ge 50,000$).
  - Evaluates signal amplitude variance (`ac_component / dc_component`) to calculate quality index.
  - BPM and SpO2 are computed independently and outputted as explicit `null` on contact loss or signal instability.
- **ADXL345 Step Detection & EEPROM Wear-Leveling (`arduino/step_counter.h`):**
  - Tri-axial dynamic magnitude filtering: extracts gravity vector ($g \approx 9.806 \text{ m/s}^2$) via low-pass filter, calculates dynamic jerk.
  - Hysteresis thresholds ($1.8 \text{ m/s}^2$ trigger, $0.5 \text{ m/s}^2$ re-arm, 380 ms refractory window).
  - EEPROM wear-leveling: Saves step counts at `EEPROM_STEP_ADDR = 16` only when step count changes AND at least 10 seconds have elapsed, or on forced shutdown.
- **HX711 Weight Acquisition & Stability Detection (`arduino/hx711_reader.h`):**
  - Moving average filter ($N=8$) smooths load-cell noise.
  - Stability window: Evaluates spread across last 6 readings against `stability_threshold_kg = 0.5 kg`.
  - Emits explicit status strings: `"ok"`, `"unstable"`, `"disconnected"`, `"uncalibrated"`.

### 2.2 Serial Communication Layer (`backend/app/serial/`)
- **Single Port Owner Pattern (`backend/app/serial/manager.py:46-72`):**
  - Implements thread-safe singleton `SerialManager`.
  - Background listener thread (`_listen()`) continuously reads newline-delimited serial lines.
  - Prevents race conditions or port conflicts between FastAPI background tasks and HTTP worker requests.
- **Framing & XOR Checksum:**
  - Firmware computes 8-bit XOR checksum over every byte preceding `,"chk":X}`.
  - Backend verifies checksum (`backend/app/schemas/telemetry.py:270-310`); corrupted or truncated packets are discarded or flagged `checksum_valid: false`.
- **Automatic Port Discovery & Reconnection:**
  - Scans available COM ports for known USB VIDs/PIDs (Arduino Mega 0x2341/0x0042, CH340 0x1A86/0x7523, FTDI 0x0403, CP210x 0x10C4).
  - Handles USB disconnects with bounded exponential backoff ($1.0\text{s} \to 60\text{s}$).

### 2.3 Backend Service Layer (`backend/app/`)
- **Telemetry Validation (`backend/app/schemas/telemetry.py`):**
  - Partial-field nullification: A failure in one sensor (e.g. DHT11 returning NaN) does not invalidate the other valid sensors (e.g. MAX30102 or HX711).
  - Strictly disallows simulated data in production (`ALLOW_SIMULATION=false`, `HARDWARE_MODE=real`).
- **Authoritative Step Management (`backend/app/step_manager.py`):**
  - Manages daily step resets based on configured local timezone (`TIMEZONE=Asia/Kolkata`).
  - Protects against power outages and micro-controller reboots using firmware `boot_count` and lifetime steps reconciliation.
- **Threshold Evaluation & Alert Engine (`backend/app/thresholds.py`, `backend/app/alert_engine.py`):**
  - Centralized physiological reference ranges for bovine health.
  - Multi-tiered severity: INFO, WARNING, CRITICAL.
  - Deduplication: State-machine suppresses repeat notifications for ongoing abnormal readings until sensor recovers to normal.
- **SMS Gateway Service (`backend/app/sms_service.py`):**
  - Multi-provider support: Fast2SMS (India), Twilio (International), MSG91, and Mock.
  - Phone validation: Normalizes E.164 and 10-digit Indian numbers; rejects unconfigured placeholder strings (`+91XXXXXXXXXX`).

### 2.4 Database Layer (`backend/app/database/`)
- **Engine & Session Management:** SQLAlchemy declarative models mapped to SQLite `smart_cattle.db`.
- **Auto-Migration Utility (`backend/app/database/database.py:24-120`):**
  - `ensure_sqlite_columns()` dynamically inspects tables and adds missing columns (`phone_number`, `message`, `provider`, `event_id`, etc.) via `ALTER TABLE` without corrupting existing records.
- **Historical Tables:** `sensor_readings`, `cattle`, `predictions`, `health_assessments`, `alerts`, `sms_logs`, `cattle_weight_readings`, `cattle_step_readings`.
- **Timestamp Storage:** Enforces UTC datetimes across all tables.

### 2.5 Android Application Layer (`android/SmartCattle/`)
- **Architecture:** Jetpack Compose UI, MVVM architecture with Kotlin StateFlow, Retrofit REST client, and Room local database.
- **Dashboard UI (`MainActivity.kt`):**
  - Fixed 7-card layout (Heart Rate, SpO2, Temperature, pH, MEMS Motion & Steps, Body Weight, Light Intensity).
  - Consolidates MEMS 3-axis readings ($X, Y, Z$) into a single unified card.
  - Displays explicit freshness timestamps and connection status banners.
- **Real-Time Notification System:**
  - Material 3 Abnormal Condition Dialog displaying cow details, measured value, expected range, severity badge, and veterinary actions (`[Snooze]`, `[Dismiss]`, `[View Cow]`).
  - High-priority system notification channel (`smart_cattle_abnormal_channel`) with sound and vibration for background alerts.
  - Deep linking from notification taps directly into the affected cow's vitals screen.

---

## 3. Architecture Strengths & Identified Risks

| Area | Architectural Strength | Identified Risk / Gap | Severity |
|---|---|---|---|
| **Firmware** | Dedicated hardware serial ports for GPS, GSM, pH; compile-time pin reservation safeguards. | I2C bus lockup risk if sensor disconnects mid-transaction; MAX30102 contact loss produces noise. | P1 |
| **Serial Transport** | Single-owner thread (`SerialManager`) prevents COM port locking; XOR checksum catches corruption. | Baud rate mismatch if external config modifies 9600 vs 115200 baud. | P1 |
| **Backend API** | Async FastAPI with non-blocking WebSocket broadcast; partial field nullification preserves valid sensors. | Starlette deprecation warnings on `@app.on_event` and `TestClient(httpx)` in newer packages. | P2 |
| **Database** | Resilient column auto-migration (`ensure_sqlite_columns`); indexes on `cattle_id` and `timestamp`. | SQLite write concurrency under multiple simultaneous background tasks; lack of Alembic migration lock. | P2 |
| **Android Client** | Responsive M3 Compose UI; Room offline caching; real-time WebSocket StateFlow synchronization. | Stale sensor detection requires explicit 5-state mapping (`LIVE`, `STALE`, `INVALID`, `UNAVAILABLE`, `DISCONNECTED`). | P1 |
