#ifndef COPPER_BRIDGE_BUS_WAITERS_H
#define COPPER_BRIDGE_BUS_WAITERS_H

#include <jni.h>

// Pump lifecycle state: when a pump stops, pending awaitable calls stop waiting instead of hanging.

namespace copper::bridge::bus::Waiters {

    void Release(JNIEnv*, jclass);

    jboolean IsArtPumpStopped(JNIEnv*, jclass);

    jboolean IsJvmPumpStopped(JNIEnv*, jclass);

} // namespace copper::bridge::bus::Waiters

#endif // COPPER_BRIDGE_BUS_WAITERS_H
