package coft.config.registry;

/** 不可变配置值：类型由 schema 决定，快照里不允许出现无类型字符串。 */
public final class ConfigValue {
    public enum Type { FLOAT, INT, BOOL, ENUM }

    private final Type type;
    private final float f;
    private final int i;
    private final boolean b;
    private final String token;

    private ConfigValue(Type type, float f, int i, boolean b, String token) {
        this.type = type; this.f = f; this.i = i; this.b = b; this.token = token;
    }

    public static ConfigValue ofFloat(float v) { return new ConfigValue(Type.FLOAT, v, 0, false, null); }
    public static ConfigValue ofInt(int v) { return new ConfigValue(Type.INT, 0f, v, false, null); }
    public static ConfigValue ofBool(boolean v) { return new ConfigValue(Type.BOOL, 0f, 0, v, null); }
    public static ConfigValue ofEnum(String token) { return new ConfigValue(Type.ENUM, 0f, 0, false, token); }

    public Type type() { return type; }
    public float asFloat() { return f; }
    public int asInt() { return i; }
    public boolean asBool() { return b; }
    public String asEnum() { return token; }

    public String render() {
        return switch (type) {
            case FLOAT -> Float.toString(f);
            case INT -> Integer.toString(i);
            case BOOL -> Boolean.toString(b);
            case ENUM -> token;
        };
    }
}
