package copper.bridge.gen.bus;

import copper.bridge.gen.Side;
import copper.bridge.gen.TypeRef;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One row of the bus: everything the generators need to know about it. */
final class Row {
    String name;
    String constant;
    Channel channel;
    Side ownerSide;
    /** The side that calls this row: for a handler the other side, for an answer the side that answers. */
    Side callSide;
    String owner;
    String method;
    String descriptor;
    /** Wire parameters only (never includes requestId or a generated callback responder). */
    final List<TypeRef> params = new ArrayList<>();
    final List<String> paramNames = new ArrayList<>();
    TypeRef result;
    boolean isStatic;
    /** Generated responder class FQN (e.g. {@code copper.bridge.gen.ShowFileChooserCallback}) when callbacks are
     *  declared explicitly; {@code null} otherwise. */
    String callbackClass;
    /** Auto-generated result answer row for a post without explicit callbacks; {@code null} otherwise. */
    Row resultAnswer;
    final List<Callback> callbacks = new ArrayList<>();

    int id;
    String enumName;

    boolean hasManualCallbacks() {
        return callbackClass != null;
    }

    /** The names the generated native entry and its stub use, one per wire parameter. */
    List<String> argNames() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < params.size(); i++)
            names.add("arg" + i);
        return names;
    }

    String paramCodes() {
        StringBuilder codes = new StringBuilder();
        for (TypeRef param : params)
            codes.append(param.code);
        return codes.toString();
    }

    /** Public wrapper parameters using the declaration's names. */
    String javaParams() {
        return parameterList(false);
    }

    /** Native entry parameters after {@code int kind} (and after {@code long request} for pumped rows). */
    String nativeParams() {
        StringBuilder text = new StringBuilder();
        if (channel.pumped())
            text.append("long request");
        String rest = parameterList(true);
        if (!rest.isEmpty()) {
            if (text.length() > 0)
                text.append(", ");
            text.append(rest);
        }
        return text.toString();
    }

    String jniParameters() {
        List<String> names = argNames();
        StringBuilder text = new StringBuilder();
        if (channel.pumped())
            text.append(", jlong request");
        for (int i = 0; i < params.size(); i++)
            text.append(", ").append(params.get(i).jni).append(' ').append(names.get(i));
        return text.toString();
    }

    String jniSignature() {
        return ", jclass, jint kind" + jniParameters();
    }

    String nativeReturnJava() {
        return channel.pumped() ? "void" : result.java;
    }

    String nativeReturnJni() {
        return channel.pumped() ? "void" : result.jni;
    }

    String jniAnswer() {
        String value = "answer." + result.jvalue;
        return result.object ? "(" + result.jni + ") " + value : value;
    }

    /** The rows keyed by their native entry name, so one signature is emitted once. */
    static Map<String, Row> shapes(List<Row> rows) {
        Map<String, Row> shapes = new LinkedHashMap<>();
        for (Row row : rows)
            shapes.putIfAbsent(row.entry(), row);
        return shapes;
    }

    private String parameterList(boolean positional) {
        List<String> names = positional ? argNames() : paramNames;
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < params.size(); i++) {
            if (text.length() > 0)
                text.append(", ");
            text.append(params.get(i).java).append(' ').append(names.get(i));
        }
        return text.toString();
    }

    /** The generated native that serves it: direct calls use {@code direct_*}, pumped rows use {@code post_*}. */
    String entry() {
        String codes = paramCodes();
        if (channel.pumped())
            return "post_" + (codes.isEmpty() ? "V" : codes);
        return "direct_" + (codes.isEmpty() ? "" : codes + "_") + result.code;
    }
}
