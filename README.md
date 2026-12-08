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
|       30-Second Guide & Searchable Glossary, Mount Mode / NoMount,     |
|       Automated Bottleneck Diagnosis, Multi-Module Interaction,        |
|       Live Stability Pre-Check, Direct Storage Log Export              |
|       (.zip / .log / .csv / .json / .md via SAF — zero storage perms)  |
+-----------------------------------+------------------------------------+
                                    | reads optional boot snapshot
+-----------------------------------v------------------------------------+
|  2. Root Module Collector (`aom-collector-v1.4.4.zip`) — OPTIONAL      |
|     - Zero daemon, zero Zygisk, zero system/ mount (0 KB idle RAM)     |
|     - Records monotonic `post-fs-data`, `service`, `boot_completed`,   |
|       `mount_mode`, and stack metadata to `/data/adb/aom/boot_snapshot.json`|
+------------------------------------------------------------------------+
```

---

## Run Modes, 30-Second Reading Guide & Quick FAQ

### How to Read Results in 30 Seconds
1. **Check Run Quality first:** Aim for **`CLEAN` (`80–100/100`)** on both Baseline A and Target B.
2. **Focus on A/B `Delta %` + `SIGNIFICANT`:** Positive (`+`) = slower/heavier; negative (`-`) = faster/lighter. Ignore `NOISE`.
3. **Check Automated Bottleneck Diagnosis:** Follow `HIGH` / `ELEVATED` findings to isolate VFS/SuSFS, Zygisk, LSPosed, or mount overhead.
> Unfamiliar with `PSS`, `VMA`, `MAD`, `SNR`, `RunQ`, `D-state`, `OverlayFS`, `NoMount`, `PLT/GOT`, or `SAF`? See the full [Technical Glossary (docs/GLOSSARY.md)](docs/GLOSSARY.md) or search directly inside the app's **Guide** tab.

### Which Run Mode Should I Use?
| Mode | Root (`su`) | Opens Another App? | Best For |
|---|---|---|---|
| **`AUTO`** *(Recommended)* | Used if granted | No (stays in AOM) | Fast daily/A/B benchmarks covering VFS, procfs, PLT, JNI, ART, Binder, SuSFS, Mount Mode, Slab, Zygote, `system_server`, and Boot phases. |
| **`NON ROOT ONLY`** | Never called | No (stays in AOM) | Stock/unrooted baseline or pure unprivileged App UID probing. |
| **`ROOT FULL`** | Required | Yes (3x Cold-Start, then returns to AOM) | Full Root audit **plus** real-world app **Cold-Start (`cold_start_ms`)** timing. |

### Quick FAQ
- **What is Cold-Start (`cold_start_ms`) and why does `ROOT FULL` open Settings?**
  Cold-Start measures the real-world time to launch an app from a completely stopped state (`am force-stop` + `am start -W`, repeated 3 times, median reported). Every cold launch traverses the full stack: **Zygote fork -> Zygisk module load -> LSPosed hooks -> SuSFS/OverlayFS/NoMount VFS lookups -> first rendered frame**. The default target is `com.android.settings/.Settings`, so Settings opens 3 times on screen and AOM automatically returns to the foreground when finished. Use **`AUTO`** if you want to skip Cold-Start.
- **Why do `Temp`, `RunQ / Load1m`, and `Gov` show `N/A` at the top?**
  On modern Android (SELinux enforcing), unprivileged apps are blocked from reading `/sys/class/thermal/*`, `/proc/loadavg`, and `scaling_governor`. AOM avoids unsolicited `su` popups on launch and marks the banner **`UNVERIFIED`**. Flip the **`Read Temp / Load / Gov with Root (su)`** switch inside the Stability Pre-Check card (or select **`ROOT FULL`**) to read live sensors via a single-shot `su` call.
- **Why is my 1-minute `Load1m` high (e.g., `20–30`) when my phone is idle?**
  Linux `/proc/loadavg` counts both active runnable threads (`R`) and uninterruptible sleep (`D-state`) vendor kernel threads. Many MediaTek, Exynos, and Unisoc kernels keep 15–30 vendor kernel threads permanently in `D-state`, so idle `Load1m` sits around `20–30` even when CPU usage is near 0%. AOM therefore evaluates **core-normalized active `RunQ`** (`runnable / cpuCores` from `/proc/loadavg`), **`involuntary_csw`**, and **sample `CV%`** so every SoC and kernel is judged fairly on actual CPU contention.
- **How do I read the units and why is `vfs_getdents64` much larger than `stat()`?**
  - Time: `1,000 ns = 1 us` | `1,000 us = 1 ms` | `1,000 ms = 1 s` (lower is faster).
  - Memory: `1,024 KB = 1 MB` (lower uses less RAM).
  - `vfs_stat_*` checks **1 single file** (~1–3 us), whereas `vfs_getdents64` scans an **entire system directory** (~200+ entries in `/system/fonts` in one pass, ~100–300 us = 0.1–0.3 ms). Both are normal; always compare **A/B Delta %** on the same device while cool and idle (`Run Quality: CLEAN`).

---

## Run Quality Score Standard (0–100, All Kernels & SoCs)

Every capture starts at **100 points** (clamped `0–100`) and applies deterministic, hardware-normalized deductions that hold identically across **Qualcomm Snapdragon, MediaTek Helio/Dimensity, Samsung Exynos, Google Tensor, Huawei Kirin, and Unisoc** (`4` to `10+` cores, Linux `4.14` Non-GKI through `6.x` GKI). This same rubric is built into the app (tap any **Run Quality** card or open the **Guide** tab) and exported diagnostic logs.

### Grade Bands
| Score | Grade | Meaning |
|---|---|---|
| **`80–100`** | **`CLEAN`** | Cool, low-jitter, uncontended capture — valid for strict A/B comparisons and sharing. |
| **`55–79`** | **`FAIR`** | Usable capture with minor caveats (e.g., warm SoC, moderate preemption, or powersave) — note deductions before strict A/B claims. |
| **`0–54`** | **`NOISY`** | High thermal throttling, active CPU contention, or timing jitter — let the device cool/idle and re-run. |

### Universal Deduction Criteria
| Criterion | Target (0 penalty) | Deduction | Why It Applies to All Kernels & SoCs |
|---|---|---|---|
| **CPU Thermal State** | `< 44.0°C` | `44.0–49.9°C`: **`-20`** \| `>= 50.0°C`: **`-35`** | Standard mobile ARM silicon/skin thermal throttling threshold across CPU/TSENS/cluster/BIG-MID-LITTLE zones. |
| **Active CPU Queue (`RunQ`)** | `runnable < max(3, ceil(cores / 2))` | `>= 50%` cores: **`-20`** \| `>= 100%` cores: **`-35`** | Uses median of 5 zero-fork `/proc/loadavg` `R/T` runnable-thread samples normalized by `cpuCores` (captured pre-probe), excluding vendor `D-state` inflation on MediaTek/Exynos/Unisoc. *(Legacy JSON fallback without `RunQ`: `load1m / cores >= 0.4375` `-20`, `>= 1.0` `-35`.)* |
| **CPU Preemption (`involuntary csw`)** | `< 100` | `100–199`: **`-15`** \| `>= 200`: **`-30`** | Direct `getrusage(RUSAGE_THREAD).ru_nivcsw` count during the probe — 100% SoC-, kernel-, and root-independent. |
| **Core Timing Jitter (`max CV%`)** | `< 12.0%` | `12.0–24.9%`: **`-12`** \| `>= 25.0%`: **`-25`** | Worst robust CV (`1.4826 × MAD / median`) across the 6 core VFS/procfs probes; directly catches DVFS/GC/background disturbance. |
| **CPU Scaling Governor** | Normal (`schedutil`, `walt`, etc.) | `powersave`: **`-15`** | Flags frequency-capped `powersave` mode that inflates latency independently of root modules. |
| **Audit Scope & FD Hygiene** | Root active & FD growth `<= +12` | Non-Root: **`-10`** *(caps clean Non-Root at `90/100 CLEAN`)* \| FD growth `> +12`: **`-10`** | Distinguishes partial unprivileged scope from full root audit and flags potential file descriptor leaks. |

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
| [docs/GLOSSARY.md](docs/GLOSSARY.md) | 30-second reading guide and plain-English glossary for all AOM terms (`PSS`, `VMA`, `MAD`, `SNR`, `RunQ`, `D-state`, `OverlayFS`, `NoMount`, `SuSFS`, `PLT/GOT`, `SAF`, etc.). |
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
- `aom-collector-v1.4.4.zip` (+ `.sha256`, optional Magisk/KernelSU/APatch module)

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
