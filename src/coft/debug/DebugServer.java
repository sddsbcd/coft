package coft.debug;

import coft.loop.Command;
import coft.loop.Hub;
import coft.loop.PhysicsWorker;
import coft.sim.RigBody;
import coft.sim.MapGround;
import coft.sim.Ground;
import coft.sim.GroundHeight;
import coft.sim.TerrainGround;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * 独立物理调试桥：固定 60Hz 推进 PhysicsWorker，HTTP 读写。
 * 仅本地调试用；不是网络对局服务器。
 */
public final class DebugServer {
    private static final int PORT = 8092;
    private static final long TICK_NS = 16_666_667L;
    private static volatile Input input = new Input();
    private static volatile boolean reset;
    private static GroundHeight terrain = Ground.source();

    private DebugServer() {}

    public static void main(String[] args) throws Exception {
        Path pack = Path.of(args.length > 0 ? args[0] : "/home/coft/vehicles/_external/t34_85");
        GroundHeight ground = Ground.source();
        String mapArg = System.getProperty("coft.map", args.length > 1 ? args[1] : "");
        if (!mapArg.isEmpty()) {
            try {
                ground = MapGround.load(Path.of(mapArg));
                terrain = ground;
                Ground.set(ground);
                System.out.println("COFT debug map: " + mapArg);
            } catch (Exception e) {
                // 没地图包/坏地图不能拖垮物理：告警并回退默认地面。
                System.out.println("COFT map fallback: " + e.getMessage());
            }
        }
        Hub hub = new Hub();
        PhysicsWorker w = PhysicsWorker.fromVehiclePack(hub, pack, 1, ground);
        // 正式链路：Hub 是唯一时间源，物理线程自己追步；HTTP/控制线程绝不推进物理。
        hub.start();
        w.start();
        Thread ctrl = new Thread(() -> control(hub, w), "coft-debug-control");
        ctrl.setDaemon(true);
        ctrl.start();

        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        s.createContext("/health", ex -> send(ex, 200, "{\"ok\":true,\"port\":" + PORT + "}"));
        s.createContext("/state", ex -> send(ex, 200, stateJson(w, carParam(ex.getRequestURI()))));
        s.createContext("/input", ex -> { readInput(ex); send(ex, 200, "{\"ok\":true}"); });
        s.createContext("/log", ex -> {
            String msg = query(ex.getRequestURI()).getOrDefault("msg", "");
            System.out.println("[WEB] " + msg);
            send(ex, 200, "{\"ok\":true}");
        });
        s.createContext("/reset", ex -> { reset = true; System.out.println("[RESET] HTTP"); send(ex, 200, "{\"ok\":true}"); });
        s.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(3));
        s.start();
        System.out.println("COFT debug physics: http://127.0.0.1:" + PORT + "  pack=" + pack);
        Thread.currentThread().join();
    }

    /** 控制线程只投命令：物理输入不再直接写 RigBody，物理线程保持单写者。 */
    private static void control(Hub hub, PhysicsWorker w) {
        long next = System.nanoTime();
        while (true) {
            long now = System.nanoTime();
            if (now >= next) {
                Input in = input;
                int car = clampCar(w, in.car);
                RigBody b = w.body(car);
                if (reset) {
                    reset = false;
                    hub.submit(Command.RESET, car, 0f, 0f);
                    input = new Input();
                    in = input;
                }
                hub.submit(Command.THROTTLE, car, clamp(in.throttle), 0f);
                hub.submit(Command.BRAKE, car, clamp(in.brake), 0f);
                hub.submit(Command.STEER, car, clamp(in.steer), 0f);
                // 调试输入是相对车体炮塔角；命令接口是世界方位。
                hub.submit(Command.AIM, car, wrap180(b.yaw + in.turret), in.elev);
                next += TICK_NS;
                if (next < now) next = now + TICK_NS;   // 落后就丢时间，不把控制步长灌大
            } else {
                try { Thread.sleep(1); } catch (InterruptedException e) { return; }
            }
        }
    }

    private static String stateJson(PhysicsWorker w, int car) {
        car = clampCar(w, car);
        RigBody b = w.body(car);
        float terrainY = terrain.heightAt(b.x, b.z);
        StringBuilder wheels = new StringBuilder();
        for (coft.sim.Suspension sw : w.chassis(car).wheels) {
            if (wheels.length() > 0) wheels.append(',');
            wheels.append(String.format(java.util.Locale.ROOT,
                    "{\"fwd\":%.4f,\"side\":%.4f,\"r\":%.4f,\"comp\":%.4f,\"travel\":%.4f,\"contact\":%s}",
                    sw.localFwd, sw.localSide, sw.radius, sw.compression, sw.travel, sw.contact));
        }
        return String.format(java.util.Locale.ROOT,
                "{\"x\":%.4f,\"ground\":%.4f,\"z\":%.4f,\"yaw\":%.4f,\"pitch\":%.4f,\"roll\":%.4f,"
                        + "\"speed\":%.4f,\"turret\":%.4f,\"elev\":%.4f,\"step\":%d,\"wheels\":[%s]}",
                b.x, terrainY, b.z, b.yaw, w.chassis(car).pitch, w.chassis(car).roll,
                b.speed, w.gun(car).servo.yawDeg, w.gun(car).servo.elevDeg, w.currentStep(), wheels);
    }

    private static void readInput(HttpExchange ex) throws IOException {
        Map<String, String> q = query(ex.getRequestURI());
        Input in = input;
        in.throttle = parse(q.get("throttle"), in.throttle);
        in.steer = parse(q.get("steer"), in.steer);
        in.brake = parse(q.get("brake"), in.brake);
        if (q.containsKey("turretRate")) {
            in.rateMode = true;
            in.turretRate = parse(q.get("turretRate"), 0f);
        }
        in.turret = parse(q.get("turret"), in.turret);
        in.elev = parse(q.get("elev"), in.elev);
        if (q.containsKey("car")) {
            in.car = (int) parse(q.get("car"), in.car);
        }
        input = in;
    }

    private static Map<String, String> query(URI uri) {
        Map<String, String> m = new HashMap<>();
        String q = uri.getRawQuery();
        if (q == null) return m;
        for (String kv : q.split("&")) {
            int p = kv.indexOf('=');
            if (p > 0) {
                m.put(kv.substring(0, p), java.net.URLDecoder.decode(kv.substring(p + 1), StandardCharsets.UTF_8));
            }
        }
        return m;
    }

    private static void send(HttpExchange ex, int code, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }

    private static int carParam(URI uri) {
        return (int) parse(query(uri).get("car"), 0f);
    }

    private static int clampCar(PhysicsWorker w, int car) {
        if (car < 0 || car >= w.carCount()) return 0;
        return car;
    }

    private static float parse(String s, float def) {
        if (s == null) return def;
        try { return Float.parseFloat(s); } catch (NumberFormatException e) { return def; }
    }

    private static float clamp(float v) { return v < -1f ? -1f : (v > 1f ? 1f : v); }
    private static float wrap180(float v) { while (v > 180f) v -= 360f; while (v < -180f) v += 360f; return v; }

    private static final class Input {
        volatile float throttle, steer, brake, turret, elev, turretRate;
        volatile boolean rateMode;
        volatile int car;
    }
}
