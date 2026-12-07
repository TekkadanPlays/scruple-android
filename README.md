# Scruple Android (`XSL` / `℈`)

A minimal, non-custodial Kotlin Jetpack Compose (Material 3) Android port of `scruple-gui` — combining a post-quantum **Scruple (`XSL`)** HD wallet, a native multi-threaded **RandomX** mobile solo miner, and a multi-profile **JSON-RPC Node Manager**.

---

## 1. Overview & Features

- **Post-Quantum SQIsign Wallet (`1 XSL = 10⁸ grains`)**
  - Bit-for-bit protocol compatibility with desktop `scruple` (`v0.0.1` frozen consensus rules): **SQIsign Round-3 Level 1** (`83 B` pubkey, `270 B` secret key, `176 B` compressed signature), domain-separated **BLAKE3-256**, canonical LEB128 wire codec, and **BIP-350 Bech32m** (`xsl1...`, `txsl1...`, `dxsl1...`) plus legacy (`xsl1:`, `xsl2:`) address support.
  - Deterministic `scruple-hd-v1` dual-chain HD derivation (even receive indices `0, 2, 4…` / odd change indices `1, 3, 5…`) with gap-limit discovery (`gap_limit = 20`) across both active UTXOs and ever-seen addresses.
  - **5-Source Bring-Your-Own-Entropy (BYOE) Wizard:** generate 24-word BIP-39 mnemonics from OS Random, 6-sided Dice rolls (`>= 99` pure), Coin flips (`>= 256` pure), Raw 64-char Hex, or Freeform Text (`>= 32 B` pure), with optional OS RNG mixing (`mix_os_rng`, enabled by default).
  - **Portable Desktop `wallet.json` Format:** reads and writes desktop-compatible `WalletFileEnvelope` v1 files encrypted with **Argon2id** (`m=19456 KiB, t=2, p=1`) + **ChaCha20-Poly1305 AEAD** (`scruple-wallet-v1:...` AAD). Supports multi-wallet switching, lock/unlock, encryption/passphrase rotation, and desktop JSON import/export.

- **Coins, Sending, Coin Control, FSS-RBF & Multisig**
  - **5-Part Balance Breakdown:** Spendable, Immature (coinbase maturity), Frozen, Pending Out (with `Clear Pending` lock reset), and UTXO counts.
  - **Send & Fee Estimation:** live recipient validation (`v1`/`v2` + network mismatch check), empty-default amount or zero-change `Send Max` (`MAX`), live mempool `Min` / `Normal` / `Priority` fee tiers (p50/p90) + custom rate, live `TxBuildPreview`, Dandelion++ privacy relay, and mandatory 2-step confirmation sheet.
  - **Coin Control & Activity:** searchable transaction history (`Mined`, `Received`, `Sent`, `Self`) with `TxDetail` inspection, **Ownership-Proven FSS-RBF** (`bump_tx`) fee bumping for unconfirmed outgoing spends, UTXO multi-select, Freeze/Unfreeze, inline labels, and sticky `Send Selected` flow.
  - **Native M-of-N `xsl2:` Multisig:** create vaults with up to 15 sorted SQIsign cosigners, refresh vault UTXOs, fund vaults, and run offline `PartialTx` JSON propose / sign / merge / finalize workflows.

- **Mobile RandomX Solo & Open Pool Miner (`scruple-pool-v1`)**
  - Native `tevador/RandomX` C++ compiled via Android NDK CMake (`arm64-v8a` AArch64 JIT + `-march=armv8-a+crypto` hardware AES, `x86_64` JIT + AES-NI/SSSE3/AVX2, `armeabi-v7a` interpreted) with automatic Android W^X (`FLAG_JIT | FLAG_SECURE` → safe interpreted fallback).
  - **Open Pool Mining (`scruple-pool-v1`):** switch seamlessly between `Solo Node` and `Pool Mining` tabs to join any community or self-hosted WebSocket pool (`ws://` / `wss://`, zero pool lock-in, optional custom payout address override) **without running a full node on your phone**. Includes live share/diff/pending/paid telemetry, `Best Roll` tracking, and automatic reconnect.
  - Continuous and `Mine 1 Block` solo modes, thread count slider, 1-second hashrate telemetry, 200 ms tip-change watcher + 45 s template refresh, and **non-burning rotating unused even receive addresses** (only committed and labeled `"Mined block #<height>"` when a block is actually accepted).
  - **Light Mode (~256 MB RAM)** default with RAM-gated **Full-Memory Mode (~2 GB)** (`>= 6 GB` total device RAM), running inside a `dataSync` Android **Foreground Service** with live Pause/Resume/Stop notification actions, `Require Charging`, and `PowerManager` thermal throttle guards.

- **Chain & Mining Visualizer Tab (`v0.0.4.1` Parity)**
  - Mirrors `scruple-gui`: 2×2 KPI strip (`Your Hashrate`, `Network Hashrate`, `Est. Time / Block`, `Avg Cadence`), Block Pulse bar with coinbase maturity countdowns, Poisson Mining Odds Radar (`1 hr`, `24 hrs`, `7 days`) + `Best Roll`, 60-block Network Hashrate sparkline, LWMA Cadence bar chart, and Recent Miner Dominance.
  - Full `v0.0.4.1` protocol/policy parity (`MAX_STANDARD_TX_OUTPUTS = 64`, `vm-2294.lnvps.cloud:18333` mainnet seed, updated embedded node `NodeContextConfig` from `TekkadanPlays/scruple`).

- **Multi-Profile JSON-RPC Node Manager**
  - Full client for all **17 Scruple JSON-RPC endpoints** over HTTP/1.1 `POST /` with fixed `Content-Length` (never chunked), `__cookie__` authentication, and transparent 1,000-address batching for `utxos` and `seen_addresses`.
  - Saved node profiles (Mainnet / Testnet / Devnet), connection tester, chain/header height & sync progress, genesis & Epoch-0 RandomX seed viewer, recent blocks, live mempool & fee tiers, active IN/OUT peers (`Add Peer`), and ban list (`Unban`).
  - Minimal forest-obsidian Dark theme (default), crisp alabaster Light theme, and System theme support with tabular numerals (`tnum`) and vector `℈` glyph rendering.

---

## 2. Architecture & Package Map

```text
scruple-android/
├── app/
│   ├── build.gradle.kts                 # AGP 9.1.0, Kotlin 2.2.20, Compose BOM, NDK CMake, host JNI test hook
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml      # Permissions, MainActivity, MinerForegroundService (dataSync)
│       │   ├── cpp/                     # tevador/RandomX C++ + CMakeLists.txt + randomx_jni.cpp + build-host.sh
│       │   ├── jniLibs/                 # Prebuilt Android libscruple_sqisign.so (arm64-v8a, armeabi-v7a, x86_64)
│       │   ├── res/                     # Brand vector drawables (ic_scruple_*), adaptive icons, dark-first theme
│       │   └── java/com/scruple/wallet/
│       │       ├── ScrupleApplication.kt  # Process-wide AppContainer init, notification channel, node polling
│       │       ├── MainActivity.kt        # Edge-to-edge theming, FLAG_SECURE, Android 13+ notification permission
│       │       ├── ScrupleApp.kt          # 5-tab Material 3 NavigationBar shell (Wallet, Coins, Mine, Visualizer, Node)
│       │       ├── core/
│       │       │   ├── params/            # Network, NetworkParams, ScrupleConstants, genesis & epoch math
│       │       │   ├── codec/             # HexCodec, strict LEB128, ProtocolCodec, U256 & integer LWMA-1
│       │       │   ├── crypto/            # SqisignNative (JNI), Blake3, AddressCodec, Bip39, ByoeEntropy,
│       │       │   │                      # ScrupleHd, MerkleTree, WalletEnvelopeCrypto (Argon2id + ChaCha20-Poly1305)
│       │       │   ├── model/             # Immutable domain models, WalletData, PartialTx ([0..255] byte arrays)
│       │       │   └── tx/                # Sighash, FeeEstimator, CoinSelector, WalletManager, RbfBuilder, MultisigBuilder
│       │       ├── network/
│       │       │   ├── dto/               # Kotlinx Serialization DTOs for all 17 RPC endpoints + [0..255] serializers
│       │       │   ├── rpc/               # OkHttp HTTP/1.1 fixed-Content-Length ScrupleRpcClient + 1,000-addr batching
│       │       │   └── node/              # Multi-profile NodeManager, polling StateFlow, FeeRateTiers
│       │       ├── miner/
│       │       │   ├── pool/              # Open scruple-pool-v1 WebSocket wire protocol (ULong-safe) & URL validator
│       │       │   ├── pow/               # RandomXNative (JNI), RandomXHasher, MemoryGuard, PowTarget
│       │       │   ├── service/           # MinerForegroundService, MinerNotification, WakeLock, thermal/battery guards
│       │       │   └── MinerController.kt # Multi-threaded solo + pool miner, 1s hashrate sampler, best roll, 200ms tip watcher
│       │       ├── data/
│       │       │   ├── store/             # FileWalletStore (atomic 0600 wallets/*.json, secret zeroization)
│       │       │   ├── settings/          # DataStore Preferences SettingsRepository (profiles, theme, miner prefs)
│       │       │   └── repository/        # AppContainer, WalletRepository, MinerRepository
│       │       └── ui/
│       │           ├── theme/             # Forest-obsidian dark & alabaster light M3 themes, semantic colors, tnum type
│       │           ├── components/        # ScrupleCard, StatusPill, AmountText, SegmentedTabs, MonoAddressRow, QrCodeCard, etc.
│       │           ├── wallet/            # WalletScreen, SendSheet, ReceiveSheet, WalletOnboardingSheet (BYOE/BIP-39)
│       │           ├── coins/             # CoinsScreen (Activity + TxDetail/RBF, UTXOs Coin Control, Addresses, Multisig)
│       │           ├── miner/             # MinerScreen (Solo/Pool tabs, saved pools, telemetry, RAM gate, event log)
│       │           ├── visualizer/        # VisualizerScreen (KPIs, Block Pulse, Poisson Odds, 60-block charts, dominance)
│       │           ├── node/              # NodeScreen (profiles, chain overview, blocks, mempool, peers, settings)
│       │           └── MainViewModel.kt   # Unified UI state mapper & action dispatcher
│       └── test/java/com/scruple/wallet/  # Protocol vectors, native JNI parity, MockWebServer RPC, miner, repo & screenshot tests
├── native/
│   ├── sqisign-jni/                     # Pure-Rust JNI cdylib (sqisign-rs 0.6.1 + rand_chacha 0.3.1) + build-android.sh
│   ├── scruple-node-jni/                # Embedded Scruple Rust full node JNI cdylib (fetches scruple from GitHub) + build-android.sh
│   └── host-libs/                       # Host Linux x86_64 .so libs loaded by JVM unit tests via java.library.path
└── gradle/                              # Gradle 9.3.1 wrapper + libs.versions.toml version catalog
```

---

## 3. Prerequisites & Build Instructions

### Local Toolchain Requirements

| Component | Version / Path |
| --- | --- |
| **JDK** | JDK 17 (e.g. `JAVA_HOME=/home/barry/development/jdk-17`) |
| **Android SDK** | Platform `android-36`, Build-Tools `36.0.0` (`compileSdk = 36`, `targetSdk = 36`, `minSdk = 26`) |
| **Android NDK** | `27.0.12077973` |
| **CMake** | `3.22.1` (Android SDK CMake for NDK builds; host `cmake` + `g++`/`clang++` for host JVM test lib) |
| **Gradle** | `9.3.1` via `./gradlew` (AGP `9.1.0`, Kotlin `2.2.20`) |
| **Rust (for rebuilding SQIsign JNI)** | `rustup` targets: `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`, `x86_64-unknown-linux-gnu` |

Ensure `local.properties` (gitignored) points to your Android SDK:

```properties
sdk.dir=/home/barry/Android/Sdk
```

### Rebuilding Native JNI Libraries

Android `libscruple_randomx.so` ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`) are compiled automatically by Gradle `externalNativeBuild` (CMake). To rebuild the Rust SQIsign libraries or the host Linux `.so` libraries used by JVM unit tests:

```bash
# 1. Build libscruple_sqisign.so for arm64-v8a, armeabi-v7a, x86_64 + host Linux x86_64
./native/sqisign-jni/build-android.sh

# 2. Build libscruple_node.so (embedded full node) for arm64-v8a, x86_64, armeabi-v7a + host Linux x86_64
#    Pulls `scruple` directly from https://github.com/scruple-money/scruple.git (branch `master`) — no sibling repo required.
./native/scruple-node-jni/build-android.sh

#    Optional: override with a local checkout during node development:
#    SCRUPLE_LOCAL_PATH=/path/to/scruple ./native/scruple-node-jni/build-android.sh

# 3. Build host Linux x86_64 libscruple_randomx.so for JVM unit tests
JAVA_HOME=/home/barry/development/jdk-17 ./app/src/main/cpp/build-host.sh
```

Host libraries are placed in `native/host-libs/` and automatically added to `java.library.path` by `app/build.gradle.kts` during `testDebugUnitTest`.

### Build, Test & Headless Screenshots

```bash
# Build debug APK (compiles CMake RandomX + packages both .so libraries for all 3 ABIs)
JAVA_HOME=/home/barry/development/jdk-17 ./gradlew assembleDebug

# Run the complete unit, native JNI parity, MockWebServer RPC, miner, repository, and UI test suite
JAVA_HOME=/home/barry/development/jdk-17 ./gradlew testDebugUnitTest

# Render headless 411x891dp Compose UI screenshots via Robolectric Native Graphics (no emulator required)
JAVA_HOME=/home/barry/development/jdk-17 ./gradlew testDebugUnitTest \
  --tests "com.scruple.wallet.ui.*ScreenshotTest" --rerun-tasks
```

- Debug APK output: `app/build/outputs/apk/debug/app-debug.apk` (verify packaged native libs with `unzip -l app/build/outputs/apk/debug/app-debug.apk | grep '\.so$'`).
- Screenshot PNG output: `app/build/outputs/screenshots/` (override directory with `-Dscruple.screenshots.dir=/path/to/dir`). Note that Robolectric runs against `@Config(sdk = [34])` for JDK 17 compatibility.

---

## 4. Connecting to a Scruple Node (`scrupled`)

Scruple Android operates primarily as a **non-custodial remote JSON-RPC client** while keeping all keys, seeds, SQIsign signing, and coin selection strictly on-device.

### Default Network Ports & Address Prefixes

| Network | Default RPC Port | Default P2P Port | Bech32m HRP | P2P Magic |
| --- | --- | --- | --- | --- |
| **Mainnet** | `18332` | `18333` | `xsl` (`xsl1...`) | `XSL1` |
| **Testnet** | `28332` | `28333` | `txsl` (`txsl1...`) | `XSLT` |
| **Devnet** | `18332` | `18333` | `dxsl` (`dxsl1...`) | `XSLD` |

### Authentication & Transport

1. **Cookie Auth (`__cookie__`):** Every `scrupled` RPC request requires the 64-character hex token from `<data-dir>/.cookie` (regenerated on every node restart). Paste this token into the Node Profile's **Cookie / Auth Token** field; `ScrupleRpcClient` sends `Authorization: Basic base64("__cookie__:<token>")` (or `X-Scruple-Cookie` depending on auth mode).
2. **TLS vs LAN/Loopback HTTP:**
   - For remote nodes over the internet, terminate TLS behind a reverse proxy (`https://node.example.com`) or connect over a private WireGuard / Tailscale tunnel.
   - Non-loopback plaintext `http://` URLs are supported for local LAN/VPN nodes (`usesCleartextTraffic="true"`), and the Node screen displays an explicit plaintext-HTTP warning banner whenever a non-loopback `http://` profile is active.
   - On an Android Emulator connecting to a node running on the host machine, use `http://10.0.2.2:18332` (Mainnet/Devnet) or `http://10.0.2.2:28332` (Testnet).
3. **HTTP/1.1 Fixed `Content-Length`:** `scrupled` rejects `Transfer-Encoding: chunked`. `ScrupleRpcClient` always serializes JSON bodies to a byte array with an explicit `Content-Length` header and automatically chunks `utxos` and `seen_addresses` queries into batches of `<= 1,000` address hashes.

---

## 5. Security & Mobile Mining Notes

### Wallet & Key Security

- **On-Device Key Custody & Zeroization:** Secret keys (`270 B` SQIsign), BIP-39 mnemonics, and passphrases never leave the device. Wallet files are written atomically with `0600` permissions inside app-private storage (`filesDir/wallets/`) with `android:allowBackup="false"`, and key/passphrase byte buffers are zeroized on lock and cleanup.
- **Screen-Capture & Clipboard Hardening:** `MainActivity` applies `WindowManager.LayoutParams.FLAG_SECURE` when **Screen-Capture Protection** is enabled in Settings and automatically while displaying sensitive 24-word backup / seed flows. Mnemonic backup disables clipboard copying; copied addresses and exports are tagged `EXTRA_IS_SENSITIVE` on Android 13+ (API 33+).
- **Desktop Compatibility Guardrail:** `KeyRecord.address` inside `wallet.json` is preserved in canonical legacy `xsl1:<64-hex>` format so exported wallet files pass desktop `scruple` load validation verbatim, while user-facing UI screens display checksummed Bech32m (`xsl1...` / `txsl1...` / `dxsl1...`).

### Mobile RandomX Mining Constraints

- **Light Mode Default (~256 MB RAM):** Safe on all 4 GB+ Android devices; hashes fast enough to mine Devnet blocks in seconds and Testnet blocks in ~30–90 s on modern ARM64 phones.
- **Full-Memory Mode (~2 GB Dataset):** 5–10× faster, but gated by `MemoryGuard` (`ActivityManager.MemoryInfo`) behind **>= 6 GB total device RAM** to avoid Android's `lmkd` (Low Memory Killer Daemon) terminating the process on memory-constrained devices.
- **Android W^X & Hardware Protections:** `libscruple_randomx.so` probes 1-page `RW → RX` `mprotect` and uses `RANDOMX_FLAG_JIT | RANDOMX_FLAG_SECURE` (never `RWX`), automatically falling back to interpreted mode on devices with strict SELinux JIT restrictions.
- **Thermal, Battery & Background Safety:** Mining runs in `MinerForegroundService` (`foregroundServiceType="dataSync"`), holds a partial `WakeLock` strictly while actively hashing, supports a **Require Charging** guard, and listens to Android `PowerManager` thermal status to auto-pause on `THERMAL_STATUS_SEVERE` or higher.
