# Release signing

Every release build of RivianGo Wear is signed with one shared keystore:
the **Northbrand release keystore** (alias `northbrand`).

Android treats the signing key as the app's identity. Builds signed with
different keys (for example, the per-machine debug keys) cannot update each
other and trigger install conflicts and warnings on the watch. One shared
key ends that: a build from GitHub Actions and a build from a local machine
update each other cleanly.

- Certificate SHA-256 fingerprint:
  `1A:1A:47:26:CF:83:28:F7:C4:11:B6:B8:39:F8:19:F4:67:5F:59:A8:8E:D0:75:C1:FB:B4:43:85:82:A2:A9:23`
- The master keystore and its password live in Brandon's password manager.
  Never commit the keystore or its passwords to this repo.

## GitHub Actions

The `Signed release APK` workflow reads four repository secrets:

| Secret | What it is |
| --- | --- |
| `KEYSTORE_BASE64` | The keystore file, base64-encoded |
| `KEYSTORE_PASSWORD` | The keystore password |
| `KEY_ALIAS` | `northbrand` |
| `KEY_PASSWORD` | The key password (same as the keystore password) |

Push a `v*` tag or run the workflow manually from the Actions tab. On a tag,
the signed APK is attached to that tag's GitHub release.

## Local builds (Antigravity or a dev machine)

1. Get the keystore file from Brandon.
2. Copy `keystore.properties.example` to `keystore.properties` in the repo
   root and fill in the path and passwords.
3. Build as usual: `gradle :app:assembleRelease`

`keystore.properties` and keystore files are gitignored.

## No keystore configured

Release builds fall back to the debug signing key, as they did before, so
community test builds keep working. A debug-signed build cannot update a
properly signed install (or the reverse): uninstall the old one once, then
install the signed build, and updates are clean from then on.

One exception: if `KEYSTORE_PATH` is set but the file it points at does not
exist, the build fails with an error instead of falling back. A set path
means someone meant to sign properly, and a typo should never silently
produce a debug-signed build.
