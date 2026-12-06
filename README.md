# Android Overhead Meter (AOM)

Empirical overhead benchmark and diagnostic suite for Android (**Non-Root & Root**, Android 8.0+ / API 26+, `arm64-v8a` & `armeabi-v7a`, Non-GKI 4.14 through GKI 6.x).

Measures and isolates real-world latency, memory, VFS, procfs, boot, and CPU overhead across:
- **Non-Root Stock Baseline** vs **Rooted Systems** (Magisk, KernelSU, KernelSU-Next, APatch)
- **Single-Module** and **Multi-Module** stacks, including **super-linear interaction overhead** ($\Delta_{\text{combined}} - \sum \Delta_i$)
- **SuSFS** (`sus_path`, `sus_mount`, `sus_kstat`, `sus_maps`, `try_umount`, and two-kernel A/B comparisons)
- **Zygisk** (ReZygisk, ZygiskNext, NeoZygisk, Magisk Zygisk) without injecting into Zygote
- **Hooking Frameworks** (LSPosed, LSPlant, Pine, PLT/GOT, inline hooks) across ART, JNI, Binder, and Bionic libc

---

## Hybrid Architecture (Zero Zygisk Injection, Zero Daemon)

```
+------------------------------------------------------------------------+
|  1. Companion APK (Android 8.0+ / API 26+, arm64-v8a & armeabi-v7a)    |
|     - Runs as an unprivileged App UID (uid >= 10000)                   |
|       -> Essential: triggers real SuSFS & hide-root filters that       |
|          bypass root UID 0                                             |
|     - C++17 Native Core (JNI): VFS, procfs, PLT vs raw syscall,        |
|       getrusage stime & context switches, smaps_rollup/smaps fallback  |
|     - ART / JNI / Reflection / Binder IPC microbenchmarks              |
|     - Optional Root Mode (one-shot `su` + strict timeout, 0 daemon):   |
|       Kernel Slab, Zygote PSS, system_server PSS, module/SuSFS audit,  |
|       App Cold-Start (`am start -W`)                                   |
|     - Statistical A/B Engine: Median/MAD/SNR, Run Quality Verdict,     |
|       Units & Plain-English Guide, Mount Mode / NoMount Detection,     |
|       Automated Bottleneck Diagnosis, Multi-Module Interaction,        |
|       Live Stability Pre-Check, Direct Storage Log Export              |
|       (.zip / .log / .csv / .json / .md via SAF — zero storage perms)  |
+-----------------------------------+------------------------------------+
                                    | reads optional boot snapshot
+-----------------------------------v------------------------------------+
|  2. Root Module Collector (`aom-collector-v1.3.2.zip`) — OPTIONAL      |
|     - Zero daemon, zero Zygisk, zero system/ mount (0 KB idle RAM)     |
|     - Records monotonic `post-fs-data`, `service`, `boot_completed`,   |
|       `mount_mode`, and stack metadata to `/data/adb/aom/boot_snapshot.json`|
+------------------------------------------------------------------------+
```

---

## Run Modes, Cold-Start & Quick FAQ

### Which Run Mode Should I Use?
| Mode | Root (`su`) | Opens Another App? | Best For |
|---|---|---|---|
| **`AUTO`** *(Recommended)* | Used if granted | No (stays in AOM) | Fast daily/A/B benchmarks covering VFS, procfs, PLT, JNI, ART, Binder, SuSFS, Mount Mode, Slab, Zygote, `system_server`, and Boot phases. |
| **`NON ROOT ONLY`** | Never called | No (stays in AOM) | Stock/unrooted baseline or pure unprivileged App UID probing. |
| **`ROOT FULL`** | Required | Yes (3x Cold-Start, then returns to AOM) | Full Root audit **plus** real-world app **Cold-Start (`cold_start_ms`)** timing. |

### Quick FAQ
- **What is Cold-Start (`cold_start_ms`) and why does `ROOT FULL` open Settings?**
  Cold-Start measures the real-world time to launch an app from a completely stopped state (`am force-stop` + `am start -W`, repeated 3 times, median reported). Every cold launch traverses the full stack: **Zygote fork -> Zygisk module load -> LSPosed hooks -> SuSFS/OverlayFS/NoMount VFS lookups -> first rendered frame**. The default target is `com.android.settings/.Settings`, so Settings opens 3 times on screen and AOM automatically returns to the foreground when finished. Use **`AUTO`** if you want to skip Cold-Start.
- **Why do `Temp`, `Load1m`, and `Gov` show `N/A` at the top?**
  On modern Android (SELinux enforcing), unprivileged apps are blocked from reading `/sys/class/thermal/*`, `/proc/loadavg`, and `scaling_governor`. AOM avoids unsolicited `su` popups on launch and marks the banner **`UNVERIFIED`**. Flip the **`Read Temp / Load / Gov with Root (su)`** switch inside the Stability Pre-Check card (or select **`ROOT FULL`**) to read live sensors via a single-shot `su` call.
- **How do I read the units and why is `vfs_getdents64` much larger than `stat()`?**
  - Time: `1,000 ns = 1 us` | `1,000 us = 1 ms` | `1,000 ms = 1 s` (lower is faster).
  - Memory: `1,024 KB = 1 MB` (lower uses less RAM).
  - `vfs_stat_*` checks **1 single file** (~1–3 us), whereas `vfs_getdents64` scans an **entire system directory** (~200+ entries in `/system/fonts` in one pass, ~100–300 us = 0.1–0.3 ms). Both are normal; always compare **A/B Delta %** on the same device while cool and idle (`Run Quality: CLEAN`).

---

## Expected Normal Overhead (Quick Summary)

> Absolute latency depends on SoC, kernel, and ROM. Always evaluate **delta (%) against your own device's Baseline A**. Detailed per-metric bands are in [docs/REFERENCE_RANGES.md](docs/REFERENCE_RANGES.md).

| Stack Layer | Expected Normal Overhead (vs Baseline) | Elevated / Investigate | Key Metrics |
|---|---|---|---|
| **Single Mount / Script Module** | VFS `< +5%`, Slab `< +2 MB`, Boot `+20-250 ms`, Zygote `~0 KB` | VFS `> +12%` or Boot `> +800 ms` | `vfs_stat_existing_ns`, `boot_post_fs_data_ms`, `mem_kernel_slab_kb` |
| **SuSFS** (`sus_path`/`sus_mount`/`sus_kstat`/`sus_maps`) | `stat(probe)` `+3% to +25%`, `getdents64` `+2% to +15%`, `mountinfo` `-10% to +20%`, Slab `+0.5-6 MB`, `post-fs-data` `+50-500 ms` | `stat(probe) > +40%`, `getdents64 > +30%`, `stime% > +10 pp` | `vfs_stat_sus_paths_ns`, `vfs_getdents64_ns`, `proc_mountinfo_read_us`, `cpu_kernel_ratio_pct` |
| **Zygisk** (ReZygisk / ZygiskNext / Magisk) | Zygote PSS `+1.5-12 MB`, App PSS `+0.3-3 MB`, VMAs `+5-40`, PLT ratio `1.00-1.25x`, Cold-Start `+10-60 ms` | Zygote PSS `> +20 MB` or Cold-Start `> +120 ms` | `mem_zygote_pss_kb`, `mem_self_pss_kb`, `mem_self_vmas`, `hook_plt_faccessat_ratio` |
| **LSPosed + Active Hooks** | Zygote PSS `+4-20 MB`, `system_server` PSS `+5-35 MB`, ART/JNI `+5-35%`, Binder `+5-30%`, Cold-Start `+30-150 ms` | Binder `> +50%`, `system_server` PSS `> +60 MB`, Cold-Start `> +250 ms` | `hook_binder_ipc_us`, `hook_art_reflect_ns`, `mem_system_server_pss_kb`, `cold_start_ms` |
| **Multi-Module Stack (5-15 mods)** | Composite `< +15%`, Boot `+0.3-3.0 s`, Interaction `ADDITIVE` | Composite `> +25%` or strong `SUPER-LINEAR` contention | Composite Index + Multi-Module Interaction |

---

## Documentation

| Document | Contents |
|---|---|
| [docs/INSTALL_AND_UNINSTALL.md](docs/INSTALL_AND_UNINSTALL.md) | Detailed step-by-step Non-Root & Root installation, SHA-256 verification, direct storage log export, and zero-leftover clean uninstall verification. |
| [docs/METHODOLOGY.md](docs/METHODOLOGY.md) | Exact statistical formulas (Hyndman-Fan Type-7 quantiles, MAD, SNR noise-floor, multi-module interaction, composite weights, automated bottleneck attribution). |
| [docs/REFERENCE_RANGES.md](docs/REFERENCE_RANGES.md) | Detailed normal vs elevated vs high overhead bands per metric and per root/hook/SuSFS layer, plus root-cause remediation tips. |
| [docs/SOURCES.md](docs/SOURCES.md) | Unambiguous primary documentation URLs (Linux kernel docs, man7.org, AOSP, Magisk, KernelSU, APatch, SuSFS, ReZygisk, LSPosed/LSPlant, peer-reviewed statistics papers) and useful engineering links. |
| [docs/USAGE.md](docs/USAGE.md) | Step-by-step SOPs for Non-Root baseline, Single Module, SuSFS (single-kernel & dual-kernel), Zygisk/LSPosed, and Multi-Module interaction tests. |
| [docs/SAFETY_AND_LIMITATIONS.md](docs/SAFETY_AND_LIMITATIONS.md) | Zero-leak engineering guarantees (RAII FDs, ASan/UBSan, timeout `su`, strict input validation, zero network permission), cross-OEM validity, and known limitations. |

---

## Download & Build

### Prebuilt Releases
Download verified APKs, the optional Root Module ZIP, and SHA-256 checksums from [GitHub Releases](https://github.com/dlagia/android-overhead-meter/releases):
- `AndroidOverheadMeter-release.apk` (`arm64-v8a` + `armeabi-v7a`, Android 8.0+)
- `aom-collector-v1.3.2.zip` (+ `.sha256`, optional Magisk/KernelSU/APatch module)

### Build & Verify Locally
```bash
# 1. C++17 Native Core + AddressSanitizer + UndefinedBehaviorSanitizer + 0-FD-leak tests
cmake -S native -B native/build -DAOM_BUILD_TESTS=ON -DAOM_ENABLE_SANITIZERS=ON
cmake --build native/build
ctest --test-dir native/build --output-on-failure -V

# 2. ShellCheck module and packaging scripts
shellcheck -x -P module -s sh module/*.sh module/common/*.sh scripts/package_module.sh

# 3. Android JVM Unit Tests, Lint, and APK build
cd android && gradle testDebugUnitTest lintDebug assembleRelease

# 4. Package Root Module ZIP
./scripts/package_module.sh dist
```

---

## License

[MIT License](LICENSE)
