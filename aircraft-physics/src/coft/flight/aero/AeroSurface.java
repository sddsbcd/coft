package coft.flight.aero;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 一架飞机完整的气动表面数据：cell 列表 + blocker 列表。
 * 载入后只读；求解器可在初始化时转成数组/预计算表，热路径不碰这些集合。
 */
public final class AeroSurface {
    private final List<AeroCell> cells;
    private final List<AeroBlocker> blockers;

    public AeroSurface(List<AeroCell> cells, List<AeroBlocker> blockers) {
        if (cells == null || cells.isEmpty()) {
            throw new IllegalArgumentException("aero_surface 至少需要 1 个 cell");
        }
        if (blockers == null) {
            blockers = List.of();
        }
        this.cells = List.copyOf(cells);
        this.blockers = List.copyOf(blockers);

        Set<String> cellIds = new HashSet<>();
        for (AeroCell cell : this.cells) {
            if (!cellIds.add(cell.id())) {
                throw new IllegalArgumentException("重复的 cell id: " + cell.id());
            }
        }
        Set<String> blockerIds = new HashSet<>();
        for (AeroBlocker blocker : this.blockers) {
            if (!blockerIds.add(blocker.id())) {
                throw new IllegalArgumentException("重复的 blocker id: " + blocker.id());
            }
        }
    }

    public List<AeroCell> cells() {
        return cells;
    }

    public List<AeroBlocker> blockers() {
        return blockers;
    }

    public int cellCount() {
        return cells.size();
    }

    public int blockerCount() {
        return blockers.size();
    }
}
