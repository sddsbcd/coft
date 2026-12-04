package coft.sim;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import coft.content.Manifest;
import coft.content.Package;
import coft.content.PkgKind;

/** 由地图包高度图 → GroundHeight；物理、人物、导航与网页视觉共用同一份数据。 */
public final class MapGround implements GroundHeight {
    private final int n;
    private final float size, minH, maxH, step;
    private final float[] h;

    private MapGround(int n, float size, float minH, float maxH, float[] h) {
        this.n = n; this.size = size; this.minH = minH; this.maxH = maxH;
        this.step = size / Math.max(1, n - 1);
        this.h = h;
    }

    /** 从 ContentStore 已识别的地图包加载；正式路径。 */
    public static MapGround load(Package pkg) throws IOException {
        if (pkg == null || pkg.kind != PkgKind.MAP) {
            throw new IOException("不是地图包: " + (pkg == null ? "null" : pkg.id));
        }
        Path meta = pkg.mapMeta != null ? pkg.mapMeta : pkg.root.resolve("meta.json");
        Path height = pkg.heightmap != null ? pkg.heightmap : pkg.root.resolve("heightmap.png");
        return loadFiles(meta, height);
    }

    /** 旧测试/调试路径：直接给目录，优先读 coft.pkg 中的文件字段。 */
    public static MapGround load(Path dir) throws IOException {
        Manifest m = Manifest.find(dir);
        if (m != null) {
            PkgKind kind = PkgKind.byKey(m.get(Manifest.KIND));
            if (kind != null && kind != PkgKind.MAP) {
                throw new IOException("不是地图包: kind=" + kind.key + " dir=" + dir);
            }
        }
        String metaName = m == null ? "meta.json" : m.get(Manifest.META);
        String heightName = m == null ? "heightmap.png" : m.get(Manifest.HEIGHTMAP);
        if (metaName == null || metaName.isEmpty()) metaName = "meta.json";
        if (heightName == null || heightName.isEmpty()) heightName = "heightmap.png";
        return loadFiles(dir.resolve(metaName), dir.resolve(heightName));
    }

    private static MapGround loadFiles(Path metaPath, Path heightPath) throws IOException {
        String meta = Files.readString(metaPath);
        int n = intProp(meta, "res", 257);
        float size = floatProp(meta, "worldSizeM", 512f);
        float minH = floatProp(meta, "minHeightM", 0f);
        float maxH = floatProp(meta, "maxHeightM", 1f);
        BufferedImage img = ImageIO.read(heightPath.toFile());
        if (img == null || img.getWidth() != n || img.getHeight() != n) {
            throw new IOException("heightmap 尺寸不符: "
                    + (img == null ? "null" : img.getWidth() + "x" + img.getHeight()) + " want " + n);
        }
        float[] hs = new float[n * n];
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                int v = img.getRaster().getSample(x, z, 0);
                hs[z * n + x] = minH + (v / 65535f) * (maxH - minH);
            }
        }
        return new MapGround(n, size, minH, maxH, hs);
    }

    private static int intProp(String s, String key, int def) {
        Matcher m = Pattern.compile("\\\"" + key + "\\\"\\s*:\\s*(-?\\d+)").matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) : def;
    }

    private static float floatProp(String s, String key, float def) {
        Matcher m = Pattern.compile("\\\"" + key + "\\\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").matcher(s);
        return m.find() ? Float.parseFloat(m.group(1)) : def;
    }

    @Override
    public float heightAt(float x, float z) {
        float fx = (x + size * 0.5f) / step;
        float fz = (z + size * 0.5f) / step;
        fx = Math.max(0f, Math.min(n - 1.001f, fx));
        fz = Math.max(0f, Math.min(n - 1.001f, fz));
        int x0 = (int) fx, z0 = (int) fz;
        int x1 = Math.min(n - 1, x0 + 1), z1 = Math.min(n - 1, z0 + 1);
        float tx = fx - x0, tz = fz - z0;
        float a = h[z0 * n + x0], b = h[z0 * n + x1];
        float c = h[z1 * n + x0], d = h[z1 * n + x1];
        return (a * (1 - tx) + b * tx) * (1 - tz) + (c * (1 - tx) + d * tx) * tz;
    }

    public float sizeM() { return size; }
    public float minHeightM() { return minH; }
    public float maxHeightM() { return maxH; }
}
