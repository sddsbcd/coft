package coft.sim;

/**
 * 车内部件种类。损伤后果不是"扣血"，而是**改哪项能力**——
 * 每个条目直接对应一条现实后果，写代码时不用再猜。
 */
public enum PartKind {

    /** 车长（顶塔）；死 → 观瞄/指挥受影响（本模型折算为大幅降速的那一半）。 */
    CREW_COMMANDER(true, "车长"),
    /** 炮手；死 → 炮塔回转速度腰斩（别人顶上，慢）。 */
    CREW_GUNNER(true, "炮手"),
    /** 装填手；死 → 由车长接替，装填时间 ×1.6（现实流水线里最慢的岗位）。 */
    CREW_LOADER(true, "装填手"),
    /** 驾驶员；死 → 只能低速直行。 */
    CREW_DRIVER(true, "驾驶员"),

    /** 发动机；损 → 功率按剩余耐久比例掉。 */
    ENGINE(false, "发动机"),
    /** 变速箱/传动；毁 → 停车。 */
    TRANSMISSION(false, "变速箱"),
    /** 弹药架；被足够后效打中 → 殉爆，整车报废（现实里最主要的击杀方式）。 */
    AMMO_RACK(false, "弹药架"),
    /** 油箱；被足够后效打中 → 起火，烧够时间整车报废。 */
    FUEL_TANK(false, "油箱"),
    /** 履带；断一条 → 能直行不能转向，断两条 → 停车。 */
    TRACK(false, "履带"),
    /** 炮闩；毁 → 装填与击发全废。 */
    GUN_BREECH(false, "炮闩"),
    /** 炮管；毁 → 不能击发。 */
    GUN_BARREL(false, "炮管"),
    /** 炮塔环；损 → 回转速度按剩余耐久比例掉，毁 → 炮塔锁死。 */
    TURRET_RING(false, "炮塔环"),
    /** 观瞄；毁 → 瞄准散布放大。 */
    OPTICS(false, "观瞄"),
    /** 电台；毁 → 无影响（留给后续通信模块）。 */
    RADIO(false, "电台"),
    /** 未指定种类的通用内部结构。 */
    GENERIC(false, "结构件");

    /** 是否乘员（乘员耐久极低，一碰就失能；溢出能量优先扫乘员）。 */
    public final boolean crew;
    /** 中文名，日志与自检用。 */
    public final String label;

    /** 这些部件装在炮塔里，随炮塔旋转（驱动/发动机/油箱/履带不转）。 */
    public boolean turretMounted() {
        return this == CREW_GUNNER || this == CREW_LOADER || this == CREW_COMMANDER
                || this == GUN_BREECH || this == GUN_BARREL || this == TURRET_RING
                || this == OPTICS;
    }

    PartKind(boolean crew, String label) {
        this.crew = crew;
        this.label = label;
    }
}
