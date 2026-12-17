# Watch Toolkit (Wear OS)

[![Build & Release APK](https://github.com/BlackCloudpi/WatchToolkit/actions/workflows/release.yml/badge.svg)](https://github.com/BlackCloudpi/WatchToolkit/actions/workflows/release.yml)
[![Latest Release](https://img.shields.io/github/v/release/BlackCloudpi/WatchToolkit?label=Download%20APK&color=16a34a)](https://github.com/BlackCloudpi/WatchToolkit/releases/latest)
[![Platform](https://img.shields.io/badge/Wear%20OS-4%2B%20%2F%20Galaxy%20Watch%208-3DDC84?logo=wearos&logoColor=white)](#)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

A **battery-first, 100% offline Wear OS utility, hearing-protection, 27-experiment physics lab, and graphing calculator app** built natively in Kotlin and Jetpack Compose Material 3 Expressive for the **Samsung Galaxy Watch 8** (Wear OS / API 37, `minSdk 30`).

All signal processing, math parsing, rendering, and CSV/DataStore storage run **strictly on the watch**—with **zero `INTERNET` permission**, zero ads, and zero analytics.

**Developer:** Md. Shaishab Abedin Shuvo ([@BlackCloudpi](https://github.com/BlackCloudpi))

---

## Download (Galaxy Watch 8 APK)

Pre-built, signed APKs are published on the **[Releases page](https://github.com/BlackCloudpi/WatchToolkit/releases/latest)**:
- `WatchToolkit-<version>-wearos-release.apk` — R8-minified, resource-shrunk release build (`com.watchtoolkit.app`)
- `WatchToolkit-<version>-wearos-debug.apk` — Debug build (`com.watchtoolkit.app.debug`, side-by-side installable)

### Install onto Galaxy Watch 8 via Wireless ADB
1. On your watch, open **Settings -> About watch -> Software information** and tap **Software version** 7 times to enable **Developer options**.
2. In **Developer options**, enable **ADB debugging** and **Wireless debugging**.
3. Connect from your computer or phone (Termux/ADB) and install:

```bash
# Pair once if required: adb pair <WATCH_IP>:<PAIR_PORT> <PAIRING_CODE>
adb connect <WATCH_IP>:<PORT>
adb install -r WatchToolkit-v0.1.0-wearos-release.apk
```

*(Or push and install directly via shell: `adb push WatchToolkit-v0.1.0-wearos-release.apk /data/local/tmp/watchtoolkit.apk && adb shell "pm install -r /data/local/tmp/watchtoolkit.apk && rm -f /data/local/tmp/watchtoolkit.apk"`.)*

---

## Use Cases

- **Everyday Watch Utilities & Quick Tiles:** Check magnetic/true-north heading (`Compass`), surface tilt (`Bubble Level`), ambient light (`Lux Meter`), roll a fair d6 / flip a coin / keep counts directly on Wear OS Tiles without opening the app, or trigger a full-screen `SOS` Morse strobe beacon.
- **Hearing Protection (`Noise Guard` & `Sound Meter`):** Track live A-weighted sound pressure (`dBA`) with Fast/Slow/Leq metrics, or enable background **Adaptive Eco Noise Guard** to alert you via vibration/notification when ambient noise exceeds safe daily exposure thresholds at workshops, concerts, factories, or commutes.
- **Portable STEM & Physics Lab (27 Experiments):** Turn Galaxy Watch 8 sensors (accelerometer, gyroscope, magnetometer, barometer, light sensor, GPS, microphone, speaker) into a wrist-mounted lab with real-time plots, 4096-point FFT spectra, YIN pitch tracking, and RFC-4180 CSV export for lab reports.
- **Offline Math & Graphing on Your Wrist:** Plot `y = f(x)`, `x = f(y)`, implicit curves, inequalities, parametric/polar equations, and linear/quadratic regressions offline using the watch crown to zoom or adjust parameters.
- **Watch Hardware Self-Test & Diagnostics:** Audit available watch sensors, maximum sampling rates, microphone capture, notification channels, permissions, battery restrictions, and crash logs on the device.

---

## Working Principles & Architecture

### 1. Single-Owner Audio & Adaptive Eco Noise Guard (`SoundCaptureCoordinator`, `NoiseGuardService`)
- **Zero microphone contention:** A coroutine `Mutex` inside `SoundCaptureCoordinator` guarantees at most one `AudioRecord` instance is active at any time. Opening the live 48 kHz **Sound Meter** or any of the 8 microphone **Physics Lab** experiments automatically preempts and pauses background **Noise Guard**, then resumes it on exit.
- **Live Sound Meter (48 kHz):** Captures 16-bit PCM preferring `AudioSource.UNPROCESSED` (falling back to `VOICE_RECOGNITION` -> `MIC`) so AGC/noise suppression does not skew dB readings, applies an IIR **A-weighting filter** (`AWeightingFilter`), and computes Fast (125 ms), Slow (1 s), Min/Avg/Max, Peak Hold, and session `Leq`.
- **Adaptive Eco Background Monitoring (16 kHz):** Instead of keeping the microphone continuously hot, `NoiseGuardService` captures a short **3-second burst**, releases `AudioRecord` and its timed partial `WakeLock` inside `finally`, and schedules the next check via `AlarmManager.setAndAllowWhileIdle`:
  - `< 60 dBA`: sleeps **2–5 minutes**
  - `60–75 dBA`: sleeps **60 seconds**
  - `> 75 dBA`: sleeps **15 seconds**
  - Near threshold: evaluates a continuous window up to **30 seconds** (`Leq`), or alerts immediately at `>= 100 dBA`.
- **Smart Auto-Pause:** Pauses automatically (0 Hz, zero mic/wakelock) when the watch is off-wrist, charging, below 20% battery, in Bedtime/Theater mode, or during user-configured quiet hours.
- **Android 14+/Wear OS FGS Compliance & Watchdog:** Tile/notification resume actions route through transparent `NoiseGuardTrampolineActivity` wrappers to start the `microphone` foreground service reliably, paired with a Watch Face `OngoingActivity` chip, an 8-hour passive `NoiseGuardWatchdog` (zero mic usage), and atomic `CrashGuard` loop protection.

### 2. Battery-First Sensor & Tile Lifecycle (`ToolkitSensorRepository`, `AmbientStateController`)
- **Strict screen-gated sensors:** `Compass` (20 Hz with circular mean smoothing across 0/360° and `GeomagneticField` True North), `Bubble Level` (20 Hz with flat-surface zero calibration), `Lux Meter`, and all Physics Lab streams register listeners only when `ON_RESUME` and `SCREEN_ON` hold, tearing down unconditionally in `awaitClose` / `finally` and pausing in Ambient mode.
- **Zero-polling Wear OS Tiles:** All 9 `TileService` providers declare `freshness = null` (on-demand updates only). `Dice`, `Coin`, and `Counter` mutate state directly on the tile using `SecureRandom` / `DataStore`.

### 3. Hardware-Gated 27-Experiment Physics Lab (`LabSessionController`, `LabCsvExporter`)
- Sensors are probed via `SensorManager`; experiments missing required watch hardware are automatically hidden.
- All experiments share a unified pipeline: lock-free ring buffer (`LabRingBuffer`), real-time `SampleRateTracker`, nanosecond hardware timestamps (`SensorEvent.timestamp`, `Location.elapsedRealtimeNanos`, or `sampleIndex / 48000` for audio), **4096-point Hann-windowed FFT** (`LabFft`), **YIN pitch autocorrelation** (`LabPitchYin`), 10-minute inactivity auto-pause, and **RFC-4180 CSV export** with `#` metadata headers.

### 4. Offline Graphing Engine (`MathParser`, `GraphPlotEngine`, `GraphAnalysis`)
- Custom recursive-descent parser and AST evaluator (no WebView or external scripting engine) supporting up to 4 simultaneous plots: explicit `y = f(x)` / `x = f(y)` with asymptote breaking, **Marching Squares** implicit curves (`x^2 + y^2 = 4`), shaded inequalities, parametric/polar curves, and least-squares regression tables.
- Numeric analysis computes approximate roots and intersections (**Brent's method**), local extrema (**Golden-Section search**), 4th-order derivatives, and **Simpson definite integrals**.
- Plots render onto a single reused offscreen `Bitmap` throttled to ~30 fps during rotary crown zoom or parameter slider scrubbing.

---

## Included Features

### Quick Tools & 9 Wear OS Tiles
- **Compass** (Magnetic & True North, figure-8 calibration prompt)
- **Bubble Level** (Pitch/roll to 0.1°, zero-offset calibration)
- **Lux Meter** (Illuminance with min/max/hold & environment labels)
- **Sound Meter** (dBA, Fast/Slow, Min/Avg/Max, Leq, 60s history graph)
- **Noise Guard & Hearing Report** (Adaptive Eco / bounded Continuous, daily dose %, persistent notification controls, watch-face Ongoing Activity chip)
- **Dice Roll** (Fair `SecureRandom` d6 inside tile or full screen)
- **Coin Flip** (Heads/Tails inside tile or full screen)
- **Counter** (`-`, `+`, `Reset` persisted via DataStore)
- **SOS Beacon** (Full-screen max-brightness Morse flasher)
- **Lock Screen & Screenshot** (Optional `AccessibilityService` shortcuts where supported)

### Physics Lab (27 Experiments)
| Category | Experiments | Required Hardware |
| --- | --- | --- |
| **Raw Sensors (7)** | Accel without g, Accel with g, Gyroscope, Light, Location (GPS), Magnetometer, Pressure | Linear Accel, Accel, Gyro, Light, GPS, Mag, Barometer |
| **Acoustics (6)** | Audio Amplitude, Audio Scope, Audio Spectrum, Audio Pitch (YIN), Frequency History, Tone Generator | Microphone (5), Speaker (1) |
| **Everyday Life (2)** | Elevator, Applause Meter | Barometer, Microphone |
| **Mechanics (5)** | Pendulum, Spring, Centripetal Accel, Roll, (In)elastic Bounce | Gyro, Linear Accel, Gyro+Accel, Microphone |
| **Timers (3)** | Acoustic Stopwatch, Motion Stopwatch, Optical Stopwatch | Microphone, Linear Accel, Light |
| **Tools (4)** | Accel Spectrum, Magnetic Spectrum, Inclination, Magnetic Ruler | Linear Accel, Mag, Gravity/Accel |

### Exporting Lab CSVs & Graph PNGs
```bash
# Release build:
adb pull /sdcard/Android/data/com.watchtoolkit.app/files/exports/ ./watch_exports/

# Debug build:
adb pull /sdcard/Android/data/com.watchtoolkit.app.debug/files/exports/ ./watch_exports/
```

---

## Sensor & Accuracy Disclaimers

- **Sound Meter & Noise Guard:** Uncalibrated readings are marked **Approximate** using a `105 dBFS -> dBA` MEMS baseline. Set a calibration offset against a reference SPL meter for tighter accuracy. This is an awareness tool, not a medical device.
- **Physics Lab & Graphing Analysis:** Numeric roots, extrema, integrals, barometer-derived relative altitude (`1013.25 hPa` reference), and optical timing (~10 Hz watch light sensor rate) are labeled approximate where hardware sampling or noise floors apply.

---

## Building From Source

Requirements: **JDK 17** and **Android SDK (API 37)**.

```bash
./gradlew check          # Runs all unit tests (Stages 1-5) and lintDebug
./gradlew assembleDebug  # Outputs app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease
```

*(On ARM64 Android/Termux build hosts, pass `-Pandroid.aapt2FromMavenOverride=/path/to/aapt2`.)*

---

## License

Licensed under the [MIT License](LICENSE).
