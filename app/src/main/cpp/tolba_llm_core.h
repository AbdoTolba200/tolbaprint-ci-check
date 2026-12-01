// TolbaPrint on-device decision model: thin, JNI-free wrapper over llama.cpp.
// One Engine owns one loaded model and one context. Not thread-safe except
// cancel(), which may be called from any thread while generate() runs.
#pragma once

#include <atomic>
#include <cstdint>
#include <string>

#include "tolba_json_util.h"

struct llama_model;
struct llama_context;
struct llama_vocab;

namespace tolba {

struct LoadParams {
    std::string path;
    int n_ctx = 4096;      // hard cap, never larger
    int n_threads = 4;
};

struct GenParams {
    std::string prompt;                // fully formatted prompt (special tokens as text)
    std::string grammar;               // GBNF; empty = unconstrained (not used by the app)
    std::string grammar_root = "root";
    int max_new_tokens = 96;
    int64_t budget_ms = 2500;          // wall clock for prefill + decode
    bool stop_on_balanced_json = true; // stop once a top-level {...} closes
};

// Values are part of the Kotlin contract (LlamaJni.StopCode); do not renumber.
enum StopCode : int {
    STOP_EOG = 0,
    STOP_MAX_TOKENS = 1,
    STOP_DEADLINE = 2,
    STOP_CANCELLED = 3,
    STOP_CONTEXT_FULL = 4,
    STOP_ERROR = 5,
    STOP_JSON_CLOSED = 6,
};

struct GenResult {
    std::string text;
    int n_prompt = 0;
    int n_new = 0;
    int64_t prefill_ms = 0;
    int64_t decode_ms = 0;
    StopCode stop = STOP_ERROR;
    std::string error;
};

class Engine {
public:
    Engine() = default;
    ~Engine();
    Engine(const Engine &) = delete;
    Engine &operator=(const Engine &) = delete;

    // Loads backends from `backend_dir` (may be empty for static builds), then the model.
    bool load(const LoadParams &p, const std::string &backend_dir, std::string &err, int64_t &load_ms);
    GenResult generate(const GenParams &p);
    void cancel() { cancel_.store(true, std::memory_order_relaxed); }
    bool loaded() const { return model_ != nullptr && ctx_ != nullptr; }
    int n_ctx() const { return n_ctx_; }

private:
    llama_model *model_ = nullptr;
    llama_context *ctx_ = nullptr;
    const llama_vocab *vocab_ = nullptr;
    int n_ctx_ = 0;
    int n_batch_ = 512;
    std::atomic<bool> cancel_{false};
};

}  // namespace tolba
