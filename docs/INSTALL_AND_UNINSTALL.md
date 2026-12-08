# Installation & Clean Uninstall Guide

Clear, step-by-step instructions to install **Android Overhead Meter (AOM)** cleanly in Non-Root or Root mode, verify integrity, and uninstall with **zero leftover files, zero lingering permissions, and zero background processes**.

---

## 1. Requirements

- **Android Version**: Android 8.0+ (API 26 – API 35)
- **CPU Architecture**: `arm64-v8a` or `armeabi-v7a`
- **Kernel**: Non-GKI (e.g., Linux 4.14) through GKI 6.x
- **Root (Optional)**: Magisk, KernelSU, KernelSU-Next, or APatch

---

## 2. Download & Integrity Verification (Recommended)

Download the latest release assets from [GitHub Releases](https://github.com/dlagia/android-overhead-meter/releases):
1. `AndroidOverheadMeter-release.apk` (required — works in both Non-Root and Root modes)
2. `SHA256SUMS.txt` (checksums for APK verification)
3. `aom-collector-v1.4.6.zip` + `aom-collector-v1.4.6.zip.sha256` (optional — only needed for rooted boot-phase `post-fs-data` / `service` / `boot_completed` timing)

Verify checksums in Termux or on PC before installing:
```sh
sha256sum -c SHA256SUMS.txt
sha256sum -c aom-collector-v1.4.6.zip.sha256
```

---

## 3. Installation

### Option A: Non-Root Installation (Stock / Unrooted Devices)

1. Tap `AndroidOverheadMeter-release.apk` in your file manager.
2. If prompted, enable **Install unknown apps** for your file manager/browser.
3. Tap **Install**, then **Open**.
4. In the **Measure** tab, select **`NON ROOT ONLY`**.
5. No storage, network, or special permissions are requested.

**Or install via ADB:**
```sh
adb install -r AndroidOverheadMeter-release.apk
```

### Option B: Root Full Installation (Magisk / KernelSU / KernelSU-Next / APatch)

1. **Install the Companion APK** using Option A above.
2. **Grant Superuser (`su`) to `io.github.dlagia.aom`**:
   - **Magisk**: Open AOM -> select **`AUTO`** or **`ROOT FULL`** -> tap **Run Benchmark** -> tap **Grant** on the Magisk Superuser prompt.
   - **KernelSU / KernelSU-Next**: Open KernelSU Manager -> **Superuser** tab -> find **Overhead Meter** (`io.github.dlagia.aom`) -> enable **Superuser**.
   - **APatch**: Open APatch Manager -> **Superuser** tab -> find **Overhead Meter** (`io.github.dlagia.aom`) -> enable **Superuser**.
   > **Note on SuSFS / Umount Testing**: Because AOM's native C++17 VFS/procfs probes run inside the unprivileged APK process (`uid >= 10000`) and only invoke one-shot `su` for system audits, granting superuser in KSU/APatch can exempt the app from KSU's default `umount modules` behavior. To test **pure non-root app UID under SuSFS/umount**, keep AOM *without* superuser (or run `NON ROOT ONLY` while `umount` is active for AOM), then compare snapshots!
3. **(Optional) Install the Zero-Daemon Boot Collector Module**:
   - Open Magisk / KernelSU / KernelSU-Next / APatch -> **Modules** -> **Install from storage**.
   - Select `aom-collector-v1.4.6.zip` and confirm flash.
   - **Reboot once** so `post-fs-data.sh`, `service.sh`, and `boot-completed.sh` record boot timestamps to `/data/adb/aom/boot_snapshot.json`.
4. **Verify Installation**:
   - Wait 2–3 minutes after reboot, open AOM, and run a benchmark in **`AUTO`** mode.
   - Confirm in the **Environment Audit** card:
     - `Root: Active (<Your Root Manager>)`
     - `Collector: Installed` (if you flashed `aom-collector`)
     - `FD: N->N` (zero file descriptor leak)

---

## 4. Exporting Logs to Device Storage

AOM uses Android's **Storage Access Framework (SAF)** (`ACTION_CREATE_DOCUMENT`), so you can save logs directly to **Downloads**, **Documents**, or an SD card with **zero broad storage permissions**.

Available formats:
- **Full Logs Bundle (`.zip`)**: Contains `all_snapshots.json`, `metrics_summary.csv`, `diagnostic_report.log`, `ab_comparison_report.md` (if selected), `multimodule_interaction_report.md` (if selected), and `system_audit.txt`.
- **Diagnostic Log (`.log`)**: Human-readable full environment, percentile stats, warnings, A/B & multi-module reports, and read-only system audit.
- **Metrics Table (`.csv`)**: RFC 4180 CSV ready for Excel, Google Sheets, or Python pandas.
- **Raw Snapshots (`.json`)**: Full structured JSON archive of all saved snapshots.
- **A/B & Multi-Module Reports (`.md`)**: Save directly from the **A/B Delta** and **Multi-Mod** tabs.

---

## 5. Clean Uninstall (Zero Leftovers)

Follow all four steps to leave **zero files, zero modules, zero superuser entries, and zero background traces**.

### Step 1: Remove the `aom-collector` Root Module (if installed)
1. Open **Magisk / KernelSU / KernelSU-Next / APatch** -> **Modules**.
2. Locate **Android Overhead Meter Collector** (`aom_collector`) and tap **Remove** (trash icon).
3. **Reboot your device**. During removal, `uninstall.sh` automatically runs `rm -rf /data/adb/aom`.

### Step 2: Revoke Superuser Entry (Root Managers)
- **Magisk**: Open Magisk -> **Superuser** -> toggle off / remove **Overhead Meter**.
- **KernelSU / APatch**: Uninstalling the APK automatically removes its UID policy, or toggle it off under **Superuser** before uninstalling.

### Step 3: Uninstall the Companion APK
- **Via Android UI**: Long-press **Overhead Meter** -> **App Info** -> **Uninstall** (or **Settings -> Apps -> Overhead Meter -> Uninstall**).
- **Via ADB**:
  ```sh
  adb uninstall io.github.dlagia.aom
  ```
Android automatically wipes the entire private sandbox (`/data/user/0/io.github.dlagia.aom`, all saved JSON snapshots, cache, and temp export files).

### Step 4: Delete Any Logs You Manually Saved to Shared Storage
Delete any `aom-*.zip`, `aom-*.log`, `aom-*.csv`, `aom-*.json`, or `aom-*.md` files you manually exported to `Downloads/` or `Documents/`.

### Optional Root Verification Check (Confirm 100% Clean State)
Run in a root shell after reboot to verify zero residue:
```sh
su -c '
ls -la /data/adb/aom 2>/dev/null || echo "OK: /data/adb/aom removed"
ls -la /data/adb/modules/aom_collector 2>/dev/null || echo "OK: module folder removed"
pm list packages | grep -q io.github.dlagia.aom && echo "APK still installed" || echo "OK: APK uninstalled"
ps -A | grep -i aom || echo "OK: zero running processes"
'
```
If `/data/adb/aom` ever persists after a forced manual deletion without rebooting, remove it explicitly:
```sh
su -c 'rm -rf /data/adb/aom /data/adb/modules/aom_collector /data/adb/modules_update/aom_collector'
```
