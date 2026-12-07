# Usage Guide (Standard Operating Procedures)

Follow these procedures to obtain clean, reproducible, low-noise overhead measurements.

---

## Pre-Run Checklist (Required for Valid A/B Results)

1. Wait **2–3 minutes** after reboot so media indexing, DexOpt, and boot broadcasts settle.
2. Check the **Stability Pre-Check** banner at the top of the **Measure** tab:
   - If `Temp / Load1m / Gov` show `N/A` (`UNVERIFIED`), SELinux is blocking unprivileged reads. Enable **`Read Temp / Load / Gov with Root (su)`** inside the pre-check card (or select **`ROOT FULL`**) to read live sensors cleanly.
   - Status shows **`READY`** (and after capture, check **`Run Quality: CLEAN (80–100/100)`** — tap the Run Quality card or open the **Guide** tab to inspect the universal scoring rubric)
   - CPU temperature `< 44°C` (disconnect fast charging)
   - Active CPU runqueue (`RunQ`) idle: `< max(3, ceil(cores / 2))` (e.g., `< 4/8` on 8-core SoCs, `< 3/4` on 4-core SoCs). High `Load1m` with idle `RunQ` on MediaTek/Exynos/Unisoc kernels is normal vendor `D-state` behavior and incurs **0 penalty**.
   - Battery `>= 20%` (Battery Saver off)
   - Same normal CPU governor between Baseline A and Target B (e.g., `schedutil`; avoid `powersave`)
3. Choose the right run mode:
   - **`AUTO`**: measures all Non-Root + Root metrics (SuSFS, Mount Mode, Kernel Slab, Zygote/system_server PSS, Boot phases) without leaving the app.
   - **`NON ROOT ONLY`**: never invokes `su`; measures unprivileged App UID metrics only.
   - **`ROOT FULL`**: adds **Cold-Start (`cold_start_ms`)** by force-stopping and launching the target app (default: `com.android.settings/.Settings`) 3 times on screen to measure full Zygote -> Zygisk -> LSPosed -> VFS launch cost, then automatically returns to AOM.
4. Keep conditions identical between Baseline A and Target B.

---

## Scenario 1: Non-Root Stock Baseline

1. Install `AndroidOverheadMeter-release.apk`.
2. Open the **Measure** tab and select **`NON ROOT ONLY`**.
3. Enter a label (e.g., `Stock Baseline`) and tap **Run Benchmark** (~5–10 seconds).
4. Tap any metric row to inspect its formula, percentiles (`P25`/`P75`/`P99`/`MAD`/`CV%`), normal range, and primary source link.

---

## Scenario 2: Single Root Module Overhead

1. *(Optional, recommended for boot phase timing)* Flash `aom-collector-v1.4.1.zip` in Magisk / KernelSU / APatch. It has **0 background daemons, 0 mounts, and 0 Zygisk code**. See [INSTALL_AND_UNINSTALL.md](INSTALL_AND_UNINSTALL.md) for full setup and verification steps.
2. **Capture Baseline (A)**:
   - Disable the target module (leave only `aom_collector` enabled if installed), reboot, wait 2–3 minutes idle.
   - Select **`AUTO`** (or **`ROOT FULL`** to include cold-start), label `Baseline 0 Mods`, tap **Run Benchmark**.
3. **Capture Target (B)**:
   - Enable the target module, reboot, wait 2–3 minutes idle at a similar temperature.
   - Run with the exact same mode, label `Module X`.
4. Open **A/B Delta**, pick **Baseline (A)** and **Target (B)**:
   - Review the **Weighted Composite Overhead**, **Automated Bottleneck Diagnosis**, **Significance (`SIGNIFICANT` / `MARGINAL` / `NOISE`)**, and **Range check (`NORMAL` / `ELEVATED` / `HIGH`)**.
   - Tap **Save MD** to write the Markdown report directly to device storage (Downloads/Documents via SAF), or tap the Share icon. For full diagnostic bundles (`.zip`), `.log`, `.csv`, or raw `.json`, use the **Export Logs to Device Storage** card in the **Measure** tab.

---

## Scenario 3: SuSFS Overhead (Two Levels)

### Level A: SuSFS Runtime & Rule-Set Overhead (Same Kernel)
- **Snapshot A**: SuSFS kernel with minimal/empty `sus_path`, `sus_mount`, `sus_kstat`, `sus_maps` rules.
- **Snapshot B**: Same kernel with full SuSFS rules active (e.g., via `susfs4ksu` module).
- Focus metrics: `vfs_stat_sus_paths_ns`, `vfs_getdents64_ns`, `proc_mountinfo_read_us`, `proc_maps_read_us`, `cpu_kernel_ratio_pct`, `mem_kernel_slab_kb`, `boot_post_fs_data_ms`.

### Level B: Compiled-In Kernel Inline-Hook Overhead (Dual-Kernel A/B)
- Build two boot images from the **exact same kernel source commit**:
  1. `Plain KSU` (no SuSFS patches) -> flash, reboot, idle, capture **Snapshot A**.
  2. `KSU + SuSFS` (with SuSFS patches) -> flash, reboot, idle, capture **Snapshot B**.
- Compare A vs B in **A/B Delta** (the kernel release warning is expected in this test; verify ROM, modules, governor, and temperature match).

---

## Scenario 4: Zygisk (ReZygisk / ZygiskNext / Magisk) & LSPosed Overhead

1. **Snapshot A**: No Zygisk, no LSPosed -> reboot, idle, measure.
2. **Snapshot B**: Enable Zygisk only -> reboot, idle, measure. `B - A` isolates **pure Zygisk overhead**.
3. **Snapshot C**: Enable Zygisk + LSPosed (+ Xposed modules) -> reboot, idle, measure. `C - B` isolates **LSPosed & hook overhead**.
4. Focus metrics: `mem_zygote_pss_kb`, `mem_system_server_pss_kb`, `mem_self_pss_kb`, `mem_self_vmas`, `hook_jni_noop_ns`, `hook_art_reflect_ns`, `hook_binder_ipc_us`, `hook_plt_faccessat_ratio`, and `cold_start_ms`.

---

## Scenario 5: Multi-Module Interaction (Linear vs Super-Linear)

1. Capture **Baseline** (0 target modules).
2. Capture **Module A** alone, then **Module B** alone (and optionally C, D...).
3. Capture **Combined** (A + B + ... enabled together).
4. Open **Multi-Mod**, choose Baseline, check $\ge 2$ Single Modules, and choose Combined.
5. Inspect `Interaction = Combined - SumSingles`:
   - `SUPER-LINEAR (Contention)` means modules interfere or stack hooks/mounts beyond their individual costs.
   - `ADDITIVE (~Linear)` means costs sum cleanly.
   - `SUB-LINEAR (Amortized)` means shared runtime cost (such as Zygisk base overhead) is paid once.

---

## Clean Uninstall (Zero Leftovers)

See [docs/INSTALL_AND_UNINSTALL.md](INSTALL_AND_UNINSTALL.md#5-clean-uninstall-zero-leftovers) for the complete 4-step clean uninstall and root verification checklist.
