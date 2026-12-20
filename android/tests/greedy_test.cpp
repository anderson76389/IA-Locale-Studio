#include "../app/src/main/cpp/greedy.h"
#include <cassert>
#include <cstdio>
#include <limits>
#include <random>
#include <vector>

// The original unconstrained path builds one candidate per vocabulary
// entry and selects the first strictly greater score in token order.
static int reference(const std::vector<float> &row) {
    struct Candidate { int id; float score; float probability; };
    std::vector<Candidate> candidates;
    candidates.reserve(row.size());
    for (int i = 0; i < static_cast<int>(row.size()); ++i)
        candidates.push_back({i, row[i], 0.f});
    int best = 0;
    for (int i = 1; i < static_cast<int>(row.size()); ++i)
        if (candidates[i].score > candidates[best].score) best = i;
    return candidates[best].id;
}

static void check(const std::vector<float> &row) {
    assert(first_max_token(row.data(), static_cast<int>(row.size())) == reference(row));
}

int main() {
    const float inf = std::numeric_limits<float>::infinity();
    const float nan = std::numeric_limits<float>::quiet_NaN();
    check({-1});
    check({-inf, -inf});
    check({1, 2, 2, -1});
    check({0.f, -0.f, nan});
    check({nan, inf});
    check({1, nan, 2, inf, inf});
    std::mt19937 rng(115);
    std::uniform_int_distribution<int> scores(-100, 100);
    for (int size : {2, 3, 31, 256, 49152, 128256}) {
        std::vector<float> row(size);
        for (int n = 0; n < 128; ++n) {
            for (float &value : row) value = static_cast<float>(scores(rng));
            check(row);
        }
    }
    std::puts("PASS: direct greedy selection matches ordered candidates");
}
