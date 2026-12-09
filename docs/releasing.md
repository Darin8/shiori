# Releasing

Every push to `main` that passes the `build` job publishes a GitHub pre-release
`v0.1.<run_number>` with a signed APK (`shiori-<versionName>.apk`). Pushing a tag
`v*` (e.g. `v1.0.0`) publishes a normal release using that version. versionCode is
`github.run_number`; versionName comes from `VERSION_NAME` (local default `0.1-dev`).

If the signing secrets are missing, the release job logs a `::warning::` naming
them and skips the release; the pipeline stays green.

## Signing secrets

Releases are signed with the keystore stored in repository secrets (Settings >
Secrets and variables > Actions). To keep updates installable over the phone's
current build, use your existing local debug keystore:

| Secret | Value |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | base64 of `~/.android/debug.keystore` |
| `SIGNING_STORE_PASSWORD` | `android` |
| `SIGNING_KEY_ALIAS` | `androiddebugkey` |
| `SIGNING_KEY_PASSWORD` | `android` |

PowerShell, copying the base64 to the clipboard:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$env:USERPROFILE\.android\debug.keystore")) | Set-Clipboard
```

Paste it into the `SIGNING_KEYSTORE_BASE64` secret.

## Trade-off

Android only installs an update over an app signed with the same key, so signing with
the debug keystore keeps books and dictionaries intact on the existing install.
Switching to a proper release key later means one uninstall (which wipes app data).

## Local builds

`./gradlew :app:assembleRelease` without the `SIGNING_*` env vars produces an unsigned
APK. Set `SIGNING_KEYSTORE_PATH`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`,
`SIGNING_KEY_PASSWORD` to sign it. Minification is off (reflection, JNI and ONNX
runtime make R8 risky).
