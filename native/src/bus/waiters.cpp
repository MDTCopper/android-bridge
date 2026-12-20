#include "bus/waiters.h"
#include "bus/internal/waiters.h"

#include "bus/internal/mailbox.h"

#include <atomic>

namespace copper::bridge::bus::Waiters {

    namespace {
        // Whether each side's pump has stopped for good. Once either side stops, no cross-VM await can complete.
        std::atomic<bool> artPumpStopped{false};
        std::atomic<bool> jvmPumpStopped{false};
    } // namespace

    bool IsPumpStopped(jni::Side side) {
        return side == jni::Side::Art ? artPumpStopped.load(std::memory_order_acquire)
                                      : jvmPumpStopped.load(std::memory_order_acquire);
    }

    bool IsStopped() {
        return artPumpStopped.load(std::memory_order_acquire)
            || jvmPumpStopped.load(std::memory_order_acquire);
    }

    jboolean IsArtPumpStopped(JNIEnv*, jclass) {
        return IsStopped() ? JNI_TRUE : JNI_FALSE;
    }

    jboolean IsJvmPumpStopped(JNIEnv*, jclass) {
        return IsStopped() ? JNI_TRUE : JNI_FALSE;
    }

    void Release(JNIEnv*, jclass) {
        artPumpStopped.store(true, std::memory_order_release);
        Mailbox::Clear(jni::Side::Art);
        Mailbox::Notify(jni::Side::Jvm);
    }

    void MarkJvmStopped() {
        jvmPumpStopped.store(true, std::memory_order_release);
        Mailbox::Clear(jni::Side::Jvm);
        Mailbox::Notify(jni::Side::Art);
    }

} // namespace copper::bridge::bus::Waiters
