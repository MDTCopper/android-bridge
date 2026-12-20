package copper.bridge.gen.bus;

import copper.bridge.gen.*;

import java.util.*;

/**
 * Writes one side's bus class: the binding, the pump, main-thread/wait helpers, and the native entry points.
 */
final class JavaBus {
    private JavaBus() {
    }

    static String of(BusProcessor processor, Side side) {
        List<Row> rows = JavaGen.nativeRowsFor(processor, side);
        String name = side == Side.JVM ? "JvmBus" : "ArtBus";

        List<Template> imports = new ArrayList<>();
        for (String owner : owners(rows))
            imports.add(JavaGen.importLine(owner));
        imports.add(JavaGen.importLine(Packages.ANNOTATIONS + ".Native"));
        if (side == Side.ART)
            imports.add(JavaGen.importLine(Packages.ANNOTATIONS + ".UsedByNative"));

        List<Template> entries = new ArrayList<>();
        for (Map.Entry<String, Row> shape : Row.shapes(rows).entrySet()) {
            Row row = shape.getValue();
            String params = row.nativeParams();
            entries.add(Template.of("""
                    @Native("gen::Bus::{{entry}}")
                    static native {{result}} {{entry}}(int kind{{params}});
                    """)
                    .with("entry", shape.getKey())
                    .with("result", row.nativeReturnJava())
                    .with("params", params.isEmpty() ? "" : ", " + params));
        }

        return Template.of("""
                package {{package}};

                {{imports}}

                /** Generated. Do not edit. The {{side}} side of the bus: binding, the pump, and one native per signature. */
                public final class {{name}} {

                    /**
                     * Binds one handler instance to the bus. Native takes it from here: it resolves the method ids
                     * of every kind the object's own type declares for this side, so nothing on this side has to
                     * know whether a type declares a bus handler at all, and a type that declares none is not a
                     * mistake.
                     */
                    @Native("bus::Handlers::Bind{{bind}}")
                    public static native void bind(Object handlers);

                    {{pump}}

                    // One entry per signature: the same signature is served once no matter how many
                    // messages use it. Package private, and reached only by the call and callback classes beside them.

                    {{entries}}

                    private {{name}}() {
                    }
                }
                """)
                .with("package", Packages.GENERATED)
                .with("imports", Template.join(imports, "\n"))
                .with("side", side == Side.JVM ? "JVM" : "ART")
                .with("name", name)
                .with("bind", side == Side.JVM ? "Jvm" : "Art")
                .with("pump", pump(side).render())
                .with("entries", Template.join(entries, "\n\n"))
                .render();
    }

    private static Template pump(Side side) {
        if (side == Side.JVM)
            return Template.of("""
                    /**
                     * Native: performs every queued post and answer on this thread. Call it once per frame from the
                     * thread bound via {@link #bindMainThread()}; calling it from any other thread is undefined
                     * behavior.
                     */
                    @Native("bus::Dispatch::Pump")
                    public static native void pump();

                    /**
                     * Binds the calling thread as the JVM pumping thread. Call once on the JVM main thread before
                     * pumping; calling {@link #pump()} from any other thread is undefined behavior.
                     */
                    public static void bindMainThread() {
                        mainThread = Thread.currentThread();
                    }

                    /** Whether the calling thread is the JVM pumping thread bound via {@link #bindMainThread()}. */
                    static boolean isMainThread() {
                        return Thread.currentThread() == mainThread;
                    }

                    /** Native: sleeps briefly until a new message arrives in the JVM mailbox. */
                    @Native("bus::Dispatch::WaitJvmMessage")
                    static native void waitForMessage(int millis);

                    /** Native: whether the JVM pump has stopped. */
                    @Native("bus::Waiters::IsJvmPumpStopped")
                    static native boolean isPumpStopped();

                    private static volatile Thread mainThread;
                    """);
        return Template.of("""
                /** Native: performs every queued call here, on the ART main thread. */
                @Native("bus::Dispatch::Drain")
                static native void drain();

                /** Whether the calling thread is the Android main thread. */
                static boolean isMainThread() {
                    return android.os.Looper.myLooper() == android.os.Looper.getMainLooper();
                }

                /** Native: sleeps briefly until a new message arrives in the ART mailbox. */
                @Native("bus::Dispatch::WaitArtMessage")
                static native void waitForMessage(int millis);

                /** Native: whether the ART pump has stopped. */
                @Native("bus::Waiters::IsArtPumpStopped")
                static native boolean isPumpStopped();

                /** Native: marks the ART pump stopped and clears queued calls. */
                @Native("bus::Waiters::Release")
                private static native void releaseWaiters();

                /** Called by native right after a call was queued, to wake the ART main thread up. */
                @UsedByNative(side = UsedByNative.Side.ART)
                @SuppressWarnings("unused")
                private static void postRequestPump() {
                    wake();
                }

                /** Starts the pump. Called once the activity exists. */
                public static void start() {
                    STARTED = true;
                    wake();
                }

                /**
                 * Stops the pump. Called once the activity is going away.
                 *
                 * <p>Nothing will perform the calls that are still queued, so any pending awaitable calls
                 * are released instead of waiting for an answer that cannot come.</p>
                 */
                public static void stop() {
                    STARTED = false;
                    HANDLER.removeCallbacks(PUMP);
                    releaseWaiters();
                    ArtCall.releasePending();
                }

                private static final long PUMP_SAFETY_MILLIS = 250L;

                private static final android.os.Handler HANDLER =
                        new android.os.Handler(android.os.Looper.getMainLooper());
                private static final Runnable PUMP = ArtBus::pumpArt;

                private static volatile boolean STARTED;

                private static void wake() {
                    if (!STARTED)
                        return;
                    HANDLER.removeCallbacks(PUMP);
                    HANDLER.post(PUMP);
                }

                private static void pumpArt() {
                    try {
                        drain();
                    } finally {
                        if (STARTED)
                            HANDLER.postDelayed(PUMP, PUMP_SAFETY_MILLIS);
                    }
                }
                """);
    }

    private static List<String> owners(List<Row> rows) {
        Set<String> found = new LinkedHashSet<>();
        for (Row row : rows) {
            if (row.owner.startsWith(Packages.GENERATED))
                continue;
            found.add(row.owner);
        }
        return new ArrayList<>(found);
    }
}
