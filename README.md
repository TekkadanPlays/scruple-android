# Scruple Android

Kotlin Jetpack Compose (Material 3) Android wallet, solo miner, and node manager for Scruple.

## Local Toolchain Requirements

- **JDK 17**: `/home/barry/development/jdk-17`
- **Android SDK**: `/home/barry/Android/Sdk` (configured in gitignored `local.properties`)
- **Gradle**: `9.3.1` (via `./gradlew`)
- **AGP / Kotlin**: `9.1.0` / `2.2.20`
- **SDK targets**: `compileSdk = 36`, `targetSdk = 36`, `minSdk = 26`

## Common Commands

### Build debug APK and run all unit + Compose UI tests
```bash
JAVA_HOME=/home/barry/development/jdk-17 ./gradlew assembleDebug testDebugUnitTest
```

### Render headless Compose UI screenshots (Robolectric Native Graphics)
```bash
JAVA_HOME=/home/barry/development/jdk-17 ./gradlew testDebugUnitTest --tests "com.scruple.wallet.ui.*ScreenshotTest" --rerun-tasks
```
Screenshots are written as full-resolution PNGs to `app/build/outputs/screenshots/` (override with `-Dscruple.screenshots.dir=/path/to/dir`).

## Package Structure (`com.scruple.wallet`)

- `core/` — `crypto`, `codec`, `model`, `params`, `storage`
- `network/` — `rpc`, `node`, `dto`
- `miner/` — `pow`, `service` (foreground service + notification channel)
- `data/` — `store`, `repository`, `settings`
- `ui/` — `theme`, `wallet`, `coins`, `miner`, `node`
