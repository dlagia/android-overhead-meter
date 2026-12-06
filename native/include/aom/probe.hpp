#ifndef AOM_PROBE_HPP
#define AOM_PROBE_HPP

#include "aom/stats.hpp"

#include <cstdint>
#include <string>
#include <vector>

namespace aom {

struct ProbeConfig {
    uint32_t vfs_iterations = 400;
    uint32_t vfs_warmup = 40;
    uint32_t procfs_iterations = 60;
    uint32_t procfs_warmup = 10;
    uint32_t syscall_iterations = 2000;
    uint32_t syscall_warmup = 200;
    // Paths can be overridden by unit tests on Linux hosts.
    std::string existing_file = "/system/build.prop";
    std::string scan_dir = "/system/fonts";
    std::vector<std::string> sus_probe_paths = {
        "/system/xbin/su",
        "/sbin/.magisk",
        "/data/adb/ksu",
        "/data/adb/ap",
        "/system/bin/.aom_nonexistent_probe"
    };
};

struct MapsAudit {
    bool ok = false;
    uint64_t total_vmas = 0;
    uint64_t shared_lib_vmas = 0;
    uint64_t anon_rwx_vmas = 0;
    uint64_t total_bytes_read = 0;
    std::vector<std::string> detected_hook_markers;
};

struct MountInfoAudit {
    bool ok = false;
    uint64_t total_mounts = 0;
    uint64_t overlay_mounts = 0;
    uint64_t tmpfs_mounts = 0;
    uint64_t system_partition_mounts = 0;
    uint64_t total_bytes_read = 0;
};

struct SelfMemorySummary {
    bool ok = false;
    bool used_smaps_rollup = false;
    uint64_t rss_kb = 0;
    uint64_t pss_kb = 0;
    uint64_t private_dirty_kb = 0;
    uint64_t private_clean_kb = 0;
    uint64_t swap_pss_kb = 0;
};

struct ProbeReport {
    int64_t timestamp_ms = 0;
    uint32_t uid = 0;
    uint32_t pid = 0;
    std::string clock_source;

    // VFS latencies (nanoseconds per operation)
    SampleStats stat_existing_ns;
    SampleStats stat_sus_paths_ns;
    SampleStats open_close_existing_ns;
    SampleStats getdents64_dir_ns;
    std::string scan_dir_used;
    uint64_t scan_dir_entry_count = 0;

    // Procfs sequential read latencies (microseconds per full read)
    SampleStats read_proc_maps_us;
    SampleStats read_proc_mountinfo_us;
    SampleStats read_proc_status_us;

    // Userspace PLT/wrapper vs raw kernel syscall latencies (nanoseconds)
    SampleStats libc_getpid_ns;
    SampleStats raw_sys_getpid_ns;
    SampleStats libc_faccessat_ns;
    SampleStats raw_sys_faccessat_ns;
    double getpid_wrapper_ratio = 0.0;
    double faccessat_wrapper_ratio = 0.0;

    // Process CPU usage & scheduler context switches during benchmark window
    uint64_t rusage_user_us = 0;
    uint64_t rusage_sys_us = 0;
    uint64_t rusage_nvcsw = 0;
    uint64_t rusage_nivcsw = 0;
    double kernel_cpu_ratio = 0.0;

    // Self-process audits (works in both Non-Root and Root modes)
    MapsAudit maps_audit;
    MountInfoAudit mountinfo_audit;
    SelfMemorySummary self_memory;
};

// Executes the complete native benchmark & self-process audit suite safely (no FD/memory leaks).
ProbeReport run_native_probe(const ProbeConfig& cfg);

// Serializes ProbeReport to valid RFC 8259 JSON.
std::string probe_report_to_json(const ProbeReport& report);

// Counts currently open file descriptors in /proc/self/fd (used by tests to verify zero FD leaks).
int count_open_fds();

// Audits /proc/self/maps text with token-boundary hook marker matching.
MapsAudit audit_maps_content(const std::string& content, size_t bytes_read);

// Escape arbitrary string for JSON output.
std::string escape_json(const std::string& s);

}  // namespace aom

#endif  // AOM_PROBE_HPP
