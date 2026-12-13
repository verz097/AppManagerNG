<!-- SPDX-License-Identifier: GPL-3.0-or-later OR CC-BY-SA-4.0 -->

<p align="center">
  <img src="docs/raw/images/icon.png" alt="AppManagerNG open package logo" height="144">
</p>

<h1 align="center">AppManagerNG</h1>

<p align="center"><a href="README.ru.md">Русский</a></p>

<p align="center">
  <strong>Understand every installed package. Take back control when you need it.</strong>
</p>

<p align="center">
  AppManagerNG brings package inspection, debloating, backups, permissions, and advanced Android tools into one app. Start without root, then choose a privileged mode when you need deeper access. This fork adds a visual component relation tree: see the services, receivers and providers linked to an activity before freezing it.
</p>

<p align="center">
  <img alt="Latest fork release" src="https://img.shields.io/github/v/release/verz097/AppManagerNG?label=fork%20release&color=7c6ff2" />
  <img alt="GPL 3.0 or later license" src="https://img.shields.io/badge/license-GPL--3.0--or--later-31c48d.svg" />
  <img alt="Android 5.0 and later" src="https://img.shields.io/badge/Android-5.0%2B-3ddc84.svg" />
  <img alt="Minimum SDK 21" src="https://img.shields.io/badge/minSdk-21-f2994a.svg" />
  <img alt="Target SDK 36" src="https://img.shields.io/badge/targetSdk-36-f2994a.svg" />
  <img alt="GitHub stars" src="https://img.shields.io/github/stars/verz097/AppManagerNG?style=flat&color=f5c451" />
  <img alt="GitHub release downloads" src="https://img.shields.io/github/downloads/verz097/AppManagerNG/total?style=flat&color=4ea1ff" />
</p>

<p align="center">
  <a href="https://ko-fi.com/X8K126YVER">
    <img height="42" src="https://storage.ko-fi.com/cdn/kofi2.png?v=3" alt="Buy me a coffee on Ko-fi" />
  </a>
</p>

<p align="center">
  <sub><em>If AppManagerNG helps you understand or fix an Android device, a coffee helps me keep it tested and maintained.</em></sub>
</p>

<p align="center">
  <a href="https://github.com/verz097/AppManagerNG/releases/latest/download/AppManagerNG-floss-release.apk"><strong>Download the fork FLOSS APK</strong></a>
  &nbsp;•&nbsp;
  <a href="https://github.com/verz097/AppManagerNG/releases/latest">All fork release files</a>
  &nbsp;•&nbsp;
  <a href="https://github.com/verz097/AppManagerNG/issues">Report a problem</a>
</p>

<p align="center">
  <img src="docs/marketing/appmanagerng-hero.png" alt="AppManagerNG package list, app details, and permission inspector" width="100%">
</p>

## Android package control without the guesswork

Android exposes only a small part of each installed app. AppManagerNG gives you the fuller picture: components, permissions, AppOps, trackers, signatures, storage, usage, native libraries, and the package manifest. Actions show what will change before they run, and the app records enough detail to make failures understandable.

It is built for people who maintain their own devices, troubleshoot apps, or want a safer way to remove vendor clutter. There are no ads, analytics, telemetry, or bundled tracking SDKs.

## A closer look

<p align="center">
  <img src="docs/marketing/screenshots/01-access-modes.png" alt="Choose No root, Root, Shizuku, Wireless ADB, or ADB over TCP" width="31%">
  <img src="docs/marketing/screenshots/02-app-list.png" alt="Installed app list in the dark theme, from the fork on a real device" width="31%">
  <img src="docs/marketing/screenshots/03-app-details.png" alt="Package details with permissions, signing, and native library checks" width="31%">
</p>

<p align="center">
  <img src="docs/marketing/screenshots/04-permission-inspector.png" alt="Permission posture and grouped app access review" width="31%">
  <img src="docs/marketing/screenshots/05-one-click-ops.png" alt="Reviewed one-click package operations" width="31%">
  <img src="docs/marketing/screenshots/06-finder.png" alt="Finder query builder for installed packages" width="31%">
</p>

## Component relation tree

<p align="center">
  <img src="docs/marketing/screenshots/08-component-relations-entry.png" alt="Expanded activity row with the Component relations action" width="48%">
  <img src="docs/marketing/screenshots/07-component-relations.png" alt="Tree of components linked to an activity by shared process, intent action or provider authority" width="48%">
</p>

Open an app's **Activities** tab, expand a component (or long-press its rule switch) and choose **Component relations**. The tree groups the other activities, services, receivers and providers by shared process, intent action/category, or content-provider authority; a red outline marks a frozen component, and each leaf notes whether it is exported, which permission guards it, and how many link reasons it matched. Tap a node to re-root the tree at that component or — after confirmation — to freeze or unfreeze it; the tree can also be shared as text. Large groups are truncated visibly (`+N`) instead of silently. The screenshots are the fork's real UI on a device (dark theme): the entry point on an expanded activity row, and the tree itself with a frozen component outlined in red.

## Why people use it

- **Find the odd app fast.** Finder combines package state, permissions, trackers, SDK level, installer, signature, storage, backup state, and native-library readiness in reusable queries.
- **Review access by permission.** Permission Inspector starts with Camera, Location, Contacts, Notifications, and other sensitive groups, then shows every app holding that access.
- **Make careful changes at scale.** One-click operations and profiles preview the selected packages before freezing, uninstalling, clearing, backing up, or applying rules.
- **Keep recovery options.** Back up APKs and app data where the selected access mode permits it. Encrypted snapshot bundles can carry rules, profiles, and preferences to another device.

## Pick the access mode that fits your device

AppManagerNG does not require root just to open and inspect your apps. More powerful actions need an Android privilege path.

| Mode | Best for | What it adds |
|---|---|---|
| **No root** | Everyday inspection and standard Android actions | Package details, manifests, exported components, permitted installs, reports, and Android-supported archiving |
| **Shizuku** | Stock devices with Wireless debugging | Access to supported system package APIs without rooting the device |
| **ADB** | Desktop-assisted work or dedicated devices | A privileged bridge for supported package, process, and file operations |
| **Root** | Full device administration | The broadest component, data, backup, AppOps, and system configuration control |

The access chooser reports what is ready on the current device. If a feature needs more privilege, AppManagerNG explains the requirement instead of silently doing nothing.

## What is included

### Inspect and investigate

- Rich package details for activities, services, receivers, providers, permissions, AppOps, signatures, shared libraries, storage, and usage
- Tracker and library scanning with evidence labels and exportable reports
- Manifest viewer, class viewer, intent tools, log viewer, running-process view, and native-library packaging checks
- Sideload diagnostics for Android restricted settings and installer failures

### Control and clean up

- Install APK, APKS, APKM, XAPK, split APK, and OBB packages
- Freeze, unfreeze, force-stop, clear data, clear cache, uninstall, and archive supported apps
- Debloater classifications, component rules, network policy controls, and battery optimization tools
- Component relation tree: long-press a component's rule switch (or expand its row and tap **Component relations**) to see the other activities, services, receivers and providers linked to it by shared process, intent action/category or provider authority; tap any node in the tree to freeze or unfreeze it
- Batch actions, scheduled profiles, package-event triggers, and Tasker-compatible intents

### Back up and recover

- APK and app-data backup with rules, permissions, roles, and extras where the access mode allows it
- Encrypted archives using OpenPGP, RSA, ECC, or AES
- Import support for OAndBackup, Neo Backup, Swift Backup 3.0 to 3.2, and Titanium Backup
- Selective snapshot restore with a preview before anything is written

### Work directly on the device

AppManagerNG also includes a file manager, code editor, shared-preferences editor, terminal, app-usage explorer, and Quick Settings tiles for frequent actions.

## Install

This fork publishes one signed universal FLOSS APK per release (`AppManagerNG-floss-release.apk`, all ABIs, Android 5.0+),
installable side by side with the upstream build because of its different `applicationId`.

Download the [fork FLOSS APK](https://github.com/verz097/AppManagerNG/releases/latest/download/AppManagerNG-floss-release.apk)
or browse [all fork releases](https://github.com/verz097/AppManagerNG/releases). Each release also carries `SHA256SUMS`,
the signing-certificate printout (`AppManagerNG-floss-release-cert.txt`, from `apksigner verify --print-certs`), and the
R8 mapping when the release build produced one.

The upstream project additionally publishes reproducible full and FLOSS APKs; those are upstream artifacts, without this
fork's component relation tree: [upstream releases](https://github.com/SysAdminDoc/AppManagerNG/releases).

### Automatic updates with Obtainium

Add `https://github.com/verz097/AppManagerNG` to [Obtainium](https://github.com/ImranR98/Obtainium). The optional
[preconfigured Obtainium file](docs/distribution/obtainium-config.json) pins the fork release pattern and skips prereleases.

## Privacy and release trust

The default FLOSS build has no ads, analytics, telemetry upload, or optional third-party report traffic. Broad package
visibility is necessary for an on-device package manager and is documented in the [package visibility note](docs/distribution/package-visibility.md).

Upstream releases are built twice from clean checkouts and must be byte-identical; this fork's releases are built once
by GitHub Actions and published with checksums and the signing-certificate printout listed above, so verify the digest
of the APK you downloaded against `SHA256SUMS`.

### Reading a stack trace from a release build

Release builds are minified, so a crash report from one shows names like `nf0` instead of real classes. Fork releases
publish the R8 mapping produced by the build as `AppManagerNG-floss-release-mapping.txt` when available:

```bash
retrace AppManagerNG-floss-release-mapping.txt trace.txt
```

The fork is signed with its own release key, **not** the upstream key. The upstream signing certificate SHA-256
fingerprint (`21:5F:B4:…:38:6C`, see [docs/fingerprints.txt](docs/fingerprints.txt)) applies only to upstream APKs.
For a fork APK, compare `apksigner verify --print-certs` output with the `AppManagerNG-floss-release-cert.txt`
asset attached to the same release, or verify with [AppVerifier](https://github.com/soupslurpr/AppVerifier).

## Build from source

The project uses Java, Android Views, Gradle 9.9, and AGP 9.3.3. Android SDK 37 and NDK 28.2.13676358 are the current pins.

```bash
git clone --recurse-submodules https://github.com/verz097/AppManagerNG.git
cd AppManagerNG
./gradlew assembleFlossDebug
```

See [BUILDING.rst](BUILDING.rst) for the complete toolchain and signed-release steps. Contributions are covered in [CONTRIBUTING.md](CONTRIBUTING.md), and release history lives in [CHANGELOG.md](CHANGELOG.md).

## Project history

AppManagerNG is a maintained continuation of Muntashir Al-Islam's [App Manager](https://github.com/MuntashirAkon/AppManager). It began from upstream commit [`3d11bcb`](https://github.com/MuntashirAkon/AppManager/commit/3d11bcbc399d3a4f995b544e26d86bd80487fd32) on April 30, 2026. The upstream project and its contributors supplied the foundation. This continuation focuses on a clearer interface and current Android behavior, backed by locally verified releases.

## License

AppManagerNG is released under **GPL-3.0-or-later**. See [COPYING](COPYING) for the full license. Per-file SPDX headers and the `LICENSES/` directory preserve the licenses for bundled work.
