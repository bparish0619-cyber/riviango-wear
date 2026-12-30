# RivianGo Wear

A standalone Wear OS app that puts your Rivian on your wrist: live vehicle status, remote commands, and a working watch-as-key, all without pulling out your phone.

> **Unofficial project.** RivianGo Wear is a community build. It is not made by, endorsed by, or affiliated with Rivian Automotive. Rivian, R1T, and R1S are trademarks of Rivian Automotive, LLC.
>
> **Credit:** The app was created by **D'Andre Browning** and first shared with the community on r/Rivian. This repository is an unofficial home for its releases, maintained so the app has a stable download page with explained changes. If you are the author and want control of this repo, or want it removed, open an issue and it will be handed over or taken down, no questions asked.

## What it does

**Status at a glance**

- Battery state of charge, estimated range, and odometer
- Charging state and your charge limit
- All four tire pressures
- Every closure: doors, frunk, tailgate, charge port, gear tunnel, windows
- A Wear OS tile ("Rivian Status") with the headline numbers, refreshed on a sensible cadence (the app spaces its fetches so it is not hammering Rivian's servers)

**Remote commands** (sent through Rivian's cloud, with a direct path where supported)

- Lock and unlock
- Start and stop charging, set the charge limit, open and close the charge port
- Climate on and off, set temperature, defrost
- Pet mode
- Driver and passenger seat heating and cooling, heated steering wheel
- Open and close the frunk and tailgate, gear tunnel doors, and windows

**Watch-as-key**

- Enroll the watch itself as a vehicle key (it registers under the name "RivianGo Wear")
- Bluetooth Low Energy pairing and bonding with the vehicle, with signed commands from the watch
- Note: the current build's Bluetooth key code speaks the **Gen 1** protocol. Gen 2 key support is untested.

**Sign-in**

- Sign in with your Rivian account directly on the watch, including multi-factor authentication
- Or receive an existing session from a paired phone over the Wearable Data Layer

## Requirements

- A Wear OS watch. The app is fully standalone: no phone companion app is required or included. Minimum Android API 26 (Wear OS 2.x era hardware and up); it is built against API 37.
- A Rivian account with a vehicle on it.
- For watch-as-key: a Gen 1 Rivian within Bluetooth range of the watch.

## Install

RivianGo Wear is not on the Play Store. You install the APK directly onto the watch:

1. Download the latest APK from the [Releases](../../releases) page.
2. On the watch: Settings, System, About, then tap the build number seven times to unlock Developer options.
3. In Developer options, enable **ADB debugging** and **Debug over Wi-Fi**, and note the watch's IP address.
4. From a computer on the same Wi-Fi network:

   ```sh
   adb connect <watch-ip>:5555
   adb install RivianGo_Wear_1.0.apk
   ```

   Phone apps such as Wear Installer can do the same thing without a computer.
5. Open the app on the watch and sign in with your Rivian account.

**Verify your download.** Every release lists the APK's SHA-256 checksum in its notes. Compare it before installing:

```sh
sha256sum RivianGo_Wear_1.0.apk
```

## Permissions, and why each one exists

| Permission | Why the app needs it |
| --- | --- |
| Internet | Talks to Rivian's API to fetch status and send commands |
| Bluetooth (scan, connect, advertise, legacy) | The watch-as-key Bluetooth link to the vehicle |
| Location (fine, coarse, and background) | Android requires location permission for Bluetooth scanning; background access supports proximity key behavior while the app is not open |
| Wake lock | Keeps a command or key exchange from being cut off mid-flight |
| Ignore battery optimizations | Keeps the key and status services alive under Wear OS power management |

The app requests **no** access to contacts, messages, calls, storage, camera, microphone, or notifications.

## Privacy and security

This section is based on a static analysis of the shipped 1.0 APK (manifest, permissions, code, and network configuration), not on promises:

- **One server.** The only backend the app talks to is Rivian's own GraphQL gateway at `rivian.com`. Your credentials, tokens, VIN, and vehicle telemetry move between the watch and Rivian, nowhere else.
- **No trackers.** The build contains no analytics, advertising, or crash-reporting SDKs, and no third-party endpoints.
- **No cleartext traffic.** The app does not enable cleartext (HTTP) communication.
- **Not debuggable, no embedded credentials.** The release build has debugging off and ships no hardcoded keys or tokens.
- **Signing.** The app is signed with the author's self-signed certificate (CN=D'Andre Browning; certificate SHA-256 `f6374167227e101d96507f47f0c6bd5e615f1b1d668624942816392e9c73d558`). Android only accepts an update if it is signed with this same key, so keep downloads to releases published here and check the checksum.
- **Plain talk on limits.** Sign-in tokens are stored in the app's on-watch data store; anyone with unlocked access to your watch should be treated as having access to your vehicle controls, the same as a phone key. The code is not obfuscated, which is good for community inspection and worth knowing.

## Known limitations in 1.0

- Watch-as-key Bluetooth code targets Gen 1 vehicles; Gen 2 is untested.
- The package name is still the development default (`com.example.riviango`). Cosmetic, but it means a future rename would break in-place updates.
- Session sync from a phone is supported on the watch side; the sending phone component is not part of this build, so most people will sign in on the watch itself.

## Releases and changes

Releases live on the [Releases](../../releases) page. Every release ships with:

- The APK, named with its version
- The APK's SHA-256 checksum
- **Explained changes:** what is new, what is fixed, and anything you should know before updating, in plain language

The running history is also kept in [CHANGELOG.md](CHANGELOG.md).

### Current release

**v1.0.0** (initial public release, December 2026): the full feature set above. APK SHA-256: `c3e4b0d5f5690cfb92465107aed32198dd4a4fb3929f38e0bef89ae88895f781`

## Reporting problems

Open an issue with your watch model, vehicle year and generation, and what the app showed when things went wrong. Do not post your VIN, account email, or any token in an issue.

## License and ownership

The app and its code belong to its author. This repository redistributes the author's public community build for convenience, with credit, and asserts no rights over the app itself. The documentation in this repo (README and changelog) may be reused freely.
