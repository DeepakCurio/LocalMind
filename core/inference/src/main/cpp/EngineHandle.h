// EngineHandle.h — ownership and lifecycle for one loaded model.
//
// Two problems this exists to solve, both from the blueprint's audit:
//
//  1. A `jlong` that is a raw `Engine*` can be used after it was freed (double
//     unload, unload during generation, stale handle from a killed screen).
//     Here a handle is an id into a registry; the registry hands out a
//     `shared_ptr`, so an in-flight call keeps the engine alive no matter what
//     the UI thread does.
//
//  2. Unload during generation used to be a race. Now unload marks the engine
//     closing, sets the abort flag (which llama.cpp checks inside decode) and
//     waits for the generating flag to clear before releasing the context.

#pragma once

#include <jni.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>

#include "llama.h"

namespace localmind {

struct Engine {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    int n_ctx = 0;
    int n_batch = 512;
    int n_threads = 0;
    int n_gpu_layers = 0;
    int n_vocab = 0;
    std::string description;
    std::string model_path;  // owned copy; the JNI string is released before use

    // Serializes completion calls: llama_context is not re-entrant.
    std::mutex run_mutex;
    std::atomic<bool> stop_flag{false};
    std::atomic<bool> generating{false};
    std::atomic<bool> closing{false};
    std::condition_variable idle;
    std::mutex idle_mutex;

    // Last-run telemetry, read by Kotlin after each generation.
    double tok_per_sec = 0.0;
    double ttft_ms = 0.0;
    int tokens_out = 0;
    int prompt_tokens = 0;

    ~Engine();  // frees ctx and model in that order
};

/** Frees the llama context and model. Safe to call once per Engine. */
void releaseEngine(Engine & engine);

/** Monotonic-id handle registry. Ids are never reused, so a stale id is a
 *  lookup miss rather than a use-after-free. */
class HandleRegistry {
public:
    static jlong add(std::shared_ptr<Engine> engine);
    static std::shared_ptr<Engine> get(jlong handle);
    /** Removes the id and returns the engine, or nullptr if it was already gone. */
    static std::shared_ptr<Engine> take(jlong handle);
    static size_t size();
    /** True once shutdown has begun; new loads are refused. */
    static bool isShuttingDown();
    static void beginShutdown();
    /** Drops every engine, waiting for in-flight generation.
     *  @return true only when every engine confirmed idle. */
    static bool clearAll();

private:
    static std::mutex mutex_;
    static std::unordered_map<jlong, std::shared_ptr<Engine>> engines_;
    static jlong next_id_;
    static bool shutting_down_;
};

/** Waits until no generation is running on this engine. Returns false on timeout. */
bool waitUntilIdle(Engine & engine, int timeout_ms);

}  // namespace localmind
