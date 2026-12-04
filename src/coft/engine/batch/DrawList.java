package coft.engine.batch;

import java.util.Arrays;
import java.util.Locale;

import coft.host.Cfg;

/**
 * 提交清单。排序键 = slot → format → cullBucket（开工第一件事，顺序不能反）。
 * 合批口径：排序后「连续且键完全相同的 item」并成一个 submit。
 */
public final class DrawList {

    /**
     * 排序键：材质槽 → 顶点格式 → 剔除桶 → 所属块（VBO）。
     * 块维度是必须的：只有同一块 VBO 里的东西才能一次 draw 出去，
     * 跨块的 item 哪怕槽/格式/剔除桶全一样，也各算一次提交。
     */
    public static final class SortKey implements Comparable<SortKey> {

        public final int slot;
        public final int format;
        public final int cullBucket;
        public final int block;

        public SortKey(int slot, int format, int cullBucket) {
            this(slot, format, cullBucket, 0);
        }

        public SortKey(int slot, int format, int cullBucket, int block) {
            this.slot = slot;
            this.format = format;
            this.cullBucket = cullBucket;
            this.block = block;
        }

        @Override
        public int compareTo(SortKey o) {
            if (slot != o.slot) {
                return Integer.compare(slot, o.slot);
            }
            if (format != o.format) {
                return Integer.compare(format, o.format);
            }
            if (cullBucket != o.cullBucket) {
                return Integer.compare(cullBucket, o.cullBucket);
            }
            return Integer.compare(block, o.block);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof SortKey)) {
                return false;
            }
            SortKey k = (SortKey) o;
            return slot == k.slot && format == k.format && cullBucket == k.cullBucket && block == k.block;
        }

        @Override
        public int hashCode() {
            return ((slot * 31 + format) * 31 + cullBucket) * 31 + block;
        }

        @Override
        public String toString() {
            return "slot" + slot + "/fmt" + format + "/cull" + cullBucket + "/blk" + block;
        }
    }

    public static final class Item {

        public final SortKey key;
        public final int first;
        public final int count;

        public Item(SortKey key, int first, int count) {
            this.key = key;
            this.first = first;
            this.count = count;
        }
    }

    /** 一帧的提交统计。submits 是唯一的核心指标。 */
    public static final class Stats {

        public final int items;
        public final int submits;
        public final int verts;
        public final int tris;
        public final int degenerate;
        public final int bytes;

        Stats(int items, int submits, int verts, int tris, int degenerate, int bytes) {
            this.items = items;
            this.submits = submits;
            this.verts = verts;
            this.tris = tris;
            this.degenerate = degenerate;
            this.bytes = bytes;
        }

        public boolean withinBudget() {
            return submits <= Cfg.SUBMIT_BUDGET;
        }

        public boolean withinStretch() {
            return submits <= Cfg.SUBMIT_STRETCH;
        }

        @Override
        public String toString() {
            return String.format(Locale.US,
                    "items=%d submits=%d verts=%d tris=%d 退化=%d vboBytes=%d 预算=%d/%d",
                    items, submits, verts, tris, degenerate, bytes, submits, Cfg.SUBMIT_BUDGET);
        }
    }

    private static final int INITIAL_CAPACITY = 1024;

    private Item[] items = new Item[INITIAL_CAPACITY];
    private int size;
    private boolean sorted = true;

    public void add(SortKey key, int first, int count) {
        if (key == null) {
            throw new IllegalArgumentException("SortKey 不能为空");
        }
        if (size == items.length) {
            items = Arrays.copyOf(items, items.length * 2);
        }
        items[size++] = new Item(key, first, count);
        if (size >= 2 && items[size - 2].key.compareTo(key) > 0) {
            sorted = false;
        }
    }

    public int size() {
        return size;
    }

    public void clear() {
        size = 0;
        sorted = true;
    }

    public Stats build() {
        if (!sorted) {
            Arrays.sort(items, 0, size, (a, b) -> a.key.compareTo(b.key));
            sorted = true;
        }
        int submits = 0;
        int verts = 0;
        int tris = 0;
        int bytes = 0;
        SortKey prev = null;
        for (int i = 0; i < size; i++) {
            Item it = items[i];
            if (prev == null || !prev.equals(it.key)) {
                submits++;
                prev = it.key;
            }
            verts += it.count;
            tris += it.count / 3;
            bytes += it.count * coft.engine.gl.VertexFormat.STRIDE;
        }
        return new Stats(size, submits, verts, tris, 0, bytes);
    }

    public String keysSummary() {
        StringBuilder sb = new StringBuilder("keys[");
        for (int i = 0; i < size; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(items[i].key);
        }
        return sb.append(']').toString();
    }
}
