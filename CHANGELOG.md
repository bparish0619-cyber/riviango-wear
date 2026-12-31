# Changelog

Every release of RivianGo Wear, with the changes explained in plain language. Newest first.

## v2.0.1-gen2 — December 2026 (R2 Telemetry Sync & Watch Contrast Fix)

Hotfix verified against a live Rivian R2 on a Samsung Galaxy Watch Ultra.

**What's fixed**

- **Fixed `"Missing vehicleState in response"` on R2 & Gen 2:** Removed `windowRearClosed` from `GET_VEHICLE_STATE_QUERY` (a Parallax-only field not present on Rivian's GraphQL `VehicleState` schema that caused GraphQL validation to reject the entire telemetry query). Added an automatic fallback to `MINIMAL_VEHICLE_STATE_QUERY` and explicit GraphQL error reporting.
- **Fixed cold-restart session initialization:** `RivianApiClient` now automatically initializes `csrf-token` and `a-sess` via `CreateCSRFToken` after an app restart when restoring a saved `u-sess` token from `AndroidKeyStore`.
- **Fixed Compass Yellow primary button contrast:** Removed hardcoded white `TextStyle` colors in `RivianWearTypography` so primary buttons (such as **Unlock**, **Set**, **Apply**, and **Pair BLE Key**) render crisp dark `#0B0F12` text on `#F2B705` yellow, and cleared stale status banners once telemetry syncs cleanly.
- **Signed CI Release:** Built and signed automatically via `.github/workflows/release.yml` using the shared Northbrand release keystore (see `SIGNING.md`), attached directly to the GitHub Release for in-place watch updates.

---

## v2.0.0-gen2 — December 2026 (Gen 2 R1T / R1S & R2 + Multi-Watch Overhaul)

A clean-room, open-source Wear OS rebuild adding full **Gen 2 (2025+ R1T / R1S)** and **R2** support, Watch Face Complications, multi-watch rotary/BLE tuning, and major security and battery improvements.

**What's new**

- **Gen 1, Gen 2 R1T / R1S & R2 BLE Watch-as-Key:** Scans simultaneously for Gen 2/R2 (`vasVehicleId` 128-bit Service UUID, unnamed rotating-RPA) and Gen 1 (`52495356-454e-534f-5253-455256494345` / `"Rivian Phone Key"`). Runs the Gen 2/R2 Q/R/S/T mutual HMAC-SHA256 Auth #1/#2 + ATT `0x05` SMP bonding flow or the full Gen 1 Phone ID / Nonce HMAC / Active Entry bonding handshake, followed by a 4-second post-bond hold.
- **Parallax Signed Remote Commands (`SendRemoteCommand` / `sendParallaxPayload`):** Automatically routes Body, Comfort, Energy, Security, and OTA commands over Parallax when the vehicle advertises `PVS_*_CMD == AVAILABLE` (R2 and updated Gen 2 R1s), while falling back cleanly to legacy `sendVehicleCommand` for Gen 1 R1s. Adds Pet Comfort and Climate Hold toggles on Parallax vehicles.
- **Model-Aware R1T / R1S / R2 UI & Telemetry:** Closures and Seats screens now adapt automatically to each vehicle's capabilities—R1T shows Tailgate + Gear Tunnel L/R, R1S shows powered Liftgate + 3rd-row seats, and R2 shows powered Liftgate + Rear Drop-Down Glass status while hiding unsupported Gear Tunnel and `WINDOWS_CMD` actions. Filters R2 wakeup `0%`/`0 km` blips and Parallax `0xFF` (`6.38 bar`) tire pressure fill values.
- **Multi-Vehicle Accounts:** Stores per-vehicle encrypted P-256 signing keys (`vehicleId`-scoped), `vasVehicleId`, `vasPhoneId`, `identityId`, and `supportedFeatures` without overwriting across vehicles, with a watch-side vehicle switcher and built-in Demo Mode (R2 / R1S / R1T).
- **Multi-Watch Wear OS Improvements (Galaxy Watch, Pixel Watch, OnePlus Watch, TicWatch, Xiaomi):**
  - Replaces the Samsung-only bezel heuristic with hardware `InputDevice.SOURCE_ROTARY_ENCODER` detection and adaptive `ViewConfigurationCompat.getScaledVerticalScrollFactor` scaling for physical bezels, touch bezels, and digital crowns.
  - Adds OEM BLE tuning (e.g., `SCAN_MODE_BALANCED` + 1s GATT 133 backoff for OnePlus Watch 2/3/4 dual-chip RTOS) and Android 14+ `RECEIVER_EXPORTED` bond receiver registration.
  - Adds **Watch Face Complications** (`RANGED_VALUE` and `SHORT_TEXT`) for battery SoC and range, automatically clearing stale data when SoC is missing or on vehicle switch.
  - Enforces `>= 12.sp` body typography for 40mm–41mm watch screens.
- **Non-Waking Tile & 2-Step Unlock Safety:** The "Rivian Status" tile renders directly from cache (`freshnessIntervalMillis = 15 min`, never sending `WAKE_VEHICLE` on glance), binds Lock/Unlock actions directly to the displayed vehicle's `vehicleId`, adds TalkBack `contentDescription` labels, and requires a 2-step confirmation tap ("Unlock" -> "Confirm?" within 5s) to prevent accidental sleeve unlocks.
- **Security, Privacy & Size:**
  - Removes hardcoded HTTP body logging (`HttpLoggingInterceptor.Level.BODY`), sets `android:allowBackup="false"`, and encrypts session tokens, per-vehicle P-256 private keys, and vehicle records with hardware-backed `AndroidKeyStore` AES-256-GCM.
  - Scopes `BLUETOOTH_SCAN` with `neverForLocation` and caps legacy location permissions to API 30 (`maxSdkVersion="30"`), eliminating unnecessary location prompts on Wear OS 3.5+.
  - Enables R8 code/resource shrinking and removes `material-icons-extended` bloat, reducing APK size from **17 MB to 3.4 MB** (~80% reduction).

**Good to know before installing**

- Uses package ID `com.riviango.wear` (`minSdk = 30`, Wear OS 3.0+ / target Android 15), so it installs cleanly **side-by-side** alongside v1.0.0 (`com.example.riviango`) without signature conflicts.
- Community test APK signed with a standard debug keystore (`releases/v2.0.0/RivianGo_Wear_2.0.0-gen2.apk`); build from source with your own release keystore for personal production signing.
- Full technical audit & upstream protocol references: [docs/ANALYSIS_AND_WEAROS_IMPROVEMENTS.md](docs/ANALYSIS_AND_WEAROS_IMPROVEMENTS.md)
- APK SHA-256: `a0300f52c4a6e969dd07a463476241cfc7634a06435eb55685304d2aefecab73`

---

## v1.0.0 — December 2026 (initial public release)

The first public build, shared by the author on r/Rivian and published here so it has a stable home.

**What it does**

- Live vehicle status on the watch and in a Wear OS tile: charge level, range, odometer, charging state and limit, tire pressures, and all door and closure states.
- Remote commands: lock and unlock, charging start and stop, charge limit, charge port, climate and temperature, defrost, pet mode, seat heating and cooling, heated steering wheel, frunk, tailgate, gear tunnel, and windows.
- Watch-as-key: enrolls the watch as a vehicle key over Bluetooth (Gen 1 protocol) and sends signed commands.
- Sign-in on the watch with Rivian account and multi-factor authentication, or session sync from a paired phone.

**Good to know before installing**

- Standalone watch app; no phone companion is included or required.
- Signed with the author's self-signed key. Future updates must carry the same signature to install over this build.
- APK SHA-256: `c3e4b0d5f5690cfb92465107aed32198dd4a4fb3929f38e0bef89ae88895f781`
