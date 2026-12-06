# Sumber Informasi Primer (Verifiable Sources)

Setiap metrik dan metode pengukuran di **Android Overhead Meter (AOM)** bersumber langsung dari antarmuka kernel Linux, spesifikasi POSIX, dan dokumentasi resmi AOSP / ekosistem root Android berikut.

---

## 1. Sumber Waktu & Syscall Linux / POSIX

| Komponen | Antarmuka / Path | Referensi Primer |
|---|---|---|
| High-Resolution Monotonic Timer | `clock_gettime(CLOCK_MONOTONIC_RAW)` (fallback `CLOCK_MONOTONIC`) | Linux `clock_gettime(2)` man page — kebal terhadap penyesuaian NTP/adjtime sehingga aman untuk mikrobenchmark nanodetik. |
| VFS Inode & Path Lookup | `stat(2)`, `openat(2)`, `close(2)`, `faccessat(2)` | Linux `stat(2)`, `openat(2)`, `fs/namei.c`, `fs/stat.c` (Linux Kernel source tree). |
| Directory Enumeration | `syscall(SYS_getdents64, ...)` | Linux `getdents64(2)`, `fs/readdir.c` (`filldir64`). |
| Raw Syscall vs libc Wrapper | `syscall(SYS_getpid)`, `syscall(SYS_faccessat)` vs Bionic libc | Linux `syscall(2)`, Android Bionic libc & ELF PLT/GOT ABI. |
| CPU User vs Kernel Time | `getrusage(RUSAGE_SELF)` (`ru_utime`, `ru_stime`) | POSIX / Linux `getrusage(2)`. |

---

## 2. Sumber Procfs, Memori & Kernel Internals

| Metrik | Path Kernel | Referensi Primer |
|---|---|---|
| App / Zygote / `system_server` PSS & Private Dirty | `/proc/<pid>/smaps_rollup` (otomatis fallback ke `/proc/<pid>/smaps` untuk kernel Linux 4.14 Non-GKI) | Linux Kernel `Documentation/filesystems/proc.rst` — `smaps_rollup` diperkenalkan di Linux 4.14 mainline tetapi sering tidak di-backport pada kernel vendor 4.14 lama, sehingga fallback `smaps` menjamin akurasi lintas versi kernel. |
| Process VMA & Loaded Libraries | `/proc/self/maps` | Linux `proc(5)` — menunjukkan seluruh VMA, halaman `rwxp` anonim (trampoline JIT/inline hook), serta pustaka `.so` yang dipetakan ke proses. |
| Visible Mount Table & OverlayFS | `/proc/self/mountinfo`, `/proc/mounts` | Linux `Documentation/filesystems/proc.rst` (`mountinfo`), `Documentation/filesystems/overlayfs.rst`. |
| Kernel Slab & Memory Breakdown | `/proc/meminfo` (`Slab`, `SReclaimable`, `SUnreclaim`, `PageTables`, `KernelStack`, `MemAvailable`) | Linux `Documentation/filesystems/proc.rst` (`/proc/meminfo`). |
| Boot Monotonic Uptime | `/proc/uptime` | Linux `proc(5)` (`/proc/uptime`). |
| Background Load & Thermal Guard | `/proc/loadavg`, `/sys/class/thermal/thermal_zone*/temp` | Linux `proc(5)`, Linux Thermal Sysfs API (`Documentation/driver-api/thermal/sysfs-api.rst`). |

---

## 3. Sumber Android Framework (AOSP)

| Metrik | Antarmuka AOSP | Referensi Primer |
|---|---|---|
| ART <-> JNI Boundary | JNI native method (`System.nanoTime()` + `nativeNoopPing`) | AOSP ART & JNI Specification (`art/runtime/jni`). |
| ART Reflection Dispatch | `java.lang.reflect.Method.invoke()` | AOSP ART Reflection (`art/runtime/reflection.cc`). |
| Binder IPC Latency | `PackageManager.getPackageInfo()` | AOSP Binder IPC & `PackageManagerService` (`frameworks/base/services/core/java/com/android/server/pm`). |
| Boot Timing Fallback | `ro.boottime.*` system properties | AOSP `system/core/init` boot timing properties (Android 8.0+ / API 26+). |
| App Cold-Start Latency | `am force-stop <pkg>` + `am start -W -n <component>` (`TotalTime`) | AOSP `ActivityManagerShellCommand` (`frameworks/base/services/core/java/com/android/server/am`). |

---

## 4. Sumber Ekosistem Root, SuSFS, Zygisk & Hook

| Komponen | Mekanisme yang Diukur | Referensi Primer |
|---|---|---|
| **Magisk / KernelSU / KernelSU-Next / APatch** | Fase `post-fs-data.sh` (blocking), `service.sh` (late_start), `boot-completed.sh`, serta `/data/adb/modules/*` dan OverlayFS/magic mount. | Dokumentasi resmi Magisk Module Developer Guide, KernelSU Module Guide, dan APatch Module Lifecycle. |
| **SuSFS (`susfs4ksu`)** | Hook kernel pada `fs/namei.c`, `fs/readdir.c`, `fs/stat.c`, `fs/proc_namespace.c`, `fs/proc/task_mmu.c` (`sus_path`, `sus_mount`, `sus_kstat`, `sus_maps`, `try_umount`). Filter SuSFS umumnya aktif untuk **unprivileged app UID (`uid >= 10000`)** dan melewati root UID 0 — alasan utama AOM menjalankan probe VFS & procfs dari proses APK non-root! | Repositori & patch SuSFS (`simonpunk/susfs4ksu`). |
| **Zygisk / ReZygisk / ZygiskNext / NeoZygisk** | Injeksi ke `zygote64`/`zygote`, penambahan VMA & `Private_Dirty`/`PSS` pada Zygote dan setiap aplikasi hasil fork, serta PLT/GOT hook. | Dokumentasi arsitektur Zygisk API & implementasi ReZygisk / ZygiskNext. |
| **LSPosed / LSPlant / Pine / Dobby / ShadowHook** | Hook metode ART (tercermin di `hook_art_reflect_ns`, `hook_jni_noop_ns`, `hook_binder_ipc_us`), injeksi ke `system_server`, serta anon RWX trampoline di `/proc/self/maps`. | Dokumentasi arsitektur LSPlant & LSPosed. |

---

## 5. Sumber Metodologi Statistik

- Hyndman, R. J., & Fan, Y. (1996). *Sample Quantiles in Statistical Packages*. The American Statistician, 50(4), 361–365 (Type 7 quantile estimator).
- Leys, C., Ley, C., Klein, O., Bernard, P., & Licata, L. (2013). *Detecting outliers: Do not use standard deviation around the mean, use absolute deviation around the median*. Journal of Experimental Social Psychology, 49(4), 764–766 (MAD & faktor konsistensi normal $1.4826$).
