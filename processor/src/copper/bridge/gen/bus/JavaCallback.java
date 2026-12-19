package copper.bridge.gen.bus;

import copper.bridge.gen.Names;
import copper.bridge.gen.Packages;
import copper.bridge.gen.Side;
import copper.bridge.gen.Template;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Writes the generated responder class passed as the last parameter to a post handler that declares explicit
 * {@code callbacks}. Encapsulates the request id and ensures at most one outcome is sent back.
 */
final class JavaCallback {
    private JavaCallback() {
    }

    static String of(Row request) {
        String className = Names.callback(request.name);
        String bus = request.ownerSide == Side.JVM ? "JvmBus" : "ArtBus";

        Set<String> importSet = new LinkedHashSet<>();
        for (Callback cb : request.callbacks) {
            if (cb.payload != null && cb.payload.java.indexOf('.') >= 0)
                importSet.add(cb.payload.java.substring(0, cb.payload.java.lastIndexOf('.')));
        }
        List<Template> imports = new ArrayList<>();
        for (String type : importSet)
            imports.add(JavaGen.importLine(type));

        List<Template> methods = new ArrayList<>();
        for (Callback cb : request.callbacks) {
            String param = cb.payload == null ? "" : cb.payload.java + " value";
            String arg = cb.payload == null ? "" : ", value";
            methods.add(Template.of("""
                    /** Sends the '{{outcome}}' outcome back to the caller. */
                    public void {{outcome}}({{param}}) {
                        if (!claim())
                            return;
                        {{bus}}.{{entry}}(Kinds.{{constant}}, request{{arg}});
                    }
                    """)
                    .with("outcome", cb.name)
                    .with("param", param)
                    .with("bus", bus)
                    .with("entry", cb.answer.entry())
                    .with("constant", cb.answer.constant)
                    .with("arg", arg));
        }

        return Template.of("""
                package {{package}};

                {{imports}}

                /** Generated. Do not edit. Answers one {@code {{request}}} call; at most one outcome is delivered. */
                public final class {{className}} {
                    private final long request;
                    private boolean answered;

                    {{className}}(long request) {
                        this.request = request;
                    }

                    private synchronized boolean claim() {
                        if (answered || request == 0L)
                            return false;
                        answered = true;
                        return true;
                    }

                    {{methods}}
                }
                """)
                .with("package", Packages.GENERATED)
                .with("imports", Template.join(imports, "\n"))
                .with("request", request.name)
                .with("className", className)
                .with("methods", Template.join(methods, "\n\n"))
                .render();
    }
}
