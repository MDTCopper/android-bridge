#ifndef COPPER_BRIDGE_BUS_INTERNAL_WAITERS_H
#define COPPER_BRIDGE_BUS_INTERNAL_WAITERS_H

#include "bus/waiters.h"
#include "jni/side.h"

namespace copper::bridge::bus::Waiters {

    /** Whether `side`'s pump has stopped for good. */
    bool IsPumpStopped(jni::Side side);

    /** Whether either side's pump has stopped for good. */
    bool IsStopped();

} // namespace copper::bridge::bus::Waiters

#endif // COPPER_BRIDGE_BUS_INTERNAL_WAITERS_H
