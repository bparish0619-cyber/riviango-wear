# RivianGo Wear

A standalone Wear OS app that puts your Rivian on your wrist: live vehicle status, remote commands, Watch Face Complications, and watch-as-key support for **Gen 1 R1, Gen 2 (2025+) R1T / R1S, and R2**, all without pulling out your phone.

> **Unofficial project.** RivianGo Wear is a community build. It is not made by, endorsed by, or affiliated with Rivian Automotive. Rivian, R1T, R1S, and R2 are trademarks of Rivian Automotive, LLC.
>
> **Credit:** The original v1.0.0 app was created by **D'Andre Browning** and first shared with the community on r/Rivian. This repository preserves the original v1.0.0 release alongside an open-source v2.0.0-gen2 Wear OS codebase adding Gen 2 R1T/R1S, R2, and multi-watch Wear OS improvements. If the original author wants control of this repo, or wants the v1.0.0 APK removed, open an issue and it will be handed over or taken down, no questions asked.

## What it does

**Status at a glance**

- Battery state of charge, estimated range, charging state, charge limit, cabin temperature, and lock status
- **Model-aware closures & telemetry**: automatically adapts to **R1T** (Tailgate, Gear Tunnel L/R), **R1S** (powered Liftgate, 3rd-row seats), and **R2** (powered Liftgate, Rear Drop-Down Glass indicator, R2 wakeup blip & `6.38 bar` tire fill-value filtering)
- **Non-waking Wear OS Tile ("Rivian Status")**: cache-first status with 15-minute freshness (zero `WAKE_VEHICLE` vampire drain) and a 2-step unlock confirmation guard ("Unlock" -> "Confirm?")
- **Watch Face Complications**: `RANGED_VALUE` arc gauge and `SHORT_TEXT` battery/range slot

**Remote commands (Gen 1 Legacy + Gen 2 / R2 Parallax)**

- Automatic per-category routing via `supportedFeatures` (`PVS_BD_CMD`, `PVS_COMF_CMD`, `PVS_ENRG_CMD`, `PVS_SEC_CMD`, `PVS_OTA_CMD`): sends signed Parallax `SendRemoteCommand` (`sendParallaxPayload`) on R2 and Parallax-enabled Gen 2 R1s, and falls back to legacy `sendVehicleCommand` on Gen 1 R1s
- Lock and unlock
- Start and stop charging, set charge limit (50–100% via hardware-scaled rotary bezel/crown), open and close charge port
- Cabin climate on/off, target temperature (rotary bezel/crown), defrost/defog, **Pet Comfort**, and **Climate Hold**
- Seat heating/ventilation (rows 1–2 on R1T/R2, rows 1–3 on R1S) and heated steering wheel
- Frunk, R1T tailgate / R1S & R2 liftgate, R1T gear tunnel doors, and remote windows (where `WINDOWS_CMD` is supported)

**Watch-as-key (Gen 1 & Gen 2 / R2 BLE)**

- Enrolls the watch as a vehicle key via `EnrollPhone` (P-256 ECDH + HKDF-SHA256)
- **Gen 2 R1T / R1S & R2 BLE Pairing**: scans by `vasVehicleId` 128-bit Service UUID (handles unnamed rotating-RPA advertisements), runs mutual HMAC-SHA256 Auth #1/#2 over GATT service `72cddca3-ab00-4e94-bae5-868f93f8c6c0` (Q/R/S/T), triggers ATT `0x05` -> SMP LE Secure Connections Just Works bonding, and holds 4 seconds for vehicle cloud confirmation
- Supports multi-vehicle accounts (switch between R1T, R1S, and R2 without overwriting keys)

**Sign-in & Demo Mode**

- Sign in directly on the watch with your Rivian account and MFA/OTP
- Built-in **Demo Mode** to preview R2, Gen 2 R1S, and Gen 2 R1T layouts and rotary controls before signing in

## Multi-Watch Wear OS Support

Designed and tuned across Wear OS 3.0–6.0 watches (see full audit in [docs/ANALYSIS_AND_WEAROS_IMPROVEMENTS.md](docs/ANALYSIS_AND_WEAROS_IMPROVEMENTS.md)):

- **Samsung Galaxy Watch 4–9 / Classic / Ultra** (physical & touch bezels, `SM-R*` and `SM-L*`, 40mm+ `>= 12sp` legibility, Android 14+ `RECEIVER_EXPORTED`)
- **Google Pixel Watch 1–5** (hardware-scaled digital crown, Wear OS Complications, round-display scaling)
- **OnePlus Watch 2 / 2R / 3 / 4** (dual-chip Snapdragon W5 + BES2800 RTOS `SCAN_MODE_BALANCED` + 1s GATT 133 backoff, Watch 3/4 crown support)
- **Mobvoi TicWatch Pro 5 & Xiaomi Watch 2 / 2 Pro** (hardware `SOURCE_ROTARY_ENCODER` detection, non-blocking cache-first Tile)

## Requirements

- **v2.0.0-gen2**: Wear OS 3.0+ (Android API 30+, built against API 35). Standalone app (`com.riviango.wear`)—installs side-by-side with v1.0.0 (`com.example.riviango`).
- **v1.0.0 (legacy)**: Wear OS 2.x+ (Android API 26+).
- A Rivian account with a Gen 1 R1, Gen 2 R1, or R2 vehicle.

## Install

RivianGo Wear is not on the Play Store. Install the APK directly onto your watch via ADB or Wear Installer:

1. Download the APK from `releases/v2.0.0/RivianGo_Wear_2.0.0-gen2.apk` (or `releases/v1.0.0/RivianGo_Wear_1.0.apk` for the original v1.0.0 build).
2. On the watch: **Settings -> System -> About**, tap the build number seven times to enable Developer options.
3. In Developer options, enable **ADB debugging** and **Debug over Wi-Fi**, and note the watch IP address.
4. From a computer on the same Wi-Fi network:

   ```sh
   adb connect <watch-ip>:5555
   adb install releases/v2.0.0/RivianGo_Wear_2.0.0-gen2.apk
   ```

**Verify your download (SHA-256):**

```sh
sha256sum releases/v2.0.0/RivianGo_Wear_2.0.0-gen2.apk
```

- **v2.0.0-gen2** (`3.4 MB`): `3ad4052a149560cf7f4e7bfca4c585cdb67a416ec9afb4175918f77a47950f91`
- **v1.0.0** (`17 MB`): `c3e4b0d5f5690cfb92465107aed32198dd4a4fb3929f38e0bef89ae88895f781`

## Permissions (v2.0.0-gen2)

| Permission | Why the app needs it |
| --- | --- |
| Internet / Network State | Talks directly to Rivian's HTTPS GraphQL gateway (`rivian.com`) |
| Bluetooth (`BLUETOOTH_SCAN` with `neverForLocation`, `BLUETOOTH_CONNECT`) | Watch-as-key BLE scanning (`vasVehicleId` UUID filter) and bonding with the vehicle |
| Legacy Bluetooth & Fine Location (`maxSdkVersion="30"`) | Requested **only** on Wear OS 3.0 (API 30); never prompted on Wear OS 3.5+ (API 31+) |
| Wake Lock | Keeps an active BLE key handshake from being interrupted mid-flight |

No contacts, messages, calls, storage, camera, microphone, or background location permissions are requested.

## Privacy and Security

- **One server, HTTPS only:** Communicates solely with Rivian's gateway at `rivian.com` (`usesCleartextTraffic="false"`). Zero analytics or third-party trackers.
- **Encrypted on-watch storage (v2.0.0-gen2):** Session tokens, P-256 private keys, and per-vehicle records are encrypted using hardware-backed `AndroidKeyStore` AES-256-GCM with `android:allowBackup="false"`.
- **Zero credential logging (v2.0.0-gen2):** Unlike v1.0.0 (which shipped with `HttpLoggingInterceptor.Level.BODY`), v2.0.0-gen2 never logs request bodies, passwords, OTPs, cookies, or HMACs.
- **Open source & verified:** Full v1.0.0 security audit and v2.0.0-gen2 protocol verification are documented in [docs/ANALYSIS_AND_WEAROS_IMPROVEMENTS.md](docs/ANALYSIS_AND_WEAROS_IMPROVEMENTS.md).

## Project Structure & Building from Source

The v2.0.0-gen2 codebase is a three-module Gradle project (JDK 21, Gradle 8.8, Android SDK 35):

- **`:rivian-gen2`** (`rivian-gen2/`): Pure Kotlin/JVM library — `ProtoWire`, `RivianCrypto` (ECDH/HKDF-SHA256), `Gen2BleProtocol` (Q/R/S/T Auth #1/#2), `ParallaxCommands` (`SendRemoteCommand` + `vehicleCommandStatePx`), `CommandRouter`, `VehicleModels` (R1T/R1S/R2), `RivianGraphQLQueries`, and `TelemetrySanitizer`.
- **`:wear-improvements`** (`wear-improvements/`): Android Wear OS library — `Gen2BlePairingManager`, `WearDeviceCapabilities`, `SecureMultiVehicleStore`, `VehicleActionLayoutModel`, `TileUnlockGuard`, and `RivianBatteryComplicationService`.
- **`:app`** (`app/`): Standalone Wear OS Compose application (`MainActivity`, `WearScreens`, `RivianWearViewModel`, `RivianStatusTileService`, `RivianApiClient`, `RivianWearRepository`).

Run all unit tests and build the R8-minified APK locally:

```sh
ANDROID_HOME=/opt/android-sdk gradle :rivian-gen2:test :wear-improvements:testDebugUnitTest :app:assembleRelease
```

## Releases and Changes

Full release notes live in [CHANGELOG.md](CHANGELOG.md).

- **v2.0.0-gen2** (December 2026): Open-source Gen 2 R1T/R1S & R2 support, Parallax commands, BLE Phone Key v2, Complications, non-waking 2-step Tile, Android Keystore AES-256-GCM, 3.4 MB R8 build. APK SHA-256: `3ad4052a149560cf7f4e7bfca4c585cdb67a416ec9afb4175918f77a47950f91`
- **v1.0.0** (December 2026): Original community release by D'Andre Browning (Gen 1). APK SHA-256: `c3e4b0d5f5690cfb92465107aed32198dd4a4fb3929f38e0bef89ae88895f781`

## Reporting Problems

Open an issue with your watch model, Wear OS version, vehicle model/year/generation (Gen 1 R1, Gen 2 R1, or R2), and what happened. Do not post your VIN, account email, or any token in an issue.

## License and Ownership

The original v1.0.0 APK belongs to its author (D'Andre Browning) and is preserved here with credit. The open-source v2.0.0-gen2 modules (`rivian-gen2/`, `wear-improvements/`, `app/`) and repository documentation (`README.md`, `CHANGELOG.md`, `docs/`) are provided for the Rivian community.
