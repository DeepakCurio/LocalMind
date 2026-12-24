// NativeMemory.cpp — the memory numbers the Models and Settings screens show.
//
// Only facts the kernel will actually give us: peak RSS for the process. The
// native heap figure comes from Kotlin (Debug.getNativeHeapAllocatedSize), so
// there is exactly one source per number and no guessing.

#include <jni.h>

#include <sys/resource.h>

extern "C" JNIEXPORT jlong JNICALL
Java_dev_localmind_inference_NativeLlama_peakRssKb(JNIEnv *, jclass) {
    struct rusage usage {};
    if (getrusage(RUSAGE_SELF, &usage) != 0) return 0;
    return static_cast<jlong>(usage.ru_maxrss);  // KiB on Linux/Android
}
