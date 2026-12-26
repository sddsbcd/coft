package coft.flight.io;

import coft.content.Manifest;
import coft.flight.aero.AeroCell;
import coft.flight.aero.AeroSurface;
import coft.flight.aero.AeroTables;
import coft.flight.aircraft.AircraftSpec;
import coft.flight.controls.ControlSurfaceSpec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 飞机包读取入口。
 *
 * 解析 manifest、aero_surface.json、aero_tables.json 和 flight.json，并校验
 * 每个 cell 的 tableId 在气动表中存在、controlId 在 flight.json 的控制面集合
 * 中存在。
 */
public final class AircraftPackage {
    public final Path dir;
    public final String id;
    public final String name;
    public final Manifest manifest;
    public final AeroSurface surface;
    public final AeroTables tables;
    public final AircraftSpec spec;

    private AircraftPackage(Path dir, String id, String name, Manifest manifest,
                            AeroSurface surface, AeroTables tables, AircraftSpec spec) {
        this.dir = dir;
        this.id = id;
        this.name = name;
        this.manifest = manifest;
        this.surface = surface;
        this.tables = tables;
        this.spec = spec;
    }

    public static AircraftPackage load(Path dir) throws IOException {
        Path root = dir.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IOException("飞机包目录不存在: " + root);
        }

        Manifest manifest = Manifest.find(root);
        if (manifest == null) {
            throw new IOException("飞机包缺少 manifest.txt: " + root);
        }
        String kind = manifest.get(Manifest.KIND);
        if (kind == null || !"aircraft".equalsIgnoreCase(kind)) {
            throw new IOException("飞机包 kind 必须为 aircraft: " + root + " (kind=" + kind + ")");
        }

        Path flightFile = root.resolve("flight.json");
        if (!Files.isRegularFile(flightFile)) {
            throw new IOException("飞机包缺少 flight.json: " + flightFile);
        }
        Path aeroFile = root.resolve("aero_surface.json");
        if (!Files.isRegularFile(aeroFile)) {
            throw new IOException("飞机包缺少 aero_surface.json: " + aeroFile);
        }
        Path tablesFile = root.resolve("aero_tables.json");
        if (!Files.isRegularFile(tablesFile)) {
            throw new IOException("飞机包缺少 aero_tables.json: " + tablesFile);
        }

        AeroSurface surface = AeroSurfaceJson.load(aeroFile);
        AeroTables tables = AeroTablesJson.load(tablesFile);
        for (AeroCell cell : surface.cells()) {
            if (!tables.contains(cell.tableId())) {
                throw new IllegalArgumentException(
                        "飞机包气动表缺少 cell tableId 引用: cell=" + cell.id()
                                + " tableId=" + cell.tableId());
            }
        }
        AircraftSpec spec = FlightJson.load(flightFile);
        for (AeroCell cell : surface.cells()) {
            String controlId = cell.controlId();
            if (controlId != null && !hasControl(spec, controlId)) {
                throw new IllegalArgumentException(
                        "飞机包 cell controlId 未在 flight.json controls 中定义: cell="
                                + cell.id() + " controlId=" + controlId);
            }
        }

        String id = manifest.get(Manifest.ID);
        if (id == null || id.isBlank()) {
            id = root.getFileName().toString();
        }
        String name = manifest.get(Manifest.NAME);
        if (name == null || name.isBlank()) {
            name = id;
        }
        return new AircraftPackage(root, id, name, manifest, surface, tables, spec);
    }

    private static boolean hasControl(AircraftSpec spec, String controlId) {
        for (ControlSurfaceSpec control : spec.controls()) {
            if (control.id().equals(controlId)) {
                return true;
            }
        }
        return false;
    }
}
