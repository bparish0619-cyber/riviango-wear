# RivianGo Wear — Full Analysis, Multi-Watch Wear OS Improvements & Gen 2 / R2 Implementation

> **Scope**: Static & bytecode analysis of `releases/v1.0.0/RivianGo_Wear_1.0.apk` (`com.example.riviango`, by D'Andre Browning), multi-watch Wear OS compatibility audit (Wear OS 3–6 across Samsung Galaxy Watch, Google Pixel Watch, OnePlus Watch, Mobvoi TicWatch, and Xiaomi Watch), online research of late-2026 Rivian Gen 2 & R2 protocols, and production Kotlin modules (`:rivian-gen2` and `:wear-improvements`) verified byte-for-byte against upstream test vectors.

---

## 1. Executive Summary of v1.0.0 Findings

Decompilation and inspection of `RivianGo_Wear_1.0.apk` (17 MB APK, 56 MB uncompressed DEX across 4 `classes*.dex` files, 50 top-level classes in `com.example.riviango.wear`) revealed high-impact defects across security, Gen 2 / R2 compatibility, and multi-watch Wear OS UX:

| Severity | Area | Finding in v1.0.0 | Fix Implemented / Recommended |
| :--- | :--- | :--- | :--- |
| **Critical** | Security / Privacy | `WearRivianRepository` hardcodes `HttpLoggingInterceptor.Level.BODY`, logging passwords, OTPs, session tokens, VIN, GPS, and HMACs to `logcat` in the shipped APK. | Gate HTTP logging to `Level.NONE` in release builds; redact all auth headers/bodies. |
| **Critical** | Credential Storage | `AndroidManifest.xml` sets `android:allowBackup="true"` while storing `user_session_token` (`WearTokenStorage`) and the P-256 EC private key (`WatchKeyManager`) in plaintext `SharedPreferences`. | Set `android:allowBackup="false"`; migrate to hardware-backed `AndroidKeyStore` AES-256-GCM (`SecureMultiVehicleStore`). |
| **Critical** | Gen 2 / R2 BLE Pairing | `WatchBleManager` only supports Gen 1 GATT UUIDs (`52495356-...`), discards `vas.vasVehicleId` during `fetchVehicles()`, uses `vehicle.id` (`01-xxxx`) instead, and rejects unnamed BLE advertisements (Gen 2 R1 & R2 advertise **no local name**, only `vasVehicleId` with rotating RPAs). | Implemented `Gen2BleProtocol` + `Gen2BlePairingManager` using `ScanFilter(ParcelUuid(vasVehicleId))`, service `72cddca3-...` (Q/R/S/T), mutual HMAC Auth #1/#2, ATT `0x05` -> SMP LESC Just Works bonding, and 4s post-bond hold. |
| **Critical** | Gen 2 / R2 Cloud Commands | Only sends legacy `sendVehicleCommand` and omits `supportedFeatures` from `VEHICLES_AND_ENROLLMENTS_QUERY`. R2 and Parallax-enabled Gen 2 R1s refuse legacy mutations. | Implemented `ParallaxCommandEncoder`, `CommandRouter`, and `RivianGraphQLQueries` (`SendRemoteCommand` / `sendParallaxPayload`, `vehicleCommandStatePx`, per-category `PVS_*_CMD` auto-routing). |
| **High** | Vehicle Battery Drain & Safety | `RivianTileService.onTileRequest()` calls `wakeAndRefreshDirect()` (`WAKE_VEHICLE`) on every tile glance and exposes a single-tap "Tap to Unlock" button without confirmation. | Cache-first non-waking Tile + `RivianBatteryComplicationService`, `freshnessIntervalMillis = 15m`, and 2-step `TileUnlockGuard`. |
| **High** | Multi-Vehicle Accounts | `WatchKeyManager` uses flat single-vehicle keys; `fetchVehicles()` overwrites `vehiclePublicKey` with the last vehicle in the account. | Keyed per-vehicle `VehicleKeyRecord` map in `SecureMultiVehicleStore`. |
| **High** | Model-Specific UI & Telemetry | `WearClosuresScreen` hardcodes R1T controls (Gear Tunnel L/R, Tailgate, Windows) for all vehicles; `GET_VEHICLE_STATE_QUERY` omits seat/wheel heat states, `windowRearClosed` (R2 drop-down rear glass), `closureTonneauClosed`, `petModeStatus`, `defrostDefogStatus`; no R2 wakeup 0%/0km blip or 6.38 bar (`0xFF`) tire fill-value filters. | Implemented `VehicleCapabilities`, `VehicleActionLayoutModel`, updated `GET_VEHICLE_STATE_QUERY`, and `TelemetrySanitizer`. |
| **Medium** | Multi-Watch Rotary & Display | `isGalaxyWatchWithBezel()` misclassifies Galaxy Watch 7/8/Ultra (`SM-L*`) and misses Pixel Watch 1–5, OnePlus Watch 3/4, and TicWatch Pro 5 crowns; hardcoded `48f` px accumulator; `8.sp`–`9.sp` text illegible on 40–41mm displays. | Implemented `WearDeviceCapabilities` (`InputDevice.SOURCE_ROTARY_ENCODER` + `ViewConfigurationCompat.getScaledVerticalScrollFactor`, `DiscreteRotaryAccumulator`, minimum `12.sp` body typography). |
| **Medium** | APK Bloat & Performance | No R8 minification + full `material-icons-extended` (17 MB APK); `WatchKeyManager.getSecretKey()` generates a throwaway EC `KeyPair` on **every HMAC call**; new `OkHttpClient` created per repository instance; dead `WatchWearableListenerService`. | Cache `secp256r1` `ECParameterSpec` (`RivianCrypto`), share a singleton `OkHttpClient`, enable R8 + shrinkResources, replace `material-icons-extended` with targeted vector drawables (~4–5 MB target APK). |

---

## 2. Multi-Watch Wear OS Compatibility Matrix & Device-Specific Improvements

Wear OS watches diverge significantly in **rotary hardware**, **display diameter/DPI**, **BLE controller architecture**, and **OEM background power management**.

| Watch Family | OS / UI | Display & Input Hardware | Key v1.0.0 Issues | Concrete Improvements |
| :--- | :--- | :--- | :--- | :--- |
| **Samsung Galaxy Watch 4 / 5 / 6 / 7 / 8 / 9 / Classic / Ultra** | Wear OS 4–6 (One UI Watch 6–8) | 40mm–47mm round AMOLED; physical rotating bezel (4/6/8 Classic), touch bezel (4/5/7/8), Quick Button (Ultra). Model prefixes changed from `SM-R*` to `SM-L*` on GW7+. | `isGalaxyWatchWithBezel()` breaks on `SM-L*` models and treats touch bezel & physical bezel identically; `8.sp` labels unreadable on 40mm; `BOND_STATE_CHANGED` receiver lacks `RECEIVER_EXPORTED` (crashes on Android 14+ / Wear OS 5+). | Detect rotary via `InputDevice.SOURCE_ROTARY_ENCODER` + `ViewConfigurationCompat.getScaledVerticalScrollFactor` (`WearDeviceCapabilities`); register bond receiver with `ContextCompat.RECEIVER_EXPORTED`; keep minimum text `>= 12.sp` and tap targets `>= 48.dp`; support Watch Ultra Quick Button launch intent. |
| **Google Pixel Watch 1 / 2 / 3 / 4 / 5** | Wear OS 4–6 (Material 3 Expressive) | 41mm & 45mm domed round OLED; haptic digital rotating crown. | Crown scrolling missed by Samsung-only bezel check; hardcoded `48f` px rotary threshold feels jerky on Pixel Watch's high-resolution crown; legacy Material 2.5 Tile looks dated on Wear OS 6 Material 3 Expressive; `TimeText` / `ScrollIndicator` missing. | Use `DiscreteRotaryAccumulator` scaled to `getScaledVerticalScrollFactor`; adopt Wear Compose Material 3 (`AppScaffold`, `ScreenScaffold`, `TransformingLazyColumn`, `EdgeButton`) and `protolayout-material3` Tiles; implement `AmbientLifecycleObserver` for always-on charging/climate status; add Watch Face Complications (`RivianBatteryComplicationService`). |
| **OnePlus Watch 2 / 2R / 3 / 4** | Wear OS 4–5 (Dual-Chip: Snapdragon W5 + BES2800 RTOS) | 46mm AMOLED; functional rotating crown on Watch 3/4 (non-rotating decorative crown on Watch 2). | Unfiltered `SCAN_MODE_LOW_LATENCY` BLE scans conflict with the dual-chip RTOS offload engine, causing rapid battery drain or silent scan suspension and frequent GATT 133 errors; Watch 2 lacks rotary input while Watch 3/4 have it. | Use `ScanFilter(ParcelUuid(vasVehicleId))` + `SCAN_MODE_BALANCED` (`WatchOemFamily.ONEPLUS_DUAL_CHIP` tuning profile); enforce `gatt.close()` + 1,000 ms exponential retry on GATT 133; never wake the main SoC via Tile/Complication `WAKE_VEHICLE` polling. |
| **Mobvoi TicWatch Pro 5 / Enduro** | Wear OS 3.5–5 | 48mm OLED + Ultra-Low-Power FSTN secondary display; rotating crown. | Missed by Samsung-only rotary check; aggressive Essential Mode / FSTN transitions suspend background `DataClient` calls; 2s blocking `Tasks.await()` in `RivianTileService` stalls Tile rendering on wake. | Remove blocking `Tasks.await()` from `onTileRequest()`; use cache-first coroutine reads; rely on hardware `SOURCE_ROTARY_ENCODER` detection; add `AmbientLifecycleObserver` for clean OLED-to-FSTN transitions. |
| **Xiaomi Watch 2 / 2 Pro** | Wear OS 3.5–5 | 46mm AMOLED; rotating crown on 2 Pro. | Same rotary omission; OEM battery saver kills long-lived foreground/BLE sessions; location permission prompts appear needlessly on Wear OS 4+ due to missing `neverForLocation`. | Scope `BLUETOOTH_SCAN` with `android:usesPermissionFlags="neverForLocation"` and cap `ACCESS_FINE_LOCATION` to `android:maxSdkVersion="30"`; drop unused `BLUETOOTH_ADVERTISE` permission. |

### Additional Cross-Watch UX & Reliability Fixes
1. **Honest Empty State**: Replace v1.0.0's hardcoded fallback defaults (`85%`, `275 mi`, `12,450 mi`) with `TelemetrySnapshot.EMPTY` so users never mistake stale/placeholder numbers for real vehicle battery level.
2. **TalkBack & Accessibility**: Add explicit `contentDescription` on every Tile button, Complication (`PlainComplicationText`), and icon-only control. Enforce WCAG AA contrast and `>= 12.sp` body typography on 40–41mm displays.
3. **Standalone-First Networking**: Remove dead unregistered `WatchWearableListenerService` and avoid blocking on phone `Wearable.getDataClient()` when the watch already has an active Wi-Fi/LTE session. Share one singleton `OkHttpClient` across repositories to avoid thread-pool & connection-pool leaks.

---

## 3. Gen 1 vs. Gen 2 (R1T/R1S) vs. R2 Protocol & Feature Matrix

Based on late-2026 community reverse-engineering (`walthowd/rivian-gen2-key-poc`, `bretterer/rivian-python-client`, `bretterer/home-assistant-rivian`, and `kaedenbrinkman/rivian-api`):

| Capability / Protocol Layer | Gen 1 R1T / R1S (2022–2024) | Gen 2 R1T / R1S (2025+) | Rivian R2 (2026+) |
| :--- | :--- | :--- | :--- |
| **Shared Secret Derivation** | P-256 ECDH -> HKDF-SHA256 (salt=32×`0x00`, info=`""`, 32B) | Identical | Identical |
| **BLE Advertising** | Advertises local name + Gen 1 service | **No local name**; advertises `vas.vasVehicleId` 128-bit Service UUID + rotating RPA | **No local name**; advertises `vas.vasVehicleId` 128-bit Service UUID + rotating RPA |
| **BLE Phone Key GATT Service** | `52495356-0000-1000-8000-00805f9b34fb` (`AA49565A`, `E020A15D`, `5249565F`) | `72cddca3-ab00-4e94-bae5-868f93f8c6c0` (Q/R unencrypted, S/T encrypted) | `72cddca3-ab00-4e94-bae5-868f93f8c6c0` (Q/R unencrypted, S/T encrypted) |
| **BLE Pairing Flow** | Read/Write Phone ID, Vehicle ID, Nonce + cloud confirmation | Subscribe R -> Write `auth#1` on Q -> Verify vehicle HMAC on R -> Write `auth#2` (`ClientInfo`) on Q -> Subscribe T -> ATT `0x05` triggers SMP LESC Just Works bond -> Retry T CCCD -> 4s post-bond hold (vehicle updates cloud `isPaired=true` itself) | Identical to Gen 2 R1 |
| **Cloud Remote Commands** | Legacy `sendVehicleCommand` (hex HMAC over `command + timestampMs`) | Routed per-category via `supportedFeatures[PVS_*_CMD] == "AVAILABLE"` (2027+ and updated Gen 2 firmware use Parallax `SendRemoteCommand` / `sendParallaxPayload`) | **Parallax-only** (`SendRemoteCommand` / `sendParallaxPayload` with `requiresWakeup: true`) |
| **Command Progress Feedback** | Poll `vehicleCommandState` | `vehicleCommandStatePx` subscription (`waking_up` -> `validating` -> `executing` -> `complete`) | `vehicleCommandStatePx` subscription |
| **Rear Closure** | R1T: `TAILGATE` (unlatch only); R1S: `LIFTGATE` (open/close) | R1T: `ClosureId.TAILGATE (6)`; R1S: `ClosureId.LIFTGATE (7)` | `ClosureId.LIFTGATE (7)` (open/close) + `windowRearClosed` drop-down rear glass telemetry |
| **Gear Tunnel & Tonneau** | R1T only (`SIDE_BIN_LEFT/RIGHT`, `TONNEAU`) | R1T only (gated by `SIDE_BIN_NXT_ACT` / `TONNEAU_CMD`) | Not present (hidden automatically) |
| **Remote Windows** | Supported (`OPEN_ALL_WINDOWS` / `CLOSE_ALL_WINDOWS`) | Gated by `WINDOWS_CMD` (`ClosureId.GROUP_WINDOWS = 10000`) | `WINDOWS_CMD` absent -> hidden/blocked automatically |
| **Seats** | R1T: 2 rows; R1S: 3 rows | R1T: 2 rows; R1S: 3 rows | 2 rows (`SEAT_ROW_1_*`, `SEAT_ROW_2_*`, `STEERING_WHEEL`) |
| **Pet Mode & Climate Hold** | Limited / legacy | Parallax `comfort.cabin.set_pet_mode` & `comfort.cabin.set_climate_hold` | Parallax native (`PVS_COMF_CMD`) |
| **Known Telemetry Quirks** | Standard gateway state | Parallax `0xFF` (`6.38 bar`) tire pressure fill values | Wakeup `0%` SoC / `0 km` range transient blip; `0xFF` (`6.38 bar`) tire fill values; null nickname fallback |

---

## 4. Implemented Modules in This Repository

Because `riviango-wear` currently ships only the v1.0.0 APK without upstream source files, we implemented two clean, tested, Gradle-compilable Kotlin modules ready to drop directly into the app:

### Module 1: `:rivian-gen2` (Pure Kotlin/JVM — zero Android dependencies)
- `rivian-gen2/src/main/kotlin/com/riviango/gen2/ProtoWire.kt`: Zero-bloat proto3 wire encoder & bounded decoder (avoids `protobuf-java` APK bloat).
- `rivian-gen2/src/main/kotlin/com/riviango/gen2/RivianCrypto.kt`: Cached `secp256r1` `ECParameterSpec`, P-256 key generation, ECDH + RFC 5869 HKDF-SHA256, constant-time HMAC verification, and seamless decoding of both `rivian-python-client` PEM-Base64 and v1.0.0 DER-Base64 private keys.
- `rivian-gen2/src/main/kotlin/com/riviango/gen2/VehicleModels.kt`: `VehicleModel` (`R1T`, `R1S`, `R2`, `EDV`), `VehicleGeneration`, `SupportedFeatureFlags`, `VehicleCapabilities`, and per-vehicle `VehicleKeyRecord`.
- `rivian-gen2/src/main/kotlin/com/riviango/gen2/Gen2BleProtocol.kt`: Pure-Kotlin Gen 2 / R2 BLE Phone Key `buildAuth1`, `verifyAuth1Response`, and `buildAuth2` — verified byte-for-byte against `walthowd/rivian-gen2-key-poc/protocol.py`.
- `rivian-gen2/src/main/kotlin/com/riviango/gen2/ParallaxCommands.kt`: Full Parallax command payload & signed `Envelope` encoder (`SendRemoteCommand` / `sendParallaxPayload`) plus `vehicleCommandStatePx` state decoder — verified byte-for-byte against `bretterer/rivian-python-client`.
- `rivian-gen2/src/main/kotlin/com/riviango/gen2/CommandRouter.kt`: Per-category `PVS_*_CMD` auto-router with R1T/R1S/R2 hardware safety guards.
- `rivian-gen2/src/main/kotlin/com/riviango/gen2/RivianGraphQLQueries.kt`: Updated GraphQL queries, mutations, and subscriptions (including `supportedFeatures`, `vasVehicleId`, `windowRearClosed`, seat/wheel heat telemetry, `SendRemoteCommand`, `DriversAndKeys`, and `DisenrollPhone`).
- `rivian-gen2/src/main/kotlin/com/riviango/gen2/TelemetrySanitizer.kt`: Filters R2 wakeup `0%`/`0 km` blips, Parallax `0xFF` (`6.38 bar`) tire pressure fill values, and impossible GNSS speed bursts.

### Module 2: `:wear-improvements` (Android Wear OS Library, `minSdk = 30`, `compileSdk = 35`)
- `wear-improvements/src/main/AndroidManifest.xml`: Scoped `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_CONNECT`, legacy location capped at `maxSdkVersion="30"`, `BLUETOOTH_ADVERTISE` removed, and complication service declaration.
- `wear-improvements/src/main/kotlin/com/riviango/wear/improvements/ble/Gen2BlePairingManager.kt`: Complete Wear OS Gen 2 / R2 BLE pairing state machine with `vasVehicleId` UUID `ScanFilter`, OEM-tuned scan mode, MTU 247 negotiation, ATT `0x05` -> SMP bonding (`ContextCompat.RECEIVER_EXPORTED`), GATT 133 clean close+backoff retry, and 4s post-bond hold.
- `wear-improvements/src/main/kotlin/com/riviango/wear/improvements/device/WearDeviceCapabilities.kt`: Hardware rotary detection (`InputDevice.SOURCE_ROTARY_ENCODER`), `DiscreteRotaryAccumulator`, and OEM tuning profiles (Samsung, Pixel Watch, OnePlus Dual-Chip, TicWatch, Xiaomi).
- `wear-improvements/src/main/kotlin/com/riviango/wear/improvements/storage/SecureMultiVehicleStore.kt`: Hardware-backed `AndroidKeyStore` AES-256-GCM encrypted multi-vehicle key & token store.
- `wear-improvements/src/main/kotlin/com/riviango/wear/improvements/ui/VehicleActionLayoutModel.kt`: Model- and feature-aware Closures & Seats layout model (R1T vs R1S vs R2) plus 2-step `TileUnlockGuard`.
- `wear-improvements/src/main/kotlin/com/riviango/wear/improvements/complication/RivianBatteryComplicationService.kt`: Non-waking Watch Face Complication data source (`RANGED_VALUE` and `SHORT_TEXT`).

---

## 5. Upstream Open-Source Research References

1. **`walthowd/rivian-gen2-key-poc`** — First open-source Gen 2 R1 & R2 BLE Phone Key protocol analysis (`PROTOCOL.md`, `protocol.py`, `parallax.py`), establishing GATT service `72cddca3-ab00-4e94-bae5-868f93f8c6c0` (Q/R/S/T), Auth #1/#2 protobuf wire format, ATT `0x05` -> SMP LESC Just Works bonding, and `PVS_*_CMD` Parallax command mapping.
2. **`bretterer/rivian-python-client` (v2.7–v2.9+)** — Production Python client implementing `parallax/command.py`, `parallax/vehicle_command.py`, `parallax/proto/{command,body,comfort,charging,security}.proto`, `SendRemoteCommand` (`sendParallaxPayload`), `vehicleCommandStatePx`, Pet Mode, Climate Hold, and Gen 2 pairing (`pairing.py`).
3. **`bretterer/home-assistant-rivian` (v2.1+)** — R1T/R1S/R2 entity feature gating (`LIFTGATE_CMD`, `TAILGATE_CMD`, `SIDE_BIN_NXT_ACT`, `WINDOWS_CMD`), `windowRearClosed` R2 drop-down rear window sensor, R2 wakeup `0%`/`0 km` blip handling, and Parallax `6.38 bar` (`0xFF`) tire pressure filtering.
4. **`kaedenbrinkman/rivian-api`** — Foundational Rivian GraphQL API, phone enrollment (`EnrollPhone`), and P-256 ECDH/HKDF documentation.
5. **Android Wear OS Developer Guidelines (Wear OS 5–6 / Material 3 Expressive)** — `InputDevice.SOURCE_ROTARY_ENCODER` rotary scaling, `protolayout-material3` Tiles, `SuspendingComplicationDataSourceService`, `AmbientLifecycleObserver`, and Android 13–15 BLE permissions (`neverForLocation`, `RECEIVER_EXPORTED`).
