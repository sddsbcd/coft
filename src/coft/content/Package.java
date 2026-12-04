package coft.content;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 一个内容包（只读视图）。
 *
 * 关键约定：
 *   - 包**目录名 ≠ 包 id**，id 以清单为准，缺清单才退回目录名；
 *   - body（渲染几何规格）与 rig（物理数值规格）各自独立，可以只给一边；
 *   - sources 是参与指纹的全部文件（已排序），不含缓存目录自身。
 */
public final class Package {

    public final PkgKind kind;
    public final String id;
    public final String name;
    public final Path root;

    /** 清单文件，可为 null（无清单包）。 */
    public final Path manifestFile;
    /** 参与指纹的源文件，路径已排序。 */
    public final List<Path> sources;
    /** 渲染几何规格文件，可为 null。 */
    public final Path body;
    /** 物理数值规格文件，可为 null。 */
    public final Path rig;
    /** 地图包：高度图/元数据/视觉网格，可为 null。 */
    public final Path heightmap;
    public final Path mapMeta;
    public final Path visual;

    public final List<String> warnings = new ArrayList<String>();

    public Package(PkgKind kind, String id, String name, Path root, Path manifestFile,
                   List<Path> sources, Path body, Path rig,
                   Path heightmap, Path mapMeta, Path visual) {
        this.kind = kind;
        this.id = id;
        this.name = name;
        this.root = root;
        this.manifestFile = manifestFile;
        this.sources = sources;
        this.body = body;
        this.rig = rig;
        this.heightmap = heightmap;
        this.mapMeta = mapMeta;
        this.visual = visual;
    }

    public Path cacheFile() {
        return PkgCache.fileFor(this);
    }

    /** 包目录名（诊断用：用来抓"目录名 ≠ id"这类低级错）。 */
    public String folderName() {
        return root.getFileName().toString();
    }

    public String shortInfo() {
        return kind.key + "/" + id + " 源文件=" + sources.size()
                + " body=" + (body == null ? "-" : body.getFileName().toString())
                + " rig=" + (rig == null ? "-" : rig.getFileName().toString())
                + " map=" + (heightmap == null ? "-" : heightmap.getFileName().toString());
    }

    @Override
    public String toString() {
        return "Package[" + shortInfo() + "]";
    }
}
