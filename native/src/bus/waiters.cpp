#include "bus/waiters.h"
#include "bus/internal/waiters.h"

#include "bus/internal/mailbox.h"

#include <atomic>

namespace copper::bridge::bus::Waiters {

    namespace {
        // Whether a side's pump has stopped for good. Only ART is ever marked, the JVM side's pump ending with the process.
        std::atomic<bool> artPumpStopped{false};
        std::atomic<bool> jvmPumpStopped{false};
    } // namespace

    bool IsPumpStopped(jni::Side side) {
        return side == jni::Side::Art ? artPumpStopped.load(std::memory_order_acquire)
                                      : jvmPumpStopped.load(std::memory_order_acquire);
    }

    jboolean IsArtPumpStopped(JNIEnv*, jclass) {
        return artPumpStopped.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
    }

    jboolean IsJvmPumpStopped(JNIEnv*, jclass) {
        return jvmPumpStopped.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
    }

    void Release(JNIEnv*, jclass) {
        artPumpStopped.store(true, std::memory_order_release);
        Mailbox::Clear(jni::Side::Art);
    }

} // namespace copper::bridge::bus::Waiters
