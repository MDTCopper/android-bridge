package copper.bridge.gen.bus;

import copper.bridge.gen.Names;
import copper.bridge.gen.Packages;
import copper.bridge.gen.Side;
import copper.bridge.gen.Template;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes the Java half of the bus: kind ids, bus classes, call classes, and responder callback classes.
 */
final class JavaGen {
    private JavaGen() {
    }

    static void generate(BusProcessor processor) throws IOException {
        processor.writeJava(Packages.GENERATED, "Kinds", JavaKinds.of(processor));
        processor.writeJava(Packages.GENERATED, "JvmCall", JavaCall.of(processor, Side.JVM));
        processor.writeJava(Packages.GENERATED, "ArtCall", JavaCall.of(processor, Side.ART));
        processor.writeJava(Packages.GENERATED, "ArtBus", JavaBus.of(processor, Side.ART));
        processor.writeJava(Packages.GENERATED, "JvmBus", JavaBus.of(processor, Side.JVM));

        for (Row row : processor.rows()) {
            if (row.channel == Channel.POST && row.hasManualCallbacks())
                processor.writeJava(Packages.GENERATED, Names.callback(row.name), JavaCallback.of(row));
        }
    }

    /** All rows whose native entry is called from {@code side} (including manual answer rows). */
    static List<Row> nativeRowsFor(BusProcessor processor, Side side) {
        List<Row> rows = new ArrayList<>();
        for (Row row : processor.rows()) {
            if (row.callSide == side)
                rows.add(row);
        }
        return rows;
    }

    /** Direct and post calls made by {@code side} (emitted on {@code ArtCall} / {@code JvmCall}). */
    static List<Row> callRowsFor(BusProcessor processor, Side side) {
        List<Row> rows = new ArrayList<>();
        for (Row row : processor.rows()) {
            if (row.callSide == side && (row.channel == Channel.DIRECT || row.channel == Channel.POST))
                rows.add(row);
        }
        return rows;
    }

    static Template importLine(String type) {
        return Template.of("""
                import {{type}};
                """).with("type", type);
    }
}
