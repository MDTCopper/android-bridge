#ifndef COPPER_BRIDGE_BUS_DISPATCH_H
#define COPPER_BRIDGE_BUS_DISPATCH_H

#include "gen/bus.h"

#include <jni.h>

// Performing a call: either inline on the calling thread, or on the target side's pumping thread.

namespace copper::bridge::bus::Dispatch {

    /** Performs a direct row on the calling thread, copying its arguments and answer across VMs. */
    void InvokeDirect(JNIEnv* env, gen::Bus::Kind kind, const jvalue* args, int count, jvalue* out);

    /** Performs every call queued for the JVM, on this thread. The game loop's entry point. */
    void Pump(JNIEnv* env, jclass);

    /** Performs every call queued for ART, on this thread. The ART message loop's entry point. */
    void Drain(JNIEnv* env, jclass);

    /** Whether the calling thread is the JVM pumping thread. */
    jboolean IsJvmMainThread(JNIEnv* env, jclass);

    /** Sleeps up to `millis` waiting for a message to arrive in the ART mailbox. */
    void WaitArtMessage(JNIEnv* env, jclass, jint millis);

    /** Sleeps up to `millis` waiting for a message to arrive in the JVM mailbox. */
    void WaitJvmMessage(JNIEnv* env, jclass, jint millis);

    /** Records the calling thread as the JVM pumping thread. */
    void RecordJvmMainThread();

} // namespace copper::bridge::bus::Dispatch

#endif // COPPER_BRIDGE_BUS_DISPATCH_H
