# Metodologi & Dasar Perhitungan Overhead

Dokumen ini menjelaskan seluruh rumus matematika, statistik, dan kriteria validitas yang digunakan di dalam **Android Overhead Meter (AOM)** sehingga setiap angka dapat diaudit dan direproduksi.

---

## 1. Mengapa Statistik Robust (Bukan Rata-Rata Biasa)?

Android adalah sistem operasi *multitasking* dengan DVFS (perubahan frekuensi CPU dinamis), GC ART, dan interupsi background. Distribusi latensi syscall/IPC bersifat *right-skewed* (memiliki outlier tajam). Karena itu AOM **tidak** menggunakan rata-rata aritmetika (*mean*) atau *standard deviation* biasa sebagai penentu utama.

Untuk setiap metrik berulang $X = \{x_1, x_2, \dots, x_n\}$ setelah membuang fase *warmup* ($\ge 10\%$ iterasi awal agar CPU cache, dentry cache, dan JIT ART stabil):

1. **Kuantil / Median** (interpolasi linear Hyndman-Fan Type 7, identik dengan R/NumPy default):
   $$Q(p) = x_{\lfloor h \rfloor} + (h - \lfloor h \rfloor)(x_{\lceil h \rceil} - x_{\lfloor h \rfloor}), \quad h = p \cdot (n - 1)$$
   - $\tilde{x} = Q(0.50)$ (**Median**) — nilai utama setiap metrik.
   - $\text{IQR} = Q(0.75) - Q(0.25)$ — sebaran 50% tengah.
   - $P_{95} = Q(0.95)$, $P_{99} = Q(0.99)$ — *tail latency* (penting untuk mendeteksi *hitch* / *stutter*).

2. **MAD (Median Absolute Deviation) & Robust Sigma**:
   $$\text{MAD} = \text{median}(|x_i - \tilde{x}|)$$
   $$\sigma_{\text{MAD}} = 1.4826 \times \text{MAD}$$
   Konstanta $1.4826 = 1 / \Phi^{-1}(0.75)$ membuat $\sigma_{\text{MAD}}$ konsisten dengan simpangan baku distribusi normal tanpa rusak oleh outlier.

3. **Robust Coefficient of Variation (CV%)**:
   $$\text{CV}_{\text{robust}} = \frac{\sigma_{\text{MAD}}}{|\tilde{x}|} \times 100\%$$
   Menunjukkan kestabilan pengukuran. Semakin kecil $\text{CV}_{\text{robust}}$, semakin bersih kondisi perangkat saat pengujian.

---

## 2. Perbandingan A/B (Baseline vs Target)

Misalkan **Snapshot A** adalah *Baseline* (misalnya tanpa modul, tanpa SuSFS, atau kernel plain) dan **Snapshot B** adalah *Target* (dengan modul, SuSFS, Zygisk, atau patch aktif):

1. **Overhead Absolut ($\Delta$)**:
   $$\Delta = \tilde{x}_B - \tilde{x}_A$$

2. **Overhead Relatif ($\Delta_{\%}$)**:
   $$\Delta_{\%} = \begin{cases} \dfrac{\tilde{x}_B - \tilde{x}_A}{|\tilde{x}_A|} \times 100\% & \text{jika } |\tilde{x}_A| > 10^{-9} \\ \text{undefined (N/A)} & \text{jika } |\tilde{x}_A| \le 10^{-9} \end{cases}$$

3. **Uji Signifikansi Noise-Floor (Signal-to-Noise Ratio / SNR)**:
   $$\text{SNR} = \frac{|\tilde{x}_B - \tilde{x}_A|}{\sqrt{\sigma_{\text{MAD},A}^2 + \sigma_{\text{MAD},B}^2 + \epsilon}}, \quad \epsilon = 10^{-9}$$

   Klasifikasi otomatis agar fluktuasi normal Android tidak disalahartikan sebagai overhead modul:
   - **`SIGNIFICANT`**: $\text{SNR} \ge 2.0$ **dan** $|\Delta_{\%}| \ge 3.0\%$ (untuk metrik *single-point* tanpa distribusi sampel: $|\Delta_{\%}| \ge 5.0\%$).
   - **`MARGINAL`**: $\text{SNR} \ge 1.0$ **dan** $|\Delta_{\%}| \ge 1.5\%$ (single-point: $|\Delta_{\%}| \ge 2.0\%$).
   - **`NOISE`**: Di bawah ambang batas — perbedaan berada di dalam *jitter* normal OS.

---

## 3. Rumus Interaksi Multi-Modul (Linear vs Super-Linear)

Memasang banyak modul secara bersamaan sering menghasilkan overhead **lebih besar** daripada penjumlahan masing-masing modul (*chained hooks*, kedalaman tumpukan OverlayFS, perebutan cache dentry/TLB).

Diberikan:
- $B$: Snapshot Baseline (0 modul aktif)
- $M_1, M_2, \dots, M_k$: Snapshot dengan **hanya** modul $i$ yang aktif ($k \ge 2$)
- $C$: Snapshot Kombinasi (semua modul $M_1 \dots M_k$ aktif bersamaan)

Maka:
$$\Delta_i = \tilde{x}_{M_i} - \tilde{x}_B$$
$$\Delta_{\text{combined}} = \tilde{x}_C - \tilde{x}_B$$
$$\Delta_{\text{interaction}} = \Delta_{\text{combined}} - \sum_{i=1}^{k} \Delta_i$$

Dengan ambang batas toleransi noise $R = \max(0.03 \cdot |\tilde{x}_B|,\; 0.10 \cdot |\sum \Delta_i|,\; 10^{-9})$:
- $\Delta_{\text{interaction}} > R \implies$ **`SUPER-LINEAR (Contention)`**: modul saling berbenturan/menumpuk beban.
- $|\Delta_{\text{interaction}}| \le R \implies$ **`ADDITIVE (~Linear)`**: beban murni penjumlahan tiap modul.
- $\Delta_{\text{interaction}} < -R \implies$ **`SUB-LINEAR (Amortized)`**: biaya awal dibagi bersama (misalnya biaya base Zygisk dibayar sekali untuk beberapa modul Zygisk).

---

## 4. Rumus Khusus Domain Pengukuran

### a. Deteksi Userspace PLT/GOT vs Kernel Syscall Hook
Untuk memisahkan overhead **hook userspace** (Zygisk/Dobby/ShadowHook yang membajak simbol libc) dari **hook kernel** (SuSFS/KSU/SELinux):
$$\text{Wrapper Ratio} = \frac{\text{median}(\text{libc\_faccessat\_ns})}{\text{median}(\text{raw\_SYS\_faccessat\_ns})}$$
- Jika `raw_SYS_faccessat_ns` naik tetapi rasio tetap $\approx 1.0$: overhead berasal dari **kernel** (misalnya `sus_path` / LSM / OverlayFS).
- Jika rasio melonjak jauh di atas baseline ($> 1.3\times$): ada **userspace PLT/inline hook** pada fungsi libc.

### b. Proporsi Waktu CPU Kernel (`stime%`)
Diambil dari `getrusage(RUSAGE_SELF)` sebelum dan sesudah native probe:
$$\text{Kernel CPU Ratio (\%)} = \frac{\Delta \text{ru\_stime}}{\Delta \text{ru\_utime} + \Delta \text{ru\_stime}} \times 100\%$$
Hook kernel pada jalur syscall VFS/procfs meningkatkan porsi `ru_stime` relatif terhadap `ru_utime`.

### c. Indeks Overhead Komposit (Transparan & Tertimbang)
Untuk ringkasan cepat pada perbandingan A/B, AOM menghitung rata-rata tertimbang dari $\Delta_{\%}$ pada metrik yang tersedia di kedua snapshot (semua komponen ditampilkan transparan di laporan):

| Metrik | Bobot |
|---|---:|
| `vfs_stat_sus_paths_ns` | 0.14 |
| `vfs_stat_existing_ns` | 0.12 |
| `vfs_getdents64_ns` | 0.10 |
| `vfs_open_close_ns` | 0.08 |
| `proc_maps_read_us` | 0.08 |
| `proc_mountinfo_read_us` | 0.08 |
| `hook_binder_ipc_us` | 0.07 |
| `hook_jni_noop_ns` | 0.06 |
| `hook_art_reflect_ns` | 0.05 |
| `mem_self_pss_kb` | 0.05 |
| `cpu_kernel_ratio_pct` | 0.05 |
| `hook_plt_faccessat_ratio` | 0.04 |
| `mem_kernel_slab_kb` (Root) | 0.04 |
| `mem_zygote_pss_kb` (Root) | 0.04 |

$$\text{Composite Overhead (\%)} = \frac{\sum_{m \in \text{available}} w_m \cdot \Delta_{\%,m}}{\sum_{m \in \text{available}} w_m}$$
Metrik seperti `boot_completed_ms` dan `cold_start_ms` sengaja tidak dicampur ke indeks komposit agar tetap terbaca murni dalam milidetik (`ms`).

---

## 5. Penjaga Stabilitas Lingkungan (Environment Guard)

AOM otomatis memberi peringatan jika terdeteksi perubahan variabel pengganggu antara Snapshot A dan B:
- Perangkat atau build fingerprint ROM berbeda.
- Kernel release berubah (diperbolehkan khusus untuk A/B kernel plain vs kernel+SuSFS).
- Selisih suhu CPU $\ge 6.0^\circ\text{C}$ atau suhu saat run $\ge 45^\circ\text{C}$ (risiko *thermal throttling*).
- Selisih `loadavg` 1 menit $\ge 2.0$ (beban background tidak setara).
- Perubahan jumlah File Descriptor terbuka sebelum vs sesudah probe (deteksi kebocoran internal).
