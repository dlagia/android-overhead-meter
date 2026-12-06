# Normal Overhead Reference Ranges & Interpretation Guide

Because raw nanosecond and kilobyte figures vary across SoC tiers (e.g., Helio G95 vs Snapdragon 8 Gen 3), ROM weights (AOSP vs One UI/HyperOS), and kernel generations (4.14 Non-GKI vs 6.1 GKI), **always judge overhead using relative delta (%) and absolute delta ($\Delta$) against your own device's Baseline A**.

The ranges below represent typical empirical operating bands on ARM64 Android 8–15 devices and are built directly into AOM's severity classifier (`NORMAL` / `ELEVATED` / `HIGH`).

---

## 1. Expected Overhead by Stack Layer

### A. Stock / Non-Root Baseline (Reference Point)
Typical absolute values on an idle ARM64 phone (for sanity-checking that measurements are clean, not for cross-device comparison):
- `vfs_stat_existing_ns`: `800 – 3,500 ns`
- `vfs_open_close_ns`: `1,500 – 6,000 ns`
- `vfs_getdents64_ns` (`/system/fonts`): `60,000 – 350,000 ns` (`60 – 350 us`)
- `proc_maps_read_us`: `300 – 2,500 us`
- `proc_mountinfo_read_us`: `80 – 600 us`
- `hook_jni_noop_ns`: `15 – 60 ns`
- `hook_art_reflect_ns`: `60 – 250 ns`
- `hook_binder_ipc_us`: `250 – 1,500 us`
- `hook_plt_faccessat_ratio`: `0.95x – 1.15x`
- `cpu_involuntary_csw`: `< 50` on a quiet, idle phone

### B. Single Mount / Script Module (Magisk / KernelSU / APatch)
| Metric | Normal | Elevated | High (Investigate) | Typical Cause if High |
|---|---|---|---|---|
| VFS `stat` / `open` / `getdents64` | `< +5%` | `+5% to +12%` | `> +12%` | Deep nested OverlayFS mounts or bind-mounting hot directories (`/system/bin`, `/system/lib64`). |
| Kernel Slab (`mem_kernel_slab_kb`) | `< +2 MB` (`< +2%`) | `+2 to +8 MB` | `> +10 MB` | Many bind mounts or leaked kernel allocations. |
| `boot_post_fs_data_ms` | `+20 – 250 ms` | `+250 – 800 ms` | `> +800 ms` | Blocking network calls, heavy loops, or `sleep` inside `post-fs-data.sh`. |
| Zygote PSS (`mem_zygote_pss_kb`) | `~0 KB` | — | `> +1 MB` | Module unexpectedly ships a Zygisk library. |

### C. SuSFS (`sus_path`, `sus_mount`, `sus_kstat`, `sus_maps`, `try_umount`)
> **Critical:** SuSFS filters execute on unprivileged app UIDs (`uid >= 10000`) and generally skip UID 0. AOM runs all VFS and procfs probes from its unprivileged APK UID specifically to capture real SuSFS cost.

| Metric | Normal (Active Rules) | Elevated | High (Investigate) | Typical Cause if High |
|---|---|---|---|---|
| `vfs_stat_sus_paths_ns` | `+3% to +25%` | `+25% to +40%` | `> +40%` | Too many `sus_path` entries or unpruned legacy paths checked on every `filename_lookup`. |
| `vfs_getdents64_ns` | `+2% to +15%` | `+15% to +30%` | `> +30%` | Heavy `filldir64` filtering across system directories (`/system/fonts` or `/system/etc`). |
| `proc_mountinfo_read_us` | `-10% to +20%` | `+20% to +40%` | `> +40%` | Note: effective `try_umount` can make `mountinfo` **faster** (negative delta) by shrinking mount count. |
| `proc_maps_read_us` | `0% to +15%` | `+15% to +35%` | `> +35%` | Heavy `sus_maps` rules combined with large VMA tables. |
| `mem_kernel_slab_kb` | `+0.5 to +6 MB` (`< +8%`) | `+8% to +18%` | `> +18%` | Large kernel rule tables / mount namespace duplication. |
| `cpu_kernel_ratio_pct` | `< +10%` relative | `+10% to +25%` | `> +25%` | High kernel time spent inside VFS/procfs inline hooks. |
| `boot_post_fs_data_ms` | `+50 – 500 ms` | `+500 – 1,200 ms` | `> +1,200 ms` | Dozens of serial `ksu_susfs` invocations in `post-fs-data.sh` instead of batching or deferring non-critical rules to `service.sh`. |

### D. Zygisk Engine (ReZygisk / ZygiskNext / NeoZygisk / Magisk Zygisk)
| Metric | Normal | Elevated | High (Investigate) |
|---|---|---|---|
| `mem_zygote_pss_kb` | `+1.5 to +12 MB` (`< +10%`) | `+10% to +20%` | `> +20%` (`> +20 MB`) |
| `mem_self_pss_kb` | `+0.3 to +3 MB` (`< +10%`) | `+10% to +20%` | `> +20%` |
| `mem_self_vmas` | `+5 to +40 VMAs` (`< +8%`) | `+8% to +15%` | `> +15%` |
| `hook_plt_faccessat_ratio` | `1.00x – 1.25x` (`< +15%`) | `+15% to +30%` | `> +30%` |
| `cold_start_ms` | `+10 – 60 ms` (`< +10%`) | `+60 – 120 ms` | `> +120 ms` |

### E. LSPosed + Active ART / Framework Hooks
| Metric | Normal | Elevated | High (Investigate) |
|---|---|---|---|
| `mem_zygote_pss_kb` | `+4 to +20 MB` | `+20 to +30 MB` | `> +30 MB` |
| `mem_system_server_pss_kb` | `+5 to +35 MB` (`< +12%`) | `+12% to +25%` | `> +25%` (`> +60 MB`) |
| `hook_art_reflect_ns` / `hook_jni_noop_ns` | `+5% to +25%` | `+25% to +45%` | `> +45%` |
| `hook_binder_ipc_us` | `+5% to +25%` | `+25% to +50%` | `> +50%` (hot-path `PackageManager` / `AMS` hook!) |
| `cold_start_ms` | `+30 – 150 ms` | `+150 – 250 ms` | `> +250 ms` |

### F. Composite Overhead Index (Overall A/B Summary)
- **`NORMAL` (`< +12%`)**: Healthy overhead for a tuned root/SuSFS/Zygisk setup; negligible impact on daily fluidity.
- **`ELEVATED` (`+12% to +25%`)**: Measurable overhead; acceptable for heavy stacks (SuSFS + Zygisk + LSPosed + multiple modules), worth reviewing the Automated Bottleneck Diagnosis card.
- **`HIGH` (`> +25%`)**: Significant regression; inspect individual `HIGH` metrics and run Multi-Module Interaction analysis to isolate offending modules or conflicting hooks.
