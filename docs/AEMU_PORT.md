# Porting the AEmulator Plus engine into NovaVM

## Decisions (owner-approved)

- **Base:** NovaVM keeps its UI, navigation, ROM catalogue, QEMU backend and
  package name. The AEmulator engine is integrated underneath it.
- **Scope:** full engine — Android 1.0–17, ARM32/ARM64/x86 guests, native
  runner, qemu-user translators, binder/property/framebuffer/HAL stand-ins,
  importer, snapshots, VPN/GL debugger/OTA.
- **First guest:** Android 12 (API 31), not ColorOS 17. The engine already has
  `libaemu64_31.so`, `Kernel64.A12` (`Kernel64.kt:418`) and the `n64-31`,
  `n64-31-gsi` / `n64-31-own` asset sets. ColorOS 17 (`n64-37`) comes later.
- **License:** GPL-3.0 for the combined work. `LICENSE`, `NOTICE.md` and
  `NOTICE-AEMULATOR.md` must ship with every build.

## Why this is a port, not a merge

AEmulator Plus is ~90k lines of Kotlin/Java, ~221k lines of native C, 519 MB of
engine assets and 43 MB of prebuilt `lib*.so` executables. Its `app` module is a
`com.android.application` with its own launcher activities, resources and
`applicationId = app.aemu.plus`. NovaVM is also an application module. Two
application modules cannot simply be depended upon by one another.

The engine's guest model is also different: AEmulator boots an *unpacked
filesystem tree* (`VmPaths.root`), with `image.json`, guest properties, binder
sockets and `dev/graphics/fb0`. NovaVM boots *disk images* via `romPath` and
`-drive`/`-kernel`. A rootfs import path must be added alongside disk-image
import.

## Target architecture

```
NovaVM app (UI / navigation / ROM catalogue / VmRepository)
        |
        +-- VmBackendType.AEMU  (new)
        |       |
        |       +-- AemuBackend : VmBackend
        |             translates VmProfile -> GuestImage + VmPaths
        |             starts GuestVm services via the engine bridge
        |
        +-- AemuEngineBridge   (thin Kotlin facade)
                starts/stops guest, exposes logcat, framebuffer and input
                maps AEmulator fb0 -> NovaVM VmDisplayPipeline
```

Keep the AEmulator sources in their original `app.aemu` package so that the
engine stays byte-for-byte close to upstream. Wrap them with a facade instead
of rewriting them into `com.novavm.app` packages.

## Integration phases

Each phase ends with a buildable commit and, where possible, a test.

1. **Foundation** (this branch)
   - GPL-3.0 `LICENSE`, attribution notices, this plan.
   - Decide vendoring mechanism (submodule vs. subtree vs. library fork).
2. **Engine module**
   - Convert an AEmulator fork into an Android library module: remove launcher
     intent filters, keep `namespace = "app.aemu"`, expose a bridge API.
   - Bring native libs (`libaemu64_*.so`, qemu-user translators, `dhdrun`,
     binderd, GL/Vulkan bridges) and engine assets into NovaVM's APK.
   - Verify the app installs and the native libraries are extracted/executable.
3. **First guest — Android 12**
   - Import an already-working Android 12 rootfs (the user has one) using the
     engine's existing `n64-31` profile.
   - Start `libaemu64_31.so` from NovaVM and capture real logcat + fb0 frames.
   - Acceptance: `sys.boot_completed=1` and a frame rendered by NovaVM.
   - Only after this works, repeat with ColorOS 17 / `n64-37`.
4. **Backend wiring**
   - `VmBackendType.AEMU`, `AemuBackend`, `AemuEngineBridge`.
   - Map NovaVM VNC/QMP UI onto the engine's frame socket and input socket.
   - Status must reflect real guest process liveness, never a synthetic pill.
5. **Full feature parity**
   - Rootfs importer, all Android API profiles, x86/ARM32 translators.
   - Snapshots, VPN hub, GL/Vulkan, debugger, OTA, legacy firmware.
   - Remove duplicated NovaVM-only code that the engine supersedes.
6. **Release**
   - CI: run JVM tests, build APK, smoke-boot a small firmware image.
   - Update README, NOTICE, F-Droid/GitHub release metadata.

## Risks

- Resource name collisions between the two app modules; use a resource prefix
  or keep engine resources inside the library module.
- AEmulator targets SDK 28 (`W^X` for guest executables) and compileSdk 36;
  NovaVM targets 28 with compileSdk 34. Align before merging manifests.
- Prebuilt native ELFs are tied to AEmulator's build; treat them as a binary
  dependency with provenance, rebuildable from `qemu-x86/` sources.
- No upstream CI boots a guest today; add a smoke test before claiming parity.
- GPL compliance: every copied file must keep its licence header and dated
  modification notice.
