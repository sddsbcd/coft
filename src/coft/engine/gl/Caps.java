package coft.engine.gl;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * GL 能力探测：只探"宪法"里关心的项，尤其是三项硬约束
 * （MDI / buffer_storage / timer_query）在真机上到底是什么状态。
 * 用反射调用 LWJGL，避免 M0 编译期就绑死 GL 版本。
 */
public final class Caps {

    public static final class Info {

        public String vendor = "?";
        public String renderer = "?";
        public String version = "?";
        public String glsl = "?";
        public int maxTextureSize;
        public int maxVertexAttribs;
        public int maxRenderbufferSize;
        public int major;
        public int minor;
        public boolean bufferStorage;
        public boolean multiDrawIndirect;
        public boolean timerQuery;
        public boolean computeShader;
        public boolean anisotropy;
        public boolean debugOutput;
        public String extSummary = "";
    }

    private Caps() { }

    public static Info probe() {
        Info i = new Info();
        i.vendor = str(0x1F00);
        i.renderer = str(0x1F01);
        i.version = str(0x1F02);
        i.glsl = str(0x8B8C);
        i.maxTextureSize = integer(0x0D33);
        i.maxVertexAttribs = integer(0x8869);
        i.maxRenderbufferSize = integer(0x84E8);

        String ext = str(0x1F03);
        i.extSummary = summarize(ext);

        parseVersion(i);
        i.bufferStorage = has(ext, i, 4, 4, "GL_ARB_buffer_storage");
        i.multiDrawIndirect = has(ext, i, 4, 3, "GL_ARB_multi_draw_indirect");
        i.timerQuery = has(ext, i, 3, 3, "GL_ARB_timer_query");
        i.computeShader = has(ext, i, 4, 3, "GL_ARB_compute_shader");
        i.anisotropy = has(ext, i, 0, 0, "GL_EXT_texture_filter_anisotropic");
        i.debugOutput = has(ext, i, 4, 3, "GL_KHR_debug");
        return i;
    }

    public static String[] lines(Info i) {
        List<String> out = new ArrayList<>();
        out.add("vendor=" + i.vendor);
        out.add("renderer=" + i.renderer);
        out.add("version=" + i.version + " (" + i.major + "." + i.minor + ") glsl=" + i.glsl);
        out.add(String.format(Locale.US, "maxTexture=%d maxAttribs=%d maxRb=%d",
                i.maxTextureSize, i.maxVertexAttribs, i.maxRenderbufferSize));
        out.add("硬约束核查: MDI=" + i.multiDrawIndirect + "(需false) buffer_storage=" + i.bufferStorage
                + "(需true) timer_query=" + i.timerQuery + "(需false)");
        out.add("ext: " + i.extSummary);
        return out.toArray(new String[0]);
    }

    private static void parseVersion(Info i) {
        try {
            String v = i.version == null ? "" : i.version;
            int idx = v.indexOf("ES");
            int start = idx >= 0 ? v.indexOf(' ', idx) + 1 : v.indexOf(' ') + 1;
            String num = v.substring(start).trim();
            int sp = num.indexOf(' ');
            if (sp > 0) {
                num = num.substring(0, sp);
            }
            String[] parts = num.split("\\.");
            if (parts.length >= 1) {
                i.major = Integer.parseInt(parts[0].trim());
            }
            if (parts.length >= 2) {
                i.minor = Integer.parseInt(parts[1].trim());
            }
        } catch (Throwable ignore) {
            // 版本串解析失败不影响硬约束判定（仍按扩展字符串判断）
        }
    }

    private static boolean has(String ext, Info i, int needMajor, int needMinor, String name) {
        if (ext != null && ext.contains(name)) {
            return true;
        }
        if (needMajor > 0 && needMajor < 3) {
            return false;
        }
        return i.major > needMajor || (i.major == needMajor && i.minor >= needMinor);
    }

    private static String summarize(String ext) {
        if (ext == null || ext.isEmpty()) {
            return "(未取到扩展串)";
        }
        String[] parts = ext.split("\\s+");
        StringBuilder sb = new StringBuilder("共 " + parts.length + " 项; 关注: ");
        boolean any = false;
        for (String p : parts) {
            if (p.contains("buffer_storage") || p.contains("multi_draw") || p.contains("timer_query")
                    || p.contains("vertex_array_object") || p.contains("map_buffer")
                    || p.contains("instanced_arrays") || p.contains("depth_texture")) {
                if (any) {
                    sb.append(", ");
                }
                sb.append(p);
                any = true;
            }
        }
        if (!any) {
            sb.append("(无命中)");
        }
        return sb.toString();
    }

    private static String str(int name) {
        try {
            Method m = Class.forName("org.lwjgl.opengl.GL11").getMethod("glGetString", int.class);
            Object r = m.invoke(null, name);
            return r == null ? "(null)" : r.toString();
        } catch (Throwable t) {
            return "(GL 未就绪: " + t.getClass().getSimpleName() + ")";
        }
    }

    private static int integer(int name) {
        try {
            Class<?> c = Class.forName("org.lwjgl.opengl.GL11");
            for (Method m : c.getMethods()) {
                if (m.getName().equals("glGetInteger") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == int.class) {
                    Object r = m.invoke(null, name);
                    if (r instanceof Integer) {
                        return (Integer) r;
                    }
                }
            }
        } catch (Throwable ignore) {
            // 落回 0
        }
        return 0;
    }
}
