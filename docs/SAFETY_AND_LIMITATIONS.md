# Security, Zero-Leak Architecture & Known Limitations

---

## 1. Zero-Leak & Defensive Engineering Guarantees

| Risk Class | Engineering Control | Automated Verification |
|---|---|---|
| **C++ File Descriptor Leaks** | All `open()`, `openat()`, and `opendir()` handles are wrapped in RAII `UniqueFd` / `UniqueDir` (`native/include/aom/raii.hpp`) with `O_CLOEXEC`. | `test_probe_and_zero_fd_leak()` asserts `count_open_fds()` before == after the full probe; every APK snapshot also audits `openFdsBefore -> openFdsAfter`. |
| **C++ Memory Leaks, Overflows & UB** | Zero manual `new`/`malloc`, strict 32 MB bounded procfs reader, compiled with `-Wall -Wextra -Werror -Wshadow -Wconversion -Wsign-conversion -fno-exceptions`. | CI executes native tests under **AddressSanitizer + UndefinedBehaviorSanitizer (`-fsanitize=address,undefined`)**. |
| **Root Zombie Processes & Pipe Deadlocks** | `SafeSuExecutor` runs one-shot `su -c` commands (no resident root daemon), closes `stdin` immediately, drains `stdout`/`stderr` concurrently with a 2 MB cap, enforces wall-clock timeouts (`waitFor`), and cleans up with `destroyForcibly()` in `finally`. | Zero resident root processes when idle; bounded memory and threads. |
| **Shell Command Injection** | All root audits are fixed read-only commands. The only user-supplied value (`coldStartComponent`) is strictly validated against `^[a-zA-Z0-9._]+/[a-zA-Z0-9._$]+$` before invoking `am`. | `InputSanitizerTest` verifies rejection of `;`, `&&`, `$(...)`, and malformed components. |
| **Android Activity / Coroutine Leaks** | `MainViewModel` holds only `Application` context; all async work runs under `viewModelScope` with `ensureActive()` cancellation and cleanup in `onCleared()`. | Zero static `Activity` or `View` references. |
| **Data Corruption & Privacy Leaks** | Snapshots write atomically (`*.tmp` -> `renameTo`) inside app-private storage, `android:allowBackup="false"`, **no `INTERNET` permission**, no analytics/telemetry, and explicit share-only export via `FileProvider`. | Audited via `AndroidManifest.xml` and Android Lint in CI. |
| **Module Observer Effect** | `aom-collector` contains no `system/` overlay, no `zygisk/` library, and leaves zero running daemons after boot. `uninstall.sh` removes `/data/adb/aom`. | Verified by `shellcheck -x -P module -s sh` in CI. |

---

## 2. Cross-Brand Android Validity

- **Methodology is universal** across all Android OEMs (Xiaomi/HyperOS, Samsung/One UI, Oppo/Realme/ColorOS, Vivo/FuntouchOS, Pixel/AOSP, OnePlus/OxygenOS, Motorola, Asus, etc.) on API 26+ and Linux 4.14–6.x kernels.
- **Absolute numbers are valid only on the same device + ROM.** Do not compare raw nanosecond or PSS figures across different hardware or OEM builds due to SoC microarchitecture, DVFS governors, OEM security frameworks (Knox/DEFEX/RKP/SELinux), and framework size differences.

---

## 3. Known Limitations

1. **Dynamic Frequency Scaling (DVFS) & Thermal Variance**: Benchmarks intentionally run under normal system scheduling rather than locking frequencies, reflecting real user behavior. Use the Stability Pre-Check and compare runs at matching temperatures and governors.
2. **App-Scoped LSPosed Hooks**: If an LSPosed module hooks only a specific third-party app (not `system_server` and not AOM), internal Java hook cost will not appear in AOM's own process metrics. Measure that app directly using **Cold-Start (`am start -W`)** in `ROOT FULL` mode by entering its `package/.Activity`.
3. **Multi-Hour Idle Battery Drain**: Short microbenchmarks cannot measure overnight deep-sleep drain or wakelocks. For overnight battery audits, pair AOM with `dumpsys batterystats --reset` over 4–8 hours of idle standby.
4. **Compiled-In Kernel Patch Baseline**: Measuring baseline inline-hook cost of kernel patches (such as SuSFS) requires comparing snapshots across two kernels built from the same commit (plain vs patched).
