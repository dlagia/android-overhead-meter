# Panduan Penggunaan (Step-by-Step SOP)

Agar hasil pengukuran overhead akurat, dapat direproduksi, dan bebas bias thermal/background, ikuti prosedur berikut.

---

## Persiapan Umum Sebelum Setiap Pengukuran (Wajib untuk A/B Akurat)

1. Biarkan ponsel **idle 2–3 menit** setelah boot selesai (tunggu indexing media & DexOpt selesai).
2. Pastikan suhu baterai/CPU stabil (**< 42°C**) dan tidak sedang *fast charging*.
3. Tutup aplikasi berat di background (atau aktifkan Airplane Mode bila ingin noise seminimal mungkin).
4. Pastikan baterai > 25% (hindari Battery Saver yang menurunkan clock CPU).
5. Ulangi kondisi yang **sama persis** untuk Snapshot A (Baseline) dan Snapshot B (Target).

---

## Skenario 1: Mode Non-Root (Stock Baseline / Perangkat Belum Root)

1. Instal `AndroidOverheadMeter-release.apk`.
2. Buka tab **Ukur**, pilih mode **`NON ROOT ONLY`**.
3. Isi label (misalnya `Stock Baseline`).
4. Tekan **Mulai Pengukuran** dan tunggu hingga selesai (~5–10 detik).
5. Metrik yang terukur: seluruh VFS (`stat`, `openat+close`, `getdents64`), procfs (`maps`, `mountinfo`), ART/JNI/Reflection/Binder IPC, PLT/libc vs raw syscall ratio, App PSS, VMA count, dan Kernel CPU `stime%`.

---

## Skenario 2: Mengukur Overhead Root + Modul Tunggal (Single Module)

1. *(Opsional namun disarankan untuk boot timing)* Flash `aom-collector-v1.0.0.zip` di Magisk / KernelSU / APatch. Modul ini **tanpa daemon & tanpa mount**, sehingga tidak menambah overhead.
2. **Ambil Snapshot Baseline (A)**:
   - Nonaktifkan modul target (sisakan `aom_collector` saja jika dipasang), lalu reboot.
   - Tunggu 2–3 menit idle, buka AOM, pilih mode **`AUTO`** atau **`ROOT FULL`**, beri label `Baseline 0 Modul`, tekan **Mulai Pengukuran**.
3. **Ambil Snapshot Target (B)**:
   - Aktifkan modul target, reboot, tunggu 2–3 menit idle pada suhu setara.
   - Jalankan pengukuran dengan mode yang sama, beri label `Modul X`.
4. Buka tab **A/B Delta**, pilih **Baseline (A)** = `Baseline 0 Modul` dan **Target (B)** = `Modul X`.
5. Periksa kolom **Status (`SIGNIFICANT` / `MARGINAL` / `NOISE`)** dan **Peringatan Validitas**, lalu tekan **Export MD** untuk menyimpan laporan.

---

## Skenario 3: Mengukur Overhead SuSFS

Ada **dua lapis** overhead SuSFS yang bisa diukur:

### A. Overhead Aturan/Runtime SuSFS (Satu Kernel yang Sama)
- **Snapshot A**: Kernel dengan SuSFS tetapi aturan `sus_path`/`sus_mount`/`sus_kstat`/`sus_maps` minimal/kosong.
- **Snapshot B**: Kernel yang sama dengan seluruh aturan SuSFS aktif penuh (misalnya via modul `susfs4ksu`).
- Perhatikan terutama metrik:
  - `VFS stat() SuSFS/Hide Probe Paths` (dijalankan dari App UID non-root agar filter SuSFS benar-benar aktif!)
  - `VFS getdents64() Directory Scan`
  - `Read /proc/self/mountinfo` & `Read /proc/self/maps`
  - `Kernel CPU Ratio (stime%)` & `Kernel Slab Memory`
  - `Module Phase: post-fs-data` (waktu eksekusi skrip konfigurasi `ksu_susfs`).

### B. Overhead Inline-Hook Kernel SuSFS (A/B Dua Kernel)
- Build 2 boot image dari **commit sumber kernel yang identik**:
  1. `Kernel Plain KSU` (tanpa patch SuSFS) -> flash, reboot, idle 2–3 menit, ambil **Snapshot A**.
  2. `Kernel KSU + SuSFS` (dengan patch SuSFS) -> flash, reboot, idle 2–3 menit, ambil **Snapshot B**.
- Bandingkan di tab **A/B Delta** (peringatan perbedaan nama kernel pada skenario ini wajar dan memang tujuan eksperimen).

---

## Skenario 4: Mengukur Overhead Zygisk (ReZygisk / ZygiskNext / Magisk) & LSPosed

1. **Snapshot A**: Zygisk nonaktif (tidak ada ReZygisk/ZygiskNext/LSPosed), reboot, idle, ukur.
2. **Snapshot B**: Aktifkan Zygisk saja (mis. ReZygisk), reboot, idle, ukur -> selisih B - A = **overhead murni Zygisk**.
3. **Snapshot C**: Aktifkan Zygisk + LSPosed (+ modul Xposed), reboot, idle, ukur -> selisih C - B = **overhead LSPosed + modul hook**.
4. Metrik paling sensitif:
   - `Zygote Total PSS` & `App Process PSS` & `App Process VMA Count`
   - `system_server PSS` (khusus modul LSPosed yang meng-hook system framework)
   - `ART <-> JNI Call Boundary`, `ART Reflection Dispatch`, `Binder IPC (PackageManager)`
   - `PLT/libc vs Raw Syscall Ratio` & `App Cold-Start (am start -W)` (mode `ROOT FULL`).

---

## Skenario 5: Analisis Interaksi Multi-Modul (Super-Linear vs Linear)

Untuk membuktikan apakah 2+ modul saling berbenturan:
1. Ambil **Snapshot Baseline** (0 modul).
2. Ambil **Snapshot Modul A** (hanya A aktif), lalu **Snapshot Modul B** (hanya B aktif), dst.
3. Ambil **Snapshot Gabungan** (A + B + ... aktif bersamaan).
4. Buka tab **Multi-Modul**, pilih Baseline, centang ≥2 Modul Tunggal, dan pilih Gabungan.
5. AOM otomatis menghitung $\Delta_{\text{interaction}} = \Delta_{\text{combined}} - \sum \Delta_i$ dan menandai metrik mana yang mengalami **`SUPER-LINEAR (Contention)`**.

---

## Membersihkan / Uninstall Tanpa Sisa

- Uninstall APK seperti biasa (seluruh snapshot tersimpan di direktori privat aplikasi dan terhapus otomatis oleh Android).
- Jika memasang `aom-collector`, hapus dari Magisk/KernelSU/APatch lalu reboot — `uninstall.sh` akan menghapus `/data/adb/aom` secara bersih.
