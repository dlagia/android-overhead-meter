# Technical Glossary & 30-Second Reading Guide

Plain-English reference for every technical term, unit, and verdict displayed in **Android Overhead Meter (AOM)** and its exported diagnostic reports. This same glossary is built into the app under the **Guide** tab (searchable and filterable by topic).

---

## 30-Second Reading Guide (TL;DR)

1. **Check Run Quality first:** Aim for **`CLEAN` (`80–100/100`)** on both Baseline A and Target B. If a run is `NOISY`, let the phone cool/idle and re-run before comparing.
2. **Read A/B `Delta %` + `SIGNIFICANT`:** Positive (`+`) means Target B is slower/heavier (overhead); negative (`-`) means faster/lighter. Trust **`SIGNIFICANT`** changes and ignore **`NOISE`**.
3. **Follow Automated Bottleneck Diagnosis:** Check the diagnosis summary and any **`HIGH`** metrics to pinpoint whether VFS/SuSFS, Zygisk, LSPosed, or mounts caused the overhead.

---

## 1. Units & Statistics

| Term | Plain-English Meaning | What to Watch / Impact |
|---|---|---|
| **`ns` / `us` / `ms`** | Time units for latency: `1,000 ns = 1 us`, `1,000 us = 1 ms`, `1,000 ms = 1 s`. | Lower is faster. Large `ns` values like `150,000 ns` are still only `0.15 ms`. |
| **`Median`, `P25`, `P75`, `P99`** | Percentiles of repeated probe samples. `Median` (`P50`) is the middle run; `P25–P75` is the typical middle half; `P99` is the slowest 1%. | AOM compares Medians so one background hiccup does not skew A/B results. High `P99` flags stutter/spikes. |
| **`IQR` & `MAD`** | Outlier-resistant spread metrics. `IQR = P75 - P25`; `MAD` is the median distance from the median. | Lower means steadier timing. AOM scales `1.4826 × MAD` to compute robust `CV%` and `SNR`. |
| **`CV%`** | Percentage timing jitter relative to the median (`1.4826 × MAD / median × 100%`). | `< 5%` is very steady; `>= 12%` triggers a Run Quality deduction; `>= 25%` indicates background noise or frequency swings. |
| **`SNR`** | Signal-to-Noise Ratio: A/B median gap divided by combined measurement noise of A and B. | `SNR >= 2.0` (with `\|Delta%\| >= 3%`) confirms a real shift rather than random variance. |
| **`SIGNIFICANT` / `MARGINAL` / `NOISE`** | Statistical confidence verdict for an A/B delta. | Ignore `NOISE` even if the raw `%` is non-zero; only act on `SIGNIFICANT` shifts. |
| **`NORMAL` / `ELEVATED` / `HIGH`** | Empirical overhead severity classification for Android root stacks. | `NORMAL` (`< +12%` composite) is healthy; `ELEVATED` (`+12–25%`) is noticeable; `HIGH` (`> +25%`) warrants checking specific modules. |
| **`Weighted Composite Overhead`** | Single weighted average `Delta %` across core VFS, procfs, hook, memory, and CPU metrics. | Quick overall summary, but always inspect individual `HIGH` metrics so one bottleneck is not averaged away. |
| **`ADDITIVE` / `SUPER-LINEAR` / `SUB-LINEAR`** | Multi-Module interaction result (`Delta_combined - sum(Delta_single_i)`). | `SUPER-LINEAR` signals module contention (chained hooks/stacked mounts); `ADDITIVE` sums cleanly; `SUB-LINEAR` means shared base cost is paid once. |

---

## 2. Memory, Process & Stability

| Term | Plain-English Meaning | What to Watch / Impact |
|---|---|---|
| **`PSS`** | Proportional Set Size: a process's private RAM plus its fair share of shared libraries. | More accurate than RSS for measuring real per-app and Zygote RAM added by Zygisk/LSPosed. |
| **`VMA`** | Virtual Memory Area: a contiguous memory mapping in `/proc/self/maps` (libraries, heap, code, trampolines). | Extra injected `.so` libraries raise VMA count and slow `/proc/self/maps` reads. |
| **`Kernel Slab`** | Kernel-internal RAM cache for objects like dentries, inodes, mounts, and root/SuSFS rule tables (`SReclaimable` / `SUnreclaim`). | `SReclaimable` can be freed under memory pressure; `SUnreclaim` stays pinned. Large jumps indicate heavy mounts or kernel structures. |
| **`FD`** | File Descriptor: OS handle for an open file, directory, or socket (shown as `FD=before->after`). | AOM uses RAII wrappers for 0 native FD leaks. Growth `> +12` triggers a Run Quality deduction. |
| **`Zygote`** | Android's parent template process (`zygote64`/`zygote`) that forks every app on launch. | Zygisk and LSPosed load here first, propagating baseline overhead to every app started afterward. |
| **`system_server`** | Core Android OS process hosting `ActivityManager`, `PackageManager`, `WindowManager`, and system services. | Heavy LSPosed hooks in `system_server` increase both `system_server` PSS and Binder IPC latency. |
| **`RunQ`** | Active runnable threads waiting for or running on CPU cores (`runnable / cpuCores` from `/proc/loadavg`). | Fairly measures real CPU contention across 4–10+ core SoCs without false alarms from vendor `D-state` threads. |
| **`Load1m` & `D-State`** | Linux 1-minute load average includes both active runnable (`R`) and uninterruptible sleep (`D-state`) kernel threads. | MediaTek, Exynos, and Unisoc kernels often idle at `Load1m` 20–30 due to vendor `D-state` threads; AOM grades `RunQ` instead. |
| **`csw`** | Involuntary context switches (`ru_nivcsw`): times the OS forcibly paused AOM's probe thread for another task. | Keep `< 100` (ideally `< 50`). High `csw` (`>= 200`) means background contention — re-run idle. |
| **`stime%`** | Percentage of probe CPU time spent inside Linux kernel space rather than user space. | Naturally high (`~85–96%`) during syscall-heavy VFS probes; compare A/B shift to detect extra kernel-hook CPU work. |
| **`CPU Governor`** | Kernel frequency scaling policy (`schedutil`, `walt`, `powersave`). | Match governors between A and B. `powersave` caps clocks and deducts `-15` Run Quality points. |
| **`Cold-Start`** | Time to launch an app from a completely stopped state (`am force-stop` + `am start -W`, median of 3 launches in `ROOT FULL`). | Captures real user-felt launch delay across Zygote fork, Zygisk, LSPosed hooks, and VFS lookups. |

---

## 3. Kernel, VFS & Hooking

| Term | Plain-English Meaning | What to Watch / Impact |
|---|---|---|
| **`VFS` (`stat` / `openat` / `getdents64`)** | Linux Virtual File System layer handling file metadata checks (`stat`), file opens (`openat`), and directory scans (`getdents64`). | Directly exposes OverlayFS mount depth and SuSFS path/directory filtering cost. |
| **`procfs`** | Virtual `/proc` filesystem exposing live kernel and process metadata (`maps`, `mountinfo`, `meminfo`, `uptime`, `loadavg`). | Reading `/proc/self/maps` and `/proc/self/mountinfo` slows down when VMA counts, mount tables, or hide filters grow. |
| **`Raw Syscall`** | Direct request into the Linux kernel bypassing userspace Bionic `libc` wrappers. | Comparing `libc` vs raw syscall separates userspace hooks from kernel-level overhead. |
| **`PLT/GOT` vs `Inline Hook`** | Userspace hooking methods: PLT/GOT redirects shared-library calls; inline hooks patch function instructions directly. | `hook_plt_faccessat_ratio` near `1.00x` means clean userspace; `> 1.25x` signals active userspace interception. |
| **`ART` & `JNI`** | ART executes Java/Kotlin app bytecode; JNI bridges ART and native C/C++ code. | Spikes in JNI or ART reflection latency indicate active ART method-table or trampoline hooks (LSPosed/LSPlant). |
| **`Binder IPC`** | Android's core inter-process communication channel between apps and `system_server`. | Uncached Binder latency rises sharply when LSPosed modules hook busy `system_server` APIs. |
| **`App UID (>= 10000)` vs `UID 0`** | Normal Android apps run as unprivileged `UID >= 10000`; root shells run as `UID 0`. | SuSFS and root-hiding filters bypass `UID 0`, so AOM probes VFS/procfs from its unprivileged App UID to capture real filter cost. |

---

## 4. Root, Mount & SuSFS

| Term | Plain-English Meaning | What to Watch / Impact |
|---|---|---|
| **`OverlayFS`** | Linux layered filesystem used by root managers to overlay module files onto read-only system partitions. | Lightweight for simple overlays, but deeply nested overlays on hot directories raise VFS lookup and `getdents64` latency. |
| **`Magic Mount`** | Bind-mounting individual module files and directories over `/system` via `tmpfs` skeletons. | Adds many entries to `mountinfo` unless unmounted/hidden for target apps. |
| **`NoMount`** | Kernel-level path redirection that replaces system files without creating visible OverlayFS or bind mounts. | Keeps visible mounts and `/proc/self/mountinfo` lean, shifting small cost into VFS path lookups. |
| **`SuSFS`** | Kernel patchset for KernelSU hiding root paths (`sus_path`), mounts (`sus_mount`/`try_umount`), file metadata (`sus_kstat`), and memory maps (`sus_maps`). | Excessive `sus_path` or `sus_maps` rules increase VFS `stat`, `getdents64`, and `procfs` latency for unprivileged apps. |
| **`Zygisk`** | Mechanism (`ReZygisk`, `ZygiskNext`, `NeoZygisk`, Magisk Zygisk) loading native module code inside Zygote so modules run inside app processes. | Adds baseline Zygote/App PSS and VMAs. AOM never uses Zygisk itself to avoid observer effect. |
| **`LSPosed` / `LSPlant`** | Modern Xposed framework (`LSPosed`) and its ART hooking engine (`LSPlant`) for intercepting Java/Kotlin methods. | Overhead scales with the number and hot-path frequency of hooked framework/app methods. |
| **`post-fs-data` / `service` / `boot_completed`** | Root module boot stages: `post-fs-data` blocks Android init; `service` runs asynchronously later; `boot_completed` fires when Android finishes booting. | Slow loops or serial commands in `post-fs-data.sh` linearly delay phone boot time. |
| **`SAF`** | Android Storage Access Framework: system document picker allowing AOM to export logs directly to Downloads/Documents. | Requires zero runtime storage permissions while keeping exports user-controlled. |

---

## See Also
- [docs/USAGE.md](USAGE.md) — Step-by-step benchmark SOPs
- [docs/REFERENCE_RANGES.md](REFERENCE_RANGES.md) — Normal vs elevated vs high overhead bands
- [docs/METHODOLOGY.md](METHODOLOGY.md) — Exact statistical formulas and composite weighting
