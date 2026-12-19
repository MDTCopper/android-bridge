#include "bus/dispatch.h"

#include "bus/codec.h"
#include "bus/internal/codec.h"
#include "bus/internal/copy.h"
#include "bus/internal/handlers.h"
#include "bus/internal/mailbox.h"
#include "bus/internal/type_codes.h"
#include "jni/env.h"
#include "util/log.h"

#include <atomic>
#include <chrono>
#include <sys/syscall.h>
#include <unistd.h>
#include <utility>

// Performing a call: the pump that drains one side's whole mailbox, and the two ways a row can run - posted, on the
// pumping thread, or direct, on the calling thread. The mailbox lock is never held while a handler runs.

namespace copper::bridge::bus::Dispatch {
    namespace Bus = gen::Bus;

    namespace Log = util::Log;

    namespace {

        std::atomic<long> jvmMainTid{0};

        long CurrentTid() {
            return static_cast<long>(syscall(SYS_gettid));
        }

        /** Makes the call and hands back the raw result; a null target means a static method, as for answers. */
        jvalue CallTarget(JNIEnv* env, char return_code, jobject target, jclass clazz, jmethodID method,
                          const jvalue* args, int count);

        void SendAutoResult(JNIEnv* env, const Bus::CallEntry& entry, int64_t requestId,
                            bool hasValue, const jvalue& raw) {
            if (requestId == 0 || entry.result_kind == Bus::Kind::None)
                return;

            Message reply{entry.result_kind};
            reply.requestId = requestId;
            if (hasValue && entry.return_code != 'V')
                Codec::PutPayload(env, reply, &raw, 1);
            Mailbox::Enqueue(jni::Env::Other(entry.target), std::move(reply));
        }

        void InvokePosted(JNIEnv* env, const Bus::CallEntry& entry, jobject target, const Message& message) {
            jmethodID method = Handlers::MethodOf(entry.target, entry.kind);
            jclass owner = nullptr;
            if (entry.is_static)
                owner = Handlers::ResolveOwner(entry.target, entry);

            if (method == nullptr || (entry.is_static && owner == nullptr)) {
                Log::InfoF("BUS", "no handler bound for kind %s", Bus::NameOf(entry.kind));
                if (entry.channel == Bus::Channel::Post)
                    SendAutoResult(env, entry, message.requestId, false, jvalue{});
                return;
            }

            jvalue converted[Bus::MAX_PARAMS];
            int count = 0;
            if (entry.channel == Bus::Channel::Answer) {
                converted[count++].j = message.requestId;
                converted[count++].i = static_cast<jint>(entry.kind);
            }

            jobject objects[Bus::MAX_BOXED] = {};
            Codec::DecodeBoxed(env, message, objects);

            int args = 0;
            int boxed = 0;
            for (int i = 0; entry.param_codes[i] != '\0'; i++) {
                const char code = entry.param_codes[i];
                if (!TypeCodes::IsObject(code))
                    converted[count++] = Codec::ReadScalar(message.args, args, code);
                else
                    converted[count++].l = objects[boxed++];
            }

            jobject callbackObj = nullptr;
            if (entry.callback_class != nullptr) {
                callbackObj = Handlers::NewCallback(env, entry.target, entry, message.requestId);
                converted[count++].l = callbackObj;
            }

            const jvalue raw = CallTarget(env, entry.return_code, entry.is_static ? nullptr : target, owner,
                                          method, converted, count);

            for (int i = 0; i < boxed; i++) {
                if (objects[i] != nullptr)
                    env->DeleteLocalRef(objects[i]);
            }
            if (callbackObj != nullptr)
                env->DeleteLocalRef(callbackObj);

            bool threw = false;
            if (env->ExceptionCheck()) {
                threw = true;
                if (entry.channel != Bus::Channel::Answer && entry.target == jni::Side::Art) {
                    // An Android handler that throws must not take the game down.
                    Log::InfoF("BUS", "handler %s threw", entry.method_name);
                    env->ExceptionClear();
                } else if (entry.return_code != 'V') {
                    Log::InfoF("BUS", "handler %s threw", entry.method_name);
                    env->ExceptionClear();
                }
            }

            if (entry.channel == Bus::Channel::Post)
                SendAutoResult(env, entry, message.requestId, !threw, raw);

            if (!threw && TypeCodes::IsObject(entry.return_code) && raw.l != nullptr)
                env->DeleteLocalRef(raw.l);
        }

        jvalue CallTarget(JNIEnv* env, char return_code, jobject target, jclass clazz, jmethodID method,
                          const jvalue* args, int count) {
            (void) count;
            jvalue result{};
            if (target == nullptr && clazz == nullptr)
                return result;

            switch (return_code) {
                case 'V':
                    if (target != nullptr)
                        env->CallVoidMethodA(target, method, args);
                    else
                        env->CallStaticVoidMethodA(clazz, method, args);
                    break;
                case 'Z':
                    result.z = target != nullptr ? env->CallBooleanMethodA(target, method, args)
                                                 : env->CallStaticBooleanMethodA(clazz, method, args);
                    break;
                case 'B':
                    result.b = target != nullptr ? env->CallByteMethodA(target, method, args)
                                                 : env->CallStaticByteMethodA(clazz, method, args);
                    break;
                case 'C':
                    result.c = target != nullptr ? env->CallCharMethodA(target, method, args)
                                                 : env->CallStaticCharMethodA(clazz, method, args);
                    break;
                case 'S':
                    result.s = target != nullptr ? env->CallShortMethodA(target, method, args)
                                                 : env->CallStaticShortMethodA(clazz, method, args);
                    break;
                case 'I':
                    result.i = target != nullptr ? env->CallIntMethodA(target, method, args)
                                                 : env->CallStaticIntMethodA(clazz, method, args);
                    break;
                case 'J':
                    result.j = target != nullptr ? env->CallLongMethodA(target, method, args)
                                                 : env->CallStaticLongMethodA(clazz, method, args);
                    break;
                case 'F':
                    result.f = target != nullptr ? env->CallFloatMethodA(target, method, args)
                                                 : env->CallStaticFloatMethodA(clazz, method, args);
                    break;
                case 'D':
                    result.d = target != nullptr ? env->CallDoubleMethodA(target, method, args)
                                                 : env->CallStaticDoubleMethodA(clazz, method, args);
                    break;
                default:
                    result.l = target != nullptr ? env->CallObjectMethodA(target, method, args)
                                                 : env->CallStaticObjectMethodA(clazz, method, args);
                    break;
            }
            return result;
        }

        void PumpSide(jni::Side side, JNIEnv* env) {
            Mailbox::BeginDrain(side);

            Message message;
            for (;;) {
                const Bus::Kind kind = Mailbox::Take(side, message);
                if (kind == Bus::Kind::None)
                    return;

                const Bus::CallEntry* entry = Bus::FindCall(kind);
                if (entry == nullptr) {
                    Log::InfoF("BUS", "unexpected kind on the %s queue: %s", side == jni::Side::Art ? "ART" : "JVM",
                               Bus::NameOf(kind));
                    message.Dispose();
                    continue;
                }

                jobject target = entry->is_static ? nullptr : Handlers::BoundInstance(side, kind);
                if (!entry->is_static && target == nullptr) {
                    Log::InfoF("BUS", "no handler bound for kind %s", Bus::NameOf(kind));
                    if (entry->channel == Bus::Channel::Post)
                        SendAutoResult(env, *entry, message.requestId, false, jvalue{});
                    message.Dispose();
                    continue;
                }

                InvokePosted(env, *entry, target, message);
                message.Dispose();
            }
        }

    } // namespace

    void InvokeDirect(JNIEnv* env, Bus::Kind kind, const jvalue* args, int count, jvalue* out) {
        if (out != nullptr)
            *out = jvalue{};

        const Bus::DirectEntry* entry = Bus::FindDirect(kind);
        if (entry == nullptr) {
            Log::InfoF("BUS", "%s is not a direct row", Bus::NameOf(kind));
            return;
        }

        jni::Env targetEnv(entry->target);
        JNIEnv* to = targetEnv.Get();
        if (to == nullptr)
            return;

        jobject target = Handlers::BoundInstance(entry->target, kind);
        jmethodID method = Handlers::MethodOf(entry->target, kind);
        if (target == nullptr || method == nullptr) {
            Log::InfoF("BUS", "no handler bound for kind %s", Bus::NameOf(kind));
            return;
        }

        // A local reference frame is only worth its cost when the call actually creates references.
        const bool needsFrame = TypeCodes::ObjectCount(entry->param_codes) > 0 || TypeCodes::IsObject(entry->return_code);
        if (needsFrame && to->PushLocalFrame(Bus::MAX_PARAMS + 2) != JNI_OK) {
            to->ExceptionClear();
            Log::InfoF("BUS", "out of local references for kind %s", Bus::NameOf(kind));
            return;
        }

        jvalue converted[Bus::MAX_PARAMS];
        for (int i = 0; i < count; i++)
            converted[i] = Copy::CopyValue(env, to, entry->param_codes[i], args[i]);

        const jvalue raw = CallTarget(to, entry->return_code, target, nullptr, method, converted, count);

        if (to->ExceptionCheck()) {
            Log::InfoF("BUS", "handler %s threw", entry->method_name);
            to->ExceptionClear();
        } else if (out != nullptr) {
            *out = Copy::CopyValue(to, env, entry->return_code, raw);
        }

        if (needsFrame)
            to->PopLocalFrame(nullptr);
    }

    void Pump(JNIEnv* env, jclass) {
        jvmMainTid.store(CurrentTid(), std::memory_order_relaxed);
        PumpSide(jni::Side::Jvm, env);
    }

    void Drain(JNIEnv* env, jclass) {
        PumpSide(jni::Side::Art, env);
    }

    jboolean IsJvmMainThread(JNIEnv*, jclass) {
        return CurrentTid() == jvmMainTid.load(std::memory_order_relaxed) ? JNI_TRUE : JNI_FALSE;
    }

    void WaitArtMessage(JNIEnv*, jclass, jint millis) {
        Mailbox::WaitForMessage(jni::Side::Art, std::chrono::milliseconds(millis > 0 ? millis : 1));
    }

    void WaitJvmMessage(JNIEnv*, jclass, jint millis) {
        Mailbox::WaitForMessage(jni::Side::Jvm, std::chrono::milliseconds(millis > 0 ? millis : 1));
    }

    void RecordJvmMainThread() {
        jvmMainTid.store(CurrentTid(), std::memory_order_relaxed);
    }

} // namespace copper::bridge::bus::Dispatch
