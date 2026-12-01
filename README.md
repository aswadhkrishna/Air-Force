# Air-Force

Android Tactical Gaming Optimizer & Thermal Telemetry Suite built from the BGMI `boost`, `radiooff`, and `bgmi-diag` tools.

## Features
- **Command Flight Deck (`boost`)**:
  - One-tap **BOOST ON**, **BOOST & PLAY**, and **COOL-DOWN & RESTORE (`boost off`)**
  - 60Hz display lock, `cmd game` resolution downscale (0.65x) & FPS cap, zero-latency touch & animations, Cloudflare `1.1.1.1` Private DNS, DND heads-up blocker, Doze whitelist & active standby lock, Audio HAL robotic-sound fix, CPU hog freezer, RAM trim & optional root kernel VM sysctl tweaks
- **RadioOff Clean Signal Mode (`radiooff`)**:
  - Keeps Mobile Data ON while disabling WiFi, NFC, GPS polling, and cell tower rescanning
  - Smart Bluetooth headset detection (keeps BT audio connected while disabling BLE background scanning)
- **Live Telemetry & Diagnostics (`bgmi-diag` + `boost stats`)**:
  - Real-time CPU/Skin/Battery temperatures, Thermal Status Level, CPU core frequency throttle detection, GPU load, RAM/PSS, ping latency, SurfaceFlinger frame jank, and background CPU hogs
  - 5-second Live Diagnostic Watch + automated Root-Cause Analysis Report
- **Privilege Backends**:
  - **Shizuku (UID 2000)** via AIDL `UserService` (ADB-level permissions on-device without root)
  - **Root (`su`)** support (unlocks kernel VM sysctl tuning)
  - **Local fallback** for read-only device APIs

## Building via GitHub Actions CI
Every push and pull request runs `.github/workflows/ci.yml`:
1. `./gradlew :app:assembleDebug testDebugUnitTest lintDebug --stacktrace`
2. Uploads `AirForce-debug-apk` (`AirForce-debug.apk`) as a workflow artifact.
