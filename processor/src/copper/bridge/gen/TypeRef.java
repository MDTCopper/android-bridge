package copper.bridge.gen;

/** One value that may cross the bridge, described the way every generator and table needs it. */
public final class TypeRef {
    public final String canonical;
    public final String code;
    public final String descriptor;
    public final String java;
    public final String jni;
    public final String jvalue;
    public final boolean object;
    public final boolean isVoid;

    public TypeRef(String canonical, String code, String descriptor, String java, String jni, String jvalue,
            boolean object, boolean isVoid) {
        this.canonical = canonical;
        this.code = code;
        this.descriptor = descriptor;
        this.java = java;
        this.jni = jni;
        this.jvalue = jvalue;
        this.object = object;
        this.isVoid = isVoid;
    }

    public boolean isLong() {
        return "J".equals(code);
    }

    public String boxed() {
        switch (code) {
            case "Z": return "Boolean";
            case "B": return "Byte";
            case "C": return "Character";
            case "S": return "Short";
            case "I": return "Integer";
            case "J": return "Long";
            case "F": return "Float";
            case "D": return "Double";
            case "V": return "Void";
            default: return java;
        }
    }

    public String defaultValue() {
        switch (code) {
            case "Z": return "false";
            case "B": return "(byte) 0";
            case "C": return "(char) 0";
            case "S": return "(short) 0";
            case "I": return "0";
            case "J": return "0L";
            case "F": return "0.0f";
            case "D": return "0.0d";
            case "V": return "";
            default: return "null";
        }
    }

    public static int size(String code) {
        switch (code) {
            case "Z":
            case "B": return 1;
            case "C":
            case "S": return 2;
            case "J":
            case "D": return 8;
            default: return 4;
        }
    }
}
