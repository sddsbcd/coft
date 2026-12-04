package coft.content;

/**
 * 包类型。目录名决定默认类型，清单里的 kind 可以覆盖（但只允许覆盖成另一种已知类型）。
 *
 * code 写进编译产物的头里，用于"产物类型与包类型不匹配"的拦截——不许把地图产物当载具读。
 */
public enum PkgKind {

    VEHICLE("vehicle", "vehicles", 1),
    MAP("map", "maps", 2),
    CHARACTER("character", "characters", 3),
    /** 预留类型：飞机物理/包加载尚未接入，先让内容层能识别。 */
    AIRCRAFT("aircraft", "aircraft", 4);

    public final String key;
    public final String folder;
    public final int code;

    PkgKind(String key, String folder, int code) {
        this.key = key;
        this.folder = folder;
        this.code = code;
    }

    /** 按目录名取类型；不是已知目录返回 null。 */
    public static PkgKind byFolder(String folder) {
        for (PkgKind k : values()) {
            if (k.folder.equals(folder)) {
                return k;
            }
        }
        return null;
    }

    /** 按清单里的 kind 字段取值，unknown 返回 null（调用方决定是忽略还是报错）。 */
    public static PkgKind byKey(String key) {
        if (key == null) {
            return null;
        }
        String s = key.trim().toLowerCase();
        for (PkgKind k : values()) {
            if (k.key.equals(s) || k.folder.equals(s)) {
                return k;
            }
        }
        return null;
    }

    public static PkgKind byCode(int code) {
        for (PkgKind k : values()) {
            if (k.code == code) {
                return k;
            }
        }
        return null;
    }
}
