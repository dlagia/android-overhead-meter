# Jaminan Keamanan, Anti-Kebocoran & Batasan Pengukuran

Dokumen ini merangkum kontrol teknis yang diterapkan agar **Android Overhead Meter (AOM)** bebas bug tersembunyi, bebas kebocoran (*memory/FD/process/data leak*), serta jujur mengenai batasan metodologinya.

---

## 1. Jaminan Anti-Kebocoran & Keamanan Teknis

| Potensi Risiko | Mitigasi yang Diterapkan di Kode | Verifikasi Otomatis |
|---|---|---|
| **File Descriptor (FD) Leak di C++** | Seluruh `open()`/`openat()`/`opendir()` dibungkus RAII `UniqueFd` & `UniqueDir` (`native/include/aom/raii.hpp`) dengan flag `O_CLOEXEC`. | Unit test `test_probe_and_zero_fd_leak()` memverifikasi `count_open_fds()` sebelum == sesudah probe penuh; APK juga mencatat `openFdsBefore -> openFdsAfter` di setiap snapshot. |
| **Memory Leak / Buffer Overflow / UB di C++** | Zero manual `new`/`malloc`, pembacaan `/proc/*` dibatasi `max_bytes` (maks 32 MB), kompilasi `-Wall -Wextra -Werror -Wshadow -Wconversion -Wsign-conversion -fno-exceptions`. | CI menjalankan seluruh unit test C++ dengan **AddressSanitizer + UndefinedBehaviorSanitizer (`-fsanitize=address,undefined`)**. |
| **Zombie Process / Pipe Deadlock di `su`** | `SafeSuExecutor` menjalankan `su -c` *one-shot* (tanpa daemon root permanen), menutup `stdin` segera, menguras `stdout`/`stderr` secara konkuren dengan batas ukuran (2 MB), menegakkan timeout (`waitFor`), dan memaksa `destroyForcibly()` di blok `finally`. | Tidak ada proses root residen saat idle; pipe tidak pernah macet. |
| **Shell Command Injection** | Seluruh perintah root adalah audit *read-only* statis. Satu-satunya input pengguna (`coldStartComponent`) divalidasi ketat dengan regex `^[a-zA-Z0-9._]+/[a-zA-Z0-9._$]+$` sebelum pernah menyentuh `su -c`. | Unit test `InputSanitizerTest` memverifikasi penolakan payload `;`, `&&`, `$(...)`, dll. |
| **Activity / Context Memory Leak** | `MainViewModel` hanya memegang `Application` context; coroutine menggunakan *structured concurrency* (`viewModelScope`) dengan `ensureActive()` dan pembatalan bersih di `onCleared()`. | Tidak ada referensi statis ke `Activity` atau `View`. |
| **Korupsi Data & Kebocoran Privasi** | Snapshot disimpan secara atomik (`*.tmp` lalu `renameTo`) di storage privat aplikasi (`filesDir/snapshots/`), `android:allowBackup="false"`, tanpa izin jaringan (`INTERNET` tidak diminta sama sekali!), dan ekspor hanya lewat `FileProvider` atas aksi eksplisit pengguna. | Zero telemetry, zero network permission, zero akses storage eksternal. |
| **Observer Effect dari Collector Module** | `aom-collector` tidak memiliki direktori `system/`, tidak memiliki `zygisk/`, dan tidak menyisakan daemon setelah boot selesai. `uninstall.sh` menghapus `/data/adb/aom` sepenuhnya. | Diperiksa oleh `shellcheck -s sh` di CI. |

---

## 2. Validitas Lintas Brand Android

- **Metodologi berlaku universal** di seluruh brand Android (Xiaomi/HyperOS, Samsung/One UI, Oppo/Realme/ColorOS, Vivo/FuntouchOS, Pixel/AOSP, OnePlus/OxygenOS, Asus, Motorola, dll.) pada Android 8.0+ (API 26+) baik kernel Non-GKI (mis. Linux 4.14) maupun GKI (5.10 / 5.15 / 6.1 / 6.6).
- **Angka absolut hanya valid dibandingkan pada perangkat + ROM yang sama.** Membandingkan angka nanodetik/PSS mentah antar brand berbeda tidak valid karena perbedaan:
  - Arsitektur SoC & governor DVFS,
  - Kebijakan LSM/SELinux/Knox/RKP/DEFEX tiap OEM,
  - Ukuran framework ROM (One UI / HyperOS vs AOSP),
  - Dukungan kernel (`smaps_rollup` vs `smaps`, GKI vs Non-GKI).

---

## 3. Batasan yang Diketahui (Jujur & Transparan)

1. **Thermal Throttling & DVFS**: Tanpa mengunci frekuensi CPU (yang justru tidak mencerminkan kondisi penggunaan harian), lonjakan suhu dapat menggeser latensi. AOM memitigasi hal ini dengan *warmup*, statistik Median/MAD/SNR, dan *Environment Stability Guard*.
2. **Hook Internal Khusus Aplikasi Pihak Ketiga**: Jika sebuah modul LSPosed hanya aktif di scope satu aplikasi bank/game tertentu (bukan `system_server` dan bukan AOM), overhead hook internal metode aplikasi tersebut tidak muncul di mikrobenchmark internal AOM — gunakan **Cold-Start (`am start -W`)** dengan menargetkan `<pkg>/.Activity` aplikasi tersebut di mode `ROOT FULL`.
3. **Konsumsi Baterai Jangka Panjang**: Mikrobenchmark beberapa detik tidak mengukur *idle battery drain* semalaman (wakelock 8 jam). Untuk audit baterai jangka panjang, kombinasikan hasil AOM dengan `dumpsys batterystats --reset` selama 4–8 jam idle.
4. **Dampak SuSFS Kernel-Level Baseline**: Satu kernel saja hanya bisa mengukur dampak aturan/runtime SuSFS; untuk mengukur biaya *inline hook* terkompilasi di kernel, wajib melakukan A/B snapshot antara dua build kernel dari commit yang sama (plain KSU vs KSU + SuSFS).
