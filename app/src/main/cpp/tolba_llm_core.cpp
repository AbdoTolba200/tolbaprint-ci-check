#include "tolba_llm_core.h"

#include <algorithm>
#include <chrono>
#include <vector>

#include "llama.h"
#include "ggml-backend.h"

namespace tolba {

namespace {

using Clock = std::chrono::steady_clock;

int64_t ms_since(Clock::time_point t0) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - t0).count();
}

struct AbortGuard {
    llama_context *ctx;
    ~AbortGuard() { llama_set_abort_callback(ctx, nullptr, nullptr); }
};

struct AbortState {
    const std::atomic<bool> *cancel;
    Clock::time_point deadline;
    bool deadline_hit = false;
};

bool abort_cb(void *data) {
    auto *s = static_cast<AbortState *>(data);
    if (s->cancel->load(std::memory_order_relaxed)) return true;
    if (Clock::now() >= s->deadline) {
        s->deadline_hit = true;
        return true;
    }
    return false;
}

// Only warnings and errors, never prompt text. llama.cpp logs no prompt content
// at WARN or ERROR; DEBUG/INFO are dropped.
void log_cb(ggml_log_level level, const char *text, void *) {
    if (level == GGML_LOG_LEVEL_ERROR || level == GGML_LOG_LEVEL_WARN) {
        (void)text;  // intentionally not forwarded: nothing from the model layer is logged
    }
}

}  // namespace

Engine::~Engine() {
    if (ctx_) llama_free(ctx_);
    if (model_) llama_model_free(model_);
}

bool Engine::load(const LoadParams &p, const std::string &backend_dir, std::string &err, int64_t &load_ms) {
    auto t0 = Clock::now();
    if (loaded()) { err = "already loaded"; return false; }
    llama_log_set(log_cb, nullptr);
    if (!backend_dir.empty()) ggml_backend_load_all_from_path(backend_dir.c_str());
    llama_backend_init();

    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    model_ = llama_model_load_from_file(p.path.c_str(), mp);
    if (!model_) { err = "model load failed"; return false; }
    vocab_ = llama_model_get_vocab(model_);

    llama_context_params cp = llama_context_default_params();
    n_ctx_ = std::min(p.n_ctx, 4096);
    cp.n_ctx = static_cast<uint32_t>(n_ctx_);
    cp.n_batch = static_cast<uint32_t>(n_batch_);
    cp.n_ubatch = static_cast<uint32_t>(n_batch_);
    cp.n_threads = p.n_threads;
    cp.n_threads_batch = p.n_threads;
    cp.no_perf = true;
    ctx_ = llama_init_from_model(model_, cp);
    if (!ctx_) {
        llama_model_free(model_);
        model_ = nullptr;
        err = "context init failed";
        return false;
    }
    load_ms = ms_since(t0);
    return true;
}

GenResult Engine::generate(const GenParams &p) {
    GenResult r;
    if (!loaded()) { r.error = "not loaded"; return r; }
    cancel_.store(false, std::memory_order_relaxed);
    auto t0 = Clock::now();

    AbortState abort_state{&cancel_, t0 + std::chrono::milliseconds(p.budget_ms)};
    llama_set_abort_callback(ctx_, abort_cb, &abort_state);
    AbortGuard abort_guard{ctx_};  // never leave a pointer to this stack frame behind
    llama_memory_clear(llama_get_memory(ctx_), true);

    // Tokenize (special tokens in the text are parsed; BOS added per model metadata).
    std::vector<llama_token> toks(p.prompt.size() + 8);
    int n = llama_tokenize(vocab_, p.prompt.c_str(), static_cast<int32_t>(p.prompt.size()),
                           toks.data(), static_cast<int32_t>(toks.size()), true, true);
    if (n < 0) {
        toks.resize(static_cast<size_t>(-n));
        n = llama_tokenize(vocab_, p.prompt.c_str(), static_cast<int32_t>(p.prompt.size()),
                           toks.data(), static_cast<int32_t>(toks.size()), true, true);
    }
    if (n <= 0) { r.error = "tokenize failed"; r.stop = STOP_ERROR; return r; }
    toks.resize(static_cast<size_t>(n));
    // Jais 3 GGUF has add_bos=false while its chat template starts with bos_token, so add it here.
    if (!llama_vocab_get_add_bos(vocab_) && llama_vocab_bos(vocab_) != LLAMA_TOKEN_NULL) {
        toks.insert(toks.begin(), llama_vocab_bos(vocab_));
        n++;
    }
    r.n_prompt = n;
    if (n + p.max_new_tokens > n_ctx_) {
        r.stop = STOP_CONTEXT_FULL;
        r.error = "prompt too long for context cap";
        return r;
    }

    llama_sampler *chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!p.grammar.empty()) {
        llama_sampler *g = llama_sampler_init_grammar(vocab_, p.grammar.c_str(), p.grammar_root.c_str());
        if (!g) {
            llama_sampler_free(chain);
            r.stop = STOP_ERROR;
            r.error = "grammar parse failed";
            return r;
        }
        llama_sampler_chain_add(chain, g);
    }
    llama_sampler_chain_add(chain, llama_sampler_init_greedy());

    // Prefill in n_batch chunks.
    for (int off = 0; off < n; off += n_batch_) {
        int cnt = std::min(n_batch_, n - off);
        llama_batch b = llama_batch_get_one(toks.data() + off, cnt);
        int rc = llama_decode(ctx_, b);
        if (rc != 0) {
            llama_sampler_free(chain);
            if (abort_state.deadline_hit) r.stop = STOP_DEADLINE;
            else if (cancel_.load()) r.stop = STOP_CANCELLED;
            else { r.stop = STOP_ERROR; r.error = "prefill decode failed"; }
            r.prefill_ms = ms_since(t0);
            return r;
        }
    }
    r.prefill_ms = ms_since(t0);

    auto t1 = Clock::now();
    char piece[256];
    r.stop = STOP_MAX_TOKENS;
    for (int i = 0; i < p.max_new_tokens; ++i) {
        llama_token tok = llama_sampler_sample(chain, ctx_, -1);
        if (llama_vocab_is_eog(vocab_, tok)) { r.stop = STOP_EOG; break; }
        int len = llama_token_to_piece(vocab_, tok, piece, sizeof(piece), 0, false);
        if (len > 0) r.text.append(piece, static_cast<size_t>(len));
        r.n_new++;
        if (p.stop_on_balanced_json && json_object_closed(r.text)) { r.stop = STOP_JSON_CLOSED; break; }
        llama_batch b = llama_batch_get_one(&tok, 1);
        int rc = llama_decode(ctx_, b);
        if (rc != 0) {
            if (abort_state.deadline_hit) r.stop = STOP_DEADLINE;
            else if (cancel_.load()) r.stop = STOP_CANCELLED;
            else { r.stop = STOP_ERROR; r.error = "decode failed"; }
            break;
        }
        if (cancel_.load(std::memory_order_relaxed)) { r.stop = STOP_CANCELLED; break; }
        if (Clock::now() >= abort_state.deadline) { r.stop = STOP_DEADLINE; break; }
    }
    r.decode_ms = ms_since(t1);
    llama_sampler_free(chain);
    return r;
}

}  // namespace tolba
