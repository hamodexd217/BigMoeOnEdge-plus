// DSpark policy that needs no model: the speed guard's decision, and the configuration rules for the drafter file.
// (The probe itself lives in Session::generate and needs a model; it is not covered here.)

#include "bmoe/config.h"

#include <cstdio>
#include <string>

using bmoe::DraftSource;
using bmoe::RunConfig;
using bmoe::SpecConfig;

namespace {

int failures = 0;

void check(bool ok, const char * what) {
    std::printf("[%s] %s\n", ok ? "PASS" : "FAIL", what);
    if (!ok) ++failures;
}

RunConfig dspark_config() {
    RunConfig cfg;
    cfg.model_path = "model.gguf";
    cfg.spec.source = DraftSource::dspark;
    cfg.spec.mtp_head = "drafter.gguf";
    cfg.spec.draft_max = 8;
    return cfg;
}

} // namespace

int main() {
    // ---- the guard: speculation stays on only when it is clearly faster per confirmed token
    check(SpecConfig::dspark_wins(0.100, 0.060), "40% faster per token keeps it on");
    check(!SpecConfig::dspark_wins(0.100, 0.100), "equal time switches it off");
    check(!SpecConfig::dspark_wins(0.100, 0.099), "1% faster is inside the margin and switches it off");
    check(SpecConfig::dspark_wins(0.100, 0.096), "4% faster clears the margin");
    check(!SpecConfig::dspark_wins(0.100, 0.150), "slower switches it off");
    check(!SpecConfig::dspark_wins(0.0, 0.050), "no plain measurement never keeps it on");
    check(!SpecConfig::dspark_wins(0.100, 0.0), "nothing confirmed never keeps it on");
    check(!SpecConfig::dspark_wins(-1.0, -2.0), "nonsense figures never keep it on");

    // ---- the drafter's layer ids are checked against the unrolled stack (regression: found on the tablet)
    {
        const int ids[] = {5, 23, 41, 48}; // the Inkling 2 Mini drafter's target layers (docs/INKLING_2_MINI.md)
        bool all_ok = true;
        for (int id : ids) all_ok = all_ok && SpecConfig::dspark_layer_id_ok(id, /*n_slots*/ 48);
        check(all_ok, "ids 5, 23, 41, 48 are valid for a 48-slot looped stack (24 stored layers)");
        check(SpecConfig::dspark_layer_id_ok(48, 48), "the output of the last layer (id == n_slots) is valid");
        check(!SpecConfig::dspark_layer_id_ok(49, 48), "one past the output is refused");
        check(!SpecConfig::dspark_layer_id_ok(-1, 48), "a negative id is refused");
        check(!SpecConfig::dspark_layer_id_ok(41, 24), "checked against the 24 STORED layers it would be refused: the bug this test pins");
    }

    // ---- configuration rules
    check(SpecConfig{}.source == DraftSource::none, "speculation is off by default");
    check(SpecConfig{}.enabled() == false && SpecConfig{}.is_dspark() == false, "a default config is not DSpark");
    {
        RunConfig cfg = dspark_config();
        check(cfg.spec.enabled() && cfg.spec.is_dspark() && !cfg.spec.is_mtp() && !cfg.spec.is_ngram(), "DSpark is its own source");
        const auto r = bmoe::validate(cfg);
        check(r.ok, "DSpark with a drafter file and greedy decoding is valid");
        if (!r.ok) std::printf("      reason: %s\n", r.error.c_str());
    }
    {
        RunConfig cfg = dspark_config();
        cfg.spec.mtp_head.clear();
        const auto r = bmoe::validate(cfg);
        check(!r.ok && r.error.find("drafter") != std::string::npos, "DSpark without a drafter file is refused with a reason");
    }
    {
        RunConfig cfg = dspark_config();
        cfg.spec.source = DraftSource::ngram;
        const auto r = bmoe::validate(cfg);
        check(!r.ok, "a draft file with the n-gram source is still refused");
    }
    {
        RunConfig cfg = dspark_config();
        cfg.spec.draft_max = SpecConfig::draft_max_limit + 1;
        check(!bmoe::validate(cfg).ok, "DSpark draft width above the limit is refused");
        cfg.spec.draft_max = 0;
        check(!bmoe::validate(cfg).ok, "DSpark draft width 0 is refused");
    }
    {
        RunConfig cfg = dspark_config();
        cfg.sampling.temp = 0.7f;
        check(!bmoe::validate(cfg).ok, "DSpark needs greedy decoding like every speculative source");
    }
    check(SpecConfig::dspark_max_strikes >= 2, "a single lost request does not switch DSpark off for the session");

    std::printf("%d failure(s)\n", failures);
    return failures == 0 ? 0 : 1;
}
