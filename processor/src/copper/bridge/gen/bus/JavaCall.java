package copper.bridge.gen.bus;

import copper.bridge.gen.Names;
import copper.bridge.gen.Packages;
import copper.bridge.gen.Side;
import copper.bridge.gen.Template;
import copper.bridge.gen.TypeRef;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes one side's call class ({@code ArtCall} / {@code JvmCall}): direct calls run inline on the calling thread,
 * while posted calls queue work to the peer and return a holder supporting chained callbacks ({@code onResult}, ...)
 * and {@code await()}.
 */
final class JavaCall {
    private JavaCall() {
    }

    static String of(BusProcessor processor, Side side) {
        List<Row> rows = JavaGen.callRowsFor(processor, side);
        List<Row> posts = new ArrayList<>();
        for (Row row : rows) {
            if (row.channel == Channel.POST)
                posts.add(row);
        }

        String name = BusProcessor.callClass(side);
        String bus = side == Side.JVM ? "JvmBus" : "ArtBus";
        String pumpMethod = side == Side.JVM ? "pump" : "drain";

        List<Template> imports = new ArrayList<>();
        for (String type : types(rows))
            imports.add(JavaGen.importLine(type));

        List<Template> calls = new ArrayList<>();
        for (Row row : rows)
            calls.add(callMethod(bus, row));

        return Template.of("""
                package {{package}};

                import {{annotations}}.*;
                import {{log}};
                {{imports}}

                /** Generated. Do not edit. The calls the {{side}} side makes: direct calls run inline on the calling
                 *  thread; posted calls queue work to the peer and return a handle supporting callbacks and
                 *  {@code await()}. */
                public final class {{name}} {

                    {{calls}}

                    {{answers}}
                    private {{name}}() {
                    }
                }
                """)
                .with("package", Packages.GENERATED)
                .with("annotations", Packages.ANNOTATIONS)
                .with("log", Packages.LOG)
                .with("imports", Template.join(imports, "\n"))
                .with("side", side == Side.JVM ? "JVM" : "ART")
                .with("name", name)
                .with("calls", Template.join(calls, "\n\n"))
                .with("answers", posts.isEmpty() ? emptyAnswers().render() : answers(bus, pumpMethod, posts).render())
                .render();
    }

    private static Template emptyAnswers() {
        return Template.of("""
                static void releasePending() {
                }
                """);
    }

    private static Template callMethod(String bus, Row row) {
        String args = row.params.isEmpty() ? "" : ", " + String.join(", ", row.paramNames);
        if (row.channel == Channel.DIRECT) {
            String body = (!row.result.isVoid ? "return " : "") + bus + "." + row.entry()
                    + "(Kinds." + row.constant + args + ");";
            return Template.of("""
                    /** Runs on the calling thread and answers now. */
                    @Direct
                    public static {{return}} {{name}}({{params}}) {
                        {{body}}
                    }
                    """)
                    .with("return", row.result.java)
                    .with("name", row.name)
                    .with("params", row.javaParams())
                    .with("body", body);
        }

        String holder = Names.holder(row.name);
        return Template.of("""
                /** Queues the call to the peer's pumping thread; chain callbacks or {@code await()} as needed. */
                @Post
                public static {{holder}} {{name}}({{params}}) {
                    {{holder}} holder = new {{holder}}();
                    long id = nextRequestId();
                    PENDING.put(id, holder);
                    {{bus}}.{{entry}}(Kinds.{{constant}}, id{{args}});
                    return holder;
                }
                """)
                .with("holder", holder)
                .with("name", row.name)
                .with("params", row.javaParams())
                .with("bus", bus)
                .with("entry", row.entry())
                .with("constant", row.constant)
                .with("args", args);
    }

    private static Template answers(String bus, String pumpMethod, List<Row> requests) {
        Map<String, List<Callback>> shapes = new LinkedHashMap<>();
        for (Row request : requests) {
            for (Callback callback : request.callbacks) {
                shapes.computeIfAbsent(callback.payload == null ? "" : callback.payload.java,
                        key -> new ArrayList<>()).add(callback);
            }
        }

        List<Template> deliveries = new ArrayList<>();
        for (List<Callback> group : shapes.values())
            deliveries.add(delivery(group));

        List<Template> holders = new ArrayList<>();
        for (Row request : requests)
            holders.add(holder(bus, pumpMethod, request));

        return Template.of("""
                private interface Pending {
                    void abort();
                }

                private static final ConcurrentHashMap<Long, Pending> PENDING = new ConcurrentHashMap<>();

                private static final AtomicLong NEXT_ID = new AtomicLong(1L);

                private static long nextRequestId() {
                    return NEXT_ID.getAndIncrement();
                }

                static void releasePending() {
                    for (Long id : PENDING.keySet()) {
                        Pending pending = PENDING.remove(id);
                        if (pending != null)
                            pending.abort();
                    }
                }

                {{deliveries}}

                /** One value of an outcome. */
                @FunctionalInterface
                public interface Cons<T> {
                    void get(T value);
                }

                {{holders}}""")
                .with("deliveries", Template.join(deliveries, "\n\n"))
                .with("holders", Template.join(holders, "\n\n"));
    }

    private static Template delivery(List<Callback> group) {
        List<Template> cases = new ArrayList<>();
        for (Callback callback : group) {
            cases.add(Template.of("""
                    case Kinds.{{constant}}:
                        (({{holder}}) holder).{{fire}}({{value}});
                        break;
                    """)
                    .with("constant", callback.answer.constant)
                    .with("holder", Names.holder(callback.request.name))
                    .with("fire", callback.fire())
                    .with("value", callback.payload == null ? "" : "value"));
        }

        return Template.of("""
                /** Called by the native pump with the id an answer carries. */
                static void deliver(long request, int kind{{value}}) {
                    Pending holder = PENDING.remove(request);
                    if (holder == null) {
                        Log.warn("bridge: answer for an unknown request " + request
                                + " (" + Kinds.nameOf(kind) + ")");
                        return;
                    }
                    switch (kind) {
                        {{cases}}
                        default:
                            Log.warn("bridge: unexpected answer kind: " + Kinds.nameOf(kind));
                            break;
                    }
                }
                """)
                .with("value", group.get(0).payload == null ? "" : ", " + group.get(0).payload.java + " value")
                .with("cases", Template.join(cases, "\n"));
    }

    private static Template holder(String bus, String pumpMethod, Row request) {
        String holder = Names.holder(request.name);
        Callback resultCallback = !request.result.isVoid ? findResultCallback(request) : null;
        boolean awaitReturnsValue = resultCallback != null && resultCallback.payload != null;
        String awaitReturnType = awaitReturnsValue ? resultCallback.payload.java : "void";

        List<Template> fields = new ArrayList<>();
        for (Callback callback : request.callbacks) {
            fields.add(Template.of("""
                    private {{type}} {{field}};
                    """).with("type", callbackType(callback)).with("field", field(callback)));
            if (callback.payload != null) {
                fields.add(Template.of("""
                        private {{payload}} {{valueField}};
                        """).with("payload", callback.payload.java).with("valueField", valueField(callback)));
            }
        }

        List<Template> setters = new ArrayList<>();
        List<Template> fires = new ArrayList<>();
        for (int i = 0; i < request.callbacks.size(); i++) {
            Callback callback = request.callbacks.get(i);
            int outcomeIndex = i + 1;

            if (callback.payload == null) {
                setters.add(Template.of("""
                        /** Registers the callback of the '{{outcome}}' outcome. */
                        public {{holder}} {{setter}}(Runnable callback) {
                            boolean fireNow = false;
                            synchronized (monitor) {
                                {{field}} = callback;
                                if (done && outcome == {{index}})
                                    fireNow = true;
                            }
                            if (fireNow && callback != null)
                                callback.run();
                            return this;
                        }
                        """)
                        .with("outcome", callback.name)
                        .with("holder", holder)
                        .with("setter", callback.setter())
                        .with("field", field(callback))
                        .with("index", outcomeIndex));

                fires.add(Template.of("""
                        void {{fire}}() {
                            Runnable callback;
                            synchronized (monitor) {
                                if (done)
                                    return;
                                outcome = {{index}};
                                done = true;
                                callback = {{field}};
                                monitor.notifyAll();
                            }
                            if (callback != null)
                                callback.run();
                        }
                        """)
                        .with("fire", callback.fire())
                        .with("index", outcomeIndex)
                        .with("field", field(callback)));
            } else {
                setters.add(Template.of("""
                        /** Registers the callback of the '{{outcome}}' outcome. */
                        public {{holder}} {{setter}}({{type}} callback) {
                            boolean fireNow = false;
                            {{payload}} value = {{defaultValue}};
                            synchronized (monitor) {
                                {{field}} = callback;
                                if (done && outcome == {{index}}) {
                                    fireNow = true;
                                    value = {{valueField}};
                                }
                            }
                            if (fireNow && callback != null)
                                callback.get(value);
                            return this;
                        }
                        """)
                        .with("outcome", callback.name)
                        .with("holder", holder)
                        .with("setter", callback.setter())
                        .with("type", callbackType(callback))
                        .with("payload", callback.payload.java)
                        .with("defaultValue", callback.payload.defaultValue())
                        .with("field", field(callback))
                        .with("index", outcomeIndex)
                        .with("valueField", valueField(callback)));

                fires.add(Template.of("""
                        void {{fire}}({{payload}} value) {
                            {{type}} callback;
                            synchronized (monitor) {
                                if (done)
                                    return;
                                {{valueField}} = value;
                                outcome = {{index}};
                                done = true;
                                callback = {{field}};
                                monitor.notifyAll();
                            }
                            if (callback != null)
                                callback.get(value);
                        }
                        """)
                        .with("fire", callback.fire())
                        .with("payload", callback.payload.java)
                        .with("type", callbackType(callback))
                        .with("valueField", valueField(callback))
                        .with("index", outcomeIndex)
                        .with("field", field(callback)));
            }
        }

        Template awaitMethod = Template.of("""
                /** Waits for this call to complete: pumps the bus in-place on the main thread, or parks on a
                 *  background thread. */
                public {{returnType}} await() {
                    if (!done) {
                        if ({{bus}}.isMainThread()) {
                            while (!done && !{{bus}}.isPumpStopped()) {
                                {{bus}}.{{pump}}();
                                if (!done && !{{bus}}.isPumpStopped())
                                    {{bus}}.waitForMessage(10);
                            }
                        } else {
                            synchronized (monitor) {
                                while (!done && !{{bus}}.isPumpStopped()) {
                                    try {
                                        monitor.wait(50L);
                                    } catch (InterruptedException e) {
                                        Thread.currentThread().interrupt();
                                        break;
                                    }
                                }
                            }
                        }
                    }
                    {{returnStmt}}
                }
                """)
                .with("returnType", awaitReturnType)
                .with("bus", bus)
                .with("pump", pumpMethod)
                .with("returnStmt", awaitReturnsValue ? "return " + valueField(resultCallback) + ";" : "");

        return Template.of("""
                /** Generated. The outcomes and await handle of one {@link {{call}}#{{name}}} call. */
                public static final class {{holder}} implements Pending {
                    private final Object monitor = new Object();
                    private volatile boolean done;
                    private int outcome;
                    {{fields}}

                    {{holder}}() {
                    }

                    {{setters}}

                    {{await}}

                    {{fires}}

                    @Override
                    public void abort() {
                        synchronized (monitor) {
                            if (done)
                                return;
                            outcome = -1;
                            done = true;
                            monitor.notifyAll();
                        }
                    }
                }
                """)
                .with("call", BusProcessor.callClass(request.callSide))
                .with("name", request.name)
                .with("holder", holder)
                .with("fields", Template.join(fields, "\n"))
                .with("setters", Template.join(setters, "\n\n"))
                .with("await", awaitMethod.render())
                .with("fires", Template.join(fires, "\n\n"));
    }

    private static Callback findResultCallback(Row request) {
        for (Callback cb : request.callbacks) {
            if ("result".equals(cb.name))
                return cb;
        }
        return null;
    }

    private static List<String> types(List<Row> rows) {
        Set<String> found = new LinkedHashSet<>();
        found.add("java.util.concurrent.*");
        found.add("java.util.concurrent.atomic.*");
        for (Row row : rows) {
            for (TypeRef param : row.params)
                add(found, param);
            add(found, row.result);
            for (Callback callback : row.callbacks) {
                if (callback.payload != null)
                    add(found, callback.payload);
            }
        }
        return new ArrayList<>(found);
    }

    private static void add(Set<String> found, TypeRef type) {
        if (type == null || type.java.indexOf('.') < 0)
            return;
        found.add(type.java.substring(0, type.java.lastIndexOf('.')));
    }

    private static String callbackType(Callback callback) {
        return callback.payload == null ? "Runnable" : "Cons<" + callback.payload.boxed() + ">";
    }

    private static String field(Callback callback) {
        return callback.setter();
    }

    private static String valueField(Callback callback) {
        return callback.name + "Value";
    }
}
