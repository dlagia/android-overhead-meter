#include "aom/stats.hpp"

#include <algorithm>
#include <cmath>
#include <numeric>

namespace aom {

namespace {

constexpr double kMadToGaussianSigma = 1.4826;
constexpr double kIqrToGaussianSigma = 1.3489795;
constexpr double kP95ToGaussianSigma = 1.6448536;
constexpr double kMinRelSigmaFloor = 0.005;
constexpr double kEpsilon = 1e-9;

double effective_sigma(const SampleStats& s) {
    const double iqr_sigma = s.iqr / kIqrToGaussianSigma;
    const double rel_floor = std::fabs(s.median) * kMinRelSigmaFloor;
    double sigma = std::max({s.robust_sigma, iqr_sigma, rel_floor});
    if (s.robust_sigma <= kEpsilon && s.iqr <= kEpsilon && s.p95 > s.median) {
        const double tail_sigma = (s.p95 - s.median) / kP95ToGaussianSigma;
        sigma = std::max(sigma, tail_sigma);
    }
    return sigma;
}

double quantile_sorted(const std::vector<double>& sorted, double p) {
    if (sorted.empty()) {
        return 0.0;
    }
    if (sorted.size() == 1) {
        return sorted[0];
    }
    const double clamped = p < 0.0 ? 0.0 : (p > 1.0 ? 1.0 : p);
    const double idx = clamped * static_cast<double>(sorted.size() - 1);
    const size_t lo = static_cast<size_t>(std::floor(idx));
    const size_t hi = static_cast<size_t>(std::ceil(idx));
    if (lo == hi) {
        return sorted[lo];
    }
    const double frac = idx - static_cast<double>(lo);
    return sorted[lo] + frac * (sorted[hi] - sorted[lo]);
}

}  // namespace

SampleStats compute_stats(const std::vector<double>& samples) {
    SampleStats out;
    if (samples.empty()) {
        return out;
    }

    std::vector<double> clean;
    clean.reserve(samples.size());
    for (double v : samples) {
        if (std::isfinite(v)) {
            clean.push_back(v);
        }
    }
    if (clean.empty()) {
        return out;
    }

    std::sort(clean.begin(), clean.end());
    out.count = clean.size();
    out.min = clean.front();
    out.max = clean.back();
    out.p25 = quantile_sorted(clean, 0.25);
    out.median = quantile_sorted(clean, 0.50);
    out.p75 = quantile_sorted(clean, 0.75);
    out.p95 = quantile_sorted(clean, 0.95);
    out.p99 = quantile_sorted(clean, 0.99);
    out.iqr = out.p75 - out.p25;

    const double sum = std::accumulate(clean.begin(), clean.end(), 0.0);
    out.mean = sum / static_cast<double>(clean.size());

    std::vector<double> abs_dev;
    abs_dev.reserve(clean.size());
    for (double v : clean) {
        abs_dev.push_back(std::fabs(v - out.median));
    }
    std::sort(abs_dev.begin(), abs_dev.end());
    out.mad = quantile_sorted(abs_dev, 0.50);
    out.robust_sigma = kMadToGaussianSigma * out.mad;

    if (std::fabs(out.median) > kEpsilon) {
        out.robust_cv_pct = (out.robust_sigma / std::fabs(out.median)) * 100.0;
    }
    return out;
}

DeltaResult compute_delta(const SampleStats& baseline, const SampleStats& target) {
    DeltaResult res;
    res.baseline_median = baseline.median;
    res.target_median = target.median;
    res.delta_abs = target.median - baseline.median;

    if (std::fabs(baseline.median) > kEpsilon) {
        res.pct_defined = true;
        res.delta_pct = (res.delta_abs / std::fabs(baseline.median)) * 100.0;
    } else {
        res.pct_defined = false;
        res.delta_pct = 0.0;
    }

    const double sigma_a = effective_sigma(baseline);
    const double sigma_b = effective_sigma(target);
    const double noise = std::sqrt(
        sigma_a * sigma_a +
        sigma_b * sigma_b +
        kEpsilon
    );
    res.snr = std::fabs(res.delta_abs) / noise;

    const double abs_pct = res.pct_defined ? std::fabs(res.delta_pct) : 0.0;
    if (res.snr >= 2.0 && (!res.pct_defined || abs_pct >= 3.0)) {
        res.significance = Significance::SIGNIFICANT;
    } else if (res.snr >= 1.0 && (!res.pct_defined || abs_pct >= 1.5)) {
        res.significance = Significance::MARGINAL;
    } else {
        res.significance = Significance::NOISE;
    }
    return res;
}

double compute_interaction_overhead(double combined_delta, const std::vector<double>& single_deltas) {
    double sum_singles = 0.0;
    for (double d : single_deltas) {
        if (std::isfinite(d)) {
            sum_singles += d;
        }
    }
    return combined_delta - sum_singles;
}

}  // namespace aom
