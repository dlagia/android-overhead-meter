#include "aom/probe.hpp"
#include "aom/raii.hpp"
#include "aom/stats.hpp"

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <limits>
#include <string>
#include <vector>

namespace {

int g_failures = 0;

void expect_true(bool cond, const char* msg) {
    if (!cond) {
        std::fprintf(stderr, "FAIL: %s\n", msg);
        ++g_failures;
    }
}

void expect_near(double actual, double expected, double tol, const char* msg) {
    if (std::fabs(actual - expected) > tol) {
        std::fprintf(stderr, "FAIL: %s (actual=%.6f expected=%.6f tol=%.6f)\n",
                     msg, actual, expected, tol);
        ++g_failures;
    }
}

void test_stats_core() {
    // Empty and non-finite inputs must not crash or produce NaN.
    const auto empty = aom::compute_stats({});
    expect_true(empty.count == 0, "empty count == 0");
    expect_near(empty.median, 0.0, 1e-9, "empty median == 0");

    const auto with_nan = aom::compute_stats({
        10.0, std::numeric_limits<double>::quiet_NaN(), 20.0,
        std::numeric_limits<double>::infinity(), 30.0, 40.0, 50.0
    });
    expect_true(with_nan.count == 5, "filters NaN/Inf");
    expect_near(with_nan.median, 30.0, 1e-9, "median of 10..50");
    expect_near(with_nan.p25, 20.0, 1e-9, "p25 of 10..50");
    expect_near(with_nan.p75, 40.0, 1e-9, "p75 of 10..50");
    expect_near(with_nan.iqr, 20.0, 1e-9, "iqr of 10..50");
    expect_near(with_nan.mad, 10.0, 1e-9, "mad of 10..50");
    expect_near(with_nan.robust_sigma, 14.826, 1e-3, "robust sigma == 1.4826 * MAD");
}

void test_delta_and_interaction() {
    const auto base = aom::compute_stats({100.0, 101.0, 99.0, 100.5, 99.5});
    const auto target_sig = aom::compute_stats({120.0, 121.0, 119.0, 120.5, 119.5});
    const auto target_noise = aom::compute_stats({100.2, 101.1, 99.1, 100.4, 99.6});

    const auto d_sig = aom::compute_delta(base, target_sig);
    expect_true(d_sig.pct_defined, "pct defined for non-zero baseline");
    expect_near(d_sig.delta_abs, 20.0, 1e-6, "delta abs == 20");
    expect_near(d_sig.delta_pct, 20.0, 1e-6, "delta pct == 20%");
    expect_true(d_sig.significance == aom::Significance::SIGNIFICANT, "clear shift is SIGNIFICANT");

    const auto d_noise = aom::compute_delta(base, target_noise);
    expect_true(d_noise.significance == aom::Significance::NOISE, "tiny shift is NOISE");

    const auto zero_base = aom::compute_stats({0.0, 0.0, 0.0});
    const auto d_zero = aom::compute_delta(zero_base, target_sig);
    expect_true(!d_zero.pct_defined, "zero baseline guards division by zero");

    // Quantized ARM timer (e.g., 13 MHz = 77 ns tick) can yield MAD == 0;
    // effective sigma fallback (IQR / 1.3490 & 0.5% floor) must prevent fake SNR explosions.
    const auto q_base = aom::compute_stats({2077.0, 2154.0, 2154.0, 2154.0, 2231.0});
    const auto q_tick = aom::compute_stats({2154.0, 2231.0, 2231.0, 2231.0, 2308.0});
    const auto q_real = aom::compute_stats({2500.0, 2577.0, 2577.0, 2577.0, 2654.0});
    expect_near(q_base.mad, 0.0, 1e-9, "quantized base has MAD == 0");
    const auto d_tick = aom::compute_delta(q_base, q_tick);
    expect_true(d_tick.snr < 2.0, "quantized 1-tick shift does not explode SNR");
    expect_true(d_tick.significance != aom::Significance::SIGNIFICANT, "1-tick jitter is not SIGNIFICANT");
    const auto d_real = aom::compute_delta(q_base, q_real);
    expect_true(d_real.significance == aom::Significance::SIGNIFICANT, "real +20% shift is SIGNIFICANT");

    // Multi-module super-linear interaction test:
    // Module A = +10ms, Module B = +15ms, Combined = +35ms => Interaction = +10ms
    const double interaction = aom::compute_interaction_overhead(35.0, {10.0, 15.0});
    expect_near(interaction, 10.0, 1e-9, "interaction overhead == +10");
}

void test_maps_hook_marker_boundaries() {
    const std::string clean_maps =
        "7bc8d59000-7bc8d5a000 r-xp 00000000 fd:01 2981 /system/lib64/libvndksupport.so\n"
        "7bc8d60000-7bc8d61000 r--p 00000000 fd:01 2982 /system/fonts/Alpine-Regular.ttf\n"
        "7bc8d70000-7bc8d71000 r-xp 00000000 fd:01 2983 /system/lib64/libspine.so\n"
        "7bc8d80000-7bc8d81000 rw-p 00000000 00:00 0\n";
    const auto clean = aom::audit_maps_content(clean_maps, clean_maps.size());
    expect_true(clean.total_vmas == 4, "clean maps counted 4 VMAs");
    expect_true(clean.detected_hook_markers.empty(),
                "libvndksupport.so / Alpine / libspine must NOT trigger false-positive hook markers");

    const std::string hooked_maps =
        "7bc8d59000-7bc8d5a000 r-xp 00000000 fd:01 100 /data/adb/modules/rezygisk/zygisk/arm64-v8a.so\n"
        "7bc8d60000-7bc8d61000 r-xp 00000000 fd:01 101 /data/local/tmp/libpine.so\n"
        "7bc8d70000-7bc8d71000 r-xp 00000000 fd:01 102 /data/adb/ksu/libksu.so\n"
        "7bc8d80000-7bc8d81000 rwxp 00000000 00:00 0 [anon:lsplant]\n";
    const auto hooked = aom::audit_maps_content(hooked_maps, hooked_maps.size());
    auto has_marker = [&](const std::string& m) {
        for (const auto& x : hooked.detected_hook_markers) {
            if (x == m) return true;
        }
        return false;
    };
    expect_true(has_marker("rezygisk"), "detects rezygisk");
    expect_true(has_marker("zygisk"), "detects zygisk");
    expect_true(has_marker("pine"), "detects libpine.so");
    expect_true(has_marker("ksu"), "detects /ksu/libksu.so");
    expect_true(has_marker("lsplant"), "detects [anon:lsplant]");
    expect_true(hooked.anon_rwx_vmas == 1, "counts anon rwx VMA");
}

void test_json_escape() {
    const std::string escaped = aom::escape_json("a\"b\\c\n\t\x01");
    expect_true(escaped == "a\\\"b\\\\c\\n\\t\\u0001", "escape_json handles quotes/slashes/ctrl");
}

void test_probe_and_zero_fd_leak() {
    const int fds_before = aom::count_open_fds();
    expect_true(fds_before >= 0, "count_open_fds readable on Linux");

    aom::ProbeConfig cfg;
    cfg.vfs_iterations = 40;
    cfg.vfs_warmup = 5;
    cfg.procfs_iterations = 15;
    cfg.procfs_warmup = 3;
    cfg.syscall_iterations = 200;
    cfg.syscall_warmup = 20;
    cfg.existing_file = "/proc/version";
    cfg.scan_dir = "/usr/bin";

    const aom::ProbeReport report = aom::run_native_probe(cfg);
    const int fds_after = aom::count_open_fds();

    expect_true(fds_before == fds_after, "zero file descriptor leak across full native probe");
    expect_true(report.stat_existing_ns.count == 40, "stat_existing collected 40 samples");
    expect_true(report.stat_sus_paths_ns.count == 40, "stat_sus_paths collected 40 samples");
    expect_true(report.open_close_existing_ns.count == 40, "open_close collected 40 samples");
    expect_true(!report.scan_dir_used.empty() && report.scan_dir_entry_count > 0,
                "getdents64 resolved readable directory with entries > 0");
    expect_true(report.maps_audit.ok && report.maps_audit.total_vmas > 0, "maps_audit parsed VMAs");
    expect_true(report.mountinfo_audit.ok && report.mountinfo_audit.total_mounts > 0, "mountinfo parsed");
    expect_true(report.self_memory.ok && report.self_memory.rss_kb > 0, "self_memory parsed");

    const std::string json = aom::probe_report_to_json(report);
    expect_true(!json.empty() && json.front() == '{' && json.back() == '}', "valid JSON envelope");
    expect_true(json.find("\"stat_sus_paths_ns\"") != std::string::npos, "JSON includes sus_paths");
    expect_true(json.find("\"scan_dir_used\"") != std::string::npos, "JSON includes scan_dir_used");
    expect_true(json.find("\"rusage_nivcsw\"") != std::string::npos, "JSON includes context switches");

    // Verify unreadable scan_dir falls back cleanly without FD leaks.
    aom::ProbeConfig fallback_cfg = cfg;
    fallback_cfg.vfs_iterations = 10;
    fallback_cfg.procfs_iterations = 5;
    fallback_cfg.syscall_iterations = 20;
    fallback_cfg.scan_dir = "/nonexistent_aom_dir_12345";
    const aom::ProbeReport fb_report = aom::run_native_probe(fallback_cfg);
    expect_true(aom::count_open_fds() == fds_before, "zero FD leak after fallback scan_dir");
    expect_true(fb_report.scan_dir_entry_count > 0, "fallback scan_dir enumerates entries");

    // Non-finite doubles must serialize as 0 rather than NaN/inf invalid JSON tokens.
    aom::ProbeReport bad_report;
    bad_report.getpid_wrapper_ratio = std::numeric_limits<double>::quiet_NaN();
    bad_report.kernel_cpu_ratio = std::numeric_limits<double>::infinity();
    const std::string bad_json = aom::probe_report_to_json(bad_report);
    expect_true(bad_json.find(":nan") == std::string::npos && bad_json.find(":NaN") == std::string::npos,
                "JSON sanitizes NaN");
    expect_true(bad_json.find(":inf") == std::string::npos && bad_json.find(":-inf") == std::string::npos &&
                bad_json.find(":Inf") == std::string::npos,
                "JSON sanitizes Inf");
    expect_true(bad_json.find("\"getpid_wrapper_ratio\":0") != std::string::npos,
                "NaN ratio serialized as 0");
    expect_true(bad_json.find("\"kernel_cpu_ratio\":0") != std::string::npos,
                "Inf ratio serialized as 0");
}

}  // namespace

int main() {
    test_stats_core();
    test_delta_and_interaction();
    test_maps_hook_marker_boundaries();
    test_json_escape();
    test_probe_and_zero_fd_leak();

    if (g_failures > 0) {
        std::fprintf(stderr, "TOTAL FAILURES: %d\n", g_failures);
        return EXIT_FAILURE;
    }
    std::printf("ALL NATIVE TESTS PASSED (0 failures, 0 FD leaks).\n");
    return EXIT_SUCCESS;
}
