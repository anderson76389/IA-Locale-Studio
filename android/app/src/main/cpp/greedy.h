#pragma once

// Same strict comparison and first-tie rule as llama.cpp b6000's
// unconstrained greedy sampler. Caller supplies a non-empty logits row.
inline int first_max_token(const float *scores, int count) {
    int best = 0;
    float maximum = scores[0];
    for (int i = 1; i < count; ++i) {
        if (scores[i] > maximum) {
            best = i;
            maximum = scores[i];
        }
    }
    return best;
}
