#include "aom/probe.hpp"
#include "aom/raii.hpp"

#include <algorithm>
#include <cctype>
#include <cerrno>
#include <cmath>
#include <cstddef>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <dirent.h>
#include <fcntl.h>
#include <locale>
#include <sstream>
#include <sys/resource.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/time.h>
#include <unistd.h>

namespace aom {

namespace {

struct ClockState {
    clockid_t clk = CLOCK_MONOTONIC;
    const char* name = "CLOCK_MONOTONIC";
};

ClockState select_clock() {
    struct timespec ts {};
#ifdef CLOCK_MONOTONIC_RAW
    if (::clock_gettime(CLOCK_MONOTONIC_RAW, &ts) == 0) {
        return {CLOCK_MONOTONIC_RAW, "CLOCK_MONOTONIC_RAW"};
    }
#endif
    return {CLOCK_MONOTONIC, "CLOCK_MONOTONIC"};
}

inline int64_t now_ns(clockid_t clk) {
    struct timespec ts {};
    if (::clock_gettime(clk, &ts) != 0) {
        return 0;
    }
    return static_cast<int64_t>(ts.tv_sec) * int64_t{1000000000} + static_cast<int64_t>(ts.tv_nsec);
}

int64_t epoch_ms() {
    struct timeval tv {};
    if (::gettimeofday(&tv, nullptr) != 0) {
        return 0;
    }
    return static_cast<int64_t>(tv.tv_sec) * int64_t{1000} + static_cast<int64_t>(tv.tv_usec / 1000);
}

uint64_t timeval_to_us(const struct timeval& tv) {
    if (tv.tv_sec < 0 || tv.tv_usec < 0) {
        return 0;
    }
    return static_cast<uint64_t>(tv.tv_sec) * uint64_t{1000000} + static_cast<uint64_t>(tv.tv_usec);
}

std::string to_lower_copy(const std::string& in) {
    std::string out;
    out.reserve(in.size());
    for (char ch : in) {
        const auto c = static_cast<unsigned char>(ch);
        out.push_back(static_cast<char>(std::tolower(c)));
    }
    return out;
}

uint64_t parse_kb_value(const std::string& line) {
    const size_t colon = line.find(':');
    if (colon == std::string::npos) {
        return 0;
    }
    size_t i = colon + 1;
    while (i < line.size() && (line[i] == ' ' || line[i] == '\t')) {
        ++i;
    }
    uint64_t val = 0;
    while (i < line.size() && line[i] >= '0' && line[i] <= '9') {
        val = val * uint64_t{10} + static_cast<uint64_t>(line[i] - '0');
        ++i;
    }
    return val;
}

SelfMemorySummary parse_self_memory() {
    SelfMemorySummary mem;
    // Prefer /proc/self/smaps_rollup (Linux 4.14.x+ / 4.19+); fallback to /proc/self/smaps for 4.14 non-GKI kernels.
    ReadResult rr = read_file_bounded("/proc/self/smaps_rollup", 2u * 1024u * 1024u);
    if (rr.ok && !rr.content.empty()) {
        mem.used_smaps_rollup = true;
    } else {
        rr = read_file_bounded("/proc/self/smaps", 32u * 1024u * 1024u);
        mem.used_smaps_rollup = false;
    }
    if (!rr.ok) {
        return mem;
    }
    mem.ok = true;

    std::istringstream iss(rr.content);
    std::string line;
    while (std::getline(iss, line)) {
        if (line.rfind("Rss:", 0) == 0) {
            mem.rss_kb += parse_kb_value(line);
        } else if (line.rfind("Pss:", 0) == 0) {
            mem.pss_kb += parse_kb_value(line);
        } else if (line.rfind("Private_Dirty:", 0) == 0) {
            mem.private_dirty_kb += parse_kb_value(line);
        } else if (line.rfind("Private_Clean:", 0) == 0) {
            mem.private_clean_kb += parse_kb_value(line);
        } else if (line.rfind("SwapPss:", 0) == 0) {
            mem.swap_pss_kb += parse_kb_value(line);
        }
    }
    return mem;
}

bool is_alnum_ascii(char ch) {
    const auto c = static_cast<unsigned char>(ch);
    return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
}

// Extracts the optional pathname column (field 6+) from a /proc/self/maps line.
std::string extract_maps_pathname(const std::string& line) {
    size_t pos = 0;
    const size_t n = line.size();
    for (int field = 0; field < 5; ++field) {
        while (pos < n && (line[pos] == ' ' || line[pos] == '\t')) ++pos;
        if (pos >= n) return {};
        while (pos < n && line[pos] != ' ' && line[pos] != '\t') ++pos;
    }
    while (pos < n && (line[pos] == ' ' || line[pos] == '\t')) ++pos;
    return pos < n ? line.substr(pos) : std::string{};
}

// Boundary-aware matcher: prevents false positives like "ksu" inside "libvndksupport.so"
// or "pine" inside "Alpine-Regular.ttf" while still matching "/libpine.so", "/ksu/", "[anon:lsplant]".
bool match_hook_token(const std::string& path_lower, const char* token, bool strict_right) {
    const size_t tlen = std::strlen(token);
    if (tlen == 0 || path_lower.size() < tlen) {
        return false;
    }
    size_t pos = 0;
    while ((pos = path_lower.find(token, pos)) != std::string::npos) {
        bool left_ok = (pos == 0) || !is_alnum_ascii(path_lower[pos - 1]);
        if (!left_ok && pos >= 3 && path_lower.compare(pos - 3, 3, "lib") == 0) {
            left_ok = (pos == 3) || !is_alnum_ascii(path_lower[pos - 4]);
        }
        const size_t end = pos + tlen;
        bool right_ok = (end == path_lower.size()) || !is_alnum_ascii(path_lower[end]);
        if (!right_ok && !strict_right) {
            const auto next = static_cast<unsigned char>(path_lower[end]);
            right_ok = (next >= '0' && next <= '9');
        }
        if (left_ok && right_ok) {
            return true;
        }
        ++pos;
    }
    return false;
}

bool is_readable_dir(const char* path) {
    if (path == nullptr || *path == '\0') {
        return false;
    }
    UniqueFd fd(::open(path, O_RDONLY | O_DIRECTORY | O_CLOEXEC));
    return fd.valid();
}

MountInfoAudit audit_mountinfo(const std::string& content, size_t bytes_read) {
    MountInfoAudit audit;
    audit.ok = true;
    audit.total_bytes_read = bytes_read;

    std::istringstream iss(content);
    std::string line;
    while (std::getline(iss, line)) {
        if (line.empty()) {
            continue;
        }
        ++audit.total_mounts;
        const size_t sep = line.find(" - ");
        if (sep != std::string::npos) {
            const std::string after = line.substr(sep + 3);
            if (after.rfind("overlay ", 0) == 0 || after.rfind("overlayfs ", 0) == 0) {
                ++audit.overlay_mounts;
            } else if (after.rfind("tmpfs ", 0) == 0) {
                ++audit.tmpfs_mounts;
            }
        }
        // Check mount point field (5th space-separated field in /proc/self/mountinfo)
        std::istringstream lss(line);
        std::string f1, f2, f3, f4, mount_point;
        if (lss >> f1 >> f2 >> f3 >> f4 >> mount_point) {
            if (mount_point.rfind("/system", 0) == 0 ||
                mount_point.rfind("/vendor", 0) == 0 ||
                mount_point.rfind("/product", 0) == 0 ||
                mount_point.rfind("/odm", 0) == 0) {
                ++audit.system_partition_mounts;
            }
        }
    }
    return audit;
}

struct LinuxDirent64 {
    uint64_t d_ino;
    int64_t d_off;
    unsigned short d_reclen;
    unsigned char d_type;
    char d_name[];
};

uint64_t scan_directory_getdents64(const char* dir_path, bool& ok_out) {
    ok_out = false;
    UniqueFd fd(::open(dir_path, O_RDONLY | O_DIRECTORY | O_CLOEXEC));
    if (!fd.valid()) {
        return 0;
    }
    alignas(8) char buf[16384];
    uint64_t entries = 0;
    for (;;) {
        const long nread = ::syscall(SYS_getdents64, fd.get(), buf, sizeof(buf));
        if (nread < 0) {
            if (errno == EINTR) {
                continue;
            }
            return entries;
        }
        if (nread == 0) {
            break;
        }
        long bpos = 0;
        const long kMinDirentHeader = static_cast<long>(offsetof(LinuxDirent64, d_name));
        while (bpos + kMinDirentHeader <= nread) {
            unsigned short reclen_raw = 0;
            std::memcpy(
                &reclen_raw,
                buf + bpos + offsetof(LinuxDirent64, d_reclen),
                sizeof(reclen_raw));
            const long reclen = static_cast<long>(reclen_raw);
            if (reclen < kMinDirentHeader || bpos + reclen > nread) {
                return entries;
            }
            ++entries;
            bpos += reclen;
        }
    }
    ok_out = true;
    return entries;
}

template <typename Fn>
SampleStats bench_ns(clockid_t clk, uint32_t warmup, uint32_t iters, Fn&& fn) {
    const uint32_t safe_iters = iters == 0 ? 1u : iters;
    for (uint32_t i = 0; i < warmup; ++i) {
        fn();
    }
    std::vector<double> samples;
    samples.reserve(safe_iters);
    for (uint32_t i = 0; i < safe_iters; ++i) {
        const int64_t t0 = now_ns(clk);
        fn();
        const int64_t t1 = now_ns(clk);
        if (t1 >= t0) {
            samples.push_back(static_cast<double>(t1 - t0));
        }
    }
    return compute_stats(samples);
}

// Batched timing reduces coarse ARM generic timer quantization (e.g., 13 MHz = 77 ns/tick)
// and amortizes clock_gettime() overhead across `calls_per_batch` invocations.
template <typename Fn>
SampleStats bench_batched_ns(
    clockid_t clk,
    uint32_t warmup_batches,
    uint32_t iters,
    uint32_t calls_per_batch,
    Fn&& fn) {
    const uint32_t safe_iters = iters == 0 ? 1u : iters;
    const uint32_t batch = calls_per_batch == 0 ? 1u : calls_per_batch;
    for (uint32_t w = 0; w < warmup_batches; ++w) {
        for (uint32_t k = 0; k < batch; ++k) {
            fn();
        }
    }
    std::vector<double> samples;
    samples.reserve(safe_iters);
    const double denom = static_cast<double>(batch);
    for (uint32_t i = 0; i < safe_iters; ++i) {
        const int64_t t0 = now_ns(clk);
        for (uint32_t k = 0; k < batch; ++k) {
            fn();
        }
        const int64_t t1 = now_ns(clk);
        if (t1 >= t0) {
            samples.push_back(static_cast<double>(t1 - t0) / denom);
        }
    }
    return compute_stats(samples);
}

// Alternates (A, B) and (B, A) order across batches to cancel CPU frequency ramp / thermal drift.
template <typename FnA, typename FnB>
void bench_interleaved_batched_ns(
    clockid_t clk,
    uint32_t warmup_batches,
    uint32_t iters,
    uint32_t calls_per_batch,
    FnA&& fn_a,
    FnB&& fn_b,
    SampleStats& out_a,
    SampleStats& out_b) {
    const uint32_t safe_iters = iters == 0 ? 1u : iters;
    const uint32_t batch = calls_per_batch == 0 ? 1u : calls_per_batch;
    for (uint32_t w = 0; w < warmup_batches; ++w) {
        for (uint32_t k = 0; k < batch; ++k) fn_a();
        for (uint32_t k = 0; k < batch; ++k) fn_b();
    }
    std::vector<double> samples_a;
    std::vector<double> samples_b;
    samples_a.reserve(safe_iters);
    samples_b.reserve(safe_iters);
    const double denom = static_cast<double>(batch);

    auto measure_one = [&](auto&& fn, std::vector<double>& dest) {
        const int64_t t0 = now_ns(clk);
        for (uint32_t k = 0; k < batch; ++k) {
            fn();
        }
        const int64_t t1 = now_ns(clk);
        if (t1 >= t0) {
            dest.push_back(static_cast<double>(t1 - t0) / denom);
        }
    };

    for (uint32_t i = 0; i < safe_iters; ++i) {
        if ((i & 1u) == 0u) {
            measure_one(fn_a, samples_a);
            measure_one(fn_b, samples_b);
        } else {
            measure_one(fn_b, samples_b);
            measure_one(fn_a, samples_a);
        }
    }
    out_a = compute_stats(samples_a);
    out_b = compute_stats(samples_b);
}

template <typename Fn>
SampleStats bench_us(clockid_t clk, uint32_t warmup, uint32_t iters, Fn&& fn) {
    const uint32_t safe_iters = iters == 0 ? 1u : iters;
    for (uint32_t i = 0; i < warmup; ++i) {
        fn();
    }
    std::vector<double> samples;
    samples.reserve(safe_iters);
    for (uint32_t i = 0; i < safe_iters; ++i) {
        const int64_t t0 = now_ns(clk);
        fn();
        const int64_t t1 = now_ns(clk);
        if (t1 >= t0) {
            samples.push_back(static_cast<double>(t1 - t0) / 1000.0);
        }
    }
    return compute_stats(samples);
}

void write_json_double(std::ostringstream& os, double v) {
    if (std::isfinite(v)) {
        os << v;
    } else {
        os << 0.0;
    }
}

void write_stats_json(std::ostringstream& os, const SampleStats& s) {
    os << "{\"count\":" << s.count
       << ",\"min\":"; write_json_double(os, s.min);
    os << ",\"p25\":"; write_json_double(os, s.p25);
    os << ",\"median\":"; write_json_double(os, s.median);
    os << ",\"p75\":"; write_json_double(os, s.p75);
    os << ",\"p95\":"; write_json_double(os, s.p95);
    os << ",\"p99\":"; write_json_double(os, s.p99);
    os << ",\"max\":"; write_json_double(os, s.max);
    os << ",\"mean\":"; write_json_double(os, s.mean);
    os << ",\"iqr\":"; write_json_double(os, s.iqr);
    os << ",\"mad\":"; write_json_double(os, s.mad);
    os << ",\"robust_sigma\":"; write_json_double(os, s.robust_sigma);
    os << ",\"robust_cv_pct\":"; write_json_double(os, s.robust_cv_pct);
    os << "}";
}

}  // namespace

MapsAudit audit_maps_content(const std::string& content, size_t bytes_read) {
    MapsAudit audit;
    audit.ok = true;
    audit.total_bytes_read = bytes_read;

    struct KeywordSpec {
        const char* token;
        bool strict_right;
    };
    static const KeywordSpec kHookKeywords[] = {
        {"zygisk", false}, {"rezygisk", false}, {"lsposed", false},
        {"lspd", true}, {"riru", true}, {"lsplant", false},
        {"pine", true}, {"dobby", true}, {"shadowhook", false},
        {"frida", false}, {"edxposed", false}, {"substrate", false},
        {"magisk", false}, {"kernelsu", false}, {"ksud", true},
        {"ksu", true}, {"susfs", false}
    };

    std::istringstream iss(content);
    std::string line;
    while (std::getline(iss, line)) {
        if (line.empty()) {
            continue;
        }
        ++audit.total_vmas;

        const size_t first_space = line.find(' ');
        std::string perms;
        if (first_space != std::string::npos && first_space + 5 <= line.size()) {
            perms = line.substr(first_space + 1, 4);
        }
        const std::string pathname = extract_maps_pathname(line);
        const bool is_rwx = (perms == "rwxp");
        const bool has_path = (pathname.find('/') != std::string::npos);
        if (is_rwx && !has_path) {
            ++audit.anon_rwx_vmas;
        }
        if (pathname.find(".so") != std::string::npos) {
            ++audit.shared_lib_vmas;
        }
        if (pathname.empty()) {
            continue;
        }

        const std::string lower_path = to_lower_copy(pathname);
        for (const auto& kw : kHookKeywords) {
            if (match_hook_token(lower_path, kw.token, kw.strict_right)) {
                const std::string marker(kw.token);
                if (std::find(audit.detected_hook_markers.begin(),
                              audit.detected_hook_markers.end(),
                              marker) == audit.detected_hook_markers.end()) {
                    audit.detected_hook_markers.push_back(marker);
                }
            }
        }
    }
    return audit;
}

std::string escape_json(const std::string& s) {
    std::string out;
    out.reserve(s.size() + 8);
    for (char ch : s) {
        const auto c = static_cast<unsigned char>(ch);
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", static_cast<unsigned int>(c));
                    out += buf;
                } else {
                    out.push_back(static_cast<char>(c));
                }
                break;
        }
    }
    return out;
}

int count_open_fds() {
    UniqueDir dir(::opendir("/proc/self/fd"));
    if (!dir.valid()) {
        return -1;
    }
    int count = 0;
    while (struct dirent* ent = ::readdir(dir.get())) {
        if (std::strcmp(ent->d_name, ".") == 0 || std::strcmp(ent->d_name, "..") == 0) {
            continue;
        }
        ++count;
    }
    // Subtract 1 for the fd opened by opendir("/proc/self/fd") itself.
    return count > 0 ? count - 1 : 0;
}

ProbeReport run_native_probe(const ProbeConfig& cfg) {
    volatile uint64_t sink = 0;
    ProbeReport report;
    report.timestamp_ms = epoch_ms();
    report.uid = static_cast<uint32_t>(::getuid());
    report.pid = static_cast<uint32_t>(::getpid());

    const ClockState clock_state = select_clock();
    report.clock_source = clock_state.name;

#ifdef RUSAGE_THREAD
    constexpr int kRusageWho = RUSAGE_THREAD;
#else
    constexpr int kRusageWho = RUSAGE_SELF;
#endif
    struct rusage ru_start {};
    struct rusage ru_end {};
    (void)::getrusage(kRusageWho, &ru_start);

    // Resolve accessible fallback paths if default Android paths are absent or unreadable.
    std::string existing_path = cfg.existing_file;
    struct stat probe_st {};
    if (::stat(existing_path.c_str(), &probe_st) != 0) {
        existing_path = "/proc/version";
    }

    const char* dir_candidates[] = {
        cfg.scan_dir.c_str(),
        "/system/fonts",
        "/system/framework",
        "/system/etc",
        "/usr/bin",
        "/bin"
    };
    std::string scan_dir;
    for (const char* cand : dir_candidates) {
        if (is_readable_dir(cand)) {
            scan_dir = cand;
            break;
        }
    }
    report.scan_dir_used = scan_dir;

    const uint32_t vfs_warmup_batches = std::max<uint32_t>(4u, std::min<uint32_t>(cfg.vfs_warmup, 20u));
    constexpr uint32_t kVfsBatch = 16u;

    // 1. VFS stat() on existing system file (batched to eliminate coarse ARM timer quantization)
    report.stat_existing_ns = bench_batched_ns(
        clock_state.clk, vfs_warmup_batches, cfg.vfs_iterations, kVfsBatch, [&]() {
            struct stat st {};
            const int rc = ::stat(existing_path.c_str(), &st);
            sink += static_cast<uint64_t>(rc == 0 ? st.st_ino : 1);
        });

    // 2. VFS stat() on SuSFS / root-hide probe paths (each batch covers exact full rotations of all paths)
    if (!cfg.sus_probe_paths.empty()) {
        const uint32_t path_count = static_cast<uint32_t>(cfg.sus_probe_paths.size());
        const uint32_t sus_batch = std::max<uint32_t>(path_count, path_count * 3u);
        size_t idx = 0;
        report.stat_sus_paths_ns = bench_batched_ns(
            clock_state.clk, vfs_warmup_batches, cfg.vfs_iterations, sus_batch, [&]() {
                const std::string& p = cfg.sus_probe_paths[idx % cfg.sus_probe_paths.size()];
                ++idx;
                struct stat st {};
                const int rc = ::stat(p.c_str(), &st);
                sink += static_cast<uint64_t>(rc == 0 ? st.st_size : errno);
            });
    }

    // 3. VFS openat() + close() on existing read-only file (RAII guarantees 0 FD leaks)
    report.open_close_existing_ns = bench_batched_ns(
        clock_state.clk, vfs_warmup_batches, cfg.vfs_iterations, kVfsBatch, [&]() {
            UniqueFd fd(::openat(AT_FDCWD, existing_path.c_str(), O_RDONLY | O_CLOEXEC));
            sink += static_cast<uint64_t>(fd.valid() ? fd.get() : errno);
        });

    // 4. VFS getdents64() directory enumeration (triggers overlayfs merge + SuSFS filldir hooks)
    const uint32_t dir_iters = std::min<uint32_t>(cfg.procfs_iterations, 80u);
    const uint32_t dir_warmup = std::min<uint32_t>(cfg.procfs_warmup, 10u);
    uint64_t last_entries = 0;
    if (!scan_dir.empty()) {
        report.getdents64_dir_ns = bench_ns(clock_state.clk, dir_warmup, dir_iters, [&]() {
            bool ok = false;
            const uint64_t n = scan_directory_getdents64(scan_dir.c_str(), ok);
            if (ok) {
                last_entries = n;
            }
            sink += n;
        });
    }
    report.scan_dir_entry_count = last_entries;

    // 5. Procfs full sequential read latencies + self audits
    std::string last_maps;
    size_t last_maps_bytes = 0;
    report.read_proc_maps_us = bench_us(clock_state.clk, cfg.procfs_warmup, cfg.procfs_iterations, [&]() {
        ReadResult r = read_file_bounded("/proc/self/maps");
        if (r.ok) {
            last_maps_bytes = r.bytes_read;
            last_maps.swap(r.content);
        }
        sink += r.bytes_read;
    });
    if (!last_maps.empty()) {
        report.maps_audit = audit_maps_content(last_maps, last_maps_bytes);
    }

    std::string last_mountinfo;
    size_t last_mountinfo_bytes = 0;
    report.read_proc_mountinfo_us = bench_us(clock_state.clk, cfg.procfs_warmup, cfg.procfs_iterations, [&]() {
        ReadResult r = read_file_bounded("/proc/self/mountinfo");
        if (r.ok) {
            last_mountinfo_bytes = r.bytes_read;
            last_mountinfo.swap(r.content);
        }
        sink += r.bytes_read;
    });
    if (!last_mountinfo.empty()) {
        report.mountinfo_audit = audit_mountinfo(last_mountinfo, last_mountinfo_bytes);
    }

    report.read_proc_status_us = bench_us(clock_state.clk, cfg.procfs_warmup, cfg.procfs_iterations, [&]() {
        ReadResult r = read_file_bounded("/proc/self/status", 1024u * 1024u);
        sink += r.bytes_read;
    });

    // 6. Interleaved userspace PLT/libc wrapper vs raw Linux syscall latency
    //    (interleaving cancels CPU frequency ramp and thermal drift between A and B)
    const uint32_t sys_batches = std::min<uint32_t>(cfg.syscall_iterations, 400u);
    const uint32_t sys_warmup = std::max<uint32_t>(4u, std::min<uint32_t>(cfg.syscall_warmup, 20u));
    bench_interleaved_batched_ns(
        clock_state.clk, sys_warmup, sys_batches, 32u,
        [&]() { sink += static_cast<uint64_t>(::getpid()); },
        [&]() { sink += static_cast<uint64_t>(::syscall(SYS_getpid)); },
        report.libc_getpid_ns,
        report.raw_sys_getpid_ns);
    if (report.raw_sys_getpid_ns.median > 1e-9) {
        report.getpid_wrapper_ratio = report.libc_getpid_ns.median / report.raw_sys_getpid_ns.median;
    }

    const char* access_target = cfg.sus_probe_paths.empty()
                                    ? existing_path.c_str()
                                    : cfg.sus_probe_paths[0].c_str();
    bench_interleaved_batched_ns(
        clock_state.clk, vfs_warmup_batches, cfg.vfs_iterations, kVfsBatch,
        [&]() {
            const int rc = ::faccessat(AT_FDCWD, access_target, F_OK, 0);
            sink += static_cast<uint64_t>(rc == 0 ? 1 : errno);
        },
        [&]() {
            const long rc = ::syscall(SYS_faccessat, AT_FDCWD, access_target, F_OK, 0);
            sink += static_cast<uint64_t>(rc == 0 ? 1 : errno);
        },
        report.libc_faccessat_ns,
        report.raw_sys_faccessat_ns);
    if (report.raw_sys_faccessat_ns.median > 1e-9) {
        report.faccessat_wrapper_ratio =
            report.libc_faccessat_ns.median / report.raw_sys_faccessat_ns.median;
    }

    // 7. Self memory summary (smaps_rollup with 4.14 smaps fallback)
    report.self_memory = parse_self_memory();

    // 8. Thread-scoped CPU usage & scheduler context-switch delta (isolates probe thread from UI/GC)
    (void)::getrusage(kRusageWho, &ru_end);
    const uint64_t u0 = timeval_to_us(ru_start.ru_utime);
    const uint64_t u1 = timeval_to_us(ru_end.ru_utime);
    const uint64_t s0 = timeval_to_us(ru_start.ru_stime);
    const uint64_t s1 = timeval_to_us(ru_end.ru_stime);
    report.rusage_user_us = u1 >= u0 ? (u1 - u0) : 0;
    report.rusage_sys_us = s1 >= s0 ? (s1 - s0) : 0;
    report.rusage_nvcsw = ru_end.ru_nvcsw >= ru_start.ru_nvcsw
                              ? static_cast<uint64_t>(ru_end.ru_nvcsw - ru_start.ru_nvcsw)
                              : 0;
    report.rusage_nivcsw = ru_end.ru_nivcsw >= ru_start.ru_nivcsw
                               ? static_cast<uint64_t>(ru_end.ru_nivcsw - ru_start.ru_nivcsw)
                               : 0;
    const uint64_t total_cpu = report.rusage_user_us + report.rusage_sys_us;
    if (total_cpu > 0) {
        report.kernel_cpu_ratio =
            static_cast<double>(report.rusage_sys_us) / static_cast<double>(total_cpu);
    }

    (void)sink;
    return report;
}

std::string probe_report_to_json(const ProbeReport& r) {
    std::ostringstream os;
    os.imbue(std::locale::classic());
    os.precision(6);
    os << "{";
    os << "\"timestamp_ms\":" << r.timestamp_ms << ",";
    os << "\"uid\":" << r.uid << ",";
    os << "\"pid\":" << r.pid << ",";
    os << "\"clock_source\":\"" << escape_json(r.clock_source) << "\",";
    os << "\"scan_dir_used\":\"" << escape_json(r.scan_dir_used) << "\",";
    os << "\"scan_dir_entry_count\":" << r.scan_dir_entry_count << ",";
    os << "\"stat_existing_ns\":"; write_stats_json(os, r.stat_existing_ns); os << ",";
    os << "\"stat_sus_paths_ns\":"; write_stats_json(os, r.stat_sus_paths_ns); os << ",";
    os << "\"open_close_existing_ns\":"; write_stats_json(os, r.open_close_existing_ns); os << ",";
    os << "\"getdents64_dir_ns\":"; write_stats_json(os, r.getdents64_dir_ns); os << ",";
    os << "\"read_proc_maps_us\":"; write_stats_json(os, r.read_proc_maps_us); os << ",";
    os << "\"read_proc_mountinfo_us\":"; write_stats_json(os, r.read_proc_mountinfo_us); os << ",";
    os << "\"read_proc_status_us\":"; write_stats_json(os, r.read_proc_status_us); os << ",";
    os << "\"libc_getpid_ns\":"; write_stats_json(os, r.libc_getpid_ns); os << ",";
    os << "\"raw_sys_getpid_ns\":"; write_stats_json(os, r.raw_sys_getpid_ns); os << ",";
    os << "\"libc_faccessat_ns\":"; write_stats_json(os, r.libc_faccessat_ns); os << ",";
    os << "\"raw_sys_faccessat_ns\":"; write_stats_json(os, r.raw_sys_faccessat_ns); os << ",";
    os << "\"getpid_wrapper_ratio\":"; write_json_double(os, r.getpid_wrapper_ratio); os << ",";
    os << "\"faccessat_wrapper_ratio\":"; write_json_double(os, r.faccessat_wrapper_ratio); os << ",";
    os << "\"rusage_user_us\":" << r.rusage_user_us << ",";
    os << "\"rusage_sys_us\":" << r.rusage_sys_us << ",";
    os << "\"rusage_nvcsw\":" << r.rusage_nvcsw << ",";
    os << "\"rusage_nivcsw\":" << r.rusage_nivcsw << ",";
    os << "\"kernel_cpu_ratio\":"; write_json_double(os, r.kernel_cpu_ratio); os << ",";
    os << "\"maps_audit\":{"
       << "\"ok\":" << (r.maps_audit.ok ? "true" : "false") << ","
       << "\"total_vmas\":" << r.maps_audit.total_vmas << ","
       << "\"shared_lib_vmas\":" << r.maps_audit.shared_lib_vmas << ","
       << "\"anon_rwx_vmas\":" << r.maps_audit.anon_rwx_vmas << ","
       << "\"total_bytes_read\":" << r.maps_audit.total_bytes_read << ","
       << "\"detected_hook_markers\":[";
    for (size_t i = 0; i < r.maps_audit.detected_hook_markers.size(); ++i) {
        if (i > 0) os << ",";
        os << "\"" << escape_json(r.maps_audit.detected_hook_markers[i]) << "\"";
    }
    os << "]},";
    os << "\"mountinfo_audit\":{"
       << "\"ok\":" << (r.mountinfo_audit.ok ? "true" : "false") << ","
       << "\"total_mounts\":" << r.mountinfo_audit.total_mounts << ","
       << "\"overlay_mounts\":" << r.mountinfo_audit.overlay_mounts << ","
       << "\"tmpfs_mounts\":" << r.mountinfo_audit.tmpfs_mounts << ","
       << "\"system_partition_mounts\":" << r.mountinfo_audit.system_partition_mounts << ","
       << "\"total_bytes_read\":" << r.mountinfo_audit.total_bytes_read
       << "},";
    os << "\"self_memory\":{"
       << "\"ok\":" << (r.self_memory.ok ? "true" : "false") << ","
       << "\"used_smaps_rollup\":" << (r.self_memory.used_smaps_rollup ? "true" : "false") << ","
       << "\"rss_kb\":" << r.self_memory.rss_kb << ","
       << "\"pss_kb\":" << r.self_memory.pss_kb << ","
       << "\"private_dirty_kb\":" << r.self_memory.private_dirty_kb << ","
       << "\"private_clean_kb\":" << r.self_memory.private_clean_kb << ","
       << "\"swap_pss_kb\":" << r.self_memory.swap_pss_kb
       << "}";
    os << "}";
    return os.str();
}

}  // namespace aom
