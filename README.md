# JsonRPCClientKMP

A single Kotlin Multiplatform client for the Rust [`json-rpc-2`](https://github.com/vsvictor/JSON-RPC-2) client and its UniFFI API. The public API and client configuration live in `commonMain`; Android calls the generated UniFFI Kotlin/JNA binding, and iOS calls the same Rust FFI through a small Swift-to-C ABI bridge.

The project is a single Gradle KMP module at the repository root. No Rust crate sources are vendored: `scripts/build-mobile.sh` fetches the selected revision from the remote GitHub repository before generating bindings and native libraries. Set `JSON_RPC_2_REF` to a compatible tag, branch, or commit to select a different revision; it defaults to the pinned upstream commit listed below.

Проєкт є одним Gradle KMP-модулем без копії Rust-коду. `scripts/build-mobile.sh` завантажує
зафіксований нижче upstream-коміт перед генеруванням прив'язок і нативних бібліотек.
`JSON_RPC_2_REF` дозволяє вибрати інший сумісний тег, гілку або коміт.

## Requirements

- JDK 17+
- Rust toolchain and `rustup`
- Xcode command-line tools
- Android SDK/NDK and `cargo-ndk` for Android builds

## Publishing to GitHub Packages

Push a version tag such as `v0.2.0` to build the Android and iOS native artifacts and
publish the KMP library to GitHub Packages. The `Publish GitHub Packages` workflow performs
both steps on macOS and uses the workflow's `GITHUB_TOKEN`; no package credentials are
stored in the repository. The same workflow can be started manually with a package version.

For local publishing, set `GITHUB_ACTOR` and `GITHUB_TOKEN` in the environment, then run:

```sh
./scripts/build-mobile.sh all
./gradlew publishAllPublicationsToGitHubPackagesRepository -Pversion=0.2.0
```

`GITHUB_TOKEN` must have `write:packages` permission. Consumers need a GitHub token with
`read:packages` permission because GitHub Packages requires authentication for downloads.

## Публікація в GitHub Packages

Надішліть тег версії, наприклад `v0.2.0`, щоб зібрати нативні артефакти Android та iOS і
опублікувати KMP-бібліотеку в GitHub Packages. Workflow `Publish GitHub Packages` виконує
обидва кроки на macOS, використовуючи `GITHUB_TOKEN` workflow; облікові дані не зберігаються
в репозиторії. Workflow також можна запустити вручну, вказавши версію пакета.

Для локальної публікації задайте `GITHUB_ACTOR` і `GITHUB_TOKEN`, а потім виконайте:

```sh
./scripts/build-mobile.sh all
./gradlew publishAllPublicationsToGitHubPackagesRepository -Pversion=0.2.0
```

Для `GITHUB_TOKEN` потрібен дозвіл `write:packages`. Для завантаження пакета споживачам
потрібен GitHub token із дозволом `read:packages`, оскільки GitHub Packages вимагає
автентифікацію.

### Android C++ runtime

The client module automatically packages `libc++_shared.so` for all four Android ABIs into its AAR. Apps depending on this module receive the runtime transitively; no app-side copy step or manual script invocation is needed.

The `prepareAndroidCppRuntime` Gradle task reads the NDK from `-PjsonRpcNdkDirectory=/path/to/ndk`, then `ANDROID_NDK_HOME`, then `ANDROID_NDK_ROOT`. If none is set, it uses Android SDK's `ndk/30.0.15729638`, the version used for the supplied native artifacts. Select the same NDK used to compile the Rust FFI when rebuilding native libraries. A missing runtime fails the build rather than producing an APK that crashes at load time.

On macOS, build platform artifacts with:

```sh
./scripts/build-android.sh
./scripts/build-ios.sh
```

Or use `./scripts/build-mobile.sh` to build both targets. The Android build produces `jniLibs` for `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64`. The iOS build produces static client archives for arm64 device and arm64 simulator. The generated UniFFI Kotlin binding is refreshed under `src/androidMain/kotlin/uniffi/json_rpc_2_ffi`.

Build the KMP module after generating native artifacts:

```sh
./gradlew assemble
./gradlew compileKotlinIosArm64 compileKotlinIosSimulatorArm64
```

## Usage

```kotlin
val client = JsonRpcClientBuilder.builder(
    transport = RpcTransport.TLS,
    host = "localhost",
    port = 12345,
)
    .caCertificatePem(serverCertificatePem)
    .serverName("localhost")
    .connect()

val resultJson = client.call("echo", """{"message":"hello"}""")
client.disconnect()
```

`call` returns the JSON-encoded `result`; `paramsJson` must be a JSON object or array, as required by the Rust FFI. `notify`, ping controls, and request-timeout configuration are available on the same client. Native blocking calls are dispatched off the caller thread.

For server-initiated notifications, collect `client.incomingMessages()`. The stream currently works with TCP, TLS, and QUIC; it emits each UTF-8 JSON message as received and stops polling promptly when collection is cancelled. Only one collector should be active per client.

The in-development binary exchange API uses the JSON-RPC-2 revision pinned below. Rebuild the
native libraries and bindings from that revision, opt in using `builder.binaryEnabled()` and call
`client.exchangeBinary(bytes)`. It exchanges raw bytes over TCP, TLS or QUIC, not JSON-RPC or
Base64. Cancelling the coroutine requests native cancellation; TCP/TLS cancellation can close
the connection, while QUIC cancels the individual stream. The gateway ingress is experimental
and the media player is not yet integrated, so this is not ready for deployment.

The sample app records connection setup stages, operation outcomes, and full error stack traces in its **Connection and error log** panel and standard output. Certificate contents and passphrases are not included in the log.

Для повідомлень, ініційованих сервером, збирайте `client.incomingMessages()`. Потік наразі працює з TCP, TLS і QUIC, передає кожне UTF-8 JSON-повідомлення та швидко зупиняється після скасування збору. Для кожного клієнта має бути не більше одного активного збирача.

API бінарного обміну перебуває в розробці й використовує зафіксовану нижче ревізію JSON-RPC-2.
Перезберіть нативні бібліотеки та прив'язки з цієї ревізії, увімкніть `builder.binaryEnabled()` і викликайте
`client.exchangeBinary(bytes)`. Передаються сирі байти через TCP, TLS або QUIC, а не JSON-RPC чи
Base64. Скасування корутини передається нативному запиту: TCP/TLS можуть закрити з'єднання,
QUIC скасовує окремий потік. Вхід шлюзу експериментальний, а медіаплеєр ще не інтегрований, тому розгортати це не можна.

## Connection monitoring and recovery

After `connect()`, the native client starts periodic transport ping/pong checks every 1000 ms by default. Configure the initial interval with `builder.pingFrequency(milliseconds)` or change it on an existing connection with `client.setPingFrequency(milliseconds)`. Setting it to `0` disables periodic checks.

A successful Pong resets the consecutive-miss counter. After 3 consecutive missed Pongs (configurable with `builder.maxMissedPongs(count)` or `client.setMaxMissedPongs(count)`), the native client makes up to 3 attempts to restore the transport. A successful restore stops these attempts and resets the counter. If all 3 attempts fail, it reconnects using the transport's original connection settings. If reconnection fails, monitoring continues and recovery is retried on subsequent failed checks. `disconnect()` stops the native monitoring task.

Each periodic ping and each restore attempt has a deadline equal to the configured ping interval, so a server that accepts a connection but never sends Pong cannot stall monitoring indefinitely. Reconnection is bounded by the client's request timeout.

In **Runtime controls**, **Log every periodic ping-pong** only controls visibility of native Ping/Pong events; it never starts a separate loop or disables recovery. Errors and recovery/reconnection events remain visible regardless of the checkbox. The panel retains the latest 500 entries. The native log buffer retains 512 entries and reports any overflow when drained. `client.takeLivenessLog()` drains these events without sending network traffic.

Native recovery, logging, bounded lifecycle, and incoming-message APIs are included in
upstream JSON-RPC-2 commit `eb0afcc5b6789bc60a79405d04d593f486a04c09`, pinned by
`scripts/build-mobile.sh`. No additional lifecycle patch is applied.

Нативне відновлення, логування, API життєвого циклу з тайм-аутами та API вхідних повідомлень
включені в коміт JSON-RPC-2 `eb0afcc5b6789bc60a79405d04d593f486a04c09`, зафіксований у
`scripts/build-mobile.sh`. Додатковий патч життєвого циклу не накладається.

### Application-owned lifecycle / Життєвий цикл під керуванням застосунку

Set `builder.pingFrequency(0uL)` to disable the native periodic ping/recovery loop when the
application owns liveness policy. `client.transportPing(timeoutMillis)` sends one transport ping
and requires a pong before its native deadline; `client.restoreConnection(timeoutMillis)` makes
one in-place restore attempt on the existing transport, without creating a new client or starting
background checks. A successful restore must be followed by a ping to verify liveness.
`builder.connectTimeout(timeoutMillis)` bounds DNS resolution and connection handshake. All
three deadlines run inside Rust, so they also bound blocking Android/iOS FFI calls. Values must be
greater than zero. Existing `transportPing()` and default automatic monitoring remain compatible.
Fallback, retry thresholds, transport upgrades, and ownership of old/candidate connections belong
to the consuming application. Rebuild both native artifacts and generated bindings after updating
these APIs.

Якщо застосунок сам керує перевіркою з'єднання, `builder.pingFrequency(0uL)` вимикає нативний
періодичний цикл ping і відновлення. `client.transportPing(timeoutMillis)` надсилає один
транспортний ping та очікує pong до нативного дедлайну; `client.restoreConnection(timeoutMillis)`
виконує одну спробу відновлення наявного транспорту без створення нового клієнта чи запуску
фонових перевірок. Після успішного відновлення потрібен ping для підтвердження працездатності.
`builder.connectTimeout(timeoutMillis)` обмежує час DNS і встановлення з'єднання. Усі три
тайм-аути виконуються всередині Rust та обмежують блокувальні FFI-виклики Android/iOS; значення
мають бути більші за нуль. Наявний `transportPing()` та автоматичний моніторинг за замовчуванням
зберігають сумісність. Резервні транспорти, пороги повторів, підвищення транспорту й закриття
старих/кандидатних з'єднань контролює застосунок. Після оновлення API потрібно перезібрати
нативні артефакти та згенеровані прив'язки.

## Certificates and platform assets

Provide certificate contents directly with `caCertificatePem`, or use `caCertificate(bytes, CertificateFormat.PEM/DER)`. DER X.509 bytes are base64-wrapped as a PEM `CERTIFICATE` block before they reach the Rust API.

```kotlin
val builder = JsonRpcClientBuilder(RpcTransport.QUIC, "localhost", 443)
    .caCertificateAsset("server-ca.der", CertificateFormat.DER)
```

For file access, use `caCertificateFile(path, format)`. These assets belong to the **application that consumes this KMP library**, not to this library's own source sets. In an Android app, place the file in the app module's `src/main/assets/` and call `JsonRpcClientKmp.installAndroidContext(applicationContext)` once before loading it. In an iOS app, add the file to the app target's **Copy Bundle Resources**; the library resolves it from the main app bundle. Filesystem paths are interpreted by the platform as native paths.

For a Compose Multiplatform app, the portable option is a shared Compose resource: place the certificate in the consuming app's `src/commonMain/composeResources/files/` (not in the library module), then pass its bytes to `caCertificateResource`. Use the generated `Res.readBytes` accessor from the module that owns the resource:

```kotlin
import jsonrpcclientkmpexample.shared.generated.resources.Res

val builder = JsonRpcClientBuilder.builder(RpcTransport.TLS, "localhost", 12345)
    .caCertificateResource(
        readBytes = { Res.readBytes("files/server-ca.der") },
        format = CertificateFormat.DER,
    )
```

For a PEM file, use `format = CertificateFormat.PEM`. The `readBytes` lambda is suspendable and can call the generated Compose `Res.readBytes` API directly.

## Transports

All 30 `FfiTransportKind` values exposed by the Rust FFI are represented by `RpcTransport`, including raw sockets, TLS/QUIC/HTTP, broker transports, and the WebSocket variants. TLS, QUIC, HTTP/3, and secure WebSocket transports use the configured CA PEM. SRT transports additionally require `srtPassphrase`; MQTT and AMQP accept `BrokerOptions`; UDP-Lite accepts checksum coverage options.

The Rust library itself limits UDP-Lite, DCCP, and SCTP (including their WebSocket variants) to Linux/Android. These enum values remain available in the common API, but connection attempts on iOS are rejected with a clear unsupported-platform error by the Rust FFI.

## Updating the Rust library

```sh
JSON_RPC_2_REF=<tag-or-commit> ./scripts/build-mobile.sh
```

The build scripts work from a clean checkout and keep the upstream client implementation external. They regenerate the native artifacts and UniFFI bindings from the chosen remote revision; do not edit generated binding sources by hand.

For mobile builds, the helper enables the upstream SRT crate's bundled mbedTLS feature in its disposable checkout, preserving SRT passphrase encryption without modifying the remote repository. It applies an Android CMake search-path patch to a disposable copy of `tstrans-srt-sys` rather than changing Cargo's registry cache. Android builds use the NDK selected by `ANDROID_NDK_HOME` (or `ANDROID_NDK_ROOT` when the former is unset).
