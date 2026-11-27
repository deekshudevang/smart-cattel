# Smart Cattle End-to-End Data Flow Specification
**Contract-First Sensor Traceability & Canonical 5-State Model**
*Date: 2026-11-27 | Status: Verified Technical Contract*

---

## 1. Canonical Sensor State Model

To eliminate ambiguity across Firmware $\rightarrow$ Serial $\rightarrow$ Backend $\rightarrow$ Database $\rightarrow$ WebSocket/REST $\rightarrow$ Android, every sensor reading carries an explicit state from this canonical set:

| Canonical State | Definition & Trigger Condition | UI Presentation (Android) | Alert Eligibility |
|---|---|---|---|
| **LIVE** | Valid measurement received within freshness window ($\le 15\text{s}$). | Actual numeric value + unit; normal or warning badge | Eligible for abnormal threshold evaluation |
| **STALE** | Valid measurement, but older than freshness window ($> 15\text{s}$ since last packet). | Muted value + visible "STALE" indicator / last updated timestamp | Ineligible for new alerts; existing alerts persist |
| **INVALID** | Packet arrived with sensor flag false, physical out-of-bounds, or parity/quality fail. | Display `"Invalid"` or `"--"`; status badge `"Error"` | Never triggers abnormal physiological alerts; flags hardware error |
| **UNAVAILABLE** | Sensor field was `null`, omitted, or no packet has been received since boot. | Display `"Not Available"`; placeholder dash | Ineligible (never treated as 0) |
| **DISCONNECTED** | Hardware bus link lost (I2C NACK, UART timeout, or USB cable disconnected). | Display `"Disconnected"`; red hardware banner | Triggers system/device offline warning; suppresses sensor alerts |

*Note: System connectivity (Android $\leftrightarrow$ Backend $\leftrightarrow$ Arduino) is tracked independently from per-sensor health.*

---

## 2. Sensor-by-Sensor End-to-End Traceability Matrix

### 2.1 Heart Rate (MAX30102)
- **Origin & Hardware Bus:** MAX30102 Optical Sensor via I2C Bus Address `0x57` (Pins 20 SDA, 21 SCL).
- **Firmware Processing (`arduino/arduino.ino:550-610`):**
  - Samples IR & Red channels ($Fs = 400\text{ Hz}$, $N=4$ sample averaging).
  - Evaluates finger/hide contact threshold: $IR \ge 50,000$.
  - AC/DC ratio and peak-to-peak interval detection calculate BPM and signal quality ($0.0 \to 1.0$).
  - If hide contact is lost or signal is noisy: emits `heart_rate: null`, `heart_rate_valid: false`, `max_state: "NO_FINGER"`.
- **Serial Transmission:**
  `"heart_rate": 72, "heart_rate_valid": true, "bpm_quality": 0.92, "max_state": "PULSE_DETECTED"`
- **Backend Validation (`backend/app/schemas/telemetry.py:165-175`):**
  - Range check: $30.0 \le \text{BPM} \le 220.0$. If outside range, nullifies value and sets `heart_rate_valid: false`.
- **Database Storage:** `sensor_readings.heart_rate` (Float), `sensor_readings.heart_rate_valid` (Boolean).
- **Threshold & Alert Path (`backend/app/thresholds.py:25`):**
  - Reference range: $48 \le \text{BPM} \le 84$.
  - Bradycardia: $< 48\text{ BPM}$ (Warning), $< 40\text{ BPM}$ (Critical).
  - Tachycardia: $> 84\text{ BPM}$ (Warning), $> 110\text{ BPM}$ (Critical).
- **API Response:** `ApiLatestResponse.heart_rate: Int?`, `heart_rate_valid: Boolean`.
- **Android Display (`MainActivity.kt`):**
  - Sensor Card: Shows `"72 BPM"`. If null: displays `"Not Available"`.

---

### 2.2 Blood Oxygen Saturation - SpO2 (MAX30102)
- **Origin & Hardware Bus:** MAX30102 Optical Sensor via I2C Bus `0x57`.
- **Firmware Processing:**
  - Evaluates ratio of normalized AC to DC components: $R = \frac{(AC_{red}/DC_{red})}{(AC_{ir}/DC_{ir})}$.
  - Computes $\text{SpO2} = 110 - 25 \times R$.
  - Validates physiologically plausible range: $50\% \le \text{SpO2} \le 100\%$.
  - If contact lost: emits `spo2: null`, `spo2_valid: false`.
- **Serial Transmission:**
  `"spo2": 98, "spo2_valid": true, "spo2_quality": 0.95`
- **Backend Validation:** Validates $50 \le \text{SpO2} \le 100$. Nullifies if out-of-range.
- **Database Storage:** `sensor_readings.spo2` (Float), `sensor_readings.spo2_valid` (Boolean).
- **Threshold & Alert Path:**
  - Normal range: $95\% \le \text{SpO2} \le 100\%$.
  - Mild Hypoxemia: $90\% \le \text{SpO2} < 95\%$ (Warning).
  - Severe Hypoxemia: $< 90\%$ (Critical). Triggers M3 dialog and SMS alert.
- **Android Display:** Card displays `"98%"`.

---

### 2.3 Body & Ambient Temperature (DHT11)
- **Origin & Hardware Bus:** DHT11 Single-wire digital communication on Pin 42 (`arduino/config.h:6`).
- **Firmware Processing (`arduino/arduino.ino:488-510`):**
  - Reads temperature and relative humidity every 2,000 ms.
  - If `isnan(temp)`: sets `dht_valid = false`, emits `temperature: null`, `humidity: null`.
- **Serial Transmission:**
  `"temperature": 38.6, "temperature_valid": true, "humidity": 65.0, "humidity_valid": true`
- **Backend Validation:** Validates $30.0^\circ\text{C} \le T \le 45.0^\circ\text{C}$.
- **Database Storage:** `sensor_readings.temperature` (Float), `temperature_valid` (Boolean).
- **Threshold & Alert Path:**
  - Bovine physiological normal: $38.0^\circ\text{C} \le T \le 39.3^\circ\text{C}$.
  - Pyrexia / Fever: $> 39.3^\circ\text{C}$ (Warning), $> 40.5^\circ\text{C}$ (Critical).
  - Hypothermia: $< 38.0^\circ\text{C}$ (Warning), $< 37.0^\circ\text{C}$ (Critical).
- **Android Display:** Card displays `"38.6°C"`.

---

### 2.4 Rumen / Milk pH Sensor
- **Origin & Hardware Bus:** Analog signal via high-impedance probe or UART on Serial3 (Pins 15 RX, 14 TX).
- **Firmware Processing (`arduino/arduino.ino:520-545`):**
  - Reads voltage, applies calibration slope/intercept: $\text{pH} = \text{slope} \times V + \text{offset}$.
  - Emits `ph: 6.80, ph_valid: true`. If disconnected: emits `ph: null, ph_valid: false`.
- **Backend Validation:** Validates $0.0 \le \text{pH} \le 14.0$.
- **Database Storage:** `sensor_readings.ph` (Float), `sensor_readings.ph_valid` (Boolean).
- **Threshold & Alert Path:**
  - Reference range: $6.2 \le \text{pH} \le 7.2$.
  - Subacute Rumen Acidosis (SARA): $< 6.2$ (Warning), $< 5.5$ (Critical).
  - Alkalosis: $> 7.2$ (Warning), $> 7.8$ (Critical).
- **Android Display:** Card displays `"6.80"`.

---

### 2.5 3-Axis Accelerometer & Fall Detection (ADXL345)
- **Origin & Hardware Bus:** ADXL345 3-axis MEMS sensor on I2C Bus (`0x53` or `0x1D`).
- **Firmware Processing (`arduino/arduino.ino:464-486`):**
  - Reads acceleration vectors: $A_x, A_y, A_z$ in $\text{m/s}^2$ at 25 Hz.
  - Emits `acceleration_x, acceleration_y, acceleration_z, accelerometer_valid`.
- **Backend Fall Detection Pipeline (`backend/app/fall_detection.py`):**
  - Detects free-fall shock ($< 0.5g$) followed by violent impact ($> 2.5g$) and horizontal orientation.
  - Flags `fall_detected: true`, sets MEMS status to `"abnormal"`.
- **Android Display:** Unified MEMS card displays $X, Y, Z$ vectors. On fall: displays red warning badge and triggers alert dialog.

---

### 2.6 Step Counting (ADXL345 + EEPROM)
- **Origin & Firmware Algorithm (`arduino/step_counter.h`):**
  - Dynamic jerk thresholding with refractory window ($380\text{ ms}$).
  - Tracks `step_count_today` and wear-leveled `step_count_lifetime` in EEPROM.
- **Backend Step Manager (`backend/app/step_manager.py`):**
  - Authoritative daily rollover at midnight in configured timezone (`TIMEZONE=Asia/Kolkata`).
  - Reconciles boot counters and lifetime step accumulation across restarts.
- **Database Storage:** `cattle_step_readings` and `activity` tables.
- **Android Display:** Activity card displays today's steps and total lifetime steps.

---

### 2.7 Body Weight (HX711 + Load Cell)
- **Origin & Hardware Bus:** HX711 24-bit ADC on Pins 44 (DOUT) and 46 (SCK).
- **Firmware Processing (`arduino/hx711_reader.h`):**
  - Non-blocking `is_ready()` check. Moving average filter ($N=8$).
  - Stability detection: checks variance across 6 readings against $0.5\text{ kg}$ threshold.
  - Emits `body_weight_kg`, `weight_raw`, `weight_stable`, `weight_valid`, `weight_sensor_status`.
- **Database Storage:** `cattle_weight_readings` table and updates `cattle.weight`.
- **Android Display:** Weight card displays `"450.5 kg"` with stability indicator.

---

### 2.8 Ambient Light Intensity (LDR)
- **Origin & Hardware Bus:** Analog photo-resistor on Pin A2 (`arduino/config.h:5`).
- **Firmware Processing:** Reads 10-bit ADC ($0 \to 1023$). Emits `ldr: value, ldr_valid: true`.
- **Database Storage:** `sensor_readings.ldr` (Integer).
- **Android Display:** Illumination card displays `"650 Lux / Raw"`.

---

## 3. API Contract Diff: Backend Schemas vs Android Kotlin Models

| Field | Backend Telemetry / Latest Type | Android `ApiLatestResponse` Type | Nullable? | Mismatch / Mapping Status |
|---|---|---|---|---|
| `cattle_id` | `str` | `String` | No | **MATCH** |
| `timestamp` | `int` (epoch/millis) or `datetime` | `String` | No | **MATCH** (Android parses ISO & Epoch via `formatAlertDateTime`) |
| `heart_rate` | `Optional[float]` | `Int?` | Yes | **MATCH** (Handled via safe integer conversion) |
| `spo2` | `Optional[float]` | `Int?` | Yes | **MATCH** |
| `temperature` | `Optional[float]` | `Float?` | Yes | **MATCH** |
| `ph` | `Optional[float]` | `Float?` | Yes | **MATCH** |
| `ldr` | `Optional[float]` / `int` | `Int?` | Yes | **MATCH** |
| `acceleration_x` | `Optional[float]` | `Float?` | Yes | **MATCH** |
| `acceleration_y` | `Optional[float]` | `Float?` | Yes | **MATCH** |
| `acceleration_z` | `Optional[float]` | `Float?` | Yes | **MATCH** |
| `body_weight_kg` | `Optional[float]` | `Float?` | Yes | **MATCH** |
| `weight_stable` | `Optional[bool]` | `Boolean` | No (default `false`) | **MATCH** |
| `step_count_today` | `Optional[int]` | `Int?` | Yes | **MATCH** |
| `step_count_lifetime`| `Optional[int]` | `Int?` | Yes | **MATCH** |
| `fall_detected` | `Optional[bool]` | `Boolean` | No (default `false`) | **MATCH** |
| `heart_rate_valid` | `Optional[bool]` | `Boolean` | No (default `false`) | **MATCH** |
| `spo2_valid` | `Optional[bool]` | `Boolean` | No (default `false`) | **MATCH** |
| `temperature_valid` | `Optional[bool]` | `Boolean` | No (default `false`) | **MATCH** |
| `device_connected` | `Optional[bool]` | `Boolean` | No (default `true`) | **MATCH** |

---

## 4. Complete API Contract Table (All Endpoints)

| Method(s) | Path | Request / Query | Response Schema / Status | Validation / Errors | DB Interaction | Android Consumer Class |
|---|---|---|---|---|---|---|
| `GET` | `/health` | None | `{"status":"ok","environment","database"}` (200) | None | None | Connectivity check |
| `GET` | `/api/health` | None | `{"status":"ok","models_loaded"}` (200) | Rate limit `10/min` (429) | None | Health check |
| `GET` | `/download`, `/app.apk` | None | Binary APK (`smart-cattle-update.apk`) | `404` if missing | None | Mobile browser / installer |
| `POST` | `/token` | `OAuth2PasswordRequestForm` | `{"access_token","token_type"}` (200) | `401` invalid credentials | None | Auth (Admin) |
| `GET` | `/api/diagnostics/hardware` | None | Serial state, port, device, packet counts, `serial_busy` | None | None | `MainActivity.kt` (`CattleViewModel`) |
| `GET` | `/api/arduino/status` | None | Serial connection & packet stats | None | None | `MainActivity.kt` (`CattleViewModel`) |
| `GET/POST` | `/api/serial/pause`, `/api/serial/release` | None | `{"status":"paused",...}` | Thread lock | None | Firmware uploader helper |
| `GET/POST` | `/api/serial/resume`, `/api/arduino/reconnect` | None | `{"status":"resumed",...}` | Thread lock | None | Firmware uploader helper |
| `GET` | `/api/serial/status` | None | `SerialManager.get_status()` | None | None | Diagnostics |
| `POST` | `/api/serial/port` | `port: str` | Port override status | Port validation | None | Diagnostics |
| `POST` | `/api/sensor/data` | `TelemetryPacket` JSON | Ingest result (200) | `403` if simulated in prod; `422` invalid schema | Writes `SensorReading`, `Prediction`, `Alert`, `Cattle` | Hardware bridge / API ingest |
| `GET` | `/api/cattle`, `/api/v1/cattle` | None | `List[Cattle]` (200) | Soft-delete filtered (`deleted == False`) | Reads `Cattle` | `MainActivity.kt` / `CattleApi.kt` |
| `GET` | `/api/cows`, `/api/v1/cows` | None | `List[CowProfileDTO]` with latest vitals (200) | Excludes `is_simulated=True` | Reads `Cattle`, `SensorReading`, `Alert`, `MilkProduction`, `FeedConsumption`, `Activity` | `CattleApi.getCattle()` / `MainActivity.kt` |
| `GET` | `/api/cows/{cattle_id}` | Path `cattle_id` | `CowProfileDTO` (200) | `404` if missing/deleted | Reads `Cattle`, `SensorReading` | `CattleApi.getCowById()` |
| `POST` | `/api/cows` | `CowCreate` JSON | Created cow (201) | `400` duplicate ID | Inserts `Cattle` | `MainActivity.kt` (`AddCowDialog`) |
| `PUT` | `/api/cows/{cattle_id}` | `CowUpdate` JSON | Updated cow (200) | `404` if not found | Updates `Cattle` | `MainActivity.kt` (`EditCowDialog`) |
| `DELETE` | `/api/cows/{cattle_id}` | Path `cattle_id` | 204 No Content | `404` if not found | Soft-deletes `Cattle` (`deleted=True`) | `CattleApi.deleteCow()` |
| `GET` | `/api/cattle/{cattle_id}/latest` | Path `cattle_id` | `ApiLatestResponse` (200) | `404` if no readings or deleted | Reads latest `SensorReading`, `Prediction` | `CattleApi.getLatest()` |
| `GET` | `/api/cattle/{cattle_id}/history` | Path `cattle_id`, `limit` | `List[ApiHistoryResponse]` (200) | `limit` clamped | Reads `SensorReading`, `Prediction` | `CattleApi.getHistory()` |
| `GET` | `/api/thresholds` | None | `CATTLE_THRESHOLDS` dict (200) | Domain-reviewable bounds | None | Alert UI / Config sync |
| `GET` | `/api/alerts` | Optional filters | `List[Alert]` (200) | Excludes deleted cows | Reads `Alert`, `Cattle` | `CattleApi.getAlerts()` / `AlertsTab` |
| `POST` | `/api/alerts` | Alert JSON | Created alert (201) | `422` validation | Inserts `Alert` | Manual alert tool |
| `PUT` | `/api/alerts/{alert_id}/read` | Path `alert_id` | `{"status":"ok"}` (200) | `404` if missing | Updates `Alert.acknowledged_at` | `MainActivity.kt` |
| `PUT` | `/api/alerts/{alert_id}/resolve` | Path `alert_id` | `{"status":"ok"}` (200) | `404` if missing | Updates `Alert.resolved_at` | `MainActivity.kt` |
| `GET` | `/api/sms/config` | None | Phone config status (masked secrets) | Phone E.164 check | None | SMS diagnostics |
| `GET` | `/api/sms/logs` | `limit` | `List[SmsLog]` | None | Reads `SmsLog` | SMS audit log |
| `POST` | `/api/sms/test` | None | SMS dispatch result | Validates phone placeholder | Inserts `SmsLog` | SMS tester |
| `GET` | `/api/dashboard/summary` | None | `DashboardSummaryResponse` (200) | Excludes deleted cows | Aggregates `Cattle`, `Alert` | `CattleApi.getDashboardSummary()` |
| `POST/GET` | `/api/milk`, `/api/milk/{cattle_id}` | `MilkProductionCreate` | Milk records (200) | Pydantic float check | `MilkProduction` | `CattleApi.getMilkProduction()` |
| `POST/GET` | `/api/feed`, `/api/feed/{cattle_id}` | `FeedConsumptionCreate` | Feed records (200) | Pydantic float check | `FeedConsumption` | `CattleApi.getFeedConsumption()` |
| `POST/GET` | `/api/activity`, `/api/activity/{cattle_id}` | `ActivityCreate` | Activity records (200) | Pydantic int check | `Activity` | `CattleApi.getActivity()` |
| `GET` | `/api/history/comparison` | Query `cattle_id` | Comparative metrics (200) | Reads DB only | `SensorReading` | History tab |
| `GET` | `/api/v1/cattle/{cattle_id}/steps/*` | `latest`, `history`, `statistics` | `StepReading` / `StepStatistics` | `404` if cow deleted | `CattleStepReading` | `CattleApi.getLatestSteps()` |
| `GET/POST` | `/api/v1/cattle/{cattle_id}/weight/*`, `/api/v1/sensors/weight/*` | `WeightReadingCreate`, `tare`, `calibrate` | `WeightReading` / `WeightStatistics` | Range `0.0..1500.0 kg` (`422`), `404` | `CattleWeightReading`, `Cattle` | `CattleApi.recordWeight()`, `tareScale()`, `calibrateScale()` |
| `POST/GET` | `/api/calibration/ph`, `/api/calibration/ph/{device_id}` | `PHCalibrationCreate` | `PHCalibrationResponse` | Slope/intercept check | `DeviceCalibration` | Calibration utility |
| `CRUD` | `/api/devices/`, `/api/devices/{device_id}` | `DeviceCreate` / `DeviceUpdate` | `Device` | `404` if missing | `Device` | Device registry |
| `GET` | `/analytics/*` | `activity`, `feed`, `milk`, `correlations/{cattle_id}` | Aggregated analytics | DB-only | `Activity`, `FeedConsumption`, `MilkProduction`, `SensorReading` | Analytics |
| `WS` | `/ws`, `/ws/cattle/{cattle_id}`, `/ws/dashboard` | Subscribe / ping-pong frames | `WebSocketEvent` JSON (`sensor_update`, `alert`, `heartbeat`) | Disconnect cleanup | Snapshot from `SensorReading` (`is_simulated=False`) | `MainActivity.kt`, `WebSocketManager.kt`, `CattleMonitorService.kt` |
