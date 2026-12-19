package copper.bridge.gen.bus;

import copper.bridge.gen.Template;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes {@code gen/bus.h}: the row ids, the widths the tables were built to, and the two entry shapes. It declares
 * no JNI entry point: each is declared beside the file that implements it.
 */
final class CppHeader {
    private CppHeader() {
    }

    static String of(BusProcessor processor) {
        List<Template> kinds = new ArrayList<>();
        for (Row row : processor.rows())
            kinds.add(Template.of("""
                    {{name}} = {{id}},
                    """).with("name", row.enumName).with("id", row.id));

        return Template.of("""
                // Generated. Do not edit.
                #pragma once

                #include <jni.h>
                #include <cstdint>

                #include "jni/side.h"

                namespace copper::bridge::gen::Bus {

                /** One bus row. The ids come from sorting the constant names, so an unchanged
                 *  declaration keeps the id it always had. */
                enum class Kind : int32_t {
                    None = -1,
                    {{kinds}}
                };

                /** How many rows the table holds. */
                constexpr int KIND_COUNT = {{count}};

                /** Widest scalar payload of any row, in jint slots; a long or a double is two. */
                constexpr int MAX_ARGS = {{maxArgs}};

                /** Widest parameter list of any row, including answer prefix or trailing callback object. */
                constexpr int MAX_PARAMS = {{maxParams}};

                /** Most object parameters on a queued row. A box counts them in one byte. */
                constexpr int MAX_BOXED = {{maxBoxed}};

                /** The two channels that travel on a queue and are performed by the pump. */
                enum class Channel : int8_t { Post, Answer };

                /** One row the pump performs. */
                struct CallEntry {
                    Kind kind;
                    Channel channel;
                    /** The side whose handler this row calls; the caller is the other one. */
                    jni::Side target;
                    const char* owner_class;
                    const char* method_name;
                    const char* descriptor;
                    /** One character per wire payload parameter; its length is the count. */
                    const char* param_codes;
                    /** Return type code of the target handler method ('V' for void). */
                    char return_code;
                    bool is_static;
                    /** Auto-generated result Answer kind for a post without explicit callbacks, or Kind::None. */
                    Kind result_kind;
                    /** JNI internal class name of the trailing callback responder (e.g. copper/bridge/gen/FooCallback),
                     *  or nullptr when the handler declares no explicit callbacks. */
                    const char* callback_class;
                };

                /** One row performed on the calling thread, with no queue and no wake-up. */
                struct DirectEntry {
                    Kind kind;
                    /** The side whose handler this row calls; the caller is the other one. */
                    jni::Side target;
                    const char* owner_class;
                    const char* method_name;
                    const char* descriptor;
                    const char* param_codes;
                    char return_code;
                };

                const char* NameOf(Kind kind);
                /** The row the pump performs, or nullptr when the kind is a direct row. */
                const CallEntry* FindCall(Kind kind);
                /** The row performed on the calling thread, or nullptr when the pump performs it. */
                const DirectEntry* FindDirect(Kind kind);

                }  // namespace copper::bridge::gen::Bus
                """)
                .with("kinds", Template.join(kinds, "\n"))
                .with("count", processor.rows().size())
                .with("maxArgs", processor.maxArgs())
                .with("maxParams", processor.maxParams())
                .with("maxBoxed", processor.maxBoxed())
                .render();
    }
}
