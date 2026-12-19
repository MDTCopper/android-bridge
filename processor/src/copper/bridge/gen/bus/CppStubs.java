package copper.bridge.gen.bus;

import copper.bridge.gen.Template;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Writes {@code gen/bus_stubs.cpp}: one function per (channel-kind, parameters, return) signature, shared by both
 * sides. Direct stubs invoke the target inline; post stubs enqueue a boxed message with the caller's request id.
 */
final class CppStubs {
    private CppStubs() {
    }

    static String of(BusProcessor processor) {
        List<Template> stubs = new ArrayList<>();
        for (Map.Entry<String, Row> shape : Row.shapes(processor.rows()).entrySet())
            stubs.add(stub(shape.getKey(), shape.getValue()));

        return Template.of("""
                // Generated. Do not edit. One stub per signature, shared by both sides.
                #include "bus.h"
                #include "internal/bus.h"
                #include "bus/codec.h"
                #include "bus/dispatch.h"
                #include "bus/mailbox.h"
                #include "bus/message.h"
                #include <utility>

                namespace copper::bridge::gen::Bus {

                {{stubs}}

                }  // namespace copper::bridge::gen::Bus
                """)
                .with("stubs", Template.join(stubs, "\n\n"))
                .render();
    }

    private static Template stub(String entry, Row row) {
        if (!row.channel.pumped())
            return directStub(entry, row);
        return postStub(entry, row);
    }

    private static Template directStub(String entry, Row row) {
        boolean returns = !row.result.isVoid;
        return Template.of("""
                /// Direct: {{name}} and every other direct row of the same signature.
                {{result}} {{entry}}(JNIEnv* env, jclass, jint kind{{params}}) {
                    const Kind k = static_cast<Kind>(kind);
                    {{arguments}}
                    {{answer}}
                    bus::Dispatch::InvokeDirect(env, k, {{payload}}, {{directAnswer}});
                    {{directReturn}}
                }
                """)
                .with("name", row.name)
                .with("result", row.result.jni)
                .with("entry", entry)
                .with("params", row.jniParameters())
                .with("arguments", row.params.isEmpty() ? "" : arguments(row).render())
                .with("answer", returns ? "jvalue answer{};" : "")
                .with("payload", row.params.isEmpty() ? "nullptr, 0" : "arguments, " + row.params.size())
                .with("directAnswer", returns ? "&answer" : "nullptr")
                .with("directReturn", returns ? "return " + row.jniAnswer() + ";" : "");
    }

    private static Template postStub(String entry, Row row) {
        return Template.of("""
                /// Post/Answer: {{name}} and every other queued row of the same signature.
                void {{entry}}(JNIEnv*{{env}}, jclass, jint kind{{params}}) {
                    const Kind k = static_cast<Kind>(kind);
                    bus::Message queued{k};
                    queued.requestId = request;
                    {{put}}
                    bus::Mailbox::Enqueue(TargetOf(k), std::move(queued));
                }
                """)
                .with("name", row.name)
                .with("entry", entry)
                .with("env", row.params.isEmpty() ? "" : " env")
                .with("params", row.jniParameters())
                .with("put", row.params.isEmpty() ? "" : put(row).render());
    }

    private static Template arguments(Row row) {
        List<Template> slots = new ArrayList<>();
        for (int i = 0; i < row.params.size(); i++)
            slots.add(Template.of("""
                    arguments[{{index}}].{{jvalue}} = {{name}};
                    """)
                    .with("index", i)
                    .with("jvalue", row.params.get(i).jvalue)
                    .with("name", row.argNames().get(i)));

        return Template.of("""
                jvalue arguments[{{count}}];
                {{slots}}""")
                .with("count", row.params.size())
                .with("slots", Template.join(slots, "\n"));
    }

    private static Template put(Row row) {
        List<Template> slots = new ArrayList<>();
        for (int i = 0; i < row.params.size(); i++)
            slots.add(Template.of("""
                    values[{{index}}].{{jvalue}} = {{name}};
                    """)
                    .with("index", i)
                    .with("jvalue", row.params.get(i).jvalue)
                    .with("name", row.argNames().get(i)));

        return Template.of("""
                jvalue values[{{count}}];
                {{slots}}
                bus::Codec::PutPayload(env, queued, values, {{count}});
                """)
                .with("count", row.params.size())
                .with("slots", Template.join(slots, "\n"));
    }
}
