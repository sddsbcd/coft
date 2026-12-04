package coft.render;

import java.util.Locale;

import coft.engine.batch.DrawList;
import coft.engine.batch.SubmitCounter;
import coft.engine.gl.Caps;
import coft.engine.gl.VertexFormat;
import coft.host.Bread;
import coft.host.Cfg;
import coft.host.Log;

/**
 * M0 渲染器：什么都不画，只证明三件事
 *   1) 我们拿到了帧边界（MC 的 swap 之后、下一次 poll 之前的空档）；
 *   2) 提交计数器在位，能报 submits / 上传 / 回读 / 帧时间 p50 p99；
 *   3) 顶点物理布局自检通过（v1 错位事故的回归门禁）。
 * 帧上不做任何 GL 调用，避免在 M0 引入未知状态污染宿主。
 */
public final class M0Renderer {

    private static volatile boolean inited;
    private static volatile Throwable initError;
    private static DrawList list;
    private static long frames;
    private static String layoutHex = "(未生成)";

    private M0Renderer() { }

    public static long frames() {
        return frames;
    }

    /** 由 HookBridge 在 Glfw swap 之后调用（GL 线程）。 */
    public static void onHostFrame(long swapIndex) {
        try {
            if (!inited) {
                inited = true;
                init(swapIndex);
            }
            SubmitCounter.beginFrame();
            DrawList.Stats st = list.build();
            SubmitCounter.record(st);
            SubmitCounter.endFrame();
            frames++;
            if (Cfg.TRACE_FRAMES || (Cfg.REPORT_FRAMES > 0 && frames % Cfg.REPORT_FRAMES == 0)) {
                Log.line("[frame] " + SubmitCounter.report());
            }
        } catch (Throwable t) {
            Log.err("M0Renderer.onHostFrame#frame=" + frames, t);
        }
    }

    public static String summary() {
        return "M0Renderer{frames=" + frames + " inited=" + inited
                + " layout=" + layoutHex
                + " initError=" + (initError == null ? "none" : initError.toString()) + "}";
    }

    private static void init(long swapIndex) {
        Bread.begin("M0Renderer init");
        Log.hard("--- M0 渲染器上线（空渲染器：只计数，不画）---");
        Log.line("线程=" + Thread.currentThread().getName() + " swapIndex=" + swapIndex);
        Log.line("MC 已降级为宿主：M0 阶段不取消任何 MC 渲染，只旁观帧边界。");

        try {
            VertexFormat.V24.validate();
            Log.line("顶点格式 " + VertexFormat.V24 + " 自检通过");
            layoutHex = selfCheckLayout();

            Caps.Info caps = Caps.probe();
            for (String s : Caps.lines(caps)) {
                Log.line("caps | " + s);
            }
        } catch (Throwable t) {
            initError = t;
            Log.err("M0Renderer.init", t);
        }

        list = new DrawList();
        Log.line("提交清单已就位（M0 空清单）：" + list.build());
        Log.line("提交计数器就位：" + SubmitCounter.report());
        Bread.done("M0Renderer init");
        Log.hard("--- M0 空渲染器就绪：等 " + Cfg.REPORT_FRAMES + " 帧看 p50/p99 报告 ---");
    }

    /** 造一个盒子过一遍写->解链路，打印首顶点原始字节，真机上也能肉眼核 offset。 */
    private static String selfCheckLayout() {
        coft.engine.batch.MeshBuilder mb = new coft.engine.batch.MeshBuilder(VertexFormat.V24);
        mb.slot(0, "selfcheck");
        mb.box(0, 0f, 0f, 0f, 1f, 1f, 1f, 1f, 0xFFFFFFFF);
        coft.engine.batch.MeshBuilder.Result r = mb.finish();
        byte[] data = mb.bytesOf(0);
        float[] v0 = VertexFormat.decode(data, 0);
        String hex = VertexFormat.firstVertexHex(data);
        String msg = String.format(Locale.US,
                "布局自检: %s | 槽=%d verts=%d tris=%d 退化=%d bytes=%d | 首顶点解出 pos=(%.3f,%.3f,%.3f) uv=(%.3f,%.3f)",
                hex, r.slotCount, r.verts, r.tris, r.degenerate, r.bytes, v0[0], v0[1], v0[2], v0[3], v0[4]);
        Log.line(msg);
        return hex;
    }
}
