package coft.app;

import coft.content.ContentStore;
import coft.content.Manifest;
import coft.content.Package;
import coft.content.PkgKind;
import coft.character.CharacterRig;
import coft.character.CharacterModel;
import coft.character.WeaponRig;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.sim.Ground;
import coft.sim.MapGround;

import java.nio.file.Path;

/**
 * 正式无渲染入口：包扫描 → 地图包 → 全局地面 → Hub/PhysicsWorker。
 *
 * 地图包缺失/损坏时只告警并保留兜底地面，不崩；载具包缺失才拒绝启动。
 * web-debug 仍是旁路，不依赖本入口。
 */
public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args.length > 0 ? args[0] : System.getProperty("user.dir"))
                .toAbsolutePath().normalize();
        String mapId = args.length > 1 ? args[1] : "test_range";
        Path vehicleDir = args.length > 2 ? Path.of(args[2]).toAbsolutePath().normalize() : null;

        ContentStore.Report report = ContentStore.load(root);
        report.print();

        ContentStore.Entry mapEntry = report.find(PkgKind.MAP, mapId);
        Package mapPkg = mapEntry == null ? null : mapEntry.pkg;
        if (mapPkg != null) {
            try {
                Ground.set(MapGround.load(mapPkg));
                System.out.println("COFT ground: map/" + mapPkg.id);
            } catch (Exception e) {
                System.out.println("COFT ground fallback: map/" + mapId + " 加载失败: " + e.getMessage());
            }
        } else {
            System.out.println("COFT ground fallback: 未找到地图包 map/" + mapId);
        }

        Package vehiclePkg = null;
        for (ContentStore.Entry e : report.entries) {
            if (e.pkg.kind == PkgKind.VEHICLE
                    && java.nio.file.Files.isRegularFile(e.pkg.root.resolve("vehicle.rig"))) {
                vehiclePkg = e.pkg;
                break;
            }
        }
        if (vehiclePkg == null
                && (vehicleDir == null
                || !java.nio.file.Files.isRegularFile(vehicleDir.resolve("vehicle.rig")))) {
            throw new IllegalStateException("没有可用的载具包: 请将载具包放到 "
                    + root.resolve("vehicles") + " 或通过第 3 个参数指定目录");
        }
        Path pack = vehiclePkg != null ? vehiclePkg.root : vehicleDir;

        CharacterRig characterRig = null;
        CharacterModel characterModel = null;
        WeaponRig weaponRig = null;
        ContentStore.Entry charEntry = report.find(PkgKind.CHARACTER, "human_standard");
        if (charEntry == null) {
            for (ContentStore.Entry e : report.entries) {
                if (e.pkg.kind == PkgKind.CHARACTER && e.pkg.rig != null) { charEntry = e; break; }
            }
        }
        if (charEntry != null && charEntry.pkg.rig != null) {
            try {
                characterRig = CharacterRig.parse(java.nio.file.Files.readString(charEntry.pkg.rig));
                Manifest cm = Manifest.find(charEntry.pkg.root);
                String modelRel = cm == null ? null : cm.get(Manifest.MODEL);
                String weaponRel = cm == null ? null : cm.get(Manifest.WEAPON);
                java.nio.file.Path modelFile = modelRel != null && !modelRel.isBlank()
                        ? charEntry.pkg.root.resolve(modelRel).normalize()
                        : charEntry.pkg.root.resolve("model.rig");
                if (java.nio.file.Files.isRegularFile(modelFile)) {
                    characterModel = CharacterModel.parse(java.nio.file.Files.readString(modelFile));
                }
                java.nio.file.Path weaponFile = null;
                String weaponId = weaponRel != null && !weaponRel.isBlank() ? weaponRel : "test_rifle";
                java.nio.file.Path wp = charEntry.pkg.root.resolve(weaponId).normalize();
                if (java.nio.file.Files.isRegularFile(wp)) {
                    weaponFile = wp;
                } else {
                    java.nio.file.Path wp2 = charEntry.pkg.root.resolve("weapons/" + weaponId + ".rig").normalize();
                    if (java.nio.file.Files.isRegularFile(wp2)) weaponFile = wp2;
                }
                if (weaponFile != null) {
                    weaponRig = WeaponRig.parse(weaponId, java.nio.file.Files.readString(weaponFile));
                }
                System.out.println("COFT character: character/" + charEntry.pkg.id
                        + " rig=" + charEntry.pkg.rig.getFileName()
                        + " model=" + (characterModel != null)
                        + " weapon=" + (weaponRig != null));
            } catch (Exception e) {
                System.out.println("COFT character fallback: " + e.getMessage());
            }
        } else {
            System.out.println("COFT character fallback: 未找到人物包 character/human_standard");
        }
        if (characterRig == null) {
            characterRig = CharacterRig.defaultInstance();
            System.out.println("COFT character: 内置默认（包缺省）");
        }
        if (characterModel == null) characterModel = CharacterModel.defaultInstance();
        if (weaponRig == null) weaponRig = WeaponRig.defaultInstance();

        Hub hub = new Hub();
        PhysicsWorker worker = PhysicsWorker.fromVehiclePack(hub, pack, 1, Ground.source(),
                characterRig, characterModel, weaponRig);
        if (!Boolean.getBoolean("coft.allowDefaults")) {
            for (int i = 0; i < worker.carCount(); i++) {
                var r = worker.rig(i);
                if (!r.armorFromPackage || !r.partsFromPackage) {
                    throw new IllegalStateException("载具包缺少显式 armor/part 段: " + pack
                            + "（离线测试可加 -Dcoft.allowDefaults=true）");
                }
            }
        }
        hub.start();
        worker.start();
        System.out.println("COFT headless: hub=" + Hub.THREAD_NAME + " physics=" + PhysicsWorker.THREAD_NAME
                + " vehicle=" + pack + " map=" + mapId);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            worker.stop();
            hub.stop();
        }, "coft-shutdown"));
        Thread.currentThread().join();
    }
}
