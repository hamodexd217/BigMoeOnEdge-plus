#include "models.h"

int llama_model_inkling2_loop::layer_phys(int il) const {
    return il < n_phys ? il : core_start + (il - n_phys) % (core_end - core_start);
}

void llama_model_inkling2_loop::load_arch_hparams(llama_model_loader & ml) {
    llama_model_inkling2::load_arch_hparams(ml);

    if (legacy) {
        ml.get_key(std::string("inkling2.loop.core_start"), core_start);
        ml.get_key(std::string("inkling2.loop.core_end"),   core_end);
        ml.get_key(std::string("inkling2.num_loops"),       n_passes);
        ml.get_key(std::string("inkling2.loop.gate_rank"),  gate_rank);
        varying = false;

        // block_count and the per-layer arrays count layer VISITS: the pre-loop layers, every pass of the core, the rest.
        // Fold them back to the stored layers (the weights are stored once), taking each layer's first visit.
        const uint32_t core_len = core_end > core_start ? core_end - core_start : 0;
        const uint32_t n_visit  = hparams.n_layer();
        const uint32_t extra    = n_passes > 1 ? (n_passes - 1)*core_len : 0;
        if (!core_len || n_passes < 2 || extra >= n_visit || core_end > n_visit - extra) {
            throw std::runtime_error(format("inkling2 (earlier looped layout): invalid loop core [%u, %u) with %u passes for %u layer visits",
                    core_start, core_end, n_passes, n_visit));
        }
        const uint32_t n_stored = n_visit - extra;
        for (uint32_t p = 0; p < n_stored; ++p) {
            const uint32_t v = p < core_end ? p : p + extra;
            hparams.n_head_arr[p]        = hparams.n_head_arr[v];
            hparams.n_head_kv_arr[p]     = hparams.n_head_kv_arr[v];
            hparams.n_ff_arr[p]          = hparams.n_ff_arr[v];
            hparams.n_ff_exp_arr[p]      = hparams.n_ff_exp_arr[v];
            hparams.n_expert_used_arr[p] = hparams.n_expert_used_arr[v];
            hparams.is_swa_impl[p]       = hparams.is_swa_impl[v];
            hparams.is_recr_impl[p]      = hparams.is_recr_impl[v];
        }
        hparams.n_layer_all = n_stored;
    } else {
        ml.get_key(LLM_KV_LOOP_START,     core_start);
        ml.get_key(LLM_KV_LOOP_END,       core_end);
        ml.get_key(LLM_KV_LOOP_COUNT,     n_passes);
        ml.get_key(LLM_KV_LOOP_GATE_RANK, gate_rank);
        ml.get_key(LLM_KV_LOOP_VARYING,   varying, false);
    }

    n_phys = hparams.n_layer();
    const uint32_t block = hparams.attn_res_block_size;
    // a fixed loop needs at least 2 passes, a variable loop at least 1
    if (n_passes < (varying ? 1u : 2u) || !gate_rank || !core_start || core_start >= core_end || core_end > (uint32_t) n_phys ||
        core_start % block || core_end % block || hparams.n_layer_nextn) {
        throw std::runtime_error(format("inkling2_loop: invalid loop core [%u, %u) with block size %u, %u passes or gate rank %u for %d layers",
                core_start, core_end, block, n_passes, gate_rank, n_phys));
    }
    const size_t n_slot = n_phys + (size_t) (n_passes - 1)*(core_end - core_start);
    if (n_slot > LLAMA_MAX_LAYERS) {
        throw std::runtime_error(format("inkling2_loop: %zu cache slots exceed the maximum of %d", n_slot, LLAMA_MAX_LAYERS));
    }

    // expand to the cache slots before load_tensors() allocates the layers and the memory
    hparams.n_layer_all = n_slot;
    for (int il = n_phys; il < (int) n_slot; ++il) {
        const int p = layer_phys(il);
        hparams.n_head_arr[il]        = hparams.n_head_arr[p];
        hparams.n_head_kv_arr[il]     = hparams.n_head_kv_arr[p];
        hparams.n_ff_arr[il]          = hparams.n_ff_arr[p];
        hparams.n_ff_exp_arr[il]      = hparams.n_ff_exp_arr[p];
        hparams.n_expert_used_arr[il] = hparams.n_expert_used_arr[p];
        hparams.is_swa_impl[il]       = hparams.is_swa_impl[p];
        hparams.is_recr_impl[il]      = hparams.is_recr_impl[p];
    }
}

// a missing tensor of the earlier layout is reported with the names the file has, so a different naming can be fixed
static void require_tensor(llama_model_loader & ml, const std::string & name) {
    if (ml.get_weight(name.c_str())) {
        return;
    }
    std::string similar;
    int n = 0;
    for (const auto & it : ml.weights_map) {
        if (n < 24 && (it.first.find("loop") != std::string::npos || it.first.find("res_query") != std::string::npos)) {
            similar += (n++ ? ", " : "") + it.first;
        }
    }
    throw std::runtime_error(format("inkling2 (earlier looped layout): tensor '%s' not found; tensors with 'loop' or 'res_query' in the file: %s",
            name.c_str(), similar.empty() ? "(none)" : similar.c_str()));
}

void llama_model_inkling2_loop::load_arch_tensors(llama_model_loader & ml) {
    llama_model_inkling2::load_arch_tensors(ml);

    if (legacy) {
        const int64_t n_embd = hparams.n_embd;
        const int64_t rank   = gate_rank;
        const int64_t rows   = 2*(int64_t) (core_end - core_start);
        // blk.N.loop_{attn,k,v,mlp}_{down,gain,forget} are the q, k, v and ffn controls
        const llm_tensor down[LOOP_CTRL_COUNT]   = { LLM_TENSOR_LOOP_LEGACY_ATTN_DOWN,   LLM_TENSOR_LOOP_LEGACY_K_DOWN,   LLM_TENSOR_LOOP_LEGACY_V_DOWN,   LLM_TENSOR_LOOP_LEGACY_MLP_DOWN   };
        const llm_tensor gain[LOOP_CTRL_COUNT]   = { LLM_TENSOR_LOOP_LEGACY_ATTN_GAIN,   LLM_TENSOR_LOOP_LEGACY_K_GAIN,   LLM_TENSOR_LOOP_LEGACY_V_GAIN,   LLM_TENSOR_LOOP_LEGACY_MLP_GAIN   };
        const llm_tensor forget[LOOP_CTRL_COUNT] = { LLM_TENSOR_LOOP_LEGACY_ATTN_FORGET, LLM_TENSOR_LOOP_LEGACY_K_FORGET, LLM_TENSOR_LOOP_LEGACY_V_FORGET, LLM_TENSOR_LOOP_LEGACY_MLP_FORGET };

        require_tensor(ml, tn(LLM_TENSOR_LOOP_RES_QUERY,    "weight"));
        require_tensor(ml, tn(LLM_TENSOR_LOOP_KV_RES_QUERY, "weight"));
        legacy_res_query    = create_tensor(tn(LLM_TENSOR_LOOP_RES_QUERY,    "weight"), {n_embd, rows}, 0);
        legacy_kv_res_query = create_tensor(tn(LLM_TENSOR_LOOP_KV_RES_QUERY, "weight"), {n_embd, rows}, 0);

        loop_layers.resize(core_end - core_start);
        for (uint32_t il = core_start; il < core_end; ++il) {
            auto & l = loop_layers[il - core_start];
            for (int c = 0; c < LOOP_CTRL_COUNT; ++c) {
                require_tensor(ml, tn(down[c], "weight", il));
                l.ctrl_down[c]   = create_tensor(tn(down[c],   "weight", il), {2*n_embd, rank}, 0);
                l.ctrl_gain[c]   = create_tensor(tn(gain[c],   "weight", il), {rank, n_embd}, 0);
                l.ctrl_forget[c] = create_tensor(tn(forget[c], "weight", il), {rank, n_embd}, 0);
            }
        }
        return;
    }

    const int64_t n_embd = hparams.n_embd;
    const int64_t rank   = gate_rank;
    const llm_tensor down[LOOP_CTRL_COUNT]   = { LLM_TENSOR_LOOP_Q_CTRL_DOWN,   LLM_TENSOR_LOOP_K_CTRL_DOWN,   LLM_TENSOR_LOOP_V_CTRL_DOWN,   LLM_TENSOR_LOOP_FFN_CTRL_DOWN   };
    const llm_tensor gain[LOOP_CTRL_COUNT]   = { LLM_TENSOR_LOOP_Q_CTRL_GAIN,   LLM_TENSOR_LOOP_K_CTRL_GAIN,   LLM_TENSOR_LOOP_V_CTRL_GAIN,   LLM_TENSOR_LOOP_FFN_CTRL_GAIN   };
    const llm_tensor forget[LOOP_CTRL_COUNT] = { LLM_TENSOR_LOOP_Q_CTRL_FORGET, LLM_TENSOR_LOOP_K_CTRL_FORGET, LLM_TENSOR_LOOP_V_CTRL_FORGET, LLM_TENSOR_LOOP_FFN_CTRL_FORGET };

    loop_layers.resize(core_end - core_start);
    for (uint32_t il = core_start; il < core_end; ++il) {
        auto & l = loop_layers[il - core_start];
        // the q, k, v and ffn message queries
        l.msg_query = create_tensor(tn(LLM_TENSOR_LOOP_MSG_QUERY, "weight", il), {n_embd, LOOP_CTRL_COUNT}, 0);
        for (int c = 0; c < LOOP_CTRL_COUNT; ++c) {
            l.ctrl_down[c]   = create_tensor(tn(down[c],   "weight", il), {2*n_embd, rank}, 0);
            l.ctrl_gain[c]   = create_tensor(tn(gain[c],   "weight", il), {rank, n_embd}, 0);
            l.ctrl_forget[c] = create_tensor(tn(forget[c], "weight", il), {rank, n_embd}, 0);
        }
    }
}

ggml_tensor * llama_model_inkling2_loop::msg_query_for(ggml_context * ctx, int ip) const {
    const auto & l = loop_layers[ip - core_start];
    if (!legacy) {
        return l.msg_query;
    }
    // the converter of the stored layout builds layer core_start + i's [q, k, v, ffn] queries from these rows
    const int i = ip - core_start;
    auto row = [&](ggml_tensor * t, int r) {
        ggml_tensor * v = ggml_view_2d(ctx, t, t->ne[0], 1, t->nb[1], (size_t) r*t->nb[1]);
        return v->type == GGML_TYPE_F32 ? v : ggml_cast(ctx, v, GGML_TYPE_F32);
    };
    ggml_tensor * q = ggml_concat(ctx, row(legacy_res_query, 2*i), row(legacy_kv_res_query, 2*i), 1);
    q = ggml_concat(ctx, q, row(legacy_kv_res_query, 2*i + 1), 1);
    return ggml_concat(ctx, q, row(legacy_res_query, 2*i + 1), 1);
}

void llama_model_inkling2_loop::post_arch_tensors(llama_model_loader &) {
    // share the physical weights, each cache slot keeps its own KV and conv state
    for (int il = n_phys; il < (int) hparams.n_layer(); ++il) {
        layers[il] = layers[layer_phys(il)];
    }
}

std::unique_ptr<llm_graph_context> llama_model_inkling2_loop::build_arch_graph(const llm_graph_params & params) const {
    return std::make_unique<graph>(*this, params);
}

llama_model_inkling2_loop::graph::graph(const llama_model & model, const llm_graph_params & params) : llama_model_inkling2::graph(model, params, no_build{}) {
    const auto & m = static_cast<const llama_model_inkling2_loop &>(model);
    const int start = m.core_start;
    const int end   = m.core_end;

    auto * cur = build_inputs();
    std::vector<ggml_tensor *> blocks;

    // DSpark target features are indexed by layer visit, not by cache slot
    int visit = 0;

    for (int il = 0; il < start; ++il) {
        res->t_layer_inp[visit++] = cur;
        cur = build_layer(il, il, cur, blocks);
    }

    // every pass starts from the prelude output
    auto * prelude = cur;
    const auto prelude_blocks = blocks;
    for (uint32_t pass = 0; pass < m.n_passes; ++pass) {
        // the bank of the previous pass: its blocks after the first core block, and its output
        std::vector<ggml_tensor *> bank;
        ggml_tensor * bank_out = nullptr;
        if (pass > 0) {
            bank.assign(blocks.begin() + prelude_blocks.size() + 1, blocks.end());
            bank_out = cur;
            cur = prelude;
            blocks = prelude_blocks;
        }
        for (int ip = start; ip < end; ++ip) {
            const int il = pass == 0 ? ip : m.n_phys + (pass - 1)*(end - start) + (ip - start);
            res->t_layer_inp[visit++] = cur;
            if (pass == 0) {
                cur = build_layer(il, ip, cur, blocks);
                continue;
            }
            const auto & loop = m.loop_layers[ip - start];
            cur = build_layer(il, ip, cur, blocks, mix(bank, bank_out, m.msg_query_for(ctx0, ip)), &loop);
        }
    }

    for (int il = end; il < m.n_phys; ++il) {
        res->t_layer_inp[visit++] = cur;
        cur = build_layer(il, il, cur, blocks);
    }
    GGML_ASSERT(visit == n_layer);
    build_output(cur, blocks);
}
