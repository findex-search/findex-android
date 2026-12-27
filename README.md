<p align="center"><img src="assets/banner.svg" alt="findex for Android" width="100%"></p>

<p align="center"><a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="License: MIT"></a> <img src="https://img.shields.io/badge/Rust-1.97-b7410e?logo=rust&logoColor=white" alt="Language"> <img src="https://img.shields.io/badge/Android-11%2B-3ddc84?logo=android&logoColor=white" alt="Android 11+"> <img src="https://img.shields.io/badge/status-alpha-orange" alt="Status: alpha"> <a href="https://findex-search.github.io"><img src="https://img.shields.io/badge/docs-findex-search.github.io-2563eb" alt="Docs"></a> <img src="https://img.shields.io/badge/AI--assisted-yes-8b5cf6" alt="AI-assisted"></p>

# findex for Android

The findex Android app: indexes the phone's storage and syncs it to your findex Server (Rust Agent via UniFFI, Kotlin UI).

Part of **[findex](https://github.com/findex-search)**, a self-hosted, multi-device file search: Agents on Windows, Linux and Android report their files to one Server, which you search from a web UI, the CLI, AI assistants (MCP) or the Everything app (works with the Everything app by voidtools).

> [!NOTE]
> ## Install
>
> <img align="right" width="150" src="docs/fdroid-qr.png" alt="QR code: add the F-Droid repository">
>
> ### [F-Droid](https://fdroid.link/#https://fdroid.minopia.de/fdroid/repo?fingerprint=6F9F2C2D1C3961C60CDD524F8C23538EE2D1455379D4BD7A6E6CF527E416C949) (recommended)
>
> Scan the code or [open this link](https://fdroid.link/#https://fdroid.minopia.de/fdroid/repo?fingerprint=6F9F2C2D1C3961C60CDD524F8C23538EE2D1455379D4BD7A6E6CF527E416C949) on your device, tap **Add repository**, then install **findex**. F-Droid tells you about updates.
>
> ### [Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/findex-search/findex-android)
>
> [Add findex](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/findex-search/findex-android) to get updates straight from GitHub.
>
> ### [APK](https://github.com/findex-search/findex-android/releases/latest)
>
> Download `findex-android-<version>-universal.apk`, or the smaller `arm64-v8a` file for most phones. Open it and allow installing from that source. You have to update it yourself.
>
> **Coming from 0.9.3 or older?** Uninstall it first, because the signing key has changed.
>
> <details>
> <summary>Add the F-Droid repository by hand</summary>
>
> In F-Droid, open the repository list, tap **+** and enter `fdroid.minopia.de`. The fingerprint must match:
>
> ```
> 6F9F2C2D1C3961C60CDD524F8C23538EE2D1455379D4BD7A6E6CF527E416C949
> ```
>
> This is the developer's own repository, not the official F-Droid one. It also has other apps by the same developer.
>
> </details>

Needs Android 11 or newer.

## Use

1. On the Server: `findex-server enroll alex phone wss://findex.example/api/v1/sync`.
2. In the app: enter the code, grant **All files access**.
3. **Sync** tab: pick an access level and what to sync. Each level reaches everything below it:

   | Level | Needs | Adds |
   | :--- | :--- | :--- |
   | Normal | All files access | Shared storage, SD cards, USB drives |
   | ADB (Shizuku) | [Shizuku](https://shizuku.rikka.app) running and findex allowed in it | Other apps' folders: `Android/data`, `Android/obb` |
   | Root | A root manager that grants `su` | The data partition (`/data`): app data, system settings |

   With ADB or root, a small helper (`libfindex_scan.so`) walks the folders with those rights
   and streams the result back to the app. The helper only reads the filesystem: the Device
   Credential and the network stay in the app. If the chosen level isn't available at sync time
   (Shizuku stopped), the run syncs nothing rather than less, so nothing gets deleted.
4. The app syncs in the background every 6 hours (1–24 in **Settings**); **Sync now** runs a
   full-speed sync as a short foreground job. **Settings** also holds the battery rules for
   background syncs: only while charging (starts after 10 min on the charger, stops after 5 min
   unplugged, so replugging or switching power banks doesn't trigger syncs) and a minimum
   battery level with a resume margin (both on: both must allow a sync). **Sources** lists your Devices and their Volumes (admins: all).
5. **Search** tab: log in once with your findex user name and password. The app trades them for
   an API Token (kept encrypted with an Android Keystore key, never the password) and searches all
   your Devices. Results on this device open in the app of your choice; others show their full
   path to copy.

### Automation (Tasker, MacroDroid, …)

Switch on **Settings → Automation → Allow automation apps** first; until then everything below
is ignored, since any app on the phone can send these.

- **Tasker plugin:** Action → Plugin → findex → Sync now, Stop sync or Search (query may use
  Tasker variables).
- **Intents** (package `dev.findex.agent`):

  | Action | Send as | Effect |
  | :--- | :--- | :--- |
  | `dev.findex.agent.action.SYNC_NOW` | broadcast | Starts a full-speed sync |
  | `dev.findex.agent.action.STOP_SYNC` | broadcast | Stops the running sync; it resumes later |
  | `dev.findex.agent.action.SEARCH` + extra `query` | activity | Opens Search with the query |
  | same | broadcast | Posts a notification that opens it (Android blocks background windows) |

- **Event:** after every sync the app broadcasts `dev.findex.agent.event.SYNC_FINISHED` with
  extras `ok` (boolean) and `text`.

Example: `adb shell am broadcast -a dev.findex.agent.action.SYNC_NOW -n dev.findex.agent/.AutomationReceiver`

Only file names, sizes and dates leave the phone. The Device Credential is excluded from
backups and device transfers.

## Development

### Build

Needs the Android SDK with NDK 27, JDK 17+, Rust with the `aarch64-linux-android` and
`x86_64-linux-android` targets, and `cargo-ndk`:

```sh
ANDROID_HOME=... JAVA_HOME=... scripts/build-android.sh release
```

The script builds the Rust library and helper for `arm64-v8a` and `x86_64`, generates the UniFFI
bindings, then runs Gradle's assemble, lint (warnings are errors) and unit tests. The APK lands in
`android/app/build/outputs/apk/release/`.

### Demo mode

For screenshots and demos, start the app with the `demo` extra:

```sh
adb shell am start -n dev.findex.agent/.MainActivity --ez demo true
```

It shows made-up Devices (`laptop`, `nas`, `phone`, owner `alex`), Results and Sources, and the
server as `findex.example`. Nothing goes to the network, sync is off, and the enrollment, token
and settings are left untouched. It is never saved: force-stop the app (or launch it without the
extra) to get back to normal.

## Docs

Architecture, glossary, threat model and operations: **https://findex-search.github.io**

> [!NOTE]
> **AI disclosure.** findex is written largely by AI coding agents (Claude, Codex) under the
> direction and review of a human maintainer. Every change goes through strict lints, tests and
> independent AI audits before release, but read the code and keep backups before you trust it
> with your data.

## License

MIT. See [LICENSE](LICENSE).
