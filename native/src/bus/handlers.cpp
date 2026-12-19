#include "bus/handlers.h"
#include "bus/internal/handlers.h"

#include "bus/dispatch.h"
#include "jni/env.h"
#include "util/jni.h"
#include "util/log.h"

#include <string>
#include <vector>

// The binding table, and the walk that fills it: the entry the VM called is this side's, so one call fills one table.

namespace copper::bridge::bus::Handlers {
    namespace Bus = gen::Bus;

    namespace Log = util::Log;

    using jni::Side;

    namespace {

        // What one side has bound: per kind, the instance and its method id, static owner class, and callback ctor.
        struct Handlers {
            jobject instances[Bus::KIND_COUNT] = {};
            jmethodID methods[Bus::KIND_COUNT] = {};
            jclass staticOwners[Bus::KIND_COUNT] = {};
            jclass callbackClasses[Bus::KIND_COUNT] = {};
            jmethodID callbackCtors[Bus::KIND_COUNT] = {};
            std::vector<std::string> owners;
        };

        Handlers artHandlers;
        Handlers jvmHandlers;

        Handlers& HandlersOf(jni::Side side) {
            return side == jni::Side::Art ? artHandlers : jvmHandlers;
        }

        std::string ClassName(JNIEnv* env, jclass clazz) {
            jclass classClass = env->FindClass("java/lang/Class");
            if (classClass == nullptr) {
                env->ExceptionClear();
                return std::string();
            }
            jmethodID getName = env->GetMethodID(classClass, "getName", "()Ljava/lang/String;");
            env->DeleteLocalRef(classClass);
            if (getName == nullptr) {
                env->ExceptionClear();
                return std::string();
            }

            auto name = static_cast<jstring>(env->CallObjectMethod(clazz, getName));
            if (name == nullptr) {
                env->ExceptionClear();
                return std::string();
            }
            std::string text = util::Jni::ToString(env, name);
            env->DeleteLocalRef(name);
            return text;
        }

        // Every type the instance is, so a handler on an interface is found through the implementing class.
        void CollectTypes(JNIEnv* env, jclass clazz, std::vector<std::string>& names, int depth) {
            if (clazz == nullptr || depth > 8)
                return;

            const std::string name = ClassName(env, clazz);
            if (!name.empty()) {
                for (const std::string& seen : names) {
                    if (seen == name)
                        return;
                }
                names.push_back(name);
            }

            jclass parent = env->GetSuperclass(clazz);
            if (parent != nullptr) {
                CollectTypes(env, parent, names, depth + 1);
                env->DeleteLocalRef(parent);
            }

            jclass interfaces = env->GetObjectClass(clazz);
            if (interfaces == nullptr) {
                env->ExceptionClear();
                return;
            }
            jmethodID getInterfaces = env->GetMethodID(interfaces, "getInterfaces", "()[Ljava/lang/Class;");
            env->DeleteLocalRef(interfaces);
            if (getInterfaces == nullptr) {
                env->ExceptionClear();
                return;
            }

            auto list = static_cast<jobjectArray>(env->CallObjectMethod(clazz, getInterfaces));
            if (list == nullptr) {
                env->ExceptionClear();
                return;
            }
            const jsize count = env->GetArrayLength(list);
            for (jsize i = 0; i < count; i++) {
                auto item = static_cast<jclass>(env->GetObjectArrayElement(list, i));
                if (item != nullptr) {
                    CollectTypes(env, item, names, depth + 1);
                    env->DeleteLocalRef(item);
                }
            }
            env->DeleteLocalRef(list);
        }

        void BindSide(jni::Side side, JNIEnv* env, jobject instance) {
            if (instance == nullptr) {
                Log::Error("BUS", "bind was called without an instance");
                return;
            }

            jclass clazz = env->GetObjectClass(instance);
            if (clazz == nullptr) {
                env->ExceptionClear();
                Log::Error("BUS", "cannot resolve the class of the instance to bind");
                return;
            }

            std::vector<std::string> types;
            CollectTypes(env, clazz, types, 0);

            Handlers& current = HandlersOf(side);
            int bound = 0;
            for (const std::string& type : types) {
                bool alreadyBound = false;
                for (const std::string& seen : current.owners)
                    alreadyBound |= seen == type;

                // Every row this type owns is served by the same instance, so a second is refused, not half applied.
                int matches = 0;
                for (int id = 0; id < Bus::KIND_COUNT; id++) {
                    const auto kind = static_cast<Bus::Kind>(id);
                    const Bus::CallEntry* call = Bus::FindCall(kind);
                    const Bus::DirectEntry* direct = Bus::FindDirect(kind);
                    const char* owner = call != nullptr ? call->owner_class
                                                        : (direct != nullptr ? direct->owner_class : nullptr);
                    // The row's own side decides where it lands: a table never holds the other VM's references.
                    const jni::Side performer = call != nullptr ? call->target : direct->target;
                    if (owner == nullptr || type != owner || performer != side)
                        continue;
                    matches++;
                    if (alreadyBound)
                        continue;

                    const char* name = call != nullptr ? call->method_name : direct->method_name;
                    const char* descriptor = call != nullptr ? call->descriptor : direct->descriptor;

                    current.instances[id] = env->NewGlobalRef(instance);
                    current.methods[id] = env->GetMethodID(clazz, name, descriptor);
                    if (current.methods[id] == nullptr) {
                        env->ExceptionClear();
                        Log::InfoF("BUS", "%s has no %s%s", type.c_str(), name, descriptor);
                    }
                    bound++;
                }

                if (matches == 0)
                    continue;
                if (alreadyBound) {
                    Log::VerboseF("BUS", "already bound: %s", type.c_str());
                    continue;
                }
                current.owners.push_back(type);
                Log::VerboseF("BUS", "bound %s", type.c_str());
            }

            if (bound == 0 && current.owners.empty())
                Log::VerboseF("BUS", "bind: %s declares nothing to bind", ClassName(env, clazz).c_str());

            env->DeleteLocalRef(clazz);
        }

    } // namespace

    jobject BoundInstance(jni::Side side, Bus::Kind kind) {
        const int id = static_cast<int>(kind);
        if (id < 0 || id >= Bus::KIND_COUNT)
            return nullptr;
        return HandlersOf(side).instances[id];
    }

    jclass ResolveOwner(jni::Side side, const Bus::CallEntry& entry) {
        Handlers& current = HandlersOf(side);
        const int id = static_cast<int>(entry.kind);
        if (id < 0 || id >= Bus::KIND_COUNT)
            return nullptr;
        if (current.staticOwners[id] != nullptr)
            return current.staticOwners[id];

        jni::Env targetEnv(side);
        JNIEnv* env = targetEnv.Get();
        if (env == nullptr)
            return nullptr;

        std::string path = entry.owner_class;
        for (char& character : path) {
            if (character == '.')
                character = '/';
        }

        jclass found = env->FindClass(path.c_str());
        if (found == nullptr) {
            env->ExceptionClear();
            Log::InfoF("BUS", "cannot resolve the declaring class %s", entry.owner_class);
            return nullptr;
        }
        current.staticOwners[id] = static_cast<jclass>(env->NewGlobalRef(found));
        env->DeleteLocalRef(found);
        return current.staticOwners[id];
    }

    jobject NewCallback(JNIEnv* env, jni::Side side, const Bus::CallEntry& entry, int64_t requestId) {
        if (entry.callback_class == nullptr)
            return nullptr;
        const int id = static_cast<int>(entry.kind);
        if (id < 0 || id >= Bus::KIND_COUNT)
            return nullptr;

        Handlers& current = HandlersOf(side);
        if (current.callbackClasses[id] == nullptr) {
            jclass found = env->FindClass(entry.callback_class);
            if (found == nullptr) {
                env->ExceptionClear();
                Log::InfoF("BUS", "cannot resolve callback class %s", entry.callback_class);
                return nullptr;
            }
            jmethodID ctor = env->GetMethodID(found, "<init>", "(J)V");
            if (ctor == nullptr) {
                env->ExceptionClear();
                env->DeleteLocalRef(found);
                Log::InfoF("BUS", "callback class %s has no <init>(J)V", entry.callback_class);
                return nullptr;
            }
            current.callbackClasses[id] = static_cast<jclass>(env->NewGlobalRef(found));
            current.callbackCtors[id] = ctor;
            env->DeleteLocalRef(found);
        }

        jobject callback = env->NewObject(current.callbackClasses[id], current.callbackCtors[id],
                                          static_cast<jlong>(requestId));
        if (callback == nullptr)
            env->ExceptionClear();
        return callback;
    }

    jmethodID MethodOf(jni::Side side, Bus::Kind kind) {
        const int id = static_cast<int>(kind);
        if (id < 0 || id >= Bus::KIND_COUNT)
            return nullptr;

        Handlers& current = HandlersOf(side);
        if (current.methods[id] != nullptr)
            return current.methods[id];

        const Bus::CallEntry* entry = Bus::FindCall(kind);
        if (entry == nullptr || !entry->is_static)
            return nullptr;

        jclass owner = ResolveOwner(side, *entry);
        if (owner == nullptr)
            return nullptr;

        jni::Env targetEnv(side);
        JNIEnv* env = targetEnv.Get();
        if (env == nullptr)
            return nullptr;

        current.methods[id] = env->GetStaticMethodID(owner, entry->method_name, entry->descriptor);
        if (current.methods[id] == nullptr) {
            env->ExceptionClear();
            Log::InfoF("BUS", "%s has no %s%s", entry->owner_class, entry->method_name, entry->descriptor);
        }
        return current.methods[id];
    }

    void BindArt(JNIEnv* env, jclass, jobject handlers) {
        // The ART side's entry, reached from `ArtBus.bind`: the object is walked against this side's rows only.
        BindSide(jni::Side::Art, env, handlers);
    }

    void BindJvm(JNIEnv* env, jclass, jobject handlers) {
        Dispatch::RecordJvmMainThread();
        BindSide(jni::Side::Jvm, env, handlers);
    }

} // namespace copper::bridge::bus::Handlers
