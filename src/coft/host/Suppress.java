package coft.host;

import java.util.Locale;

/**
 * 宿主渲染抑制点登记表。
 * M0 阶段 active=false，一个 MC 的绘制都不拦，只统计"如果能拦，会拦到几次"，
 * 用真实数字确定 M1 该在哪几个点切进去。
 */
public final class Suppress {

    public static final int P_TERRAIN = 0;
    public static final int P_ENTITIES = 1;
    public static final int P_BLOCK_ENTITIES = 2;
    public static final int P_PARTICLES = 3;
    public static final int P_WEATHER = 4;
    public static final int P_HAND = 5;
    public static final int P_GUI = 6;
    public static final int P_COUNT = 7;

    public static final String[] NAMES = {
            "terrain", "entities", "block_entities", "particles", "weather", "hand", "gui"
    };

    /** M1 起置 true 才真正拦掉宿主绘制；M0 恒 false。 */
    public static volatile boolean active = false;

    private static final int[] ENTERS = new int[P_COUNT];
    private static final int[] SKIPS = new int[P_COUNT];

    private Suppress() { }

    public static synchronized void enter(int point) {
        if (point >= 0 && point < P_COUNT) {
            ENTERS[point]++;
        }
    }

    /** 返回 true 表示"本次宿主绘制应被跳过"。 */
    public static synchronized boolean shouldSkip(int point) {
        if (point < 0 || point >= P_COUNT) {
            return false;
        }
        if (active) {
            SKIPS[point]++;
            return true;
        }
        return false;
    }

    public static synchronized void reset() {
        for (int i = 0; i < P_COUNT; i++) {
            ENTERS[i] = 0;
            SKIPS[i] = 0;
        }
    }

    public static synchronized int enters(int point) {
        return (point >= 0 && point < P_COUNT) ? ENTERS[point] : 0;
    }

    public static synchronized int skips(int point) {
        return (point >= 0 && point < P_COUNT) ? SKIPS[point] : 0;
    }

    public static synchronized String report() {
        StringBuilder sb = new StringBuilder("宿主渲染点统计 [active=").append(active).append("] ");
        for (int i = 0; i < P_COUNT; i++) {
            if (i > 0) {
                sb.append(" | ");
            }
            sb.append(String.format(Locale.US, "%s enter=%d skip=%d", NAMES[i], ENTERS[i], SKIPS[i]));
        }
        return sb.toString();
    }
}
