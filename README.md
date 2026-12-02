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
  - **Direct Wireless ADB (UID 2000)** built-in on-device ADB via patched `:libadb` + Conscrypt TLSv1.3 (no Shizuku required; Boost keeps Wi-Fi ON so Wireless ADB stays connected)
  - **Shizuku (UID 2000)** via AIDL `UserService` (ADB-level permissions on-device without root)
  - **Root (`su`)** support (unlocks kernel VM sysctl tuning)
  - **Local fallback** for read-only device APIs

## Local Dependency Override (`:libadb`)
- `app` depends on the local `:libadb` module (vendored from `MuntashirAkon/libadb-android` v3.1.1 under `GPL-3.0-or-later OR Apache-2.0` + `BSD-3-Clause`) instead of the unmodified upstream AAR.
- Fixes upstream `AdbStream` peer-`CLSE` `IOException: Stream closed.` / reader deadlock (PR #35), `AdbInputStream` buffer draining & `0xFF` masking, `AdbConnection` exception cause preservation, `open()` synchronization, and `PairingConnectionCtx` socket timeout / null-safe `close()`. See `libadb/PATCHES.md` for details.

## Building via GitHub Actions CI
Every push and pull request runs `.github/workflows/ci.yml` with two jobs:
1. **`build`**: Decodes the persistent debug signing keystore from the `DEBUG_KEYSTORE_BASE64` GitHub Secret (falling back to an ephemeral `keytool` debug keystore only on forks/PRs without secrets), runs `./gradlew :app:assembleDebug testDebugUnitTest lintDebug --stacktrace`, and uploads `AirForce-debug-apk`. Optional `DEBUG_KEYSTORE_PASSWORD`, `DEBUG_KEY_ALIAS`, and `DEBUG_KEY_PASSWORD` secrets may be set alongside `DEBUG_KEYSTORE_BASE64` (defaulting to `android` / `androiddebugkey` / `android`).
2. **`release`**: Runs `./gradlew :app:assembleRelease --stacktrace` with R8 minification (`isMinifyEnabled = true`) and resource shrinking (`isShrinkResources = true`) enabled, failing the workflow on any R8/build error and uploading `AirForce-release-unsigned-apk`.

Compose (`androidx.compose.*` `1.12.1`) and Material 3 (`androidx.compose.material3` `1.5.0`) are pinned to stable releases in `gradle/libs.versions.toml` (Compose `1.13.0` requires Android SDK `37.1`, whereas this project compiles against `compileSdk = 37`).

## License
Air-Force is licensed under the **GNU General Public License v3.0 or later (`GPL-3.0-or-later`)**. See [LICENSE](LICENSE) for the full license text.

## THIRD_PARTY_NOTICES
Air-Force incorporates or depends on the following open-source projects:

| Library | Version | Source | License |
| --- | --- | --- | --- |
| **libadb-android** (`:libadb`) | `3.1.1` (patched) | `MuntashirAkon/libadb-android` | `GPL-3.0-or-later OR Apache-2.0` (with `BSD-3-Clause` for original `AdbConnection`, `AdbProtocol`, and `AdbStream`; see `libadb/COPYING` and `libadb/LICENSES/`) |
| **spake2-java / spake2-android** | `2.2.1` | `MuntashirAkon/spake2-java` | `LGPL-3.0` (`GNU Lesser General Public License v3.0`; modified EdDSA-Java portions under `CC0-1.0`) |
| **Shizuku-API** (`api`, `provider`) | `13.1.5` | `RikkaApps/Shizuku-API` | `MIT` |
| **Conscrypt** (`conscrypt-android`) | `2.5.3` | `google/conscrypt` | `Apache-2.0` |
| **Bouncy Castle** (`bcprov-jdk15to18`, `bcpkix-jdk15to18`) | `1.81` | `bcgit/bc-java` | `MIT` (Bouncy Castle / MIT X Consortium License, © The Legion of the Bouncy Castle Inc.) |
