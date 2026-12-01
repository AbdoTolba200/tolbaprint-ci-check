// Device benchmark CLI (adb shell). Not part of the APK. Built only with -DTOLBA_BUILD_CLI=ON.
// Usage: tolba_llm_cli MODEL.gguf BACKEND_DIR PROMPTS.txt RUNS [THREADS] [BUDGET_MS]
// PROMPTS.txt: one fully formatted prompt per line (use \n escapes for newlines).
// Prints one JSON object per run and a summary line. Peak RAM = VmHWM from /proc/self/status.
#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <string>
#include <vector>

#include "tolba_llm_core.h"

static long read_kb(const char *key) {
    std::ifstream f("/proc/self/status");
    std::string line;
    size_t kl = std::char_traits<char>::length(key);
    while (std::getline(f, line))
        if (line.compare(0, kl, key) == 0) return std::strtol(line.c_str() + kl, nullptr, 10);
    return -1;
}

static std::string unescape(const std::string &s) {
    std::string o;
    for (size_t i = 0; i < s.size(); ++i) {
        if (s[i] == '\\' && i + 1 < s.size() && s[i + 1] == 'n') { o += '\n'; ++i; }
        else o += s[i];
    }
    return o;
}

static const char *kGrammar =
    "root ::= \"{\" ws \"\\\"kind\\\"\" ws \":\" ws kind ws \"}\"\n"
    "kind ::= \"\\\"invoice\\\"\" | \"\\\"photo\\\"\" | \"\\\"id_card\\\"\" | \"\\\"form\\\"\" | \"\\\"other\\\"\"\n"
    "ws ::= [ \\t\\n]*\n";

int main(int argc, char **argv) {
    if (argc < 5) { std::fprintf(stderr, "usage: %s MODEL BACKEND_DIR PROMPTS RUNS [THREADS]\n", argv[0]); return 2; }
    tolba::Engine eng;
    tolba::LoadParams lp;
    lp.path = argv[1];
    lp.n_threads = argc > 5 ? std::atoi(argv[5]) : 4;
    std::string err;
    int64_t load_ms = 0;
    if (!eng.load(lp, argv[2], err, load_ms)) { std::fprintf(stderr, "{\"error\":\"%s\"}\n", err.c_str()); return 1; }
    std::printf("{\"event\":\"loaded\",\"load_ms\":%lld,\"rss_kb\":%ld,\"hwm_kb\":%ld,\"threads\":%d}\n",
                (long long)load_ms, read_kb("VmRSS:"), read_kb("VmHWM:"), lp.n_threads);
    std::ifstream pf(argv[3]);
    std::vector<std::string> prompts;
    for (std::string l; std::getline(pf, l);) if (!l.empty()) prompts.push_back(unescape(l));
    int runs = std::atoi(argv[4]);
    std::vector<double> prefill_tps, decode_tps, total_ms;
    for (int r = 0; r < runs; ++r)
        for (size_t i = 0; i < prompts.size(); ++i) {
            tolba::GenParams gp;
            gp.prompt = prompts[i];
            gp.grammar = kGrammar;
            gp.max_new_tokens = 32;
            gp.budget_ms = argc > 6 ? std::atoll(argv[6]) : 8000;
            auto g = eng.generate(gp);
            double ptps = g.prefill_ms > 0 ? g.n_prompt * 1000.0 / g.prefill_ms : 0;
            double dtps = g.decode_ms > 0 ? g.n_new * 1000.0 / g.decode_ms : 0;
            prefill_tps.push_back(ptps); decode_tps.push_back(dtps);
            total_ms.push_back((double)(g.prefill_ms + g.decode_ms));
            if (std::getenv("TOLBA_PRINT_TEXT")) std::printf("{\"event\":\"text\",\"text\":\"%s\"}\n", g.text.c_str());
            std::printf("{\"event\":\"run\",\"run\":%d,\"prompt\":%zu,\"n_prompt\":%d,\"n_new\":%d,\"prefill_ms\":%lld,"
                        "\"decode_ms\":%lld,\"prefill_tps\":%.1f,\"decode_tps\":%.1f,\"stop\":%d,\"hwm_kb\":%ld}\n",
                        r, i, g.n_prompt, g.n_new, (long long)g.prefill_ms, (long long)g.decode_ms, ptps, dtps,
                        (int)g.stop, read_kb("VmHWM:"));
        }
    std::sort(total_ms.begin(), total_ms.end());
    double p95 = total_ms.empty() ? 0 : total_ms[std::min(total_ms.size() - 1, (size_t)(total_ms.size() * 0.95))];
    auto mean = [](const std::vector<double> &v) { double s = 0; for (double x : v) s += x; return v.empty() ? 0 : s / v.size(); };
    std::printf("{\"event\":\"summary\",\"load_ms\":%lld,\"prefill_tps_mean\":%.1f,\"decode_tps_mean\":%.1f,"
                "\"total_ms_p95\":%.0f,\"peak_hwm_kb\":%ld}\n",
                (long long)load_ms, mean(prefill_tps), mean(decode_tps), p95, read_kb("VmHWM:"));
    return 0;
}
