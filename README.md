# NovaVM

**NovaVM** is an open-source, VMOS Pro–style full-system virtual machine host for Android. It runs a complete Android / Linux guest OS inside the local sandbox on your phone, with its UI, documentation, and default copy in **English**.

Its design draws from two technical approaches:

- [Vectras VM Android](https://github.com/vectras-vm/vectras-vm-android) — a mature approach to hosting full guest systems on Android with QEMU, providing VNC/RFB display output and shared directories;
- Android Virtualization Framework (AVF) and pKVM — the official protected virtual machine framework introduced in Android 13+, enabling hardware-virtualized guest execution on supported devices.

## Key Features

- **Dual QEMU / AVF Backends**: Automatically probes host capabilities (KVM, vhost-vsock, AVF, CPU core count, memory, primary ABI), selects the best option between QEMU (TCG software emulation or KVM acceleration) and AVF/pKVM, and allows manual overrides.
- **C++17 / JNI Native Rendering**: `libnovavm.so` handles capability detection, direct RGBA framebuffer blitting to `ANativeWindow`, QCOW2 header parsing, sparse image creation, and guest process signal control. All native calls have JVM fallbacks on the Kotlin side, allowing repository and engine unit tests to run directly on desktop.
- **Multi-Instance & Snapshots**: Manage any number of VM instances in parallel, with cloning, QMP `savevm` / `loadvm` snapshot creation and rollback, plus per-instance launch arguments, logs, and shared directories.
- **Fullscreen + Picture-in-Picture (PiP) + Floating Window / Bubble**: Fullscreen `SurfaceView` display, system PiP, a draggable and resizable `TYPE_APPLICATION_OVERLAY` floating window, and a collapsible floating-bubble mini mode.
- **Virtual Hardware & Device Spoofing**: Configurable CPU cores, RAM, disk, resolution, DPI, refresh rate, and GPU mode (VirtIO-GPU / ramfb / software rendering). Brand, manufacturer, model, device codename, board, IMEI, Android ID, Wi-Fi MAC, and Build Fingerprint can be randomized in one tap or spoofed from presets, then written via `resetprop` and QEMU SMBIOS.
- **VirtIO-9p File & APK Transfer**: Exchange files between host and guest over a 9p shared directory; APKs are staged separately with auto-generated `install_apks.sh` and `adb connect` / `adb install` commands.
- **Root / Xposed Boot Injection**: Toggles for Magisk / `su`, LSPosed framework, SELinux Permissive, and MagiskHide, injected during guest boot via `novavm_boot.sh`; supports importing Magisk / LSPosed module ZIPs.
- **Mock GPS (Virtual Location)**: Built-in city presets, coordinate radar, real-time joystick, and step-based positioning. Outputs standard **NMEA-0183** sentences (GPGGA / GPRMC / GPGSA, etc.) and `apply_location.sh`, ready for direct injection into the guest via `adb emu geo fix`.

## Module Structure

```
app/src/main/jni/                 Android.mk, Application.mk, novavm_jni.cpp (C++17)
app/src/main/java/com/novavm/app/
  data/                           @Serializable data models, VM repository, open-source image catalog
  engine/                         NativeEngine, HostCapabilities, QEMU/AVF backends,
                                  QMP client, RFB client + boot console renderer,
                                  VmInstanceManager (instance & snapshot state machine)
  location/                       Mock GPS engine, NMEA-0183 generator, coordinate math
  root/                           resetprop / Root / Xposed / SELinux boot script generation
  transfer/                       Host <-> guest shared directory & APK staging
  overlay/                        Fullscreen display Activity, floating window Service, render pipeline
  ui/                             Jetpack Compose UI (Home, Create, Image Library, Transfer, Details)
app/src/test/java/                JVM unit tests (no Robolectric dependency)
```

## Local Build & Testing

Prerequisites:

- JDK 17
- Android SDK: `compileSdk 34`, build-tools `35.0.0`, NDK `28.2.13676358`
- Gradle 8.9 (using the included wrapper)
- No CMake required: the native layer is built with `ndk-build`

First, create `local.properties`:

```properties
sdk.dir=/path/to/android-sdk
```

Then build and run all unit tests:

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk

./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Windows (PowerShell):

```powershell
$env:JAVA_HOME = "E:\bg\jdk-17.0.19.10-hotspot"
$env:ANDROID_HOME = "E:\dev\android-sdk"

.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

The output APK is located at `app/build/outputs/apk/debug/app-debug.apk`. The test report is located at `app/build/reports/tests/testDebugUnitTest/index.html`.

## Running on a Physical Device

1. Install onto an Android 8.0+ device with `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
2. Grant notification permission on first launch; to use the floating window, also grant the "Display over other apps" permission.
3. The home screen displays host virtualization capabilities (CPU cores, memory, ABI, KVM, AVF, and QEMU readiness).
4. Tap **Quick Create** to provision a default Pixel 8 Pro–spec VM, or open **Create VM** to customize architecture, backend, hardware, device spoofing, location, and Root settings.

## Importing Open-Source ROMs & QEMU Runtime

- **Import Images**: In the **Image Library**, tap **Import Local Image (SAF)**, pick a `.qcow2` / `.img` / `.iso` file, and specify the guest architecture (`ARM64` / `X86_64`). The image is copied to the app's private directory `filesDir/novavm/roms/images/`, with automatic QCOW2 magic and virtual size detection.
- **Built-in Catalog**: The **Image Library** also lists freely redistributable open-source images (Android-x86, BlissOS, LineageOS GSI, AOSP Cuttlefish, Alpine Linux, Debian GNU/Linux) with version, size, license, and official download URLs.
- **QEMU Runtime**: Once the ABI-matching `qemu-system-aarch64` / `qemu-system-x86_64` binary and its dependencies are placed in the app sandbox, `VmInstanceManager` automatically assembles the full `argv` and launches the process. If no QEMU binary is detected, the app falls back to an interactive boot console on the same RGBA surface so the UI remains usable.
- **Guest Directory Layout**: Disk images live in `filesDir/novavm/vms/<vmId>/`, the VirtIO-9p share is exported at `shared/`, APKs are staged in `shared/apks/`, and boot logs are written to `logs/launch.log`.

## Downloads

For the latest builds and release history, see [GitHub Releases](https://github.com/fenzirong/NovaVM/releases).

## License

This project is released as open source. Each entry in the built-in image catalog lists its original license; please follow the distribution terms of the respective upstream projects.
