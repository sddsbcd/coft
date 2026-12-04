package coft.content;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 64 位 FNV-1a 指纹。用途只有一个：判断"包源变没变"，决定编译缓存还有效不有效。
 *
 * 不追求密码学强度——要的是"改一个字节必变"，以及跨平台的完全确定性
 * （同输入同指纹，不许受时间、路径分隔符、locale 影响）。
 */
public final class Hash64 {

    private static final long OFFSET = 0xcbf29ce484222325L;
    private static final long PRIME = 0x100000001b3L;

    private long h = OFFSET;

    public Hash64 reset() {
        h = OFFSET;
        return this;
    }

    /** 小端喂入：同一台机器同一份数据，进出的字节序恒定。 */
    public Hash64 put(long v) {
        for (int i = 0; i < 8; i++) {
            mix((byte) (v >>> (i * 8)));
        }
        return this;
    }

    public Hash64 put(byte[] b, int len) {
        for (int i = 0; i < len; i++) {
            mix(b[i]);
        }
        return this;
    }

    public Hash64 put(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        return put(b, b.length);
    }

    public long value() {
        return h;
    }

    private void mix(byte b) {
        h ^= (b & 0xffL);
        h *= PRIME;
    }

    /**
     * 对一组文件算指纹：相对路径 + 文件长度 + 文件内容，三者都进。
     * 调用方负责给一份**已排序**的清单，否则同内容不同顺序会得出不同指纹（这里不替调用方兜底，
     * 因为顺序本身也是包结构的一部分，静默排序反而会掩盖扫描层的错误）。
     */
    public static long ofFiles(Path root, List<Path> files) throws IOException {
        Hash64 hash = new Hash64();
        byte[] buf = new byte[8192];
        for (Path f : files) {
            String rel = root.relativize(f).toString().replace('\\', '/');
            hash.put(rel);
            long len = Files.size(f);
            hash.put(len);
            try (InputStream in = Files.newInputStream(f)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    hash.put(buf, n);
                }
            }
        }
        return hash.value();
    }
}
