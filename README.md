# Android Overhead Meter (AOM)

Alat ukur **overhead empiris** untuk perangkat Android (**Non-Root & Root**) yang dirancang khusus untuk mengukur dampak nyata dari:
- **Modul tunggal vs multi-modul** (Magisk, KernelSU, KernelSU-Next, APatch) termasuk **interaksi super-linear**.
- **SuSFS** (`sus_path`, `sus_mount`, `sus_kstat`, `sus_maps`, `try_umount`, dan perbandingan A/B kernel plain vs kernel+SuSFS).
- **Zygisk** (ZygiskNext, ReZygisk, NeoZygisk, Magisk Zygisk) tanpa ikut menyuntik Zygote (*zero observer-effect*).
- **Hook framework** (LSPosed / LSPlant / Pine / PLT-GOT / inline hook) di layer ART, JNI, Binder, dan libc/syscall.
- **Patch kernel & sistem** (OverlayFS, magic mount, Kernel Slab, boot phase timing, cold-start aplikasi).

---

## Arsitektur Hybrid (Tanpa Zygisk Injection & Tanpa Daemon)

```
┌────────────────────────────────────────────────────────────────────┐
│  1. Companion APK (Android 8.0+ / API 26+, arm64-v8a & armeabi-v7a)│
│     • Berjalan sebagai App UID normal (Non-Root / uid >= 10000)    │
│       -> Wajib agar filter SuSFS & hide-root benar-benar terpicu!  │
│     • Native C++17 Probe (JNI): VFS, procfs, PLT vs raw syscall,   │
│       smaps_rollup/smaps (kompatibel kernel Non-GKI 4.14 s.d. 6.x) │
│     • ART / JNI / Reflection / Binder IPC microbenchmark           │
│     • Opsional Root Mode (one-shot `su` + timeout, 0 daemon):      │
│       Kernel Slab, Zygote PSS, system_server PSS, audit modul,     │
│       Cold-Start (`am start -W`)                                   │
│     • Engine A/B Delta + SNR Significance + Multi-Modul Interaksi  │
└───────────────────────────────┬────────────────────────────────────┘
                                │ baca snapshot boot (opsional)
┌───────────────────────────────▼────────────────────────────────────┐
│  2. Root Module Collector (`aom-collector-vX.Y.Z.zip`) — OPSIONAL  │
│     • Zero daemon, zero Zygisk, zero system/ mount (0 KB idle RAM) │
│     • Mencatat timestamp monotonik fase `post-fs-data`, `service`, │
│       dan `boot_completed` secara atomik ke:                       │
│       `/data/adb/aom/boot_snapshot.json`                           │
└────────────────────────────────────────────────────────────────────┘
```

---

## Mengapa Tidak Menggunakan Zygisk / LSPosed di Dalam Alat Ini?

1. **Menghindari Observer Effect**: Jika alat ukur menyuntik `zygote`, alat itu sendiri menambah memori dan latensi pada semua proses.
2. **Bisa Mengukur Zygisk & LSPosed Secara Objektif**: Anda dapat mengambil Snapshot A tanpa Zygisk, lalu Snapshot B dengan ReZygisk/ZygiskNext/LSPosed aktif, dan melihat kenaikan `Zygote PSS`, `App VMA`, `JNI/ART/Binder latency`, serta `maps` read time secara akurat.

---

## Dokumentasi Lengkap

| Dokumen | Isi |
|---|---|
| [docs/METHODOLOGY.md](docs/METHODOLOGY.md) | Dasar perhitungan statistik, rumus A/B Delta, uji signifikansi SNR berbasis MAD, rumus interaksi multi-modul, dan bobot indeks komposit. |
| [docs/SOURCES.md](docs/SOURCES.md) | Daftar sumber primer yang dapat diverifikasi untuk setiap metrik (Linux Kernel docs, man pages, AOSP ART/Binder/Init, SuSFS, Zygisk). |
| [docs/USAGE.md](docs/USAGE.md) | Panduan penggunaan lengkap: Non-Root, Root, A/B SuSFS, A/B Zygisk/LSPosed, Single-Modul, dan Multi-Modul. |
| [docs/SAFETY_AND_LIMITATIONS.md](docs/SAFETY_AND_LIMITATIONS.md) | Jaminan bebas kebocoran (RAII FD, ASan/UBSan, timeout `su`, anti command-injection), validitas lintas brand Android, dan batasan pengukuran. |

---

## Instalasi & Build

### Unduh dari GitHub Actions / Releases
Setiap push/tag pada repositori ini membangun dan menguji secara otomatis:
- `AndroidOverheadMeter-release.apk` (ABI `arm64-v8a` + `armeabi-v7a`, Android 8.0+)
- `aom-collector-v1.0.0.zip` (+ `.sha256`, flash via Magisk / KernelSU / APatch — opsional)

### Build Manual
```bash
# 1. Uji C++17 Native Core dengan AddressSanitizer + UndefinedBehaviorSanitizer
cmake -S native -B native/build -DAOM_BUILD_TESTS=ON -DAOM_ENABLE_SANITIZERS=ON
cmake --build native/build
ctest --test-dir native/build --output-on-failure

# 2. Uji & Build Android APK
cd android
gradle testDebugUnitTest lintDebug assembleRelease

# 3. Paketkan Root Module Collector
./scripts/package_module.sh dist/
```

---

## Lisensi

[MIT License](LICENSE)
