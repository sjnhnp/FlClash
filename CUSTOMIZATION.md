# Fork Customizations & Smart Upstream Merge Guide

This document tracks every customization maintained in this fork (`sjnhnp/FlClash`) relative to upstream (`concord-net/FlClash`) and defines the merge strategy so upstream updates can be integrated cleanly while preserving fork customizations.

## 1. Customization Protection Architecture

Customizations are divided into two tiers:

1. **Fork-Owned Additive Files (Zero Upstream Conflict Zone)**
   These files do not exist upstream and are completely isolated from upstream edits:
   - `.github/workflows/custom-release.yaml` — Manual GitHub Actions build & release workflow with per-client platform selection and automatic version incrementing.
   - `CUSTOMIZATION.md` — This customization registry and upstream merge playbook.
   - Upstream CI workflows (`.github/workflows/build.yaml`, `pages.yaml`, `issue-gate.yaml`) and templates (`.github/release_template.md`, `homebrew_cask_template.rb`) are intentionally left untouched so upstream merges never conflict on them and all upstream CI contract tests stay green.
   - Fork-specific update channel (`lib/common/constant.dart`'s `repository`) defaults to `'sjnhnp/FlClash'` via `String.fromEnvironment('REPOSITORY', defaultValue: 'sjnhnp/FlClash')`, and `.github/workflows/custom-release.yaml` also syncs it to `$GITHUB_REPOSITORY` at build time.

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

- Toolchain pins (`FLUTTER_VERSION`, `GO_VERSION`, `NDK_VERSION`, `LLVM_MINGW_VERSION`, `LLVM_MINGW_SHA256`, `CA_BUNDLE`, `CA_BUNDLE_SHA256`) are read dynamically from `.github/workflows/build.yaml` at runtime via `yq`. Merging upstream toolchain bumps automatically updates `custom-release.yaml` without editing it.
- **Android auto-signing**:
  - If repository secrets (`KEYSTORE`, `KEY_ALIAS`, `STORE_PASSWORD`, `KEY_PASSWORD`) exist, APKs are signed with that keystore.
  - Otherwise the workflow automatically generates a 2048-bit RSA PKCS12 release keystore (`com.follow.clash`, no `.dev` debug fallback) with a masked random password. If a `GH_PAT` secret (with repository Secrets write permission) is configured, the generated keystore and credentials are automatically persisted into GitHub Secrets so future releases keep the same signing certificate for in-place Android upgrades.
- **Artifact cleanup**: Intermediate `artifact-*` workflow uploads use `retention-days: 1` and are immediately deleted via GitHub Actions API after the GitHub Release is published, keeping Actions storage clean.
- **In-app updater**: `lib/common/constant.dart` defaults `repository` to `sjnhnp/FlClash` (for both `stable` and `pre` channels, asset downloads, SHA-256 verification, and About page link), and `.github/workflows/custom-release.yaml` also aligns it to `$GITHUB_REPOSITORY` during CI builds.
- **Subset merging**: Uses `dart tool/package.dart merge` for any subset of 1–7 targets and runs `dart tool/package.dart check` only when all 7 targets are built.

---

## 3. Inventory of Fork Bugfix & Performance Patches

### Android Native (`android/`)
- `android/core/src/main/java/com/follow/clash/core/Core.kt`:
  - Replaced Java 9 / API 31-only `CompletableFuture.failedFuture(error)` with API 24-compatible `CompletableFuture<JsonElement?>().apply { completeExceptionally(error) }` to prevent `NoSuchMethodError` crashes on Android 7–11.
  - Replaced `URI("tcp://$address")` + `InetAddress.getByName` in `socketAddress()` with allocation-free parsing + `InetAddresses.parseNumericAddress` on API 29+ (avoiding per-connection URI overhead and accidental DNS lookups).
- `android/service/src/main/java/com/follow/clash/service/modules/NotificationModule.kt`:
  - Synchronized `update()` and `stop()` with a `stopped` guard so an in-flight background coroutine cannot call `startForeground()` after `stopForeground()`.
- `android/app/src/main/kotlin/com/follow/clash/plugins/WifiSsidPlugin.kt`:
  - Short-circuit `getSsid()` immediately when Wi-Fi is disabled instead of stalling 3 s on timeout; avoid clearing cached Wi-Fi info in `checkPermission()`.
- `android/app/src/main/kotlin/com/follow/clash/plugins/BatteryPlugin.kt`:
  - Guard against duplicate listener registration and partial registration leaks when registering the Xiaomi `MILLET_NO_RESTRICT_APP` content observer.
- `android/app/src/main/kotlin/com/follow/clash/ServiceController.kt`:
  - Made `ManagedServiceBinding.isBound` an `AtomicBoolean` to prevent cross-thread races and double `unbindService()` calls.
- `android/app/src/main/kotlin/com/follow/clash/SystemCaStore.kt`:
  - Used direct hashed alias lookup for both `user:` and `system:` stores instead of scanning all ~150 system CAs via `getCertificateAlias()`.

### Concord Submodule Fork (`sjnhnp/concord`)
- `.gitmodules`: Switched `concord` submodule URL to `https://github.com/sjnhnp/concord.git` (`00349f50`).
- `bins/android/src/core.rs`: Capped Android embedded Tokio runtime workers to `1..=3` (aligned with iOS).
- `crates/engine/src/resources/rule_providers.rs`: Added `parse_gate` `Semaphore` (`1` on Android/iOS, `2` elsewhere) around blocking rule-set parsing to limit concurrent peak RSS, wired unified `.mrs`/`.dset`/`.clist` caching with lazy reload loaders, and added `evict_idle()`.
- `crates/rules/src/ruleset/detect.rs`, `mod.rs`, `lib.rs` & `crates/engine/src/resources/rule_cache.rs`: Extended compiled `.mrs` caching to `IpCidr`, paired domain sets (including direct `format: mrs` providers) with SHA-256-tagged uncompressed `.dset` mmap snapshots on Unix only (`#[cfg(unix)]`, avoiding Windows heap fallback duplication while still pruning stale `.dset` files), added format-preserving `.clist` entry-list caching for `classical` rule sets (cache revision `5`, retaining source payload only for `.clist`), and added lock-free `touched`-bit idle eviction with serialized reload (`reload_lock`), race-free `store()`, and preserved `cached_count`.
- `crates/rules/src/domain_set.rs`: Added safe (zero-`unsafe`) `DomainSet::write_mmap` / `read_mmap_trusted` (header-only validation so OS demand-pages only touched trie pages) + full `read_mmap` backed by `concord_platform::mmap::MappedFile`.
- `crates/engine/src/oom/host.rs`, `watchdog.rs`, `engine.rs`, `tests.rs`: Evicted idle disk-backed rule sets on watchdog memory pressure (`60 s`), idle release (`600 s`), and `release_memory()` (`180 s`).
- `crates/platform/src/mem.rs`: Added Windows `_heapmin()` + `HeapCompact(GetProcessHeap(), 0)` inside `release_free_memory()` (without changing `Cargo.lock`).

### Desktop Native C++ (`windows/`, `linux/`)
- `windows/runner/utils.cpp`: Fixed unsigned underflow (`0 - 1 = 0xFFFFFFFF`) in `Utf8FromUtf16()` on invalid UTF-16 input that triggered a 4 GiB allocation crash.
- `windows/runner/flutter_window.cpp`: Guarded `WM_FONTCHANGE` null-dereference when `flutter_controller_` is null and ensured `WM_DESTROY` still reaches `flclash_window_message` during teardown.
- `linux/runner/my_application.cc`: Guarded `arguments + 1` against out-of-bounds read when `argc <= 1`.

### Rust Native (`plugins/native/`, `services/helper/`)
- `plugins/native/rust/src/network/windows.rs` & `mod.rs`: Moved `GetIpInterfaceTable` / `GetIpForwardTable2` / `GetUnicastIpAddressTable` / `GetAdaptersAddresses` out of Windows IP Helper notification callbacks onto the debounced `network-watch` thread (preventing Win32 documented callback deadlocks and burst storms), plus null-pointer guards on MIB tables; combined with upstream `Wakes` sleep-tracking so wake-from-sleep events still bump the uplink generation even when the address/route is unchanged.
- `plugins/native/rust/src/tray/windows.rs`: Cached `Arc<Icon>` by path to eliminate disk `LoadImageW` on every menu refresh, and dropped `STATE` mutex before `Shell_NotifyIconW` inside `restore()` to prevent UI-thread freezes when Explorer stalls.
- `plugins/native/rust/src/app_icon/windows.rs`: Checked integer multiplications and capped allocation size before `GetDIBits` to prevent heap buffer overflow on malformed icon bitmaps.
- `plugins/native/rust/src/window/windows/mod.rs`: Guarded `dpi_scale()` against division by zero when `GetDpiForWindow` returns `0`.
- `plugins/native/rust/src/window/macos/back_buffer.rs`: Replaced per-frame KVC `NSString` + `NSValue` boxing with direct `respondsToSelector:` + `size` message send.
- `plugins/native/rust/src/tray/macos/menu.rs` & `status.rs`: Guarded `draw_symbol()` against zero-size `NSImage` and `backingScaleFactor()` against `0.0`.
- `plugins/native/rust/src/wifi/linux.rs`: Short-circuited D-Bus SSID backends (`NetworkManager` → `iwd` → `connman`) instead of eagerly awaiting all three.
- `plugins/native/rust/src/tray/linux.rs`: Cached decoded tray icon by path, validated `argb_icon` buffer geometry to prevent release aborts, and added exponential backoff (2 s → 60 s) on failed SNI spawn retries.
- `plugins/native/rust/src/window/linux.rs`: Matched `G_SIGNAL_MATCH_ID | G_SIGNAL_MATCH_DATA` on `delete-event` when disconnecting the engine's handler.
- `plugins/native/rust/src/fonts/windows.rs` & `linux.rs`: Cached `dwrite.dll` / `libfontconfig.so.1` handles in `OnceLock` (eliminating refcount leaks per call) and added null checks for Fontconfig allocations.
- `plugins/native/rust/src/editor/folds.rs`: Changed backward bracket search from `O(N log N)` `rope.char(idx)` indexing to `O(N)` reversed rope iterator.
- `services/helper/src/service/linux.rs`: Canonicalized helper executable and verified root ownership & non-writability across all ancestor directories up to `/`.
- `services/helper/src/service/core.rs`: Capped default `TOKIO_WORKER_THREADS` for elevated Core processes to `1..=8` when unset.

### Dart Core, Providers, Database & Packaging (`lib/`, `tool/`)
- `lib/models/config.dart`: Set `defaultVpnProps` to `VpnProps(systemProxy: false, allowBypass: false)` so fresh Android installs default VPN system proxy and allow-bypass to off without modifying generated files.
- `lib/common/constant.dart`: Pointed `repository` to `String.fromEnvironment('REPOSITORY', defaultValue: 'sjnhnp/FlClash')` so both Stable and Prerelease in-app update channels check and download from this fork's GitHub Releases (keep this fork override on upstream merges), and trimmed `pausedMaxLogsLength` / `pausedMaxDnsQueriesLength` from `2x` to `1x`.
- `lib/common/compute.dart`: Added cycle detection (`visited` set) in `getRealSelectedProxyState()` to prevent `StackOverflowError` on cyclic proxy group selections.
- `lib/core/lib.dart`: Cleared `_connected = false` in `CoreLib._watchSession()` on unexpected `ChannelDisconnected`.
- `lib/providers/state/profile.dart`: Replaced `.requireValue` on loading Drift stream providers with `await ...future` in `tailnetTargets`'s `ProfileType.custom` branch (the non-custom branch now uses upstream's `sourcePreviewProvider`).
- `lib/providers/database.dart`: Added `since = _writes.started` check in `Profiles._reread()` to prevent stale DB reads from overwriting newer optimistic writes.
- `lib/providers/actions/setup.dart`: Caught async errors from fire-and-forget `_core.api.resetTraffic()`.
- `lib/core/desktop/launcher.dart`: Switched `process.stderr` decoding to streaming `Utf8Decoder(allowMalformed: true)` with `onError`, and capped default `TOKIO_WORKER_THREADS` for direct Core processes to `1..=8` when unset.
- `lib/common/webdav.dart` & `lib/common/dav_client.dart`: Added `close()` on owned `Dio` transport and closed previous/current clients in `DAVConnectionController.update()` and `dispose()`.
- `lib/common/future.dart`, `lib/common/path.dart`, `lib/plugins/app_icon.dart`: Cleared failed `_pending` in `ResolveOnce`, migrated `AppPath.cacheDir` to `ResolveOnce` (exposed via `cacheDirPath`), and bounded `AppIconSource` icon caches (LRU 512).
- `lib/common/lock.dart`: Opened lock file in `FileMode.append` and closed `RandomAccessFile` on lock failure to prevent FD leaks.
- `lib/common/ip_quality.dart`: Added per-request child `CancelToken` cancelled on timeout so hung HTTP sockets close immediately.
- `lib/database/rules.dart`, `dialers.dart`, `table_ext.dart`: Chunked `targetsNaming()` queries by `_maxBoundValues` (900) for SQLite `< 3.32`, and removed spurious `async` from synchronous `TableInfoExt.setAll()`.
- `lib/providers/actions/update.dart`: Guarded `globalState.navigatorKey.currentContext` against null before showing update prompt.
- `tool/src/package/context.dart` & `linux.dart`: Guarded `buildNumber` when `+` is absent and skipped `not found` entries in AppImage `ldd` parsing.

### Flutter UI, Rendering Performance & Lifecycle (`lib/`)
- `lib/views/dashboard/widgets/card.dart`: Replaced full-area `ShaderMask(BlendMode.dstIn)` offscreen `saveLayer` in `DashboardFadeOut` with a bottom gradient overlay on opaque cards (`card.a == 1`), keeping upstream's `ShaderMask` fallback for translucent cards.
- `lib/pages/editor_view.dart`: Added equality check before reassigning `_lineNumberStyle` so `CodeForge` does not rebuild full layout & syntax highlighting on every parent rebuild.
- `lib/views/dashboard/widgets/current_outbound.dart`, `traffic.dart`, `current_outbound_toggle.dart`, `lib/views/connection/capture_overview.dart`, `lib/features/ip_quality/ip_score.dart`: Added `RepaintBoundary` isolation around 1 Hz timers, line charts, and animated `CustomPaint` dials/buttons, and scoped 1 Hz traffic watches inside `Consumer` beneath static `DashboardCard` shells.
- `lib/views/dashboard/dashboard.dart`: Derived `_Layout` via `_dashboardLayoutProvider` so desktop window dragging only rebuilds the dashboard when the layout tier actually changes.
- `lib/features/connection/tracker_timeline.dart`, `lib/views/dashboard/widgets/proxy_groups.dart`, `lib/views/access.dart`: Narrowed provider watches with `.select(...)` and replaced per-tap `O(N log N)` list sorting in `AccessView` with `O(N)` set comparison.
- `lib/views/connection/requests.dart`: Prevented duplicate stacked `RequestsDetailSheet` routes and selection loss on rapid taps or split-layout transitions.
- `lib/pages/home.dart`, `lib/views/proxies/list.dart`, `lib/views/proxies/card.dart`, `lib/views/proxies/tab.dart`, `lib/widgets/icon.dart`, `lib/pages/editor.dart`, `lib/views/connection/capture_hosts.dart`, `lib/pages/scan_overlay.dart`, `lib/views/logs.dart`: Fixed missing `hasClients` guards, removed duplicate inner `Key`s and unbounded `ProxiesTabView.pageListStoreMap`, capped `_IconBytesCache` entries, cleaned up `CodeForgeController` listener, moved `sheetScrollController` into `initState()`, added `contrast` to `ScanEffectPainter.shouldRepaint`, and clamped `LogsView` scrollbar hint index.
- `lib/manager/app_manager.dart` & `lib/widgets/icon.dart`: Capped Flutter `imageCache` to `256` entries / `32 MiB`, scheduled idle `imageCache.clear()` 5 s after entering `hidden`/`paused`/`detached` (without evicting live mounted images on routine hide/restore), and ran full `clear()` + `clearLiveImages()` + `clearIconCaches()` on `didHaveMemoryPressure()`.
- `lib/views/disclaimer.dart`: Removed the `_RestateDialog` popup requirement when tapping Agree on the disclaimer page so accepting returns immediately (matching test updated in `test/common/dialog_test.dart`).
- Async-gap `mounted` / `context.mounted` guards added in `mitm_exchange_menu.dart`, `access.dart`, `group_fields.dart`, `rules.dart`, `added_rules.dart`, `custom/providers.dart`, `on_demand.dart`, `proxies/providers.dart`, `config/providers.dart`, and `list_item.dart`.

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

1. **Fork-owned files & fork-identity overrides** (`.github/workflows/custom-release.yaml`, `CUSTOMIZATION.md`, `.gitattributes`, and `repository` in `lib/common/constant.dart`):
   - Always keep our version for fork-owned files (`git checkout --ours <file>`), and keep `repository` defaulting to `'sjnhnp/FlClash'` in `lib/common/constant.dart`.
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
