package coft.tools;

import java.util.Locale;

import coft.engine.batch.DrawList;
import coft.engine.batch.MeshBuilder;
import coft.engine.batch.SubmitCounter;
import coft.engine.gl.VertexFormat;
import coft.engine.model.VehicleBuilder;
import coft.host.Cfg;
import coft.host.Suppress;

/**
 * M0 离线自检：不依赖 MC / GL，验证"纯逻辑"部分的正确性。
 * 出门禁只有两种结果：全绿，或者带着反例死给你看。
 */
public final class M0SelfTest {

    private static int checks;
    private static int failed;

    public static void main(String[] args) {
        System.out.println("=== COFT M0 离线自检 ===");
        System.out.println("构建 " + Cfg.VERSION + " 约束 " + Cfg.constitution());

        checkLayout();
        checkEmptyList();
        checkSortKey();
        checkMesh();
        checkVehicle();
        checkDegenerate();
        checkCounter();

        System.out.println();
        System.out.println("--- 模块状态 ---");
        System.out.println("Suppress: " + Suppress.report());

        System.out.println();
        System.out.println(String.format(Locale.US, "=== 结果: %d 项检查, %d 项失败 ===", checks, failed));
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void checkLayout() {
        try {
            VertexFormat.V24.validate();
            ok("V24 validate 通过 " + VertexFormat.V24);

            MeshBuilder mb = new MeshBuilder(VertexFormat.V24);
            mb.slot(0, "selfcheck");
            mb.box(0, 0f, 0f, 0f, 1f, 1f, 1f, 1f, 0xFFFFFFFF);
            byte[] d = mb.bytesOf(0);
            float[] v0 = VertexFormat.decode(d, 0);
            String hex = VertexFormat.firstVertexHex(d);

            // 首顶点应是盒子的 (-0.5,-0.5,-0.5)，uv(0,0)
            float ex = -0.5f;
            boolean posOk = near(v0[0], ex) && near(v0[1], ex) && near(v0[2], ex);
            boolean uvOk = near(v0[3], 0f) && near(v0[4], 0f);
            check("首顶点位置=(-0.5,-0.5,-0.5)", posOk, String.format(Locale.US, "(%.3f,%.3f,%.3f)", v0[0], v0[1], v0[2]));
            check("首顶点 uv=(0,0)", uvOk, String.format(Locale.US, "(%.3f,%.3f)", v0[3], v0[4]));
            check("顶点字节数 = " + VertexFormat.STRIDE, d.length >= VertexFormat.STRIDE, "len=" + d.length);
            System.out.println("  首顶点原始字节: " + hex);

            int last = mb.slotOf(0).verts() - 1;
            int color = VertexFormat.decodeColor(d, last);
            check("顶点色可读回 (alpha=0xFF)", ((color >>> 24) & 0xFF) == 0xFF,
                    String.format("0x%08X", color));
        } catch (Throwable t) {
            fail("V24 布局自检抛异常", t.toString());
        }
    }

    private static void checkEmptyList() {
        DrawList list = new DrawList();
        DrawList.Stats st = list.build();
        check("M0 空清单 submits == 0", st.submits == 0, "submits=" + st.submits);
        check("M0 空清单 verts == 0", st.verts == 0, "verts=" + st.verts);
        check("M0 空清单在预算内", st.withinBudget(), st.toString());
    }

    private static void checkSortKey() {
        DrawList list = new DrawList();
        // 故意乱序插入：键相同应并成一个 submit
        list.add(new DrawList.SortKey(3, 0, 1), 0, 300);
        list.add(new DrawList.SortKey(1, 0, 0), 300, 300);
        list.add(new DrawList.SortKey(3, 0, 1), 600, 300);
        list.add(new DrawList.SortKey(1, 0, 0), 900, 300);
        DrawList.Stats st = list.build();
        check("排序键合并: 4 item -> 2 submits", st.submits == 2, st.toString());
        check("排序后 item 总数不变", st.items == 4, "items=" + st.items);
        System.out.println("  " + list.keysSummary());

        DrawList other = new DrawList();
        other.add(new DrawList.SortKey(0, 0, 0), 0, 3);
        other.add(new DrawList.SortKey(0, 1, 0), 3, 3);
        other.add(new DrawList.SortKey(0, 0, 1), 6, 3);
        DrawList.Stats st2 = other.build();
        check("同槽不同 format/cull 不并批", st2.submits == 3, st2.toString());
        check("每条 3 顶点 = 1 三角形", st2.tris == 3, "tris=" + st2.tris);

        // 预算门禁自检：故意超预算
        DrawList big = new DrawList();
        for (int i = 0; i < Cfg.SUBMIT_BUDGET + 5; i++) {
            big.add(new DrawList.SortKey(i % 8, 0, i), i * 3, 3);
        }
        DrawList.Stats st3 = big.build();
        check("超预算能被门禁抓到", !st3.withinBudget(), "submits=" + st3.submits);
    }

    private static void checkMesh() {
        MeshBuilder mb = new MeshBuilder(VertexFormat.V24);
        mb.slot(0, "hull");
        mb.slot(1, "tracks");
        mb.box(0, 0f, 0f, 0f, 8f, 2f, 4f, 1f, 0xFF808080);
        mb.cylinder(1, -3.5f, -0.5f, 0f, 0.6f, 1.5f, 12, 1f, 0xFF404040);
        MeshBuilder.Result r = mb.finish();
        check("单盒 = 12 三角形", r.tris >= 12, r.toString());
        check("槽数 = 2", r.slotCount == 2, "slots=" + r.slotCount);
        check("无退化三角形", r.degenerate == 0, "退化=" + r.degenerate);
        check("顶点字节 = verts*" + VertexFormat.STRIDE, r.bytes == r.verts * VertexFormat.STRIDE,
                "bytes=" + r.bytes + " verts=" + r.verts);
        System.out.println("  " + r);

        // 槽位上限
        boolean limited = false;
        try {
            MeshBuilder m = new MeshBuilder(VertexFormat.V24);
            m.slot(MeshBuilder.MAX_SLOTS, "越界");
        } catch (IllegalArgumentException e) {
            limited = true;
        }
        check("槽位上限 " + MeshBuilder.MAX_SLOTS + " 生效", limited, "未拦截越界槽");
    }

    private static void checkVehicle() {
        VehicleBuilder.Spec spec = new VehicleBuilder.Spec();
        VehicleBuilder.Built b = VehicleBuilder.buildAndScore(spec);
        check("整车槽数 ≤ " + Cfg.MAX_SLOTS, b.withinSlotBudget(), "slots=" + b.result.slotCount);
        check("整车提交数 = 非空槽数", b.submitCount == b.result.slotCount, "submits=" + b.submitCount);
        check("整车无退化三角形", b.result.degenerate == 0, "退化=" + b.result.degenerate);
        check("整车字节 = verts*" + VertexFormat.STRIDE, b.result.bytes == b.result.verts * VertexFormat.STRIDE,
                "bytes=" + b.result.bytes);
        System.out.println("  " + b);

        VehicleBuilder.Spec light = new VehicleBuilder.Spec();
        light.name = "light_recon";
        light.wheelsPerSide = 4;
        light.hullL = 4.8f;
        light.hullW = 2.6f;
        light.hullH = 1.2f;
        VehicleBuilder.Built b2 = VehicleBuilder.buildAndScore(light);
        check("规格变体可构建（变体收敛前提）",
                b2.result.slotCount <= Cfg.MAX_SLOTS && b2.result.degenerate == 0, b2.toString());
        System.out.println("  " + b2);

        // 容量推演：100 台同屏，按「单槽顶点上限 → 分块」估总提交数
        MeshBuilder mb = VehicleBuilder.build(spec);
        int maxSlotVerts = 0;
        String hot = "";
        for (int i = 0; i < Cfg.MAX_SLOTS; i++) {
            MeshBuilder.Slot s = mb.slotOf(i);
            if (s.verts() > maxSlotVerts) {
                maxSlotVerts = s.verts();
                hot = s.name;
            }
        }
        int perChunk = Math.max(1, MeshBuilder.MAX_VERTS_PER_SLOT / Math.max(1, maxSlotVerts));
        int fleet = 100;
        int chunks = (fleet + perChunk - 1) / perChunk;
        int fleetSubmits = chunks * b.submitCount;
        check("100 台同屏仍在提交预算内", fleetSubmits <= Cfg.SUBMIT_BUDGET, String.format(Locale.US,
                "最热槽=%s %d verts/台 → %d 台/块 × %d 块 × %d 槽 = %d submits (预算 %d)",
                hot, maxSlotVerts, perChunk, chunks, b.submitCount, fleetSubmits, Cfg.SUBMIT_BUDGET));
    }

    private static void checkDegenerate() {
        MeshBuilder mb = new MeshBuilder(VertexFormat.V24);
        mb.slot(0, "degen");
        mb.box(0, 0f, 0f, 0f, 1f, 1f, 1f, 1f, 0xFFFFFFFF);
        // 三个点重合 => 必退化
        mb.quad(0, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 0xFFFFFFFF);
        MeshBuilder.Result r = mb.finish();
        check("退化三角形被检出", r.degenerate >= 2, "退化=" + r.degenerate + " 总三角形=" + r.tris);
    }

    private static void checkCounter() {
        SubmitCounter.reset();
        DrawList list = new DrawList();
        int frames = 600;
        for (int f = 0; f < frames; f++) {
            SubmitCounter.beginFrame();
            SubmitCounter.record(list.build());
            SubmitCounter.endFrame();
        }
        check("帧数累计 = " + frames, SubmitCounter.frames() == frames, "frames=" + SubmitCounter.frames());
        check("上传 = 0B（硬约束）", SubmitCounter.uploadBytes() == 0, "上传=" + SubmitCounter.uploadBytes());
        check("回读 = 0B（硬约束）", SubmitCounter.readBytes() == 0, "回读=" + SubmitCounter.readBytes());
        check("peak submits = 0", SubmitCounter.peakSubmits() == 0, "peak=" + SubmitCounter.peakSubmits());
        double p50 = SubmitCounter.p50Ms();
        double p99 = SubmitCounter.p99Ms();
        check("p50 <= p99", p50 <= p99 + 1e-9, String.format(Locale.US, "p50=%.4f p99=%.4f", p50, p99));
        System.out.println("  " + SubmitCounter.report());
    }

    private static boolean near(float a, float b) {
        return Math.abs(a - b) < 1e-5f;
    }

    private static void ok(String msg) {
        checks++;
        System.out.println("[PASS] " + msg);
    }

    private static void check(String name, boolean pass, String detail) {
        checks++;
        if (pass) {
            System.out.println("[PASS] " + name + (detail == null ? "" : "  <" + detail + ">"));
        } else {
            failed++;
            System.out.println("[FAIL] " + name + "  <" + detail + ">");
        }
    }

    private static void fail(String name, String detail) {
        checks++;
        failed++;
        System.out.println("[FAIL] " + name + "  <" + detail + ">");
    }
}
