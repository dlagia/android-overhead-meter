# Primary Sources & Useful Links

Every metric, parser, and statistical threshold in **Android Overhead Meter (AOM)** maps directly to an official specification or upstream project below.

---

## 1. Linux Kernel & POSIX Specifications

| Topic | Exact Interface | Official Source |
|---|---|---|
| High-resolution monotonic timing | `clock_gettime(CLOCK_MONOTONIC_RAW)` | https://man7.org/linux/man-pages/man2/clock_gettime.2.html |
| VFS stat / path resolution | `stat(2)`, `fstatat(2)` | https://man7.org/linux/man-pages/man2/stat.2.html |
| File descriptor open/close | `openat(2)`, `close(2)` | https://man7.org/linux/man-pages/man2/openat.2.html |
| Directory enumeration | `getdents64(2)` | https://man7.org/linux/man-pages/man2/getdents64.2.html |
| Raw syscall invocation | `syscall(2)` | https://man7.org/linux/man-pages/man2/syscall.2.html |
| Process CPU `utime`/`stime` & context switches | `getrusage(2)` (`ru_utime`, `ru_stime`, `ru_nvcsw`, `ru_nivcsw`) | https://man7.org/linux/man-pages/man2/getrusage.2.html |
| `/proc/meminfo`, `/proc/<pid>/smaps_rollup`, `/proc/<pid>/smaps`, `/proc/<pid>/maps`, `/proc/<pid>/mountinfo`, `/proc/uptime`, `/proc/loadavg` | Linux procfs | https://docs.kernel.org/filesystems/proc.html & https://man7.org/linux/man-pages/man5/proc.5.html |
| OverlayFS merged directories & copy-up | `overlayfs` | https://docs.kernel.org/filesystems/overlayfs.html |
| CPU scaling governor | `/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor` | https://docs.kernel.org/admin-guide/pm/cpufreq.html |
| Thermal zones | `/sys/class/thermal/thermal_zone*/temp` | https://docs.kernel.org/driver-api/thermal/sysfs-api.html |

> **Kernel 4.14 Non-GKI Note:** `/proc/<pid>/smaps_rollup` was added in mainline Linux 4.14, but many vendor 4.14 kernels omit it. AOM checks `smaps_rollup` first and falls back automatically to summing `/proc/<pid>/smaps` so memory accounting stays accurate on both older Non-GKI and modern GKI kernels.

---

## 2. Android / AOSP Official Documentation

| Topic | Source |
|---|---|
| Android Runtime (ART) & JNI architecture | https://source.android.com/docs/core/runtime |
| Android memory accounting (RSS, PSS, Private Dirty, Zygote CoW) | https://developer.android.com/topic/performance/memory-overview |
| App cold-start measurement (`am start -W`, `TotalTime`, `WaitTime`) | https://developer.android.com/topic/performance/vitals/launch-time |
| Binder IPC architecture | https://source.android.com/docs/core/architecture/hidl/binder-ipc |
| Android 16 KB page-size alignment (`-Wl,-z,max-page-size=16384`) | https://developer.android.com/guide/practices/page-sizes |

---

## 3. Root Managers, SuSFS, Zygisk & Hooking Frameworks

| Ecosystem Component | Upstream Repository / Docs |
|---|---|
| **Magisk** (boot stages, magic mount, module spec) | https://github.com/topjohnwu/Magisk & https://topjohnwu.github.io/Magisk/guides.html |
| **KernelSU** (module lifecycle, OverlayFS, umount) | https://github.com/tiann/KernelSU & https://kernelsu.org/guide/module.html |
| **APatch** (KernelPatch root manager & module runtime) | https://github.com/bmax121/APatch |
| **SuSFS (`susfs4ksu`)** (VFS/procfs kernel hiding hooks) | https://gitlab.com/simonpunk/susfs4ksu |
| **ReZygisk** (open-source Zygisk implementation) | https://github.com/PerformanC/ReZygisk |
| **ZygiskNext** (standalone Zygisk engine) | https://github.com/Dr-TSNG/ZygiskNext |
| **LSPosed & LSPlant** (ART method hooking architecture) | https://github.com/LSPosed/LSPosed & https://github.com/LSPosed/LSPlant |

---

## 4. Peer-Reviewed Statistical References

- **Hyndman, R. J., & Fan, Y. (1996).** *Sample Quantiles in Statistical Packages.* The American Statistician, 50(4), 361–365. DOI: https://doi.org/10.1080/00031305.1996.10473566
- **Leys, C., Ley, C., Klein, O., Bernard, P., & Licata, L. (2013).** *Detecting outliers: Do not use standard deviation around the mean, use absolute deviation around the median.* Journal of Experimental Social Psychology, 49(4), 764–766. DOI: https://doi.org/10.1016/j.jesp.2013.03.013

---

## 5. Useful Complementary Android Profiling Tools

- **Android `simpleperf`** (hardware PMU & kernel/userspace CPU flamegraphs): https://android.googlesource.com/platform/system/extras/+/main/simpleperf/doc/README.md
- **Perfetto System Tracing** (kernel ftrace, sched slices, Binder transactions, frame timing): https://perfetto.dev/docs/
- **Android `dumpsys` diagnostics** (`meminfo`, `batterystats`, `procstats`): https://developer.android.com/tools/dumpsys
