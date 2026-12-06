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

    // Multi-module super-linear interaction test:
    // Module A = +10ms, Module B = +15ms, Combined = +35ms => Interaction = +10ms
    const double interaction = aom::compute_interaction_overhead(35.0, {10.0, 15.0});
    expect_near(interaction, 10.0, 1e-9, "interaction overhead == +10");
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
    expect_true(report.maps_audit.ok && report.maps_audit.total_vmas > 0, "maps_audit parsed VMAs");
    expect_true(report.mountinfo_audit.ok && report.mountinfo_audit.total_mounts > 0, "mountinfo parsed");
    expect_true(report.self_memory.ok && report.self_memory.rss_kb > 0, "self_memory parsed");

    const std::string json = aom::probe_report_to_json(report);
    expect_true(!json.empty() && json.front() == '{' && json.back() == '}', "valid JSON envelope");
    expect_true(json.find("\"stat_sus_paths_ns\"") != std::string::npos, "JSON includes sus_paths");
    expect_true(json.find("\"rusage_nivcsw\"") != std::string::npos, "JSON includes context switches");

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
    test_json_escape();
    test_probe_and_zero_fd_leak();

    if (g_failures > 0) {
        std::fprintf(stderr, "TOTAL FAILURES: %d\n", g_failures);
        return EXIT_FAILURE;
    }
    std::printf("ALL NATIVE TESTS PASSED (0 failures, 0 FD leaks).\n");
    return EXIT_SUCCESS;
}
