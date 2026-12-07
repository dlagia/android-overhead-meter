# Methodology & Calculation Formulas

Every figure reported by **Android Overhead Meter (AOM)** is computed from deterministic, reproducible formulas without black-box heuristics.

---

## 1. Robust Per-Metric Statistics

Android latency distributions are right-skewed due to DVFS frequency scaling, ART GC pauses, and scheduler preemption. Arithmetic mean and standard deviation are easily distorted by single outliers.

After discarding the initial **warmup** iterations ($\ge 10\%$ to warm CPU caches, VFS dentry/inode caches, and ART JIT):

1. **Batched Timing for Coarse ARM Timers**:
   Many mobile SoCs run the ARM Generic Timer (`CNTVCT_EL0`) at 13–19.2 MHz (52–77 ns per tick). Sub-10 µs native probes (`stat()`, `openat()+close()`, `faccessat()`, `getpid()`) execute in batches ($K = 15\text{–}32$ calls per timed sample), dividing total elapsed time by $K$. This reduces timer quantization error by $15\text{–}32\times$, amortizes `clock_gettime()` overhead, and guarantees every `stat(sus_paths)` sample covers exact full rotations of all probe paths.

2. **Quantiles (Hyndman-Fan Type 7 linear interpolation)**:
   $$Q(p) = x_{\lfloor h \rfloor} + (h - \lfloor h \rfloor)\bigl(x_{\lceil h \rceil} - x_{\lfloor h \rfloor}\bigr), \quad h = p \cdot (n - 1)$$
   - **Median**: $\tilde{x} = Q(0.50)$ (primary estimator)
   - **IQR**: $Q(0.75) - Q(0.25)$
   - **Tail latencies**: $P_{95} = Q(0.95)$, $P_{99} = Q(0.99)$

3. **Median Absolute Deviation (MAD) & Robust Scale ($\sigma_{\text{MAD}}$)**:
   $$\text{MAD} = \text{median}\bigl(|x_i - \tilde{x}|\bigr)$$
   $$\sigma_{\text{MAD}} = 1.4826 \times \text{MAD}$$
   The factor $1.4826 = 1/\Phi^{-1}(0.75)$ aligns $\sigma_{\text{MAD}}$ with the Gaussian standard deviation while retaining a 50% breakdown point against outliers.

4. **Robust Coefficient of Variation**:
   $$\text{CV}_{\text{robust}} = \frac{\sigma_{\text{MAD}}}{|\tilde{x}|} \times 100\%$$
   Lower $\text{CV}_{\text{robust}}$ confirms cleaner measurement stability.

---

## 2. A/B Comparison (Baseline A vs Target B)

1. **Absolute Overhead**:
   $$\Delta = \tilde{x}_B - \tilde{x}_A$$

2. **Relative Overhead (%)**:
   $$\Delta_{\%} = \begin{cases} \dfrac{\tilde{x}_B - \tilde{x}_A}{|\tilde{x}_A|} \times 100\% & \text{if } |\tilde{x}_A| > 10^{-9} \\ \text{N/A} & \text{otherwise} \end{cases}$$

3. **Noise-Floor Signal-to-Noise Ratio (SNR)**:
   To prevent false infinite SNR when discrete/quantized samples produce $\text{MAD} = 0$ (or even $\text{IQR} = 0$), AOM uses the effective robust scale:
   $$\sigma_{\text{eff}} = \max\!\left(1.4826 \times \text{MAD},\; \frac{\text{IQR}}{1.34898},\; 0.005 \times |\tilde{x}|\right)$$
   with a fallback to $(P_{95} - \tilde{x}) / 1.64485$ when both $\text{MAD} = 0$ and $\text{IQR} = 0$:
   $$\text{SNR} = \frac{|\tilde{x}_B - \tilde{x}_A|}{\sqrt{\sigma_{\text{eff},A}^2 + \sigma_{\text{eff},B}^2 + \epsilon}}, \quad \epsilon = 10^{-9}$$

   **Significance Classification**:
   - `SIGNIFICANT`: $\text{SNR} \ge 2.0$ **and** $|\Delta_{\%}| \ge 3.0\%$ (single-point metrics without sample distributions: $|\Delta_{\%}| \ge 5.0\%$).
   - `MARGINAL`: $\text{SNR} \ge 1.0$ **and** $|\Delta_{\%}| \ge 1.5\%$ (single-point: $|\Delta_{\%}| \ge 2.0\%$).
   - `NOISE`: Within normal Android jitter; do not treat as real module overhead.

---

## 3. Multi-Module Interaction Overhead

Stacking multiple modules can create **super-linear** cost from chained hooks, stacked OverlayFS directories, and TLB/dentry cache pressure.

Given Baseline $B$, single-module snapshots $M_1, \dots, M_k$ ($k \ge 2$), and Combined snapshot $C$:
$$\Delta_i = \tilde{x}_{M_i} - \tilde{x}_B, \qquad \Delta_{\text{combined}} = \tilde{x}_C - \tilde{x}_B$$
$$\Delta_{\text{interaction}} = \Delta_{\text{combined}} - \sum_{i=1}^{k} \Delta_i$$

With noise tolerance scale $R = \max(0.03|\tilde{x}_B|,\; 0.10|\sum \Delta_i|,\; 10^{-9})$:
- $\Delta_{\text{interaction}} > R \implies$ **`SUPER-LINEAR (Contention)`**: modules compound each other's cost.
- $|\Delta_{\text{interaction}}| \le R \implies$ **`ADDITIVE (~Linear)`**: total cost equals the sum of individual modules.
- $\Delta_{\text{interaction}} < -R \implies$ **`SUB-LINEAR (Amortized)`**: shared infrastructure cost (e.g., base Zygisk footprint) is paid once.

---

## 4. Domain-Specific Separation Formulas

### Userspace PLT/GOT vs Kernel Syscall Separation
$$\text{Wrapper Ratio} = \frac{\text{median}(\text{libc\_faccessat\_ns})}{\text{median}(\text{raw\_SYS\_faccessat\_ns})}$$
Batches are **interleaved** in alternating `(A, B)` / `(B, A)` order to cancel CPU frequency ramp and thermal drift between userspace and raw syscall measurements.
- If `raw_SYS_faccessat_ns` increases while ratio stays $\approx 1.0$: overhead originates in the **kernel** (SuSFS, OverlayFS, LSM/SELinux).
- If ratio rises sharply above baseline ($> 1.3\times$): overhead originates in **userspace** PLT/GOT or inline hooks on Bionic libc symbols.

### Uncached Binder IPC Measurement
On Android 11+, `PackageManager.getPackageInfo()` is served from an in-process `PropertyInvalidatedCache`, bypassing the Binder driver after warmup. AOM measures `ActivityManager.getMyMemoryState()` with a pre-allocated `RunningAppProcessInfo` object (zero heap allocation inside the timed loop, zero permissions, guaranteed synchronous `/dev/binder` transaction to `system_server`).

### Kernel CPU Ratio & Scheduler Contention
From `getrusage(RUSAGE_THREAD)` bracketing the deterministic native probe thread (isolating probe CPU time from Android UI/RenderThread/ART JIT threads):
$$\text{Kernel CPU Ratio (\%)} = \frac{\Delta \text{ru\_stime}}{\Delta \text{ru\_utime} + \Delta \text{ru\_stime}} \times 100\%$$
Involuntary preemptions $\Delta \text{ru\_nivcsw}$ detect background CPU contention during the run.

### Transparent Weighted Composite Overhead Index
$$\text{Composite Overhead (\%)} = \frac{\sum_{m \in \text{present}} w_m \cdot \Delta_{\%,m}}{\sum_{m \in \text{present}} w_m}$$

| Metric Key | Weight $w_m$ | Domain |
|---|---:|---|
| `vfs_stat_sus_paths_ns` | 0.14 | VFS / SuSFS `sus_path` |
| `vfs_stat_existing_ns` | 0.12 | VFS / OverlayFS / `sus_kstat` |
| `vfs_getdents64_ns` | 0.10 | VFS / `filldir64` / merged dir |
| `vfs_open_close_ns` | 0.08 | VFS / LSM open path |
| `proc_maps_read_us` | 0.08 | Procfs / `sus_maps` / VMAs |
| `proc_mountinfo_read_us` | 0.08 | Procfs / `sus_mount` / `try_umount` |
| `hook_binder_ipc_us` | 0.07 | Framework / `system_server` hooks |
| `hook_jni_noop_ns` | 0.06 | ART <-> JNI boundary |
| `hook_art_reflect_ns` | 0.05 | ART method-table / LSPlant hooks |
| `mem_self_pss_kb` | 0.05 | App memory injection footprint |
| `cpu_kernel_ratio_pct` | 0.05 | Kernel `stime` shift |
| `hook_plt_faccessat_ratio` | 0.04 | Userspace PLT/inline hook ratio |
| `mem_kernel_slab_kb` (Root) | 0.04 | Kernel Slab (`dentry`/`inode`/KSU) |
| `mem_zygote_pss_kb` (Root) | 0.04 | Zygote shared injection footprint |

Boot phase times (`boot_completed_ms`, `boot_post_fs_data_ms`) and `cold_start_ms` are intentionally kept separate in milliseconds so latency regressions remain directly interpretable.

---

## 5. Universal Run Quality Score Standard & Stability Guard (All Kernels & SoCs)

### Universal Run Quality Score (`0–100`)
Each benchmark snapshot starts at **100 points** (clamped to `[0, 100]`) and deducts points only for hardware-normalized, kernel-agnostic instability signals across all ARM SoCs (`4` to `10+` cores; Snapdragon, MediaTek, Exynos, Tensor, Kirin, Unisoc) and Linux kernels (`4.14` Non-GKI through `6.x` GKI):

- **Grade Bands**:
  - `80–100` -> **`CLEAN`**: stable idle capture, safe for strict A/B comparisons.
  - `55–79` -> **`FAIR`**: usable capture with minor caveats; review deductions before strict claims.
  - `0–54` -> **`NOISY`**: significant thermal, scheduler, or jitter disturbance; cool/idle and re-run.

- **Core-Normalized Active CPU Runqueue (`RunQ`) vs Linux `D-state` Load**:
  Linux `/proc/loadavg` (`load1m load5m load15m runnable/total last_pid`) counts both actively runnable (`R`) tasks and uninterruptible sleep (`D-state`) kernel threads in `load1m`. Vendor kernels (notably MediaTek, Exynos, and Unisoc) frequently hold 15–30 vendor threads permanently in `D-state`, producing idle `load1m = 20–30` even when CPU utilization is near zero.
  Let $C = \text{online CPU cores}$ (defaulting to $8$ only for legacy JSON snapshots missing `cpuCores`), and let `runnable` be the median of 5 zero-fork `/proc/loadavg` samples captured before running probes:
  $$R_{\text{elev}} = \max\!\left(3,\; \lceil 0.50 \cdot C \rceil\right), \qquad R_{\text{heavy}} = \max\!\left(R_{\text{elev}} + 1,\; C\right)$$
  - `runnable >= R_heavy` ($\ge 100\%$ core saturation): **`-35`**
  - `runnable >= R_elev` ($\ge 50\%$ cores): **`-20`**
  - `runnable < R_elev` with `load1m / C >= 1.0`: **`0` penalty** (annotated as vendor `D-state` kernel-thread load inflation)
  - Legacy JSON snapshots without `runnable`: fallback to `load1m / C >= 1.0` (`-35`) or `>= 0.4375` (`-20`).

- **All Six Universal Deductions**:
  1. **CPU Thermal State**: `44.0–49.9°C` (`-20`), `>= 50.0°C` (`-35`).
  2. **Active CPU Queue (`RunQ`)**: core-normalized thresholds above (`-20` / `-35`).
  3. **CPU Preemption (`cpu_involuntary_csw`)**: `100–199` (`-15`), `>= 200` (`-30`).
  4. **Core Timing Jitter (`max robustCvPct` across the 6 core VFS/procfs probes)**: `12.0–24.9%` (`-12`), `>= 25.0%` (`-25`).
  5. **CPU Scaling Governor**: `powersave` active (`-15`).
  6. **Audit Scope & FD Hygiene**: Non-Root capture (`-10`, capping clean Non-Root runs at `90/100 CLEAN`); open FD growth `> +12` during capture (`-10`).

### A/B Comparison Environment Guard
AOM also flags an A/B comparison whenever confounding variables shift between runs:
- Different device model or ROM build fingerprint
- Different kernel release (expected only during deliberate kernel A/B testing)
- CPU scaling governor mismatch (e.g., `schedutil` vs `powersave`)
- CPU temperature gap $\ge 6.0^\circ\text{C}$ or run temperature $\ge 44^\circ\text{C}$
- Active CPU runqueue (`RunQ`) imbalance (`|RunQ_A - RunQ_B| >= max(2, C / 2)` or either run `>= R_elev`) or involuntary context-switch gap (`>= 120` with max `>= 150`)
- Native probe FD leak (`native_fds_after > native_fds_before + 1`) or significant process-wide FD growth (`> +12` FDs) during a run
