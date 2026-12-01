// JNI shim for com.mtolba.printerhubpro.brain.local.LlamaJni.
// Strings cross the boundary as UTF-8 byte arrays (JNI modified UTF-8 is not valid UTF-8 for emoji).
#include <jni.h>

#include <mutex>
#include <string>

#include "llama.h"
#include "tolba_llm_core.h"

namespace {

std::mutex g_err_mu;
std::string g_last_error;

void set_error(const std::string &e) {
    std::lock_guard<std::mutex> l(g_err_mu);
    g_last_error = e;
}

std::string to_string(JNIEnv *env, jbyteArray a) {
    if (!a) return {};
    jsize n = env->GetArrayLength(a);
    std::string s(static_cast<size_t>(n), '\0');
    if (n > 0) env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

}  // namespace

extern "C" {

// metrics[0] = load ms
JNIEXPORT jlong JNICALL
Java_com_mtolba_printerhubpro_brain_local_LlamaJni_nativeLoad(
        JNIEnv *env, jobject, jbyteArray path, jbyteArray backend_dir, jint n_ctx, jint n_threads,
        jlongArray metrics) {
    auto *e = new tolba::Engine();
    tolba::LoadParams lp;
    lp.path = to_string(env, path);
    lp.n_ctx = n_ctx;
    lp.n_threads = n_threads;
    std::string err;
    int64_t load_ms = 0;
    bool ok = false;
    try {
        ok = e->load(lp, to_string(env, backend_dir), err, load_ms);
    } catch (const std::exception &ex) {
        err = ex.what();
    } catch (...) {
        err = "unknown native exception";
    }
    if (!ok) {
        set_error(err);
        delete e;
        return 0;
    }
    if (metrics && env->GetArrayLength(metrics) >= 1) {
        jlong v = load_ms;
        env->SetLongArrayRegion(metrics, 0, 1, &v);
    }
    return reinterpret_cast<jlong>(e);
}

// metrics: [0]=promptTokens [1]=newTokens [2]=prefillMs [3]=decodeMs [4]=stopCode
JNIEXPORT jbyteArray JNICALL
Java_com_mtolba_printerhubpro_brain_local_LlamaJni_nativeGenerate(
        JNIEnv *env, jobject, jlong handle, jbyteArray prompt, jbyteArray grammar, jint max_new,
        jlong budget_ms, jlongArray metrics) {
    auto *e = reinterpret_cast<tolba::Engine *>(handle);
    jlong m[5] = {0, 0, 0, 0, tolba::STOP_ERROR};
    jbyteArray out = nullptr;
    if (e) {
        try {
            tolba::GenParams gp;
            gp.prompt = to_string(env, prompt);
            gp.grammar = to_string(env, grammar);
            gp.max_new_tokens = max_new;
            gp.budget_ms = budget_ms;
            tolba::GenResult r = e->generate(gp);
            m[0] = r.n_prompt; m[1] = r.n_new; m[2] = r.prefill_ms; m[3] = r.decode_ms; m[4] = r.stop;
            if (!r.error.empty()) set_error(r.error);
            if (r.stop != tolba::STOP_ERROR && r.stop != tolba::STOP_CONTEXT_FULL) {
                out = env->NewByteArray(static_cast<jsize>(r.text.size()));
                if (out && !r.text.empty())
                    env->SetByteArrayRegion(out, 0, static_cast<jsize>(r.text.size()),
                                            reinterpret_cast<const jbyte *>(r.text.data()));
            }
        } catch (const std::exception &ex) {
            set_error(ex.what());
        } catch (...) {
            set_error("unknown native exception");
        }
    } else {
        set_error("null handle");
    }
    if (metrics && env->GetArrayLength(metrics) >= 5) env->SetLongArrayRegion(metrics, 0, 5, m);
    return out;
}

JNIEXPORT void JNICALL
Java_com_mtolba_printerhubpro_brain_local_LlamaJni_nativeCancel(JNIEnv *, jobject, jlong handle) {
    if (auto *e = reinterpret_cast<tolba::Engine *>(handle)) e->cancel();
}

JNIEXPORT void JNICALL
Java_com_mtolba_printerhubpro_brain_local_LlamaJni_nativeFree(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<tolba::Engine *>(handle);
}

JNIEXPORT jstring JNICALL
Java_com_mtolba_printerhubpro_brain_local_LlamaJni_nativeLastError(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> l(g_err_mu);
    return env->NewStringUTF(g_last_error.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_mtolba_printerhubpro_brain_local_LlamaJni_nativeSystemInfo(JNIEnv *env, jobject) {
    return env->NewStringUTF(llama_print_system_info());
}

}  // extern "C"
