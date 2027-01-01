# Fork Customizations & Smart Upstream Merge Guide

This document tracks every customization maintained in this fork (`sjnhnp/FlClash`) relative to upstream (`concord-net/FlClash`) and defines the merge strategy so upstream updates can be integrated cleanly while preserving fork customizations.

## 1. Customization Protection Architecture

Customizations are divided into two tiers:

1. **Fork-Owned Additive Files (Zero Upstream Conflict Zone)**
   These files do not exist upstream and are completely isolated from upstream edits:
   - `.github/workflows/custom-release.yaml` — Manual GitHub Actions build & release workflow with per-client platform selection and automatic version incrementing.
   - `CUSTOMIZATION.md` — This customization registry and upstream merge playbook.
   - Upstream CI workflows (`.github/workflows/build.yaml`, `pages.yaml`, `issue-gate.yaml`) and templates (`.github/release_template.md`, `homebrew_cask_template.rb`) are intentionally left untouched so upstream merges never conflict on them and all upstream CI contract tests stay green.
   - Fork-specific update channel defaults to `'sjnhnp/FlClash'` in both `lib/common/constant.dart` (`String.fromEnvironment('REPOSITORY', defaultValue: 'sjnhnp/FlClash')`) and `services/host/src/engine/app_update/release.rs` (`option_env!("FLCLASH_REPOSITORY")` defaulting to `"sjnhnp/FlClash"`), and `.github/workflows/custom-release.yaml` syncs both to `$GITHUB_REPOSITORY` at build time.

2. **Cross-Platform Performance, Stability & Bugfix Patches**
   Surgical improvements applied to shared Dart, Flutter UI, Android Kotlin, Windows/Linux C++, and Rust native code. When merging upstream, any hunk that upstream has already fixed or redesigned should prefer upstream's version; any hunk still missing upstream should be retained.

---

## 2. Manual Release Workflow (`.github/workflows/custom-release.yaml`)

Trigger manually from GitHub → **Actions** → **custom-release** → **Run workflow**.

### Inputs

| Input | Default | Description |
| --- | --- | --- |
| `version` | `""` (empty) | Explicit version (`0.9.7`, `v0.9.7`, `v0.9.7-pre.1`, `v0.9.7-pre.1+1`). Leave empty to auto-increment. |
| `release_type` | `stable` | `stable` (direct GitHub Release as Latest), `prerelease`, or `draft`. |
| `android` | `false` | Build Android APKs (`arm64`, `armv7`, `amd64`). |
| `windows_amd64` | `true` | Build Windows x64 (`exe` + `zip`). |
| `windows_arm64` | `false` | Build Windows ARM64 (`exe` + `zip`). |
| `macos_arm64` | `false` | Build macOS Apple Silicon (`dmg`). |
| `macos_amd64` | `false` | Build macOS Intel (`dmg`, Impeller disabled per upstream). |
| `linux_amd64` | `false` | Build Linux x64 (`deb`, `appimage`, `rpm`). |
| `linux_arm64` | `false` | Build Linux ARM64 (`deb`, `appimage`, `rpm`). |
| `all_platforms` | `false` | Build all 7 client targets (overrides individual checkboxes). |

### Auto-Increment Rules (When `version` Is Left Empty)

The `plan` job scans `pubspec.yaml`, all local/fetched `v*` git tags, and existing GitHub Releases in the current repository:

- **`prerelease` mode**:
  - If an unpublished prerelease series `vX.Y.Z-pre.N` already exceeds the highest stable version, increments to `vX.Y.Z-pre.(N+1)`.
  - Otherwise bumps the patch digit of the highest stable version to `vX.Y.(Z+1)-pre.1`.
- **`stable` / `draft` mode**:
  - If a prerelease series `vX.Y.Z-pre.N` exceeds the highest stable version, promotes it to `vX.Y.Z`.
  - Otherwise bumps the patch digit to `vX.Y.(Z+1)`.
- **Build number (`+N`)**: Monotonically computed as `max(UTC YYYYMMDDHH, committed_build + 1)` so Android `versionCode` never regresses.

### Zero-Drift Upstream Sync

- Toolchain pins (`FLUTTER_VERSION`, `NDK_VERSION`) are read dynamically from `.github/workflows/build.yaml` at runtime via `yq`, and CA certificates are fetched via `concord/tool/fetch_ca_bundle.sh`. Merging upstream toolchain bumps automatically updates `custom-release.yaml` without editing it.
- **Android auto-signing**:
  - If repository secrets (`KEYSTORE`, `KEY_ALIAS`, `STORE_PASSWORD`, `KEY_PASSWORD`) exist, APKs are signed with that keystore.
  - Otherwise the workflow automatically generates a 2048-bit RSA PKCS12 release keystore (`com.follow.clash`, no `.dev` debug fallback) with a masked random password. If a `GH_PAT` secret (with repository Secrets write permission) is configured, the generated keystore and credentials are automatically persisted into GitHub Secrets so future releases keep the same signing certificate for in-place Android upgrades.
- **Artifact cleanup**: Intermediate `artifact-*` workflow uploads use `retention-days: 1` and are immediately deleted via GitHub Actions API after the GitHub Release is published, keeping Actions storage clean.
- **In-app updater**: Both `lib/common/constant.dart` and `services/host/src/engine/app_update/release.rs` default the update repository to `sjnhnp/FlClash` (for both `stable` and `pre` channels, asset downloads, SHA-256 verification, and About page link), and `.github/workflows/custom-release.yaml` aligns both to `$GITHUB_REPOSITORY` during CI builds.
- **Subset merging**: Uses `dart tool/package.dart merge` (with `CARGO_FLCLASH_SKIP_CORE=1` and `CARGO_FLCLASH_SKIP_BRIDGE=1`) for any subset of 1–7 targets.

---

## 3. Inventory of Fork Bugfix & Performance Patches

### Android Native (`android/`, `plugins/system/`)
- `android/core/src/main/java/com/follow/clash/core/Core.kt`:
  - Replaced `URI("tcp://$address")` + `InetAddress.getByName` in `socketAddress()` with allocation-free parsing + `InetAddresses.parseNumericAddress` on API 29+ (avoiding per-connection URI overhead and accidental DNS lookups).
- `android/service/src/main/java/com/follow/clash/service/modules/NotificationModule.kt`:
  - Synchronized `update()` and `stop()` with a `stopped` guard so an in-flight background coroutine cannot call `startForeground()` after `stopForeground()`.
- `android/app/src/main/kotlin/com/follow/clash/AndroidServiceSystem.kt`:
  - Made `ManagedServiceBinding.isBound` an `AtomicBoolean` to prevent cross-thread races and double `unbindService()` calls.
- `android/app/src/main/kotlin/com/follow/clash/models/Host.kt` & `SystemWork.kt`: Added optional `install_path` (`Action::InstallPath`) support so APKs downloaded directly by the host install through `AppPackageInstaller`.
- `plugins/system/android/src/main/kotlin/com/follow/clash/system/SystemCaStore.kt`:
  - Used direct hashed alias lookup (`containsCertificate`) for both `user:` and `system:` stores instead of scanning all ~150 system CAs via `getCertificateAlias()`.

### Concord Submodule Fork (`sjnhnp/concord`)
- `.gitmodules`: Switched `concord` submodule URL to `https://github.com/sjnhnp/concord.git` (`36ae43c6`).
- `bins/android/src/core.rs`: Capped Android embedded Tokio runtime workers to `1..=3` (aligned with iOS).
- `crates/engine/src/resources/rule_providers.rs`: Added `parse_gate` `Semaphore` (`1` on Android/iOS, `2` elsewhere) around blocking rule-set parsing to limit concurrent peak RSS, wired unified `.mrs`/`.dset`/`.clist` caching with lazy reload loaders through `concord_group::Contents`, and added `evict_idle()`.
- `crates/rules/src/ruleset/detect.rs`, `mod.rs`, `lib.rs` & `crates/engine/src/resources/rule_cache.rs`: Extended compiled `.mrs` caching to `IpCidr`, paired domain sets (including direct `format: mrs` providers) with SHA-256-tagged uncompressed `.dset` mmap snapshots on Unix only (`#[cfg(unix)]`, avoiding Windows heap fallback duplication while still pruning stale `.dset` files), added format-preserving `.clist` entry-list caching for `classical` rule sets (cache revision `5`, retaining source payload only for `.clist`), and added lock-free `touched`-bit idle eviction with serialized reload (`reload_lock`), race-free `store()`, and preserved `cached_count`.
- `crates/rules/src/domain_set.rs`: Added safe (zero-`unsafe`) `DomainSet::write_mmap` / `read_mmap_trusted` (header-only validation so OS demand-pages only touched trie pages) + full `read_mmap` backed by `concord_platform::mmap::MappedFile`.
- `crates/engine/src/engine.rs`, `engine/resources.rs`, `oom/host.rs`, `oom/watchdog.rs`, `oom/tests.rs`: Evicted idle disk-backed rule sets on watchdog memory pressure (`60 s`), idle release (`600 s`), host pressure callbacks (`60 s`), and `release_memory()` (`180 s`).
- `crates/platform/src/mem.rs`: Added Windows `_heapmin()` + `HeapCompact(GetProcessHeap(), 0)` inside `release_free_memory()` (without changing `Cargo.lock`).

### Desktop Native C++ (`windows/`, `linux/`)
- `windows/runner/utils.cpp`: Fixed unsigned underflow (`0 - 1 = 0xFFFFFFFF`) in `Utf8FromUtf16()` on invalid UTF-16 input that triggered a 4 GiB allocation crash.
- `windows/runner/flutter_window.cpp`: Ensured `WM_DESTROY` still reaches `flclash_window_message` during teardown.
- `linux/runner/my_application.cc`: Guarded `arguments + 1` and `g_strv_contains` against null / `argc <= 1`.

### Rust Host, Bridge & Helper (`services/host/`, `services/helper/`, `plugins/bridge/rust/`)
- `services/host/src/engine/app_update/release.rs`: Pointed `REPOSITORY` to `option_env!("FLCLASH_REPOSITORY")` with default `"sjnhnp/FlClash"` so the host's in-app updater checks and downloads from this fork's GitHub Releases (keep this fork override on upstream merges).
- `services/host/src/engine/app_update/mod.rs` & `system_work.rs`: Downloaded Android updates directly through the host's built-in `Net::download()` (reusing Core proxy/TLS instead of external `DownloadManager`, which stalls on redirects/ROM download engines) and handed the verified APK to Android's `PackageInstaller` via `Action::InstallPath`.
- `services/host/src/settings/app.rs`: Set `VPN` defaults `systemProxy` and `allowBypass` to `"false"` so fresh Android installs default VPN system proxy and allow-bypass to off.
- `services/host/src/desktop/launch.rs` & `services/helper/src/service/core.rs`: Capped default `TOKIO_WORKER_THREADS` for both direct and elevated desktop Core processes to `1..=8` when unset.
- `services/host/src/desktop/network/windows.rs` & `mod.rs`: Moved `GetIpInterfaceTable` / `GetIpForwardTable2` / `GetUnicastIpAddressTable` / `GetAdaptersAddresses` out of Windows IP Helper notification callbacks onto the debounced `network-watch` thread (preventing Win32 documented callback deadlocks and burst storms), plus null-pointer guards on MIB tables; combined with upstream `Wakes` sleep-tracking so wake-from-sleep events still bump the uplink generation even when the address/route is unchanged.
- `services/host/src/desktop/tray/windows.rs`: Cached `Arc<Icon>` by `TrayStatus` to avoid rebuilding the `HICON` on every menu refresh, and dropped `STATE` mutex before `Shell_NotifyIconW` inside `restore()` to prevent freezes when Explorer stalls.
- `services/host/src/desktop/tray/macos/menu.rs` & `status.rs`: Guarded `draw_symbol()` against zero-size `NSImage` and `backingScaleFactor()` against `0.0`.
- `plugins/bridge/rust/src/app_icon/windows.rs`: Checked integer multiplications and capped allocation size before `GetDIBits` to prevent heap buffer overflow on malformed icon bitmaps.
- `plugins/bridge/rust/src/window/windows/mod.rs`: Guarded `dpi_scale()` against division by zero when `GetDpiForWindow` returns `0`.
- `plugins/bridge/rust/src/window/macos/back_buffer.rs`: Replaced per-frame KVC `NSString` + `NSValue` boxing with direct `respondsToSelector:` + `size` message send.
- `plugins/bridge/rust/src/window/linux.rs`: Matched `G_SIGNAL_MATCH_ID | G_SIGNAL_MATCH_DATA` on `delete-event` when disconnecting the engine's handler.
- `plugins/bridge/rust/src/fonts/windows.rs` & `linux.rs`: Cached `dwrite.dll` / `libfontconfig.so.1` handles in `OnceLock` (eliminating refcount leaks per call) and added null checks for Fontconfig allocations.
- `plugins/bridge/rust/src/editor/folds.rs`: Changed backward bracket search from `O(N log N)` `rope.char(idx)` indexing to `O(N)` reversed rope iterator.
- `services/helper/src/service/linux.rs`: Canonicalized helper executable and verified root ownership & non-writability across all ancestor directories up to `/`.

### Dart Core, Providers & Packaging (`lib/`, `tool/`, `test/`)
- `lib/common/constant.dart`: Pointed `repository` to `String.fromEnvironment('REPOSITORY', defaultValue: 'sjnhnp/FlClash')` (keep this fork override on upstream merges), and trimmed `pausedMaxLogsLength` / `pausedMaxDnsQueriesLength` from `2x` to `1x`.
- `lib/common/compute.dart`: Added cycle detection (`visited` set) in `getRealSelectedProxyState()` to prevent `StackOverflowError` on cyclic proxy group selections.
- `lib/common/future.dart` & `lib/common/app_icon.dart`: Cleared failed `_pending` in `ResolveOnce`, and bounded `AppIconSource` icon caches (LRU 512).
- `lib/providers/actions/update.dart`: Guarded `globalState.navigatorKey.currentContext` against null before showing update prompt.
- `lib/core/error_message.dart`: Preserved the backend `message` (e.g. `DownloadManager` reason code) when formatting `system_download` errors.
- `test/drift/table_ext.dart`: Removed spurious `async` from synchronous `TableInfoExt.setAll()`.
- `tool/src/package/context.dart` & `linux.dart`: Guarded `buildNumber` when `+` is absent and skipped `not found` entries in AppImage `ldd` parsing.

### Flutter UI, Rendering Performance & Lifecycle (`lib/`)
- `lib/views/dashboard/widgets/card.dart`: Replaced full-area `ShaderMask(BlendMode.dstIn)` offscreen `saveLayer` in `DashboardFadeOut` with a bottom gradient overlay on opaque cards (`card.a == 1`), keeping upstream's `ShaderMask` fallback for translucent cards.
- `lib/pages/editor_view.dart`: Added equality check before reassigning `_lineNumberStyle` so `CodeForge` does not rebuild full layout & syntax highlighting on every parent rebuild.
- `lib/views/dashboard/widgets/current_outbound.dart`, `traffic.dart`, `current_outbound_toggle.dart`, `lib/views/connection/capture_overview.dart`, `lib/features/ip_quality/ip_score.dart`: Added `RepaintBoundary` isolation around 1 Hz timers, line charts, and animated `CustomPaint` dials/buttons.
- `lib/views/dashboard/dashboard.dart`: Derived `_Layout` via `_dashboardLayoutProvider` so desktop window dragging only rebuilds the dashboard when the layout tier actually changes.
- `lib/features/connection/tracker_timeline.dart`, `lib/views/dashboard/widgets/proxy_groups.dart`, `lib/views/access.dart`: Narrowed provider watches with `.select(...)` and replaced per-tap `O(N log N)` list sorting in `AccessView` with `O(N)` set comparison.
- `lib/views/connection/requests.dart`: Prevented duplicate stacked `RequestsDetailSheet` routes and selection loss on rapid taps or split-layout transitions.
- `lib/pages/home.dart`, `lib/views/proxies/list.dart`, `lib/views/proxies/card.dart`, `lib/widgets/icon.dart`, `lib/pages/editor.dart`, `lib/views/connection/capture_hosts.dart`, `lib/pages/scan_overlay.dart`, `lib/views/logs.dart`: Fixed missing `hasClients` guards, removed duplicate inner `Key`s, capped `_IconBytesCache` entries, cleaned up `CodeForgeController` listener, moved `sheetScrollController` into `initState()`, added `contrast` to `ScanEffectPainter.shouldRepaint`, and clamped `LogsView` scrollbar hint index.
- `lib/manager/app_manager.dart` & `lib/widgets/icon.dart`: Capped Flutter `imageCache` to `256` entries / `32 MiB`, scheduled idle `imageCache.clear()` 5 s after entering `hidden`/`paused`/`detached` (without evicting live mounted images on routine hide/restore), and ran full `clear()` + `clearLiveImages()` + `clearIconCaches()` on `didHaveMemoryPressure()`.
- `lib/views/disclaimer.dart`: Removed the `_RestateDialog` popup requirement when tapping Agree on the disclaimer page so accepting returns immediately (matching test updated in `test/common/dialog_test.dart`).
- Async-gap `mounted` / `context.mounted` guards added in `mitm_exchange_menu.dart`, `access.dart`, `group_fields.dart`, `proxies/providers.dart`, `config/providers.dart`, and `list_item.dart`.

---

## 4. Smart Upstream Merge Procedure

### One-Time Setup (Per Clone)

```bash
git remote add upstream https://github.com/concord-net/FlClash.git
git config merge.ours.driver true
```

> **Note on `.gitattributes` `merge=ours`**: `.gitattributes` marks fork-owned files (`CUSTOMIZATION.md`, `.github/workflows/custom-release.yaml`) with `merge=ours`. This works in local clones that run `git config merge.ours.driver true`; GitHub's web "Sync fork" UI ignores custom merge drivers, which is why keeping fork features in **additive-only files** is the primary defense.

### Syncing Upstream (`concord-net/FlClash`) Safely

```bash
git fetch upstream --tags
git checkout main
git merge upstream/main
```

### Smart Conflict Resolution Rules

If `git merge upstream/main` reports any conflicts:

1. **Fork-owned files & fork-identity overrides** (`.github/workflows/custom-release.yaml`, `CUSTOMIZATION.md`, `.gitattributes`, `repository` in `lib/common/constant.dart`, `REPOSITORY` in `services/host/src/engine/app_update/release.rs`, and `VPN` defaults in `services/host/src/settings/app.rs`):
   - Always keep our version for fork-owned files (`git checkout --ours <file>`), keep both update repository overrides defaulting to `'sjnhnp/FlClash'`, and keep `systemProxy`/`allowBypass` defaulting to `"false"` in `services/host/src/settings/app.rs`.
2. **Upstream workflows & templates** (`.github/workflows/build.yaml`, `.github/release_template.md`, etc.):
   - Always take upstream (`git checkout --theirs <file>`). `custom-release.yaml` reads toolchain pins directly from `build.yaml`.
3. **Submodules** (`concord`, `plugins/prism_ui`):
   - `plugins/prism_ui`: Always take upstream (`git checkout --theirs plugins/prism_ui`).
   - `concord`: Merge upstream `concord-net/concord` commits into the `sjnhnp/concord` fork preserving the patches listed in Section 3, push `sjnhnp/concord`, and pin the merged commit in `.gitmodules` / `concord`.
4. **Patched source files listed in Section 3**:
   - Inspect the conflicting hunk:
     - If upstream fixed the same bug or refactored the file so the issue no longer applies → take upstream and remove that item from Section 3 of `CUSTOMIZATION.md`.
     - If upstream changed surrounding code while the bug/optimization still applies → re-apply our minimal fix on top of upstream's new code.
5. **After resolving conflicts**:
   - Verify `.github/workflows/custom-release.yaml` still parses cleanly and that `CUSTOMIZATION.md` accurately reflects remaining patches.
   - Push to `origin`:
     ```bash
     git push origin main
     ```

### AI-Assisted Smart Merge Prompt

When asking an AI coding agent to merge upstream, point it to this file:

> Read `CUSTOMIZATION.md`, fetch `upstream/main`, merge it into `main`, preserve all fork-owned files (`.github/workflows/custom-release.yaml`, `CUSTOMIZATION.md`), drop any Section 3 patch that upstream has already resolved, re-apply still-needed Section 3 patches cleanly on top of upstream changes, and update `CUSTOMIZATION.md` accordingly.
