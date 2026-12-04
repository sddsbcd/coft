package coft.engine.gl;

import java.util.Locale;

/**
 * 顶点格式。V24 = pos(vec3,float,off 0) + uv(vec2,float,off 12) + color(u32 ARGB,off 20)，stride 24。
 * 注意：12+8+4 = 24，stride 必须 24；早期写死 20 会让 color 压到 uv.v 上（v1 错位事故同款），
 * 已被 decode 自检当场抓获。这里存在的唯一目的就是把这类错位钉死在门禁里。
 */
public final class VertexFormat {

    public static final int STRIDE = 24;
    public static final int POS_OFFSET = 0;
    public static final int UV_OFFSET = 12;
    public static final int COLOR_OFFSET = 20;
    public static final int FLOATS_PER_VERTEX = 5;

    /** 排序键里的 format 位（同 vertex 布局才能合批）。 */
    public static final VertexFormat V24 = new VertexFormat("V24", STRIDE, POS_OFFSET, UV_OFFSET, COLOR_OFFSET, 0);

    public final String name;
    public final int stride;
    public final int posOffset;
    public final int uvOffset;
    public final int colorOffset;
    public final int ordinal;

    private VertexFormat(String name, int stride, int posOffset, int uvOffset, int colorOffset, int ordinal) {
        this.name = name;
        this.stride = stride;
        this.posOffset = posOffset;
        this.uvOffset = uvOffset;
        this.colorOffset = colorOffset;
        this.ordinal = ordinal;
    }

    /** 物理布局自检：任一字段错位直接抛，绝不让错位的 buffer 上台。 */
    public void validate() {
        if (stride != 24) {
            throw new IllegalStateException("V24 stride 必须是 24，实际 " + stride + "（v1 错位事故回归）");
        }
        if (posOffset != 0 || uvOffset != 12 || colorOffset != 20) {
            throw new IllegalStateException(String.format(Locale.US,
                    "V24 偏移非法: pos@%d uv@%d color@%d，应为 0/12/20", posOffset, uvOffset, colorOffset));
        }
        if (uvOffset - posOffset != 12 || colorOffset - uvOffset != 8 || stride - colorOffset != 4) {
            throw new IllegalStateException("V24 字段区间重叠或断裂（pos 12B / uv 8B / color 4B = 24B）");
        }
        if (stride % 4 != 0) {
            throw new IllegalStateException("V24 stride 必须 4 字节对齐，实际 " + stride);
        }
    }

    public boolean attributeAligned() {
        return posOffset % 4 == 0 && uvOffset % 4 == 0 && colorOffset % 4 == 0;
    }

    /** 解码第 i 个顶点为 [x,y,z,u,v]，M0 自检用。 */
    public static float[] decode(byte[] data, int vertexIndex) {
        int base = vertexIndex * STRIDE;
        if (base < 0 || base + STRIDE > data.length) {
            throw new IndexOutOfBoundsException("顶点越界: index=" + vertexIndex
                    + " base=" + base + " len=" + data.length);
        }
        float[] out = new float[FLOATS_PER_VERTEX];
        out[0] = readFloat(data, base + POS_OFFSET);
        out[1] = readFloat(data, base + POS_OFFSET + 4);
        out[2] = readFloat(data, base + POS_OFFSET + 8);
        out[3] = readFloat(data, base + UV_OFFSET);
        out[4] = readFloat(data, base + UV_OFFSET + 4);
        return out;
    }

    public static int decodeColor(byte[] data, int vertexIndex) {
        return readInt(data, vertexIndex * STRIDE + COLOR_OFFSET);
    }

    /** 打印首顶点原始字节，让真机日志里也能肉眼核对 offset。 */
    public static String firstVertexHex(byte[] data) {
        int n = Math.min(STRIDE, data.length);
        StringBuilder sb = new StringBuilder(n * 3 + 8);
        sb.append("hex[");
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(String.format(Locale.US, "%02X", data[i] & 0xFF));
        }
        sb.append(']');
        return sb.toString();
    }

    public static void writeFloat(byte[] buf, int off, float v) {
        writeInt(buf, off, Float.floatToRawIntBits(v));
    }

    public static float readFloat(byte[] buf, int off) {
        return Float.intBitsToFloat(readInt(buf, off));
    }

    public static void writeInt(byte[] buf, int off, int v) {
        buf[off] = (byte) (v & 0xFF);
        buf[off + 1] = (byte) ((v >>> 8) & 0xFF);
        buf[off + 2] = (byte) ((v >>> 16) & 0xFF);
        buf[off + 3] = (byte) ((v >>> 24) & 0xFF);
    }

    public static int readInt(byte[] buf, int off) {
        return (buf[off] & 0xFF)
                | ((buf[off + 1] & 0xFF) << 8)
                | ((buf[off + 2] & 0xFF) << 16)
                | ((buf[off + 3] & 0xFF) << 24);
    }

    @Override
    public String toString() {
        return String.format(Locale.US, "%s{stride=%d pos@%d uv@%d color@%d}", name, stride, posOffset, uvOffset, colorOffset);
    }

    /** 顶点写入器：写满即止，不扩容（M0 要的是确定性，不是方便）。 */
    public static final class Writer {

        private final byte[] buf;
        private int cursor;

        public Writer(int maxVerts) {
            if (maxVerts <= 0) {
                throw new IllegalArgumentException("maxVerts 必须 > 0");
            }
            this.buf = new byte[maxVerts * STRIDE];
        }

        public int count() {
            return cursor / STRIDE;
        }

        public int byteCount() {
            return cursor;
        }

        public int capacityVerts() {
            return buf.length / STRIDE;
        }

        public boolean hasRoom() {
            return cursor + STRIDE <= buf.length;
        }

        public byte[] array() {
            return buf;
        }

        public void vertex(float x, float y, float z, float u, float v, int argb) {
            if (!hasRoom()) {
                throw new IllegalStateException("顶点缓冲写满: " + count() + " verts");
            }
            writeFloat(buf, cursor + POS_OFFSET, x);
            writeFloat(buf, cursor + POS_OFFSET + 4, y);
            writeFloat(buf, cursor + POS_OFFSET + 8, z);
            writeFloat(buf, cursor + UV_OFFSET, u);
            writeFloat(buf, cursor + UV_OFFSET + 4, v);
            writeInt(buf, cursor + COLOR_OFFSET, argb);
            cursor += STRIDE;
        }
    }
}
