// llama_jni.cpp — the only bridge between Kotlin and llama.cpp.
//
// Pinned to llama.cpp v1.2.0 (commit 7b923e60af99239b876f33c192b736623ab573cf).
// That version replaced llama_decode/llama_batch_init with
// llama_process/llama_batch_ext_*, and dropped use_mmap/use_mlock from
// llama_model_params. Upgrading the engine means re-reading include/llama.h and
// updating this file — which is the point of pinning.
//
// Lifecycle rules enforced here (see EngineHandle.h):
//   * handles are registry ids, never raw pointers
//   * a completion holds a shared_ptr, so unload cannot free memory under it
//   * unload waits for generation to finish
//   * cancellation goes through llama.cpp's abort callback, so a long prefill
//     stops promptly instead of at the next token

#include <jni.h>
#include <android/log.h>
#include <pthread.h>
#include <sched.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "EngineHandle.h"
#include "llama.h"

#define LOG_TAG "LocalMindEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

using Clock = std::chrono::steady_clock;
using localmind::Engine;
using localmind::HandleRegistry;

void log_callback(ggml_log_level level, const char * text, void * /*user*/) {
    if (text == nullptr) return;
    if (level == GGML_LOG_LEVEL_ERROR) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "%s", text);
    } else if (level == GGML_LOG_LEVEL_WARN) {
        __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "%s", text);
    }
}

bool abort_callback(void * data) {
    if (data == nullptr) return false;
    return static_cast<std::atomic<bool> *>(data)->load();
}

std::shared_ptr<Engine> engineOf(jlong handle) { return HandleRegistry::get(handle); }

// --- UTF-8 ---------------------------------------------------------------
// A token piece can end mid-codepoint (Devanagari, emoji). Handing that to
// NewStringUTF corrupts the text, so an incomplete tail is held back until the
// rest arrives.

size_t utf8_complete_length(const std::string & s) {
    if (s.empty()) return 0;
    size_t i = s.size();
    size_t back = 0;
    while (i > 0 && back < 4) {
        unsigned char c = static_cast<unsigned char>(s[i - 1]);
        if ((c & 0xC0) == 0x80) {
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

jstring utf8_to_jstring(JNIEnv * env, const std::string & s) {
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
        else { ++i; continue; }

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

std::string token_piece(const llama_vocab * vocab, llama_token id) {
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
    // bionic does not ship pthread_setaffinity_np; pid 0 means "this thread",
    // which is what we want: the workers are created on this thread.
    int rc = sched_setaffinity(0, sizeof(set), &set);
    if (rc != 0) LOGW("could not pin to mask %lld (rc=%d)", static_cast<long long>(mask), rc);
}

/** Clears KV memory between unrelated tasks. */
void clearMemory(llama_context * ctx) {
    llama_memory_clear(llama_get_memory(ctx), true);
}

void batchAdd(llama_batch_ext * batch, const llama_token * tokens, int n, llama_pos pos0,
              bool wantLogitsLast) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < n; ++i) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (idx < 0) continue;
        llama_pos pos = pos0 + i;
        llama_batch_ext_set_pos(batch, idx, &pos);
    }
    if (wantLogitsLast && n > 0) {
        llama_batch_ext_set_output_logits(batch, n - 1, true);
    }
}

/** Marks generation finished and wakes anyone waiting in waitUntilIdle(). */
struct GenerationGuard {
    Engine & engine;
    explicit GenerationGuard(Engine & e) : engine(e) {
        engine.generating = true;
    }
    ~GenerationGuard() {
        {
            std::lock_guard<std::mutex> guard(engine.idle_mutex);
            engine.generating = false;
        }
        engine.idle.notify_all();
    }
};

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

JNIEXPORT jboolean JNICALL
Java_dev_localmind_inference_NativeLlama_shutdown(JNIEnv *, jclass) {
    // Only free global state when every engine confirmed it is idle. Calling
    // llama_backend_free() under an active decode is a use-after-free waiting
    // to happen, so a timeout is reported instead of ignored.
    if (!HandleRegistry::clearAll()) {
        LOGE("shutdown refused: an engine is still generating");
        return JNI_FALSE;
    }
    llama_backend_free();
    LOGI("backend freed");
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_dev_localmind_inference_NativeLlama_systemInfo(JNIEnv * env, jclass) {
    const char * info = llama_print_system_info();
    return env->NewStringUTF(info != nullptr ? info : "");
}

JNIEXPORT jlong JNICALL
Java_dev_localmind_inference_NativeLlama_loadModel(JNIEnv * env, jclass, jstring jpath, jint n_ctx,
                                                   jint n_threads, jint gpu_layers, jlong core_mask) {
    if (jpath == nullptr) return 0;
    if (HandleRegistry::isShuttingDown()) {
        LOGE("load refused: shutdown in progress");
        return 0;
    }

    // Copy the path into owned memory FIRST. The old code logged `path` after
    // ReleaseStringUTFChars, which reads freed memory.
    const char * raw = env->GetStringUTFChars(jpath, nullptr);
    if (raw == nullptr) return 0;
    std::string path(raw);
    env->ReleaseStringUTFChars(jpath, raw);

    pin_to_cores(core_mask);

    auto engine = std::make_shared<Engine>();
    engine->model_path = path;
    engine->n_threads = n_threads;
    engine->n_gpu_layers = gpu_layers;

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = gpu_layers;

    engine->model = llama_model_load_from_file(path.c_str(), mparams);
    if (engine->model == nullptr) {
        LOGE("model load failed: %s", path.c_str());
        return 0;
    }
    engine->vocab = llama_model_get_vocab(engine->model);
    engine->n_vocab = engine->vocab != nullptr ? llama_vocab_n_tokens(engine->vocab) : 0;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(n_ctx);
    cparams.n_batch = 512;
    cparams.n_ubatch = 128;
    cparams.n_threads = n_threads;
    cparams.n_threads_batch = n_threads;
    cparams.type_k = GGML_TYPE_Q8_0;
    cparams.type_v = GGML_TYPE_Q8_0;
    cparams.no_perf = true;
    cparams.abort_callback = abort_callback;
    cparams.abort_callback_data = &engine->stop_flag;

    engine->ctx = llama_init_from_model(engine->model, cparams);
    if (engine->ctx == nullptr) {
        LOGE("context creation failed (n_ctx=%d, threads=%d)", n_ctx, n_threads);
        return 0;
    }
    engine->n_ctx = n_ctx;
    engine->n_batch = static_cast<int>(cparams.n_batch);

    char model_desc[256] = {0};
    llama_model_desc(engine->model, model_desc, sizeof(model_desc));
    char buffer[512];
    snprintf(buffer, sizeof(buffer), "%s | ctx %d | threads %d | gpu %d | %.2f B params",
             model_desc, n_ctx, n_threads, gpu_layers,
             static_cast<double>(llama_model_n_params(engine->model)) / 1e9);
    engine->description = buffer;

    const jlong handle = HandleRegistry::add(engine);
    LOGI("loaded handle=%lld %s", static_cast<long long>(handle), buffer);
    return handle;
}

JNIEXPORT void JNICALL
Java_dev_localmind_inference_NativeLlama_unloadModel(JNIEnv *, jclass, jlong handle) {
    auto engine = HandleRegistry::take(handle);
    if (!engine) {
        LOGW("unload on unknown handle %lld", static_cast<long long>(handle));
        return;
    }
    engine->closing = true;
    engine->stop_flag = true;
    // Wait for any in-flight completion to leave before the destructor frees.
    localmind::waitUntilIdle(*engine, 5000);
    LOGI("unloaded handle=%lld", static_cast<long long>(handle));
    // shared_ptr drops here; Engine::~Engine releases ctx then model.
}

JNIEXPORT jboolean JNICALL
Java_dev_localmind_inference_NativeLlama_isLoaded(JNIEnv *, jclass, jlong handle) {
    return HandleRegistry::get(handle) != nullptr ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_dev_localmind_inference_NativeLlama_isGenerating(JNIEnv *, jclass, jlong handle) {
    auto engine = engineOf(handle);
    return (engine && engine->generating.load()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_dev_localmind_inference_NativeLlama_describe(JNIEnv * env, jclass, jlong handle) {
    auto engine = engineOf(handle);
    return env->NewStringUTF(engine ? engine->description.c_str() : "");
}

JNIEXPORT jstring JNICALL
Java_dev_localmind_inference_NativeLlama_modelInfo(JNIEnv * env, jclass, jlong handle) {
    auto engine = engineOf(handle);
    if (!engine) return env->NewStringUTF("");
    char buffer[256];
    snprintf(buffer, sizeof(buffer), "params=%llu size=%llu template=%s",
             static_cast<unsigned long long>(llama_model_n_params(engine->model)),
             static_cast<unsigned long long>(llama_model_size(engine->model)),
             llama_model_chat_template(engine->model, nullptr) != nullptr ? "yes" : "no");
    return env->NewStringUTF(buffer);
}

JNIEXPORT jstring JNICALL
Java_dev_localmind_inference_NativeLlama_applyTemplate(JNIEnv * env, jclass, jlong handle,
                                                       jobjectArray roles, jobjectArray contents,
                                                       jboolean add_assistant) {
    auto engine = engineOf(handle);
    if (!engine || roles == nullptr || contents == nullptr) return env->NewStringUTF("");

    const jsize n = env->GetArrayLength(roles);
    std::vector<llama_chat_message> messages(static_cast<size_t>(n));
    std::vector<std::string> owned_roles(static_cast<size_t>(n));
    std::vector<std::string> owned_contents(static_cast<size_t>(n));

    for (jsize i = 0; i < n; ++i) {
        auto role = static_cast<jstring>(env->GetObjectArrayElement(roles, i));
        auto content = static_cast<jstring>(env->GetObjectArrayElement(contents, i));
        const char * r = role ? env->GetStringUTFChars(role, nullptr) : nullptr;
        const char * c = content ? env->GetStringUTFChars(content, nullptr) : nullptr;
        owned_roles[i] = r ? r : "";
        owned_contents[i] = c ? c : "";
        if (role) { if (r) env->ReleaseStringUTFChars(role, r); env->DeleteLocalRef(role); }
        if (content) { if (c) env->ReleaseStringUTFChars(content, c); env->DeleteLocalRef(content); }
        messages[i].role = owned_roles[i].c_str();
        messages[i].content = owned_contents[i].c_str();
    }

    const char * tmpl = llama_model_chat_template(engine->model, nullptr);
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
        LOGW("chat template could not be applied (%d); using plain role: content", needed);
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
Java_dev_localmind_inference_NativeLlama_countTokens(JNIEnv * env, jclass, jlong handle,
                                                     jstring jtext) {
    auto engine = engineOf(handle);
    if (!engine || jtext == nullptr) return -1;
    const char * text = env->GetStringUTFChars(jtext, nullptr);
    if (text == nullptr) return -1;
    const int32_t len = static_cast<int32_t>(strlen(text));
    // A NULL buffer asks llama.cpp for the required count (returned negative).
    int32_t n = llama_tokenize(engine->vocab, text, len, nullptr, 0, true, true);
    env->ReleaseStringUTFChars(jtext, text);
    if (n == INT32_MIN) return -1;
    if (n < 0) return -n;
    return n;
}

JNIEXPORT jboolean JNICALL
Java_dev_localmind_inference_NativeLlama_completion(JNIEnv * env, jclass, jlong handle,
                                                    jstring jprompt, jint max_tokens, jfloat temp,
                                                    jfloat top_p, jint top_k, jfloat min_p,
                                                    jfloat repeat_penalty, jint seed,
                                                    jobject listener) {
    auto engine = engineOf(handle);
    if (!engine || jprompt == nullptr) return JNI_FALSE;
    if (engine->closing.load()) return JNI_FALSE;

    std::lock_guard<std::mutex> run_guard(engine->run_mutex);
    GenerationGuard generation(*engine);

    engine->stop_flag = false;
    engine->tokens_out = 0;
    engine->tok_per_sec = 0.0;
    engine->ttft_ms = 0.0;

    const char * raw = env->GetStringUTFChars(jprompt, nullptr);
    if (raw == nullptr) return JNI_FALSE;
    std::string prompt(raw);
    env->ReleaseStringUTFChars(jprompt, raw);

    const int32_t prompt_len = static_cast<int32_t>(prompt.size());
    int32_t n_prompt = llama_tokenize(engine->vocab, prompt.c_str(), prompt_len, nullptr, 0, true, true);
    if (n_prompt == INT32_MIN) {
        LOGE("prompt tokenisation overflow");
        return JNI_FALSE;
    }
    n_prompt = -n_prompt;  // negative = required count
    if (n_prompt <= 0) {
        LOGE("prompt tokenisation failed");
        return JNI_FALSE;
    }

    std::vector<llama_token> tokens(static_cast<size_t>(n_prompt) + 8);
    const int32_t written = llama_tokenize(engine->vocab, prompt.c_str(), prompt_len, tokens.data(),
                                           static_cast<int32_t>(tokens.size()), true, true);
    if (written <= 0) {
        LOGE("prompt tokenisation returned %d", written);
        return JNI_FALSE;
    }
    tokens.resize(static_cast<size_t>(written));
    n_prompt = written;

    // Keep the tail if the prompt does not fit: the newest turn is at the end.
    const int budget = engine->n_ctx - max_tokens - 8;
    if (budget > 0 && n_prompt > budget) {
        LOGW("prompt %d tokens > budget %d, dropping the oldest %d", n_prompt, budget,
             n_prompt - budget);
        tokens.erase(tokens.begin(), tokens.begin() + (n_prompt - budget));
        n_prompt = budget;
    }
    engine->prompt_tokens = n_prompt;

    clearMemory(engine->ctx);

    llama_batch_ext * batch = llama_batch_ext_init(engine->ctx);
    if (batch == nullptr) {
        LOGE("could not allocate a batch");
        return JNI_FALSE;
    }

    // --- prefill, chunked by n_batch -------------------------------------
    const auto prefill_start = Clock::now();
    for (int pos = 0; pos < n_prompt; pos += engine->n_batch) {
        if (engine->stop_flag.load()) {
            llama_batch_ext_free(batch);
            return JNI_TRUE;
        }
        const int chunk = std::min(engine->n_batch, n_prompt - pos);
        batchAdd(batch, tokens.data() + pos, chunk, pos, /*wantLogitsLast=*/pos + chunk == n_prompt);
        const int rc = llama_process(engine->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (rc != 0) {
            llama_batch_ext_free(batch);
            if (rc == 2) return JNI_TRUE;  // aborted by our callback
            LOGE("prefill failed at token %d (code %d)", pos, rc);
            return JNI_FALSE;
        }
    }
    const double prefill_ms =
        std::chrono::duration<double, std::milli>(Clock::now() - prefill_start).count();
    LOGI("prefill %d tokens in %.0f ms", n_prompt, prefill_ms);

    // --- sampler chain ----------------------------------------------------
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    sparams.no_perf = true;
    llama_sampler * sampler = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(
        sampler, llama_sampler_init_penalties(engine->n_vocab, 64, repeat_penalty, 0.0f, 0.0f));
    if (top_k > 0) llama_sampler_chain_add(sampler, llama_sampler_init_top_k(top_k));
    if (top_p < 1.0f) llama_sampler_chain_add(sampler, llama_sampler_init_top_p(top_p, 1));
    if (min_p > 0.0f) llama_sampler_chain_add(sampler, llama_sampler_init_min_p(min_p, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temp > 0.0f ? temp : 0.01f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(static_cast<uint32_t>(seed)));

    // --- listener ---------------------------------------------------------
    jclass listener_class = listener ? env->GetObjectClass(listener) : nullptr;
    jmethodID on_token = listener_class
                             ? env->GetMethodID(listener_class, "onToken", "(Ljava/lang/String;)Z")
                             : nullptr;
    if (listener_class) env->DeleteLocalRef(listener_class);

    // --- generate ---------------------------------------------------------
    std::string pending;
    const auto gen_start = Clock::now();
    double first_token_ms = -1.0;
    bool stopped_by_user = false;

    for (int i = 0; i < max_tokens; ++i) {
        if (engine->stop_flag.load()) {
            stopped_by_user = true;
            break;
        }

        const llama_token id = llama_sampler_sample(sampler, engine->ctx, -1);
        if (llama_vocab_is_eog(engine->vocab, id)) break;

        pending += token_piece(engine->vocab, id);
        const size_t complete = utf8_complete_length(pending);
        if (complete > 0 && on_token != nullptr) {
            jstring piece = utf8_to_jstring(env, pending.substr(0, complete));
            const jboolean keep_going = env->CallBooleanMethod(listener, on_token, piece);
            env->DeleteLocalRef(piece);
            if (env->ExceptionCheck()) {
                env->ExceptionDescribe();
                env->ExceptionClear();
                break;
            }
            if (keep_going == JNI_FALSE) {
                stopped_by_user = true;
                break;
            }
        }
        pending.erase(0, complete);

        if (first_token_ms < 0) {
            first_token_ms =
                std::chrono::duration<double, std::milli>(Clock::now() - gen_start).count();
        }
        ++engine->tokens_out;

        batchAdd(batch, &id, 1, n_prompt + i, /*wantLogitsLast=*/true);
        const int rc = llama_process(engine->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (rc != 0) {
            if (rc == 2) {
                stopped_by_user = true;
                break;
            }
            LOGE("decode failed at step %d (code %d)", i, rc);
            break;
        }
    }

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

    llama_sampler_free(sampler);
    llama_batch_ext_free(batch);

    LOGI("generated %d tokens, %.1f tok/s, ttft %.0f ms%s", engine->tokens_out, engine->tok_per_sec,
         engine->ttft_ms, stopped_by_user ? " (stopped)" : "");
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_dev_localmind_inference_NativeLlama_stop(JNIEnv *, jclass, jlong handle) {
    auto engine = engineOf(handle);
    if (engine) engine->stop_flag = true;
}

JNIEXPORT jdoubleArray JNICALL
Java_dev_localmind_inference_NativeLlama_lastStats(JNIEnv * env, jclass, jlong handle) {
    auto engine = engineOf(handle);
    jdouble values[4] = {0, 0, 0, 0};
    if (engine) {
        values[0] = engine->tok_per_sec;
        values[1] = engine->ttft_ms;
        values[2] = static_cast<double>(engine->tokens_out);
        values[3] = static_cast<double>(engine->prompt_tokens);
    }
    jdoubleArray out = env->NewDoubleArray(4);
    env->SetDoubleArrayRegion(out, 0, 4, values);
    return out;
}

}  // extern "C"
