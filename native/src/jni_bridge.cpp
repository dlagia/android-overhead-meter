#include "aom/probe.hpp"

#include <algorithm>
#include <cstdint>
#include <jni.h>
#include <string>

namespace {

uint32_t clamp_u32(jint val, uint32_t lo, uint32_t hi) {
    if (val < static_cast<jint>(lo)) return lo;
    if (val > static_cast<jint>(hi)) return hi;
    return static_cast<uint32_t>(val);
}

}  // namespace

extern "C" {

// Minimal no-op JNI entrypoint used to measure ART <-> JNI boundary latency.
JNIEXPORT jlong JNICALL
Java_io_github_dlagia_aom_nativebridge_NativeProbe_nativeNoopPing(
    JNIEnv* /*env*/, jclass /*clazz*/, jlong seed) {
    return seed ^ 0x5A5A5A5A5A5A5A5ALL;
}

// Runs the bounded, leak-free native VFS/procfs/syscall/audit probe and returns JSON.
JNIEXPORT jstring JNICALL
Java_io_github_dlagia_aom_nativebridge_NativeProbe_nativeRunProbeSuite(
    JNIEnv* env,
    jclass /*clazz*/,
    jint vfsIterations,
    jint procfsIterations,
    jint syscallIterations) {
    aom::ProbeConfig cfg;
    cfg.vfs_iterations = clamp_u32(vfsIterations, 20u, 5000u);
    cfg.vfs_warmup = std::max<uint32_t>(5u, cfg.vfs_iterations / 10u);
    cfg.procfs_iterations = clamp_u32(procfsIterations, 10u, 500u);
    cfg.procfs_warmup = std::max<uint32_t>(3u, cfg.procfs_iterations / 6u);
    cfg.syscall_iterations = clamp_u32(syscallIterations, 100u, 20000u);
    cfg.syscall_warmup = std::max<uint32_t>(20u, cfg.syscall_iterations / 10u);

    const aom::ProbeReport report = aom::run_native_probe(cfg);
    const std::string json = aom::probe_report_to_json(report);
    return env->NewStringUTF(json.c_str());
}

JNIEXPORT jint JNICALL
Java_io_github_dlagia_aom_nativebridge_NativeProbe_nativeCountOpenFds(
    JNIEnv* /*env*/, jclass /*clazz*/) {
    return static_cast<jint>(aom::count_open_fds());
}

}  // extern "C"
