#ifndef AOM_STATS_HPP
#define AOM_STATS_HPP

#include <cstddef>
#include <cstdint>
#include <vector>

namespace aom {

struct SampleStats {
    size_t count = 0;
    double min = 0.0;
    double p25 = 0.0;
    double median = 0.0;
    double p75 = 0.0;
    double p95 = 0.0;
    double p99 = 0.0;
    double max = 0.0;
    double mean = 0.0;
    double iqr = 0.0;
    double mad = 0.0;
    // Robust scale estimator: sigma_mad = 1.4826 * MAD (consistent with Gaussian SD)
    double robust_sigma = 0.0;
    // Robust coefficient of variation (%) = (robust_sigma / median) * 100
    double robust_cv_pct = 0.0;
};

enum class Significance {
    NOISE = 0,
    MARGINAL = 1,
    SIGNIFICANT = 2,
};

struct DeltaResult {
    double baseline_median = 0.0;
    double target_median = 0.0;
    double delta_abs = 0.0;
    double delta_pct = 0.0;
    bool pct_defined = false;
    double snr = 0.0;
    Significance significance = Significance::NOISE;
};

// Computes robust order statistics using linear interpolation (Hyndman-Fan type 7).
SampleStats compute_stats(const std::vector<double>& samples);

// Computes baseline A vs target B overhead delta and MAD-based signal-to-noise significance.
DeltaResult compute_delta(const SampleStats& baseline, const SampleStats& target);

// Multi-module interaction overhead: delta_combined - sum(delta_single_i).
double compute_interaction_overhead(double combined_delta, const std::vector<double>& single_deltas);

}  // namespace aom

#endif  // AOM_STATS_HPP
