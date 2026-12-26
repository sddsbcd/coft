package coft.tools;

import java.util.ArrayList;
import java.util.List;

import coft.engine.batch.DrawList;
import coft.engine.batch.MeshBuilder;
import coft.engine.gl.VertexFormat;
import coft.engine.model.VehicleBodyParser;
import coft.engine.model.VehicleBuilder;
import coft.engine.model.VehicleFleet;
import coft.engine.scene.Camera;
import coft.engine.terrain.TerrainGrid;
import coft.host.Cfg;

/**
 * M2 后半自检：载具入场。
 *
 * 门禁三件事：
 *   1) 丢包即识别 —— body 文本 → Spec，非法值必须当场带行号报错；
 *   2) 单车几何干净 —— 8 槽内、无退化三角形、字节能按 V24 读回；
 *   3) 车队提交解耦 —— 30 台基线 240（贴满预算），实例化后必须掉一个数量级。
 */
public final class M2VehicleSelfTest {

    private static int pass;
    private static int fail;
    private static final List<String> failures = new ArrayList<String>();

    private static final String STANDARD_BODY =
            "# 中坦\n"
            + "name = m4a3\n"
            + "hullL = 6.2\n"
            + "hullW = 3.0\n"
            + "hullH = 1.7\n"
            + "turretL = 2.8\n"
            + "turretW = 2.4\n"
            + "turretH = 0.9\n"
            + "gunLen = 4.5\n"
            + "gunRadius = 0.15\n"
            + "trackLen = 6.6\n"
            + "trackW = 0.72\n"
            + "trackH = 0.95\n"
            + "wheelsPerSide = 6\n"
            + "wheelRadius = 0.44\n"
            + "wheelThickness = 0.32\n"
            + "wheelSegments = 12\n"
            + "trackSegments = 16\n"
            + "colorHull = 0xFF6B6F5A\n"
            + "colorTurret = 7A7E68FF\n"
            + "colorGun = FF3C3F36\n"
            + "colorTrack = FF2E2E2E\n"
            + "colorWheel = FF4A4A4A\n"
            + "colorDetail = FF8A8A8A\n";

    public static void main(String[] args) {
        testParseFull();
        testParseCommentsAndUnknown();
        testParseErrors();
        testParseColors();
        testSeedDefaults();
        testSingleVehicleGeometry();
        testVertexBytesReadBack();
        testSlotOverflowThrows();
        testFleetBaseline();
        testFleetInstancedSameAngle();
        testFleetInstancedSpread();
        testWholeFleet();
        testTerrainPlusFleet();

        System.out.println();
        System.out.println("=== 结果：通过 " + pass + " / 失败 " + fail + " ===");
        if (fail > 0) {
            for (String f : failures) {
                System.out.println("  失败项：" + f);
            }
            System.exit(1);
        }
        System.out.println("M2 载具入场自检全部通过。");
    }

    private static void testParseFull() {
        System.out.println();
        System.out.println("[1] body 全字段解析");
        VehicleBuilder.Spec s = VehicleBodyParser.parse(STANDARD_BODY);
        check("name 解析正确", "m4a3".equals(s.name));
        check("hullL = 6.2", Math.abs(s.hullL - 6.2f) < 1e-4f, "实际 " + s.hullL);
        check("wheelsPerSide = 6", s.wheelsPerSide == 6);
        check("trackSegments = 16", s.trackSegments == 16);
        check("colorHull = 0xFF6B6F5A", s.argbHull == 0xFF6B6F5A,
                String.format("实际 %08X", s.argbHull));
        check("无未知字段", s.unknownFields == 0, "实际 " + s.unknownFields);
        check("规格通过 validate", s.validate());
    }

    private static void testParseCommentsAndUnknown() {
        System.out.println();
        System.out.println("[2] 注释 / 空行 / 未知字段");
        String text = "# 顶注\n"
                + "\n"
                + "name = sample_vehicle\n"
                + "hullL = 6.4   # 行尾注释\n"
                + "armorFront = 120\n"
                + "shellType = apcr\n";
        VehicleBuilder.Spec s = VehicleBodyParser.parse(text);
        check("行尾注释被切掉，hullL = 6.4", Math.abs(s.hullL - 6.4f) < 1e-4f, "实际 " + s.hullL);
        check("未知字段计数 = 2", s.unknownFields == 2, "实际 " + s.unknownFields);
        check("未知字段不影响已识别字段", "sample_vehicle".equals(s.name));
    }

    private static void testParseErrors() {
        System.out.println();
        System.out.println("[3] 非法输入必须带行号报错");
        check("hullL = 0 被拒", errOf("name = x\nhullL = 0\n", "第 2 行"));
        check("负尺寸被拒", errOf("name = x\nhullW = -3\n", "第 2 行"));
        check("缺 '=' 被拒", errOf("name = x\nhullL 6.5\n", "第 2 行"));
        check("段数低于 3 被拒", errOf("wheelSegments = 2\n", "第 1 行"));
        check("轮数越界被拒", errOf("wheelsPerSide = 40\n", "第 1 行"));
        check("非数字被拒", errOf("hullL = abc\n", "第 1 行"));
        check("缺值被拒", errOf("hullL =\n", "第 1 行"));
    }

    private static void testParseColors() {
        System.out.println();
        System.out.println("[4] 颜色写法");
        VehicleBuilder.Spec a = VehicleBodyParser.parse("colorHull = 0xFF6B6F5A\n");
        VehicleBuilder.Spec b = VehicleBodyParser.parse("colorHull = FF6B6F5A\n");
        check("0x 前缀与裸十六进制等价", a.argbHull == b.argbHull && a.argbHull == 0xFF6B6F5A);
        check("长度不足被拒", errOf("colorTurret = FFAA\n", "8 位"));
        check("非十六进制被拒", errOf("colorGun = FFZZZZZZ\n", "非十六进制"));
        check("'#' 前缀给明确提示", errOf("colorWheel = #FF4A4A4A\n", "注释作用"));
    }

    private static void testSeedDefaults() {
        System.out.println();
        System.out.println("[5] 缺省字段保留默认值");
        VehicleBuilder.Spec s = VehicleBodyParser.parse("name = partial\n");
        check("hullL 保持默认 6.5", Math.abs(s.hullL - 6.5f) < 1e-4f, "实际 " + s.hullL);
        check("colorHull 保持默认", s.argbHull == 0xFF6B6F5A);
        check("缺字段不等于写 0（validate 通过）", s.validate());
    }

    private static void testSingleVehicleGeometry() {
        System.out.println();
        System.out.println("[6] 单车几何");
        VehicleBuilder.Spec s = VehicleBodyParser.parse(STANDARD_BODY);
        MeshBuilder mb = VehicleBuilder.build(s);
        MeshBuilder.Result r = mb.finish();
        check("槽数 ≤ 8", r.slotCount <= Cfg.MAX_SLOTS, "实际 " + r.slotCount);
        check("槽数 = 8（可动件独立成槽）", r.slotCount == 8, "实际 " + r.slotCount);
        check("退化三角形 = 0", r.degenerate == 0, "实际 " + r.degenerate);
        boolean roomOk = true;
        StringBuilder per = new StringBuilder();
        for (int i = 0; i < Cfg.MAX_SLOTS; i++) {
            int v = mb.slotOf(i).verts();
            if (v > MeshBuilder.MAX_VERTS_PER_SLOT) {
                roomOk = false;
            }
            if (v > 0) {
                per.append(mb.slotOf(i).name).append("=").append(v).append(" ");
            }
        }
        check("每槽顶点 ≤ " + MeshBuilder.MAX_VERTS_PER_SLOT, roomOk);
        check("单车顶点为 4 位数量级", r.verts > 500 && r.verts < 10000, "实际 " + r.verts);
        System.out.println("       " + r + " | " + per.toString().trim());
    }

    private static void testVertexBytesReadBack() {
        System.out.println();
        System.out.println("[7] 顶点字节按 V24 读回");
        VehicleBuilder.Spec s = VehicleBodyParser.parse(STANDARD_BODY);
        MeshBuilder mb = VehicleBuilder.build(s);
        byte[] hull = mb.bytesOf(VehicleBuilder.S_HULL);
        float[] v0 = VertexFormat.decode(hull, 0);
        boolean finite = true;
        for (float f : v0) {
            if (!Float.isFinite(f)) {
                finite = false;
            }
        }
        check("首顶点 pos/uv 均为有限值", finite);
        check("首顶点 uv 非 NaN（v1 错位事故回归）", !Float.isNaN(v0[3]) && !Float.isNaN(v0[4]));
        int c0 = VertexFormat.decodeColor(hull, 0);
        check("首顶点颜色 = 车体原色", c0 == s.argbHull,
                String.format("期望 %08X 实际 %08X", s.argbHull, c0));
        check("字节数 = 顶点数 × 24", mb.slotOf(VehicleBuilder.S_HULL).bytes() == mb.slotOf(VehicleBuilder.S_HULL).verts() * 24);
    }

    private static void testSlotOverflowThrows() {
        System.out.println();
        System.out.println("[8] 单槽超限必须抛，不许静默截断");
        String body = "name = monster\nwheelsPerSide = 24\nwheelSegments = 64\n";
        boolean threw = false;
        String msg = "";
        try {
            MeshBuilder mb = VehicleBuilder.build(VehicleBodyParser.parse(body));
            mb.finish();
        } catch (IllegalStateException e) {
            threw = true;
            msg = String.valueOf(e.getMessage());
        }
        check("超限抛 IllegalStateException", threw);
        check("异常消息指出顶点超限", msg.contains("超限"), msg);
    }

    private static void testFleetBaseline() {
        System.out.println();
        System.out.println("[9] 30 台基线（每台独立 VBO）");
        VehicleBuilder.Spec s = VehicleBodyParser.parse(STANDARD_BODY);
        VehicleFleet.Score sc = VehicleFleet.score(s, VehicleFleet.line(30, 12f, 0f, false));
        System.out.println("       " + sc);
        check("基线提交 = 槽数 × 台数 = 240", sc.baselineSubmits == 240, "实际 " + sc.baselineSubmits);
        check("基线正好贴满预算 1000 内", sc.baselineSubmits <= Cfg.SUBMIT_BUDGET);
    }

    private static void testFleetInstancedSameAngle() {
        System.out.println();
        System.out.println("[10] 30 台同角度（实例化）");
        VehicleBuilder.Spec s = VehicleBodyParser.parse(STANDARD_BODY);
        VehicleFleet.Score sc = VehicleFleet.score(s, VehicleFleet.line(30, 12f, 0f, false));
        System.out.println("       " + sc);
        check("实例化提交 = 6 静态 + 2 可动 = 8", sc.instancedSubmits == 8, "实际 " + sc.instancedSubmits);
        check("相对基线省 ≥ 900‰", sc.savingPermille() >= 900, "实际 " + sc.savingPermille() + "‰");
    }

    private static void testFleetInstancedSpread() {
        System.out.println();
        System.out.println("[11] 30 台姿态分散（最坏分桶）");
        VehicleBuilder.Spec s = VehicleBodyParser.parse(STANDARD_BODY);
        VehicleFleet.Score sc = VehicleFleet.score(s, VehicleFleet.line(30, 12f, 0f, true));
        System.out.println("       " + sc);
        int worst = 6 + VehicleFleet.YAW_BUCKETS + VehicleFleet.PITCH_BUCKETS;
        check("提交 ≤ 静态6 + 方位32 + 俯仰16 = " + worst, sc.instancedSubmits <= worst,
                "实际 " + sc.instancedSubmits);
        check("仍远低于基线 240", sc.instancedSubmits < 240, "实际 " + sc.instancedSubmits);
    }

    private static void testWholeFleet() {
        System.out.println();
        System.out.println("[12] 全车队 164 台");
        VehicleBuilder.Spec s = VehicleBodyParser.parse(STANDARD_BODY);
        VehicleFleet.Score sc = VehicleFleet.score(s, VehicleFleet.line(164, 12f, 0f, true));
        System.out.println("       " + sc);
        check("提交与台数解耦（≤ 54）", sc.instancedSubmits <= 54, "实际 " + sc.instancedSubmits);
        check("上传字节比独立路径省 ≥ 95%", sc.vboInstancedBytes * 20 < sc.vboBaselineBytes,
                "独立 " + sc.vboBaselineBytes + " 实例化 " + sc.vboInstancedBytes);
        check("单车几何字节在 8~80KB 量级", sc.geomBytesPerVehicle > 8000 && sc.geomBytesPerVehicle < 80000,
                "实际 " + sc.geomBytesPerVehicle);
    }

    private static void testTerrainPlusFleet() {
        System.out.println();
        System.out.println("[13] 地形 + 30 台车（同帧预算）");
        VehicleBuilder.Spec s = VehicleBodyParser.parse(STANDARD_BODY);
        MeshBuilder mb = VehicleBuilder.build(s);

        Camera cam = new Camera(0f, 40f, 0f, 0f, -10f);
        cam.far = 200f;
        TerrainGrid grid = new TerrainGrid();
        DrawList dl = new DrawList();
        TerrainGrid.Frame f = grid.buildFrame(cam, dl);
        int terrainSubmits = f.stats.submits;

        VehicleFleet.register(dl, mb, VehicleFleet.line(30, 12f, 0f, false), 2_000_000);
        DrawList.Stats mixed = dl.build();
        int vehicleSubmits = mixed.submits - terrainSubmits;

        System.out.println("       " + mixed + "（地形 " + terrainSubmits + " + 载具 " + vehicleSubmits + "）");
        check("载具增量 = 8 次提交", vehicleSubmits == 8, "实际 " + vehicleSubmits);
        check("总提交 ≤ 预算 " + Cfg.SUBMIT_BUDGET, mixed.submits <= Cfg.SUBMIT_BUDGET,
                "实际 " + mixed.submits);
        check("地形块与载具块未混批（块号避让）", vehicleSubmits == 8);
    }

    private static boolean errOf(String text, String expectFragment) {
        try {
            VehicleBodyParser.parse(text);
            return false;
        } catch (IllegalArgumentException e) {
            String m = String.valueOf(e.getMessage());
            return m.contains(expectFragment);
        }
    }

    private static void check(String name, boolean ok) {
        check(name, ok, null);
    }

    private static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
            System.out.println("  [通过] " + name);
        } else {
            fail++;
            failures.add(name + (detail == null || detail.isEmpty() ? "" : "（" + detail + "）"));
            System.out.println("  [失败] " + name + (detail == null || detail.isEmpty() ? "" : " -> " + detail));
        }
    }

    private M2VehicleSelfTest() { }
}
