package coft.loop;

/**
 * 命令载体：一次分配、反复复用（复用实例 = 投递零垃圾，避免 GC 抖动被误判成"物理停转"）。
 *
 * 命令是"输入语义"的唯一表达：中枢只翻译输入、不解释物理；物理只消费命令、不回问中枢。
 * 字段一律裸类型，禁止塞任何引用进来（跨线程对象图 = 锁地狱的入口）。
 */
public final class Command {

    /** 命令种类：T1 只定最小集合。新增一律追加在末尾，老值不许改（回放日志要认号）。 */
    public static final int NONE = 0;
    public static final int THROTTLE = 1;   // a = 车号，b = 目标油门 [-1,1]（负 = 倒车）
    public static final int BRAKE = 2;      // a = 车号，b = 目标刹车 [0,1]
    public static final int STEER = 3;      // a = 车号，b = 转向 [-1,1]
    public static final int FIRE = 4;       // a = 车号，b = 期望炮口世界方位(rad)，c = 期望俯仰(rad)
                                            // T6 起：先驱动伺服到该指向，膛内有弹即击发；
                                            // 弹道方向 = 击发时炮塔**实际**指向（伺服没追上就偏着打出去）
    public static final int RELOAD = 5;     // a = 车号，b = 目标弹种下标（<0 或缺省 = 装当前弹种）
    public static final int PAUSE = 6;      // **中枢语义**（Hub.setPaused），物理侧不消费
    public static final int AIM = 7;
    public static final int RESET = 8;     // 调试：车辆回零复位        // a = 车号，b = 世界系方位(rad)，c = 俯仰(rad)
                                            // T6 起：只驱动伺服追踪瞄准线，不击发（FIRE 之前的"举枪"）
    public static final int AIRCRAFT_THROTTLE = 9;   // a = 飞机号，b = 目标油门 [0,1]
    public static final int AIRCRAFT_PITCH = 10;     // a = 飞机号，b = 俯仰命令 [-1,1]
    public static final int AIRCRAFT_ROLL = 11;      // a = 飞机号，b = 滚转命令 [-1,1]
    public static final int AIRCRAFT_YAW = 12;       // a = 飞机号，b = 偏航命令 [-1,1]
    public static final int AIRCRAFT_RESET = 13;     // a = 飞机号，b/c 忽略

    /** 投递时刻的步号（中枢时间源）；物理按序消费，确定性从这条线开始。 */
    public long tick;
    public int kind = NONE;
    public float a;
    public float b;
    public float c;

    public Command set(long tick, int kind, float a, float b, float c) {
        this.tick = tick;
        this.kind = kind;
        this.a = a;
        this.b = b;
        this.c = c;
        return this;
    }

    public void clear() {
        tick = 0L;
        kind = NONE;
        a = 0f;
        b = 0f;
        c = 0f;
    }

    @Override
    public String toString() {
        return "cmd(t=" + tick + " kind=" + kind + " " + a + "," + b + "," + c + ")";
    }
}
