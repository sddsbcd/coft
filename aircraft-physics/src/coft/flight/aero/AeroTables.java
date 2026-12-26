package coft.flight.aero;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 飞机包内的气动表集合：tableId -> AeroTable。
 * 加载后不可变；cell.tableId 是否有对应表由包装载层校验。
 */
public final class AeroTables {
    private final Map<String, AeroTable> byId;

    public AeroTables(Map<String, AeroTable> tables) {
        if (tables == null || tables.isEmpty()) {
            throw new IllegalArgumentException("气动表集合不能为空");
        }
        Map<String, AeroTable> copy = new LinkedHashMap<>();
        for (Map.Entry<String, AeroTable> e : tables.entrySet()) {
            String id = e.getKey();
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("气动表 id 不能为空");
            }
            if (e.getValue() == null) {
                throw new IllegalArgumentException("气动表不能为 null: " + id);
            }
            if (copy.put(id, e.getValue()) != null) {
                throw new IllegalArgumentException("气动表 id 重复: " + id);
            }
        }
        this.byId = Collections.unmodifiableMap(copy);
    }

    public int size() {
        return byId.size();
    }

    public boolean contains(String id) {
        return byId.containsKey(id);
    }

    public Set<String> ids() {
        return byId.keySet();
    }

    /**
     * 必须存在的表；未知 id 抛 IllegalArgumentException。
     */
    public AeroTable require(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("气动表 id 不能为空");
        }
        AeroTable table = byId.get(id);
        if (table == null) {
            throw new IllegalArgumentException("未知气动表: " + id);
        }
        return table;
    }
}
