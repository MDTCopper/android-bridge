#ifndef COPPER_BRIDGE_BUS_MESSAGE_H
#define COPPER_BRIDGE_BUS_MESSAGE_H

#include "gen/bus.h"

#include <jni.h>

#include <cstdint>

// One queued call: what it is and what it carries. Every queued row encodes its object parameters into a boxed
// byte buffer in the sender's VM and decodes them in the target's VM, so no cross-VM global reference is needed.

namespace copper::bridge::bus {

/** The boxed payload of one queued row: one exactly sized block laid out as
 *    [u8 count][u32 len0][value0][u32 len1][value1]...
 *  `count` is the number of object parameters, each `len` an element count; every length is known before encoding. */
struct Box {
    uint8_t* data = nullptr;
    uint32_t size = 0;
};

struct Message {
    gen::Bus::Kind kind = gen::Bus::Kind::None;
    int64_t requestId = 0;
    jint args[gen::Bus::MAX_ARGS] = {};
    Box box;

    Message() = default;

    explicit Message(gen::Bus::Kind row) : kind(row) {
    }

    ~Message() = default;
    Message(const Message&) = delete;
    Message& operator=(const Message&) = delete;
    Message(Message&& from) noexcept;
    Message& operator=(Message&& from) noexcept;

    /** Releases the boxed payload buffer, if any. */
    void Dispose();
};

} // namespace copper::bridge::bus

#endif // COPPER_BRIDGE_BUS_MESSAGE_H
