#include "bus/message.h"

namespace copper::bridge::bus {
    namespace Bus = gen::Bus;

Message::Message(Message&& from) noexcept : kind(from.kind), requestId(from.requestId), box(from.box) {
    for (int i = 0; i < Bus::MAX_ARGS; i++)
        args[i] = from.args[i];
    from.box = Box{};
}

Message& Message::operator=(Message&& from) noexcept {
    if (this == &from)
        return *this;
    Dispose();
    kind = from.kind;
    requestId = from.requestId;
    for (int i = 0; i < Bus::MAX_ARGS; i++)
        args[i] = from.args[i];
    box = from.box;
    from.box = Box{};
    return *this;
}

void Message::Dispose() {
    if (box.data != nullptr) {
        delete[] box.data;
        box = Box{};
    }
}

} // namespace copper::bridge::bus
