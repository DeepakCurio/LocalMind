#include "EngineHandle.h"

#include <android/log.h>
#include <unistd.h>

#include <chrono>
#include <unordered_map>

#define LOG_TAG "LocalMindEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace localmind {

std::mutex HandleRegistry::mutex_;
std::unordered_map<jlong, std::shared_ptr<Engine>> HandleRegistry::engines_;
jlong HandleRegistry::next_id_ = 1;
bool HandleRegistry::shutting_down_ = false;

Engine::~Engine() { releaseEngine(*this); }

void releaseEngine(Engine & engine) {
    if (engine.ctx != nullptr) {
        llama_free(engine.ctx);
        engine.ctx = nullptr;
    }
    if (engine.model != nullptr) {
        llama_model_free(engine.model);
        engine.model = nullptr;
        engine.vocab = nullptr;
    }
}

jlong HandleRegistry::add(std::shared_ptr<Engine> engine) {
    std::lock_guard<std::mutex> guard(mutex_);
    if (shutting_down_) {
        // A load that starts during shutdown would be freed underneath us.
        return 0;
    }
    const jlong id = next_id_++;
    engines_[id] = std::move(engine);
    return id;
}

std::shared_ptr<Engine> HandleRegistry::get(jlong handle) {
    std::lock_guard<std::mutex> guard(mutex_);
    auto it = engines_.find(handle);
    if (it == engines_.end()) return nullptr;
    return it->second;
}

std::shared_ptr<Engine> HandleRegistry::take(jlong handle) {
    std::lock_guard<std::mutex> guard(mutex_);
    auto it = engines_.find(handle);
    if (it == engines_.end()) return nullptr;
    std::shared_ptr<Engine> engine = it->second;
    engines_.erase(it);
    return engine;
}

size_t HandleRegistry::size() {
    std::lock_guard<std::mutex> guard(mutex_);
    return engines_.size();
}

bool HandleRegistry::clearAll() {
    std::unordered_map<jlong, std::shared_ptr<Engine>> drained;
    {
        std::lock_guard<std::mutex> guard(mutex_);
        shutting_down_ = true;
        drained.swap(engines_);
    }
    bool all_idle = true;
    for (auto & entry : drained) {
        entry.second->closing = true;
        entry.second->stop_flag = true;
        // The result matters: freeing the backend while a decode is still
        // running is a race with native code, not a leak.
        if (!waitUntilIdle(*entry.second, 5000)) {
            all_idle = false;
            LOGW("engine %lld did not go idle; backend will not be freed",
                 static_cast<long long>(entry.first));
        }
    }
    drained.clear();
    if (all_idle) {
        // Only a clean shutdown reopens the registry; after a timeout the
        // caller may retry, and a retry must not be blocked by the flag.
        std::lock_guard<std::mutex> guard(mutex_);
        shutting_down_ = false;
    }
    return all_idle;
}

bool HandleRegistry::isShuttingDown() {
    std::lock_guard<std::mutex> guard(mutex_);
    return shutting_down_;
}

void HandleRegistry::beginShutdown() {
    std::lock_guard<std::mutex> guard(mutex_);
    shutting_down_ = true;
}

bool waitUntilIdle(Engine & engine, int timeout_ms) {
    std::unique_lock<std::mutex> lock(engine.idle_mutex);
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeout_ms);
    while (engine.generating.load()) {
        if (engine.idle.wait_until(lock, deadline) == std::cv_status::timeout) {
            LOGW("timed out waiting for generation to finish");
            return false;
        }
    }
    return true;
}

}  // namespace localmind
