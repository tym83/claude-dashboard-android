# Claude Dashboard for Android

An Android app for [claude-dashboard](https://github.com/tym83), a local web dashboard of Claude Code projects that runs on a Mac.
The app shows the same project cards, roadmaps with checkboxes and per-project chats with Claude, and it notifies you when Claude finishes an answer.

[Русская версия](README.ru.md)

## How the connection works

The dashboard listens on `127.0.0.1` and, when the Mac has a Tailscale address, also on that address (`100.64.0.0/10`).
Tailscale is a private WireGuard network between your own devices, so the dashboard is never reachable from the internet.
On top of that, every request from the phone carries a device token:

1. In the dashboard on the Mac, click **Телефон** and then **Показать код привязки**. The QR code holds the Tailscale address and a one-time code that expires in ten minutes.
2. In the app, tap **Сканировать код привязки**. The app exchanges the code for a token and keeps it in its private storage.
3. The dashboard stores only a hash of the token. **Отвязать** in the same window revokes the phone immediately.

The app refuses pairing links whose address is outside the Tailscale range.

## Install

1. Install Tailscale on the Mac and on the phone and sign in with the same account on both.
2. Download `claude-dashboard.apk` from the [latest release](https://github.com/tym83/claude-dashboard-android/releases/latest) and allow installing apps from your browser when Android asks.
3. Pair the phone as described above.

## Notifications

The app checks the dashboard for finished answers every 15 minutes, the shortest interval Android allows for background work.
Notifications cover chats started from the dashboard and Claude sessions running in Terminal on the Mac.

## Build

The APK is built by GitHub Actions on every push; a `v*` tag publishes a release.
To build locally you need JDK 17, the Android SDK and Gradle 8.10:

```sh
gradle :app:assembleRelease
```

Without the `SIGNING_STORE_FILE` and `SIGNING_STORE_PASSWORD` variables the release build is signed with the debug key.

## License

Apache License 2.0, see [LICENSE](LICENSE).
