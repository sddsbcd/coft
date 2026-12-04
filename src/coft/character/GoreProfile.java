package coft.character;

/** 表现层血腥度；不影响权威逻辑、命中与存档。 */
public enum GoreProfile {
    OFF(0),
    BLOOD(1),
    FULL(2);

    private final int code;

    GoreProfile(int code) { this.code = code; }

    public int code() { return code; }

    public static GoreProfile fromCode(int code) {
        for (GoreProfile p : values()) if (p.code == code) return p;
        return OFF;
    }
}
