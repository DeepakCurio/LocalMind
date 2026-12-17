// llama_jni.cpp — the only place in LocalMind that talks to llama.cpp.
//
// Design notes
//  * One Engine per loaded model. Kotlin holds the handle as a jlong.
//  * Token generation is synchronous: Kotlin calls completion() on an IO
//    thread and receives pieces through a listener callback. No native
//    thread ever outlives the call, so there is nothing to leak on stop.
//  * Prompt prefill is chunked by n_batch, so a 4K prompt works with a 512
//    batch. llama_batch_get_one() is not used because it does not let us set
//    explicit positions, which breaks multi-chunk prefill.
//  * llama.cpp renames C entry points often. CMake probes for each name and
//    the #if blocks below pick the right one. See CMakeLists.txt.

#include <jni.h>
#include <android/log.h>
#include <pthread.h>
#include <sched.h>
#include <sys/resource.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "LocalMindEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

using Clock = std::chrono::steady_clock;

struct Engine {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    int n_ctx = 0;
    int n_batch = 512;
    std::string description;

    std::mutex run_mutex;
    std::atomic<bool> stop_flag{false};

    // Filled in after every completion so Kotlin can show live stats.
    double tok_per_sec = 0.0;
    double ttft_ms = 0.0;
    int tokens_out = 0;
    int prompt_tokens = 0;
};

void log_callback(ggml_log_level level, const char *text, void * /*user*/) {
    if (text == nullptr) return;
    if (level == GGML_LOG_LEVEL_ERROR) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "%s", text);
    } else if (level == GGML_LOG_LEVEL_WARN) {
        __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "%s", text);
    }
}

inline Engine *as_engine(jlong handle) {
    return reinterpret_cast<Engine *>(handle);
}

// ---------------------------------------------------------------------------
// UTF-8 handling
//
// A token piece can end in the middle of a multi-byte codepoint (a Devanagari
// or emoji character split across two tokens). Handing that to NewStringUTF
// corrupts the text, so incomplete trailing bytes are held back until the rest
// of the codepoint arrives.
// ---------------------------------------------------------------------------

size_t utf8_complete_length(const std::string &s) {
    if (s.empty()) return 0;
    size_t i = s.size();
    size_t back = 0;
    while (i > 0 && back < 4) {
        unsigned char c = static_cast<unsigned char>(s[i - 1]);
        if ((c & 0xC0) == 0x80) {  // continuation byte, keep walking back
            --i;
            ++back;
            continue;
        }
        size_t need = (c < 0x80) ? 1 : ((c & 0xE0) == 0xC0) ? 2 : ((c & 0xF0) == 0xE0) ? 3 : 4;
        size_t have = s.size() - (i - 1);
        return (have >= need) ? s.size() : (i - 1);
    }
    return s.size();
}

jstring utf8_to_jstring(JNIEnv *env, const std::string &s) {
    std::u16string out;
    out.reserve(s.size());
    size_t i = 0;
    while (i < s.size()) {
        unsigned char c = static_cast<unsigned char>(s[i]);
        uint32_t cp;
        int len;
        if (c < 0x80) { cp = c; len = 1; }
        else if ((c & 0xE0) == 0xC0) { cp = c & 0x1F; len = 2; }
        else if ((c & 0xF0) == 0xE0) { cp = c & 0x0F; len = 3; }
        else if ((c & 0xF8) == 0xF0) { cp = c & 0x07; len = 4; }
        else { ++i; continue; }  // stray continuation byte: drop it

        if (i + static_cast<size_t>(len) > s.size()) break;
        bool ok = true;
        for (int k = 1; k < len; ++k) {
            unsigned char cc = static_cast<unsigned char>(s[i + k]);
            if ((cc & 0xC0) != 0x80) { ok = false; break; }
            cp = (cp << 6) | (cc & 0x3F);
        }
        if (!ok) { ++i; continue; }
        i += len;

        if (cp > 0xFFFF) {
            cp -= 0x10000;
            out.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        } else {
            out.push_back(static_cast<char16_t>(cp));
        }
    }
    return env->NewString(reinterpret_cast<const jchar *>(out.data()), static_cast<jsize>(out.size()));
}

std::string token_piece(const llama_vocab *vocab, llama_token id) {
    char buf[256];
    int n = llama_token_to_piece(vocab, id, buf, sizeof(buf), 0, true);
    if (n >= 0) return std::string(buf, static_cast<size_t>(n));
    std::string big(static_cast<size_t>(-n), '\0');
    n = llama_token_to_piece(vocab, id, big.data(), static_cast<int>(big.size()), 0, true);
    if (n < 0) return {};
    big.resize(static_cast<size_t>(n));
    return big;
}

void pin_to_cores(jlong mask) {
    if (mask == 0) return;
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < 64; ++i) {
        if ((mask >> i) & 1LL) CPU_SET(i, &set);
    }
    if (CPU_COUNT(&set) == 0) return;
    // Worker threads are created lazily by llama_init_from_model on this same
    // thread, so they inherit this mask. That is the whole point: llama.cpp's
    // auto thread count otherwise includes the little cores and drags the pool.
    int rc = pthread_setaffinity_np(pthread_self(), sizeof(set), &set);
    if (rc != 0) LOGW("could not pin thread to mask %lld (rc=%d)", static_cast<long long>(mask), rc);
}

void clear_kv(llama_context *ctx) {
#if defined(LM_HAVE_MEMORY_CLEAR)
    llama_memory_clear(llama_get_memory(ctx), true);
#elif defined(LM_HAVE_KV_SELF_CLEAR)
    llama_kv_self_clear(ctx);
#else
    llama_kv_cache_clear(ctx);
#endif
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_dev_localmind_inference_NativeLlama_backendInit(JNIEnv *, jclass) {
    static std::once_flag once;
    std::call_once(once, [] {
        llama_log_set(log_callback, nullptr);
        llama_backend_init();
        LOGI("llama.cpp backend initialised");
    });
}

JNIEXPORT jstring JNICALL
Java_dev_localmind_inference_NativeLlama_systemInfo(JNIEnv *env, jclass) {
    return env->NewStringUTF(llama_print_system_info());
}

JNIEXPORT jlong JNICALL
Java_dev_localmind_inference_NativeLlama_loadModel(JNIEnv *env, jclass, jstring jpath, jint n_ctx,
                                                   jint n_threads, jint gpu_layers,
                                                   jboolean use_mmap, jboolean use_mlock,
                                                   jlong core_mask) {
    if (jpath == nullptr) return 0;
    const char *path = env->GetStringUTFChars(jpath, nullptr);

    pin_to_cores(core_mask);

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = gpu_layers;
    mparams.use_mmap = use_mmap == JNI_TRUE;
    mparams.use_mlock = use_mlock == JNI_TRUE;

#if defined(LM_HAVE_MODEL_LOAD_FROM_FILE)
    llama_model *model = llama_model_load_from_file(path, mparams);
#else
    llama_model *model = llama_load_model_from_file(path, mparams);
#endif
    env->ReleaseStringUTFChars(jpath, path);

    if (model == nullptr) {
        LOGE("model load failed: %s", path);
        return 0;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(n_ctx);
    cparams.n_batch = 512;
    cparams.n_ubatch = 128;
    cparams.n_threads = n_threads;
    cparams.n_threads_batch = n_threads;
    cparams.type_k = GGML_TYPE_Q8_0;  // KV cache at Q8_0: 4x smaller than F16
    cparams.type_v = GGML_TYPE_Q8_0;
    cparams.no_perf = true;

#if defined(LM_HAVE_INIT_FROM_MODEL)
    llama_context *ctx = llama_init_from_model(model, cparams);
#else
    llama_context *ctx = llama_new_context_with_model(model, cparams);
#endif

    if (ctx == nullptr) {
        LOGE("context creation failed (n_ctx=%d)", n_ctx);
        llama_model_free(model);
        return 0;
    }

    auto *engine = new Engine();
    engine->model = model;
    engine->ctx = ctx;
    engine->vocab = llama_model_get_vocab(model);
    engine->n_ctx = n_ctx;
    engine->n_batch = static_cast<int>(cparams.n_batch);

    char model_desc[256] = {0};
    llama_model_desc(model, model_desc, sizeof(model_desc));
    char desc[512];
    snprintf(desc, sizeof(desc), "%s | ctx %d | threads %d | gpu layers %d | %s",
             model_desc, n_ctx, n_threads, gpu_layers,
             use_mmap == JNI_TRUE ? "mmap" : "no-mmap");
    engine->description = desc;

    LOGI("loaded %s", engine->description.c_str());
    return reinterpret_cast<jlong>(engine);
}

JNIEXPORT void JNICALL
Java_dev_localmind_inference_NativeLlama_freeModel(JNIEnv *, jclass, jlong handle) {
    Engine *engine = as_engine(handle);
    if (engine == nullptr) return;
    engine->stop_flag = true;
    {
        std::lock_guard<std::mutex> guard(engine->run_mutex);
        if (engine->ctx) llama_free(engine->ctx);
        if (engine->model) llama_model_free(engine->model);
        engine->ctx = nullptr;
        engine->model = nullptr;
    }
    delete engine;
    LOGI("engine freed");
}

JNIEXPORT jstring JNICALL
Java_dev_localmind_inference_NativeLlama_describe(JNIEnv *env, jclass, jlong handle) {
    Engine *engine = as_engine(handle);
    if (engine == nullptr) return env->NewStringUTF("");
    return env->NewStringUTF(engine->description.c_str());
}

JNIEXPORT jstring JNICALL
Java_dev_localmind_inference_NativeLlama_applyTemplate(JNIEnv *env, jclass, jlong handle,
                                                       jobjectArray roles,
                                                       jobjectArray contents,
                                                       jboolean add_assistant) {
    Engine *engine = as_engine(handle);
    if (engine == nullptr || roles == nullptr || contents == nullptr) return env->NewStringUTF("");

    jsize n = env->GetArrayLength(roles);
    std::vector<llama_chat_message> messages(static_cast<size_t>(n));
    std::vector<std::string> owned_roles(static_cast<size_t>(n));
    std::vector<std::string> owned_contents(static_cast<size_t>(n));

    for (jsize i = 0; i < n; ++i) {
        auto role = static_cast<jstring>(env->GetObjectArrayElement(roles, i));
        auto content = static_cast<jstring>(env->GetObjectArrayElement(contents, i));
        const char *r = role ? env->GetStringUTFChars(role, nullptr) : "";
        const char *c = content ? env->GetStringUTFChars(content, nullptr) : "";
        owned_roles[i] = r;
        owned_contents[i] = c;
        if (role) env->ReleaseStringUTFChars(role, r);
        if (content) env->ReleaseStringUTFChars(content, c);
        if (role) env->DeleteLocalRef(role);
        if (content) env->DeleteLocalRef(content);
        messages[i].role = owned_roles[i].c_str();
        messages[i].content = owned_contents[i].c_str();
    }

    const char *tmpl = llama_model_chat_template(engine->model, nullptr);
    std::vector<char> buf(8192);
    int32_t needed = llama_chat_apply_template(tmpl, messages.data(), messages.size(),
                                               add_assistant == JNI_TRUE, buf.data(),
                                               static_cast<int32_t>(buf.size()));
    if (needed > static_cast<int32_t>(buf.size())) {
        buf.resize(static_cast<size_t>(needed) + 1);
        needed = llama_chat_apply_template(tmpl, messages.data(), messages.size(),
                                           add_assistant == JNI_TRUE, buf.data(),
                                           static_cast<int32_t>(buf.size()));
    }
    if (needed < 0) {
        LOGW("chat template could not be applied (%d); falling back to plain roles", needed);
        std::string fallback;
        for (jsize i = 0; i < n; ++i) {
            fallback += owned_roles[i] + ": " + owned_contents[i] + "\n";
        }
        fallback += "assistant: ";
        return env->NewStringUTF(fallback.c_str());
    }
    return env->NewStringUTF(std::string(buf.data(), static_cast<size_t>(needed)).c_str());
}

JNIEXPORT jint JNICALL
Java_dev_localmind_inference_NativeLlama_countTokens(JNIEnv *env, jclass, jlong handle,
                                                     jstring jtext) {
    Engine *engine = as_engine(handle);
    if (engine == nullptr || jtext == nullptr) return 0;
    const char *text = env->GetStringUTFChars(jtext, nullptr);
    std::vector<llama_token> tokens(text ? strlen(text) + 8 : 8);
    int n = llama_tokenize(engine->vocab, text, static_cast<int32_t>(strlen(text)), tokens.data(),
                           static_cast<int32_t>(tokens.size()), true, true);
    env->ReleaseStringUTFChars(jtext, text);
    if (n < 0) n = -n;  // llama_tokenize returns -required when the buffer is short
    return n;
}

JNIEXPORT jboolean JNICALL
Java_dev_localmind_inference_NativeLlama_completion(JNIEnv *env, jclass, jlong handle,
                                                    jstring jprompt, jint max_tokens, jfloat temp,
                                                    jfloat top_p, jint top_k, jfloat min_p,
                                                    jfloat repeat_penalty, jint seed,
                                                    jobject listener) {
    Engine *engine = as_engine(handle);
    if (engine == nullptr || jprompt == nullptr) return JNI_FALSE;

    std::lock_guard<std::mutex> guard(engine->run_mutex);  // one generation at a time
    engine->stop_flag = false;
    engine->tokens_out = 0;
    engine->tok_per_sec = 0.0;
    engine->ttft_ms = 0.0;

    const char *prompt = env->GetStringUTFChars(jprompt, nullptr);
    const int32_t prompt_len = static_cast<int32_t>(strlen(prompt));
    std::vector<llama_token> tokens(static_cast<size_t>(prompt_len) + 32);
    int n_tokens = llama_tokenize(engine->vocab, prompt, prompt_len, tokens.data(),
                                  static_cast<int32_t>(tokens.size()), true, true);
    if (n_tokens < 0) {
        // Negative result means "buffer too small, you need -n_tokens entries".
        tokens.resize(static_cast<size_t>(-n_tokens) + 1);
        n_tokens = llama_tokenize(engine->vocab, prompt, prompt_len, tokens.data(),
                                  static_cast<int32_t>(tokens.size()), true, true);
    }
    env->ReleaseStringUTFChars(jprompt, prompt);
    if (n_tokens <= 0) {
        LOGE("prompt tokenisation failed");
        return JNI_FALSE;
    }
    tokens.resize(static_cast<size_t>(n_tokens));

    // Keep the tail if the prompt does not fit: the tail holds the newest turn.
    const int budget = engine->n_ctx - max_tokens - 8;
    if (budget > 0 && n_tokens > budget) {
        LOGW("prompt %d tokens > budget %d, dropping the oldest %d", n_tokens, budget,
             n_tokens - budget);
        tokens.erase(tokens.begin(), tokens.begin() + (n_tokens - budget));
        n_tokens = budget;
    }
    engine->prompt_tokens = n_tokens;

    clear_kv(engine->ctx);

    // --- prefill, chunked by n_batch -------------------------------------
    auto prefill_start = Clock::now();
    {
        llama_batch batch = llama_batch_init(engine->n_batch, 0, 1);
        int pos = 0;
        while (pos < n_tokens) {
            const int chunk = std::min(engine->n_batch, n_tokens - pos);
            batch.n_tokens = 0;
            for (int i = 0; i < chunk; ++i) {
                const int index = pos + i;
                batch.token[batch.n_tokens] = tokens[index];
                batch.pos[batch.n_tokens] = index;
                batch.n_seq_id[batch.n_tokens] = 1;
                batch.seq_id[batch.n_tokens][0] = 0;
                batch.logits[batch.n_tokens] = (index == n_tokens - 1) ? 1 : 0;
                ++batch.n_tokens;
            }
            if (llama_decode(engine->ctx, batch) != 0) {
                LOGE("prefill decode failed at token %d", pos);
                llama_batch_free(batch);
                return JNI_FALSE;
            }
            pos += chunk;
            if (engine->stop_flag) {
                llama_batch_free(batch);
                return JNI_TRUE;
            }
        }
        llama_batch_free(batch);
    }
    const double prefill_ms =
        std::chrono::duration<double, std::milli>(Clock::now() - prefill_start).count();
    LOGI("prefill %d tokens in %.0f ms", n_tokens, prefill_ms);

    // --- sampler chain ----------------------------------------------------
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler *sampler = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(sampler, llama_sampler_init_penalties(64, repeat_penalty, 0.0f, 0.0f));
    if (top_k > 0) llama_sampler_chain_add(sampler, llama_sampler_init_top_k(top_k));
    if (top_p < 1.0f) llama_sampler_chain_add(sampler, llama_sampler_init_top_p(top_p, 1));
    if (min_p > 0.0f) llama_sampler_chain_add(sampler, llama_sampler_init_min_p(min_p, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temp > 0.0f ? temp : 0.01f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(static_cast<uint32_t>(seed)));

    // --- listener wiring --------------------------------------------------
    jclass listener_class = listener ? env->GetObjectClass(listener) : nullptr;
    jmethodID on_token = listener_class
                             ? env->GetMethodID(listener_class, "onToken", "(Ljava/lang/String;)Z")
                             : nullptr;
    if (listener_class) env->DeleteLocalRef(listener_class);

    // --- generate ---------------------------------------------------------
    llama_batch single = llama_batch_init(1, 0, 1);
    std::string pending;  // holds a split multi-byte codepoint
    auto gen_start = Clock::now();
    double first_token_ms = -1.0;
    bool user_stopped = false;

    for (int i = 0; i < max_tokens; ++i) {
        if (engine->stop_flag) {
            user_stopped = true;
            break;
        }

        const llama_token id = llama_sampler_sample(sampler, engine->ctx, -1);
        if (llama_vocab_is_eog(engine->vocab, id)) break;

        pending += token_piece(engine->vocab, id);
        const size_t complete = utf8_complete_length(pending);
        if (complete > 0 && on_token != nullptr) {
            jstring piece = utf8_to_jstring(env, pending.substr(0, complete));
            jboolean keep_going = env->CallBooleanMethod(listener, on_token, piece);
            env->DeleteLocalRef(piece);
            if (env->ExceptionCheck()) {
                env->ExceptionDescribe();
                env->ExceptionClear();
                break;
            }
            if (keep_going == JNI_FALSE) {
                user_stopped = true;
                break;
            }
        }
        pending.erase(0, complete);

        if (first_token_ms < 0) {
            first_token_ms = std::chrono::duration<double, std::milli>(Clock::now() - gen_start)
                                 .count();
        }
        ++engine->tokens_out;

        single.n_tokens = 0;
        single.token[0] = id;
        single.pos[0] = n_tokens + i;
        single.n_seq_id[0] = 1;
        single.seq_id[0][0] = 0;
        single.logits[0] = 1;
        single.n_tokens = 1;

        if (llama_decode(engine->ctx, single) != 0) {
            LOGE("generation decode failed at step %d", i);
            break;
        }
    }

    // Flush whatever is left of a dangling codepoint so nothing is lost.
    if (!pending.empty() && on_token != nullptr) {
        jstring piece = utf8_to_jstring(env, pending);
        env->CallBooleanMethod(listener, on_token, piece);
        env->DeleteLocalRef(piece);
        if (env->ExceptionCheck()) env->ExceptionClear();
    }

    const double gen_ms = std::chrono::duration<double, std::milli>(Clock::now() - gen_start).count();
    engine->ttft_ms = first_token_ms < 0 ? 0.0 : prefill_ms + first_token_ms;
    if (engine->tokens_out > 1 && gen_ms > 0) {
        engine->tok_per_sec = (engine->tokens_out - 1) * 1000.0 / gen_ms;
    }

    llama_batch_free(single);
    llama_sampler_free(sampler);

    LOGI("generated %d tokens, %.1f tok/s, ttft %.0f ms%s", engine->tokens_out,
         engine->tok_per_sec, engine->ttft_ms, user_stopped ? " (stopped)" : "");
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_dev_localmind_inference_NativeLlama_stop(JNIEnv *, jclass, jlong handle) {
    Engine *engine = as_engine(handle);
    if (engine != nullptr) engine->stop_flag = true;
}

JNIEXPORT jdoubleArray JNICALL
Java_dev_localmind_inference_NativeLlama_lastStats(JNIEnv *env, jclass, jlong handle) {
    Engine *engine = as_engine(handle);
    jdouble values[4] = {0, 0, 0, 0};
    if (engine != nullptr) {
        values[0] = engine->tok_per_sec;
        values[1] = engine->ttft_ms;
        values[2] = engine->tokens_out;
        values[3] = engine->prompt_tokens;
    }
    jdoubleArray out = env->NewDoubleArray(4);
    env->SetDoubleArrayRegion(out, 0, 4, values);
    return out;
}

JNIEXPORT jlong JNICALL
Java_dev_localmind_inference_NativeLlama_peakRssKb(JNIEnv *, jclass) {
    struct rusage usage{};
    if (getrusage(RUSAGE_SELF, &usage) != 0) return 0;
    return static_cast<jlong>(usage.ru_maxrss);  // KiB on Linux
}

}  // extern "C"
