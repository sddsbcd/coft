package coft.content;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.CRC32;

/**
 * 包内编译产物缓存。
 *
 * 产物落盘格式（大端，头固定 32 字节，自带描述，脱离引擎也能读）：
 *
 *   偏移  长度  内容
 *   0     4    magic "CFTC"
 *   4     2    格式版本
 *   6     2    头长度（=32，留给以后扩展）
 *   8     2    包类型 code（防"地图产物被载具读"）
 *   10    2    编译器版本
 *   12    4    flags（保留）
 *   16    8    源指纹
 *   24    4    payload 长度
 *   28    4    payload CRC32
 *   32    N    payload
 *
 * 失效判据按"先便宜后昂贵"排：magic → 格式版本 → 类型 → 编译器版本 → 源指纹 → 长度 → CRC。
 */
public final class PkgCache {

    public static final byte[] MAGIC = { 'C', 'F', 'T', 'C' };
    public static final int FORMAT_VER = 1;
    public static final int HEADER_LEN = 32;
    public static final int COMPILER_VER = 1;
    public static final String CACHE_DIR = ".coft-cache";
    public static final String EXT = ".cfp";

    /** payload 上限：防损坏头导致的巨型分配（正常单包只有几十 KB）。 */
    private static final int MAX_PAYLOAD = 64 * 1024 * 1024;

    public enum Status {
        OK, MISSING, BAD_MAGIC, BAD_FORMAT, KIND_MISMATCH, COMPILER_STALE, SOURCE_STALE, BAD_LEN, BAD_CRC, IO
    }

    public static final class Loaded {
        public final Status status;
        public final byte[] payload;
        public final String detail;

        Loaded(Status status, byte[] payload, String detail) {
            this.status = status;
            this.payload = payload;
            this.detail = detail;
        }

        public boolean ok() {
            return status == Status.OK;
        }
    }

    private PkgCache() { }

    public static Path fileFor(Package p) {
        return p.root.resolve(CACHE_DIR).resolve(p.id + EXT);
    }

    /** 读缓存并判定有效性。任何一步不匹配都返回对应状态，绝不抛异常。 */
    public static Loaded load(Package p, long sourceHash) {
        Path f = fileFor(p);
        try {
            if (!Files.isRegularFile(f)) {
                return new Loaded(Status.MISSING, null, "无产物");
            }
            long size = Files.size(f);
            if (size < HEADER_LEN || size > HEADER_LEN + MAX_PAYLOAD) {
                return new Loaded(Status.BAD_LEN, null, "文件长度 " + size);
            }
            byte[] all = Files.readAllBytes(f);
            ByteBuffer bb = ByteBuffer.wrap(all).order(ByteOrder.BIG_ENDIAN);
            for (int i = 0; i < 4; i++) {
                if (all[i] != MAGIC[i]) {
                    return new Loaded(Status.BAD_MAGIC, null, "magic 不符");
                }
            }
            int fmt = bb.getShort(4) & 0xffff;
            if (fmt != FORMAT_VER) {
                return new Loaded(Status.BAD_FORMAT, null, "产物格式 v" + fmt + "，需要 v" + FORMAT_VER);
            }
            int kindCode = bb.getShort(8) & 0xffff;
            if (kindCode != p.kind.code) {
                return new Loaded(Status.KIND_MISMATCH, null,
                        "产物类型 " + kindCode + "，包类型 " + p.kind.code);
            }
            int compiler = bb.getShort(10) & 0xffff;
            if (compiler != COMPILER_VER) {
                return new Loaded(Status.COMPILER_STALE, null, "编译器 v" + compiler + "，当前 v" + COMPILER_VER);
            }
            long hash = bb.getLong(16);
            if (hash != sourceHash) {
                return new Loaded(Status.SOURCE_STALE, null, "源指纹不符");
            }
            int len = bb.getInt(24);
            long crc = bb.getInt(28) & 0xffffffffL;
            if (len != all.length - HEADER_LEN || len <= 0) {
                return new Loaded(Status.BAD_LEN, null, "payload 长度 " + len + "，实际 " + (all.length - HEADER_LEN));
            }
            CRC32 c = new CRC32();
            c.update(all, HEADER_LEN, len);
            if (c.getValue() != crc) {
                return new Loaded(Status.BAD_CRC, null, "CRC 不符");
            }
            byte[] payload = new byte[len];
            System.arraycopy(all, HEADER_LEN, payload, 0, len);
            return new Loaded(Status.OK, payload, "命中");
        } catch (IOException e) {
            return new Loaded(Status.IO, null, e.toString());
        }
    }

    /**
     * 写回包内。返回 false = 写不了（目录只读/磁盘错），调用方据此走降级路径：产物只在内存里活着。
     * 先写 .tmp 再原子改名，避免"写一半崩了"留下半个产物被下次误判为损坏。
     */
    public static boolean store(Package p, long sourceHash, byte[] payload) {
        Path f = fileFor(p);
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        try {
            Files.createDirectories(f.getParent());
            CRC32 c = new CRC32();
            c.update(payload);
            ByteBuffer head = ByteBuffer.allocate(HEADER_LEN).order(ByteOrder.BIG_ENDIAN);
            head.put(MAGIC);
            head.putShort((short) FORMAT_VER);
            head.putShort((short) HEADER_LEN);
            head.putShort((short) p.kind.code);
            head.putShort((short) COMPILER_VER);
            head.putInt(0);
            head.putLong(sourceHash);
            head.putInt(payload.length);
            head.putInt((int) c.getValue());
            try (OutputStream out = Files.newOutputStream(tmp)) {
                out.write(head.array());
                out.write(payload);
            }
            try {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignore) {
                // 清不掉就留着，下一次写会被覆盖
            }
            return false;
        }
    }

    /** 只读探测：只用于诊断输出，判定本身以 store 的实际结果为准。 */
    public static boolean canWrite(Package p) {
        Path dir = p.root.resolve(CACHE_DIR);
        if (Files.isDirectory(dir)) {
            return Files.isWritable(dir);
        }
        return Files.isWritable(p.root);
    }

    /** 读 payload 前几个字节做诊断（不进正式路径）。 */
    public static int peekLength(Package p) {
        try {
            Path f = fileFor(p);
            if (!Files.isRegularFile(f)) {
                return -1;
            }
            try (InputStream in = Files.newInputStream(f)) {
                byte[] b = new byte[4];
                if (in.read(b) != 4) {
                    return -1;
                }
                return ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN).getInt();
            }
        } catch (IOException e) {
            return -1;
        }
    }
}
