/* COFT temporary debug view: T-34 mesh + armor plates + parts + FPS/stats. */
(() => {
  'use strict';
  const $ = (id) => document.getElementById(id);
  const HUD = $('hud'), MSG = $('msg');
  const P = '../vehicles/_external/t34_85/';
  const BUILD = 'v17-gun';
  let renderer, scene, camera, vehicleRoot, car, turretPivot, bodyMesh, turretMesh;
  let t90 = null, t90Turret = null, t90Mode = false, t90Tris = 0, t90Meshes = 0, t90Scan = false, t90Loading = false;
  let t90GunPivot = null, t90GunBaseZ = 0, gunRecoil = 0, physicsElev = 0, elevCommand = 0;
  let ammoBase = null, ammoLoading = false, shots = [], debris = [];
  let softTex = null, muzzleFx = [];
  let viewSpecs = [], viewAnchors = [], viewMarkers = [], viewAim = [], viewLocal = [], viewRoots = [], viewMode = 0, editView = 1, showViewDots = true;
  let suspGroup = null, showSusp = false, suspPoints = [], suspSel = -1, suspOffset = 0;
  let terrainMap = null, showMap = false, mapLoading = false;
  let trackPhase = 0;
  let driverRT = null, driverPostScene = null, driverPostCam = null, driverPostMat = null;
  let gunElevSign = 1, gunRecoilSign = 1;
  let physPrev = null, physNext = null, renderStep = 0;
  const t90TrackMats = [];
  const t90TrackMeshes = [];
  let trackChain = null, trackChainSides = [], showChain = false;
  let trackDeformGroup = null, trackDeformMeshes = [], showTrackDeform = true;
  let trackCfg = null, trackDeformBase = [];
  let wheelDeformMeshes = [], wheelRestComp = null, physWheels = null, wheelCfg = null;
  let hullArmor, turretArmor, hullParts, turretParts;
  let armorBoxes = [], partSpheres = [];
  let rig = null, rigText = '';
  let hullTris = 0, turretTris = 0;
  let showArmor = true, showParts = true, spin = false, wire = false, showHud = true;
  let turretYaw = 0;
  let driveYaw = 0, driveSpeed = 0, followCam = true, fwdSign = -1;
  let physicsMode = false, physOk = false, physState = null, physBusy = false, inputBusy = false;
  let turretCommand = 0, lastPoll = 0, lastSend = 0;
  const PHYS = 'http://127.0.0.1:8092';
  function report(msg) {
    try {
      fetch(PHYS + '/log?msg=' + encodeURIComponent(String(msg).slice(0, 700)),
        { cache: 'no-store' }).then(r => r.text()).catch(() => {});
    } catch (_) {}
  }
  const keys = Object.create(null), camTarget = new THREE.Vector3();
  let last = performance.now(), fps = 60, frameMs = 16.7, frames = 0, hudAt = 0;
  let yawCam = 0.75, pitchCam = 0.38, dist = 11;
  let dragging = false, lastX = 0, lastY = 0, downX = 0, downY = 0, movedPx = 0;
  const raycaster = new THREE.Raycaster();
  const pointerNdc = new THREE.Vector2();
  const VIEW_KEY = 'coft-debug-view-v1';
  try {
    const v = JSON.parse(sessionStorage.getItem(VIEW_KEY) || 'null');
    if (v) { yawCam = v.yaw ?? yawCam; pitchCam = v.pitch ?? pitchCam; dist = v.dist ?? dist; turretYaw = v.turret ?? turretYaw; turretCommand = turretYaw; }
  } catch (_) {}

  function saveView() {
    try { sessionStorage.setItem(VIEW_KEY, JSON.stringify({ yaw: yawCam, pitch: pitchCam, dist, turret: turretCommand })); } catch (_) {}
  }
  addEventListener('beforeunload', saveView);
  addEventListener('blur', () => { for (const k in keys) keys[k] = false; });
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) for (const k in keys) keys[k] = false;
    if (document.hidden && physicsMode) {
      fetch(PHYS + '/input?throttle=0&steer=0&brake=1&turret=0&elev=0', { cache: 'no-store' })
        .then(r => r.text()).catch(() => {});
    }
  });

  window.addEventListener('error', e => {
    report('error: ' + (e.message || e) + ' @' + (e.filename || '?') + ':' + (e.lineno || 0));
    if (MSG) { MSG.style.display = 'flex'; MSG.textContent = '运行错误: ' + (e.message || e); }
  });
  window.addEventListener('unhandledrejection', e => {
    report('promise: ' + (e.reason && (e.reason.stack || e.reason.message) || e.reason || '?'));
  });
  init();

  function init() {
    renderer = new THREE.WebGLRenderer({ antialias: true, powerPreference: 'high-performance' });
    renderer.setPixelRatio(Math.min(devicePixelRatio || 1, 2));
    renderer.setSize(innerWidth, innerHeight);
    renderer.outputEncoding = THREE.sRGBEncoding;
    document.body.appendChild(renderer.domElement);
    renderer.domElement.addEventListener('webglcontextlost', e => {
      e.preventDefault();
      report('webglcontextlost');
    }, false);

    scene = new THREE.Scene();
    scene.background = new THREE.Color(0x0b0f14);
    scene.fog = new THREE.Fog(0x0b0f14, 30, 70);

    camera = new THREE.PerspectiveCamera(38, innerWidth / innerHeight, 0.1, 200);
    scene.add(new THREE.HemisphereLight(0xbdd7ff, 0x223344, 1.35));
    const sun = new THREE.DirectionalLight(0xffffff, 2.0);
    sun.position.set(8, 14, 6); scene.add(sun);
    const rim = new THREE.DirectionalLight(0x557799, 0.8);
    rim.position.set(-10, 6, -8); scene.add(rim);

    const grid = new THREE.GridHelper(40, 40, 0x23384a, 0x162431);
    grid.position.y = -0.01; scene.add(grid);

    vehicleRoot = new THREE.Group(); vehicleRoot.name = 'vehicleRoot'; scene.add(vehicleRoot);
    car = new THREE.Group(); vehicleRoot.add(car);
    turretPivot = new THREE.Group(); car.add(turretPivot);
    hullArmor = new THREE.Group(); car.add(hullArmor);
    turretArmor = new THREE.Group(); turretArmor.position.set(0, 0, 0.5); turretPivot.add(turretArmor);
    hullParts = new THREE.Group(); car.add(hullParts);
    turretParts = new THREE.Group(); turretParts.position.set(0, 0, 0.5); turretPivot.add(turretParts);


    bindInput();
    probePhysics();
    animate();
    load();
  }

  async function load() {
    try {
      rigText = await (await fetch(P + 'vehicle.rig')).text();
      rig = parseRig(rigText);
      const loader = new THREE.OBJLoader();
      const body = await new Promise((res, rej) => loader.load(P + 'body.obj', res, undefined, rej));
      body.traverse(o => {
        if (o.isMesh) {
          o.material = new THREE.MeshStandardMaterial({ color: 0x6f7f72, roughness: .72, metalness: .25 });
          o.geometry.computeVertexNormals();
        }
      });
      const split = splitBody(body);
      buildArmorSurface(split.hullPos, split.turPos);
      bodyMesh = split.hull; car.add(bodyMesh);
      hullTris = split.hullTris; turretTris = split.turretTris;
      turretPivot.position.set(0, 0, -0.5);
      if (split.turret) { split.turret.position.set(0, 0, 0.5); turretPivot.add(split.turret); }
      buildOverlays();
      MSG.style.display = 'none';
      updateHud(true);
      if (!/[?&]t34(?:&|=|$)/.test(location.search)) loadT90();
    } catch (e) {
      MSG.textContent = '加载失败: ' + e.message;
      console.error(e);
    }
  }

  /** 在履带材质上叠一层随行驶距离移动的程序化花纹；不依赖贴图 UV。 */
  function installTrackShade(m) {
    if (!m || m.userData.trackShade) return;
    m.userData.trackShade = { value: 0 };
    m.onBeforeCompile = (shader) => {
      shader.uniforms.uTrackPhase = m.userData.trackShade;
      shader.vertexShader = 'varying vec3 vTrackLocal;\n' + shader.vertexShader.replace(
        '#include <begin_vertex>',
        '#include <begin_vertex>\n  vTrackLocal = position;'
      );
      shader.fragmentShader = 'uniform float uTrackPhase;\nvarying vec3 vTrackLocal;\n' + shader.fragmentShader.replace(
        '#include <map_fragment>',
        `#include <map_fragment>
  float tp = fract((vTrackLocal.z - uTrackPhase) * 1.25);
  float tread = smoothstep(0.18, 0.30, tp) * smoothstep(0.72, 0.56, tp);
  diffuseColor.rgb *= mix(1.0, 0.48, tread);`
      );
      m.userData.trackShader = shader;
    };
    m.customProgramCacheKey = () => 'coft-track-phase-v1';
    m.needsUpdate = true;
  }

  async function loadT90() {
    if (t90) { setT90Mode(true); return; }
    if (t90Loading) return;
    t90Loading = true;
    MSG.style.display = 'flex';
    MSG.textContent = '加载 T-90SM glTF…';
    try {
      const loader = new THREE.GLTFLoader();
      const gltf = await new Promise((res, rej) =>
        loader.load('models/T-90SM/scene.gltf', res, undefined, rej));
      const root = gltf && (gltf.scene || (gltf.scenes && gltf.scenes[0]));
      if (!root) {
        throw new Error('glTF 没有 scene；keys=' + (gltf ? Object.keys(gltf).join(',') : 'null'));
      }
      // 根节点 matrix 已把 Sketchfab 的 Z-up 转成 Y-up；不要再叠一次旋转。
      root.updateMatrixWorld(true);
      const box = new THREE.Box3().setFromObject(root);
      root.position.x -= (box.min.x + box.max.x) / 2;
      root.position.y -= box.min.y;
      root.position.z -= (box.min.z + box.max.z) / 2;
      root.traverse(o => {
        if (!o.isMesh) return;
        t90Meshes++;
        const g = o.geometry.index ? o.geometry.toNonIndexed() : o.geometry;
        t90Tris += (g.attributes.position ? g.attributes.position.count : 0) / 3;
        if (o.material) {
          o.material.side = THREE.DoubleSide;
          if (/track/i.test(o.material.name || '')) {
            if (o.material.map) {
              o.material.map.wrapS = THREE.RepeatWrapping;
              o.material.map.wrapT = THREE.RepeatWrapping;
            }
            installTrackShade(o.material);
            if (!t90TrackMats.includes(o.material)) t90TrackMats.push(o.material);
          }
        }
      });
      vehicleRoot.add(root);
      t90 = root;
      // 优先读一次性扫描器结果；没有 scan.json 才回退旧节点名。
      let scan = null;
      try { scan = await (await fetch('models/T-90SM/scan.json?v=3', { cache: 'no-store' })).json(); t90Scan = !!scan; } catch (_) {}
      let turretCfg = null;
      try { turretCfg = await (await fetch('models/T-90SM/turret.json?v=2', { cache: 'no-store' })).json(); } catch (_) {}
      const names = scan
        ? scan.parts.filter(p => p.role === 'turret' || p.role === 'gun').map(p => p.name)
        : ['Object_5', 'Object_7', 'Object_8'];
      t90Turret = new THREE.Group(); t90Turret.name = 't90Turret';
      const pv = new THREE.Vector3(0, 2.1, 0.6);
      let pivotSource = 'default';
      if (turretCfg && Array.isArray(turretCfg.pivot) && turretCfg.pivot.length === 3) {
        // 冷存值：已经是 vehicleRoot 局部坐标，不再经过世界/包围盒推导。
        pv.fromArray(turretCfg.pivot);
        pivotSource = 'turret.json';
      } else if (scan && scan.turretPivot) {
        // scan.json 的枢轴是原始世界坐标；root 被平移居中过，要加上 root.position。
        pv.set(scan.turretPivot[0], scan.turretPivot[1], scan.turretPivot[2]).add(root.position);
        pivotSource = 'scan.json';
      }
      t90Turret.position.copy(pv);
      report('TURRET PIVOT ' + pivotSource + ' local=' + pv.x.toFixed(3) + ',' + pv.y.toFixed(3) + ',' + pv.z.toFixed(3));
      vehicleRoot.add(t90Turret);    // 车根下的世界枢轴，随车移动
      root.updateMatrixWorld(true);
      t90Turret.updateMatrixWorld(true);
      // 按节点名挂整棵子树：GLTFLoader 可能把 Object_7 这类节点建成 Group，
      // 只挂 isMesh 会漏掉 Group 本身，机枪/子件就留在 HULL。
      const named = [];
      root.traverse(o => {
        if (o === root || o === t90Turret) return;
        if (names.some(n => o.name === n || o.name.startsWith(n + '.'))) named.push(o);
      });
      for (const o of named) {
        let p = o.parent, already = false;
        while (p) { if (p === t90Turret) { already = true; break; } p = p.parent; }
        if (!already) t90Turret.attach(o);
      }
      // 炮塔附近的小件（舱盖/观瞄/附加块/机枪）按世界包围盒补挂。
      // 先名字/scan.json，再用“座圈以上 + XZ 投影重叠率”兜底；不看单点中心。
      t90Turret.updateMatrixWorld(true);
      const tb = new THREE.Box3().setFromObject(t90Turret);
      const tdiag = tb.getSize(new THREE.Vector3()).length();
      const fp = ringFootprint(t90Turret);
      const ring = fp ? fp.minY : tb.min.y;
      const margin = Math.max(.04, tdiag * .012);
      const rx0 = (fp ? fp.x0 : tb.min.x) - margin, rx1 = (fp ? fp.x1 : tb.max.x) + margin;
      const rz0 = (fp ? fp.z0 : tb.min.z) - margin, rz1 = (fp ? fp.z1 : tb.max.z) + margin;
      const refArea = Math.max(1e-6, (rx1 - rx0) * (rz1 - rz0));
      const pending = [];
      root.traverse(o => {
        if (!o.isMesh || o.parent === t90Turret) return;
        const bb = new THREE.Box3().setFromObject(o);
        const sz = bb.getSize(new THREE.Vector3());
        if (bb.min.y < ring - Math.max(.08, tdiag * .012)) return; // 座圈以下不挂
        if (sz.x * sz.z > refArea * 1.35) return;                   // 大块车体装甲不硬吞
        const area = Math.max(1e-6, sz.x * sz.z);
        const ix = Math.max(0, Math.min(bb.max.x, rx1) - Math.max(bb.min.x, rx0));
        const iz = Math.max(0, Math.min(bb.max.z, rz1) - Math.max(bb.min.z, rz0));
        const ratio = (ix * iz) / area;
        const cx = (bb.min.x + bb.max.x) * .5, cz = (bb.min.z + bb.max.z) * .5;
        const inside = cx >= rx0 && cx <= rx1 && cz >= rz0 && cz <= rz1;
        if (ratio > .35 || (inside && ratio > .15)) pending.push(o);
      });
      for (const o of pending) t90Turret.attach(o);

      // 三角级拆分先关闭：它会误把 chasis.0 的车体顶甲边拆进炮塔。
      // 整件/Group 挂载 + 座圈枢轴保留；灰内窗如果回来，用拾取精确定位后再单点处理。
      const TRI_SPLIT = false;
      if (TRI_SPLIT) {
      t90Turret.updateMatrixWorld(true);
      const fp2 = ringFootprint(t90Turret) || fp;
      const tb2 = new THREE.Box3().setFromObject(t90Turret);
      const ring2 = fp2 ? fp2.minY : tb2.min.y;
      const mar2 = Math.max(.04, tdiag * .012);
      const x0 = (fp2 ? fp2.x0 : tb2.min.x) - mar2, x1 = (fp2 ? fp2.x1 : tb2.max.x) + mar2;
      const z0 = (fp2 ? fp2.z0 : tb2.min.z) - mar2, z1 = (fp2 ? fp2.z1 : tb2.max.z) + mar2;
      const v = new THREE.Vector3(), nv = new THREE.Vector3(), nm = new THREE.Matrix3();
      const splitList = [];
      root.traverse(o => {
        if (!o.isMesh || o.parent === t90Turret) return;
        let p = o; while (p && p !== scene) { if (p === t90Turret) return; p = p.parent; }
        const src = o.geometry.index ? o.geometry.toNonIndexed() : o.geometry;
        const pa = src.attributes.position, na = src.attributes.normal, ua = src.attributes.uv;
        if (!pa) return;
        const keepP = [], cutP = [], keepN = [], cutN = [], keepU = [], cutU = [];
        nm.getNormalMatrix(o.matrixWorld);
        for (let i = 0; i + 8 < pa.array.length; i += 9) {
          let cx = 0, cy = 0, cz = 0;
          for (let k = 0; k < 9; k += 3) {
            v.set(pa.array[i + k], pa.array[i + k + 1], pa.array[i + k + 2]).applyMatrix4(o.matrixWorld);
            cx += v.x; cy += v.y; cz += v.z;
          }
          cx /= 3; cy /= 3; cz /= 3;
          nv.set(na ? (na.array[i] + na.array[i + 3] + na.array[i + 6]) / 3 : 0,
                 na ? (na.array[i + 1] + na.array[i + 4] + na.array[i + 7]) / 3 : 1,
                 na ? (na.array[i + 2] + na.array[i + 5] + na.array[i + 8]) / 3 : 0).applyMatrix3(nm).normalize();
          const inRef = cx >= x0 && cx <= x1 && cz >= z0 && cz <= z1;
          const cut = inRef && cy >= ring2 - .02 && Math.abs(nv.y) < .80;
          const P = cut ? cutP : keepP, N = cut ? cutN : keepN, U = cut ? cutU : keepU;
          for (let k = 0; k < 9; k++) P.push(pa.array[i + k]);
          if (na) for (let k = 0; k < 9; k++) N.push(na.array[i + k]);
          if (ua) for (let k = 0; k < 6; k++) U.push(ua.array[(i / 9) * 6 + k]);
        }
        if (!cutP.length) return;
        // 原 mesh 保留未拆的三角
        if (keepP.length) {
          const g2 = new THREE.BufferGeometry();
          g2.setAttribute('position', new THREE.Float32BufferAttribute(keepP, 3));
          if (keepN.length) g2.setAttribute('normal', new THREE.Float32BufferAttribute(keepN, 3));
          if (keepU.length) g2.setAttribute('uv', new THREE.Float32BufferAttribute(keepU, 2));
          g2.computeVertexNormals();
          o.geometry = g2;
        } else {
          o.visible = false;
        }
        // 拆出的面：用世界矩阵放到场景，再 attach 到炮塔，保持世界位置
        const g3 = new THREE.BufferGeometry();
        g3.setAttribute('position', new THREE.Float32BufferAttribute(cutP, 3));
        if (cutN.length) g3.setAttribute('normal', new THREE.Float32BufferAttribute(cutN, 3));
        if (cutU.length) g3.setAttribute('uv', new THREE.Float32BufferAttribute(cutU, 2));
        g3.computeVertexNormals();
        const m = new THREE.Mesh(g3, o.material);
        m.matrixAutoUpdate = false;
        m.matrix.copy(o.matrixWorld);
        scene.add(m);
        splitList.push(m);
      });
      for (const m of splitList) t90Turret.attach(m);
      }

      // 优先使用扫描器给出的座圈枢轴；只有没有 scan.json 时才回退到几何启发式。
      // 启发式会随挂载/矩阵状态漂，不能作为固定数据的默认路径。
      if (pivotSource === 'default') {
        t90Turret = retargetTurretToRing(t90Turret);
      }

      // 炮管独立枢轴：Object_5 的尾部（+Z 端）作为耳轴，抬头/后坐都绕这里。
      const gunObj = t90Turret.getObjectByName('Object_5');
      if (gunObj) {
        t90Turret.updateMatrixWorld(true);
        const gb = new THREE.Box3().setFromObject(gunObj);
        // 不能假设 max.z 就是炮尾：glTF 根节点可能翻 Z。
        // 炮尾一定更靠近炮塔中心；取更近的那一端做耳轴。
        // 这个 glTF 的 Object_5 在世界 bbox 里 max.z 是炮口；炮尾在 min.z。
        // 直接取炮尾端做耳轴，不能再按“离中心近”猜。
        const zMin = gb.min.z;
        const hinge = new THREE.Vector3((gb.min.x + gb.max.x) * .5,
          (gb.min.y + gb.max.y) * .5, zMin);
        t90Turret.worldToLocal(hinge);
        t90GunPivot = new THREE.Group(); t90GunPivot.name = 't90GunPivot';
        t90GunPivot.position.copy(hinge);
        t90GunBaseZ = hinge.z;
        // 耳轴在 min.z（炮尾）；实测该模型正俯仰仍是 +X，之前跟枢轴一起反过头了。
        gunElevSign = 1;
        gunRecoilSign = -1;
        t90Turret.add(t90GunPivot);
        t90GunPivot.updateMatrixWorld(true);
        t90GunPivot.attach(gunObj);
      }

      try { await loadViews(); } catch (e) { console.warn('views', e); }
      try { await loadSuspensionVisual(); } catch (e) { console.warn('susp', e); }
      try { await buildTrackDeform(); } catch (e) { console.warn('deform', e); }
      try { await buildWheelDeform(); } catch (e) { console.warn('wheel', e); }
      setViewMode(0);

      setT90Mode(true);
      MSG.style.display = 'none';
      updateHud(true);
    } catch (e) {
      MSG.textContent = 'T-90 加载失败: ' + e.message;
      console.error(e);
    } finally {
      t90Loading = false;
    }
  }

  /** 座圈一圈：取炮塔里最大的网格，用它自身最低 0.15m 那一圈的包围盒中心。
   *  不能把所有炮塔件的最低点混在一起——尾部/储物箱会把中心带偏。 */
  function ringFootprint(group) {
    group.updateMatrixWorld(true);
    let best = null, bestCount = -1;
    group.traverse(o => {
      if (!o.isMesh || !o.geometry || !o.geometry.attributes.position) return;
      const n = o.geometry.attributes.position.count;
      if (n > bestCount) { bestCount = n; best = o; }
    });
    if (!best) return null;
    const a = best.geometry.attributes.position;
    const v = new THREE.Vector3();
    let minY = Infinity;
    for (let i = 0; i < a.count; i++) {
      v.fromBufferAttribute(a, i).applyMatrix4(best.matrixWorld);
      if (v.y < minY) minY = v.y;
    }
    let x0 = Infinity, x1 = -Infinity, z0 = Infinity, z1 = -Infinity;
    for (let i = 0; i < a.count; i++) {
      v.fromBufferAttribute(a, i).applyMatrix4(best.matrixWorld);
      if (v.y <= minY + .15) {
        x0 = Math.min(x0, v.x); x1 = Math.max(x1, v.x);
        z0 = Math.min(z0, v.z); z1 = Math.max(z1, v.z);
      }
    }
    if (!Number.isFinite(x0)) return null;
    return { minY, x0, x1, z0, z1, cx: (x0 + x1) * .5, cz: (z0 + z1) * .5 };
  }

  function retargetTurretToRing(old) {
    const fp = ringFootprint(old);
    if (!fp) return old;
    const center = new THREE.Vector3(fp.cx, fp.minY, fp.cz);
    const ng = new THREE.Group();
    vehicleRoot.worldToLocal(center);
    ng.position.copy(center);
    vehicleRoot.add(ng);
    ng.updateMatrixWorld(true);
    while (old.children.length) ng.attach(old.children[0]);
    if (old.parent) old.parent.remove(old);
    return ng;
  }

  // 视角绑定以 id 为准，避免数据/下标串绑：驾驶镜永远跟车体，炮手/炮口跟炮管，其余跟炮塔。
  function viewMount(v) {
    if (!v) return 'hull';
    if (v.id === 'driver') return 'hull';
    if (v.id === 'gunner' || v.id === 'muzzle') return 'gun';
    if (v.mount === 'hull') return 'hull';
    return 'turret';
  }

  /** 在指定子树里找离视角点最近的 mesh；空点/无 mesh 时回退到语义根。 */
  function nearestMesh(root, world) {
    if (!root) return null;
    let best = null, bestD = Infinity;
    root.updateMatrixWorld(true);
    root.traverse(o => {
      if (!o.isMesh || !o.geometry) return;
      const b = new THREE.Box3().setFromObject(o);
      const d = b.distanceToPoint(world);
      if (d < bestD) { bestD = d; best = o; }
    });
    return best;
  }

  function bindRoot(v) {
    const m = viewMount(v);
    // 显式语义根：驾驶员跟 vehicleRoot（车体运动根），炮手跟炮管枢轴，车长跟炮塔组。
    return m === 'gun' ? t90GunPivot : (m === 'turret' ? t90Turret : vehicleRoot);
  }

  /** 生成一张径向渐变软圆，烟/闪光共用，不依赖外部贴图。 */
  function softTexture() {
    if (softTex) return softTex;
    const c = document.createElement('canvas');
    c.width = c.height = 64;
    const g = c.getContext('2d');
    const grd = g.createRadialGradient(32, 32, 2, 32, 32, 31);
    grd.addColorStop(0, 'rgba(255,255,255,1)');
    grd.addColorStop(0.35, 'rgba(255,255,255,.75)');
    grd.addColorStop(1, 'rgba(255,255,255,0)');
    g.fillStyle = grd; g.fillRect(0, 0, 64, 64);
    softTex = new THREE.CanvasTexture(c);
    return softTex;
  }

  /** 炮口闪光 + 白烟；与 GLB 是否加载成功无关。 */
  function spawnMuzzleFx(pos, fwd) {
    const tex = softTexture();
    const flashMat = new THREE.SpriteMaterial({
      map: tex, color: 0xffd47a, transparent: true, opacity: 1,
      blending: THREE.AdditiveBlending, depthWrite: false, depthTest: false
    });
    const flash = new THREE.Sprite(flashMat);
    flash.position.copy(pos).addScaledVector(fwd, 0.35);
    flash.scale.setScalar(1.15);
    scene.add(flash);
    muzzleFx.push({ kind: 'flash', obj: flash, life: 0.08, max: 0.08, base: 1.15 });

    for (let i = 0; i < 9; i++) {
      const mat = new THREE.SpriteMaterial({
        map: tex, color: 0xdadada, transparent: true, opacity: 0.42,
        depthWrite: false, depthTest: true
      });
      const sp = new THREE.Sprite(mat);
      const p = pos.clone().addScaledVector(fwd, 0.25 + Math.random() * 0.5);
      p.x += (Math.random() - .5) * .55;
      p.y += (Math.random() - .5) * .35;
      p.z += (Math.random() - .5) * .55;
      sp.position.copy(p);
      sp.scale.setScalar(0.22 + Math.random() * 0.18);
      scene.add(sp);
      const v = fwd.clone().multiplyScalar(1.2 + Math.random() * 2.4);
      v.x += (Math.random() - .5) * 1.6;
      v.y += 0.35 + Math.random() * 0.9;
      v.z += (Math.random() - .5) * 1.6;
      muzzleFx.push({ kind: 'smoke', obj: sp, vel: v, life: 1.4 + Math.random() * .8, max: 2.2, grow: .55 + Math.random() * .35 });
    }
  }

  /** 3BM22：X 轴转到炮弹 -Z，居中缩放到约 0.56m。 */
  async function loadAmmo() {
    if (ammoBase || ammoLoading) return ammoBase;
    ammoLoading = true;
    try {
      const g = await new THREE.GLTFLoader().loadAsync('models/ammo/3bm22.glb');
      const raw = g.scene;
      raw.updateMatrixWorld(true);
      const box = new THREE.Box3().setFromObject(raw);
      const c = box.getCenter(new THREE.Vector3());
      const base = new THREE.Group();
      base.name = 'ammoBase';
      raw.position.sub(c);
      base.add(raw);
      base.rotation.y = Math.PI / 2;
      base.scale.setScalar(0.65);
      base.updateMatrixWorld(true);
      ammoBase = base;
      report('AMMO OK 3BM22');
      console.log('AMMO load');
    } catch (e) {
      console.warn('ammo load', e);
      report('AMMO LOAD FAIL ' + e.message);
    } finally {
      ammoLoading = false;
    }
    return ammoBase;
  }

  /** 炮口真实位置/前向：取炮管 Object_5 离耳轴最远的一端，不依赖手调视角点。 */
  function muzzleInfo() {
    if (t90GunPivot) {
      const gun = t90GunPivot.getObjectByName('Object_5');
      if (gun) {
        t90GunPivot.updateMatrixWorld(true);
        const b = new THREE.Box3().setFromObject(gun);
        let lx0 = Infinity, ly0 = Infinity, lz0 = Infinity;
        let lx1 = -Infinity, ly1 = -Infinity, lz1 = -Infinity;
        const p = new THREE.Vector3();
        for (const x of [b.min.x, b.max.x]) for (const y of [b.min.y, b.max.y]) for (const z of [b.min.z, b.max.z]) {
          p.set(x, y, z);
          t90GunPivot.worldToLocal(p);
          lx0 = Math.min(lx0, p.x); lx1 = Math.max(lx1, p.x);
          ly0 = Math.min(ly0, p.y); ly1 = Math.max(ly1, p.y);
          lz0 = Math.min(lz0, p.z); lz1 = Math.max(lz1, p.z);
        }
        const spanX = lx1 - lx0, spanY = ly1 - ly0, spanZ = lz1 - lz0;
        const local = new THREE.Vector3((lx0 + lx1) * .5, (ly0 + ly1) * .5, (lz0 + lz1) * .5);
        const localDir = new THREE.Vector3();
        if (spanX >= spanY && spanX >= spanZ) {
          local.x = Math.abs(lx1) >= Math.abs(lx0) ? lx1 : lx0;
          localDir.set(local.x >= 0 ? 1 : -1, 0, 0);
        } else if (spanY >= spanX && spanY >= spanZ) {
          local.y = Math.abs(ly1) >= Math.abs(ly0) ? ly1 : ly0;
          localDir.set(0, local.y >= 0 ? 1 : -1, 0);
        } else {
          local.z = Math.abs(lz1) >= Math.abs(lz0) ? lz1 : lz0;
          localDir.set(0, 0, local.z >= 0 ? 1 : -1);
        }
        const pos = t90GunPivot.localToWorld(local.clone());
        const q = new THREE.Quaternion();
        t90GunPivot.getWorldQuaternion(q);
        const dir = localDir.clone().applyQuaternion(q).normalize();
        if (dir.lengthSq() > .5) return { pos, dir };
      }
    }
    const i = viewSpecs.findIndex(v => v.id === 'muzzle');
    if (i >= 0 && viewRoots[i] && viewLocal[i]) {
      const pos = viewLocal[i].clone();
      viewRoots[i].localToWorld(pos);
      const q = new THREE.Quaternion();
      viewRoots[i].getWorldQuaternion(q);
      return { pos, dir: new THREE.Vector3(0, 0, -1).applyQuaternion(q) };
    }
    return { pos: new THREE.Vector3(0, 2, -5), dir: new THREE.Vector3(0, 0, -1) };
  }

  function muzzleWorld() { return muzzleInfo().pos; }

  function fireAmmo() {
    if (!t90Mode) return;
    const info = muzzleInfo();
    const pos = info.pos;
    const fwd = info.dir;
    spawnMuzzleFx(pos, fwd);   // 先出烟/闪光，GLB 加载失败也有效果
    gunRecoil = Math.min(.45, gunRecoil + .32);
    report(`FIRE dir=${fwd.x.toFixed(3)},${fwd.y.toFixed(3)},${fwd.z.toFixed(3)} pos=${pos.x.toFixed(2)},${pos.y.toFixed(2)},${pos.z.toFixed(2)}`);
    const spawn = () => {
      if (!ammoBase) return;
      const shot = ammoBase.clone(true);
      shot.position.copy(pos);
      shot.quaternion.setFromUnitVectors(new THREE.Vector3(0, 0, -1), fwd);
      scene.add(shot);
      shots.push({ obj: shot, vel: fwd.clone().multiplyScalar(320), life: 4, split: 0.12, splitDone: false });
    };
    if (ammoBase) spawn(); else loadAmmo().then(spawn);
  }

  function updateAmmo(dt) {
    for (let i = shots.length - 1; i >= 0; i--) {
      const s = shots[i]; s.life -= dt;
      if (!s.splitDone && s.life <= 4 - s.split) {
        s.splitDone = true;
        const drop = [];
        s.obj.traverse(o => {
          if (!o.isMesh) return;
          const n = (o.name || '').toLowerCase();
          if (n.includes('sabot') || n.includes('charge') || n.includes('cloth')) drop.push(o);
        });
        for (const o of drop) {
          scene.attach(o);
          const v = s.vel.clone().multiplyScalar(0.50 + Math.random() * 0.15);
          v.x += (Math.random() - .5) * 2.2;
          v.y += 1.0 + Math.random() * 1.4;
          v.z += (Math.random() - .5) * 1.2;
          debris.push({ obj: o, vel: v, spin: new THREE.Vector3((Math.random()-.5)*6, (Math.random()-.5)*6, (Math.random()-.5)*6), life: 3 });
        }
      }
      s.obj.position.addScaledVector(s.vel, dt);
      s.vel.y -= 9.81 * dt;
      if (s.life <= 0) { scene.remove(s.obj); shots.splice(i, 1); }
    }
    for (let i = debris.length - 1; i >= 0; i--) {
      const d = debris[i]; d.life -= dt;
      d.obj.position.addScaledVector(d.vel, dt);
      d.vel.y -= 9.81 * dt;
      d.obj.rotation.x += d.spin.x * dt;
      d.obj.rotation.y += d.spin.y * dt;
      d.obj.rotation.z += d.spin.z * dt;
      if (d.life <= 0) { scene.remove(d.obj); debris.splice(i, 1); }
    }
    for (let i = muzzleFx.length - 1; i >= 0; i--) {
      const f = muzzleFx[i]; f.life -= dt;
      if (f.kind === 'flash') {
        const t = Math.max(0, f.life / f.max);
        f.obj.material.opacity = t;
        f.obj.scale.setScalar(f.base * (1.6 - t * 0.6));
      } else {
        f.obj.position.addScaledVector(f.vel, dt);
        f.vel.multiplyScalar(Math.max(0, 1 - 1.8 * dt));
        f.vel.y += 0.35 * dt;
        f.obj.scale.addScalar(f.grow * dt);
        f.obj.material.opacity = 0.42 * Math.max(0, f.life / f.max);
      }
      if (f.life <= 0) { scene.remove(f.obj); f.obj.material.dispose(); muzzleFx.splice(i, 1); }
    }
  }

  /** 程序化测试地图：与 maps/test_range 同源，视觉独立于物理地形。 */
  async function loadTestMap() {
    if (mapLoading) return;
    if (terrainMap) {
      showMap = !showMap;
      terrainMap.visible = showMap;
      updateHud(true);
      return;
    }
    mapLoading = true;
    try {
      const text = await (await fetch('../maps/test_range/terrain.obj', { cache: 'no-store' })).text();
      const g = new THREE.OBJLoader().parse(text);
      g.name = 'testRange';
      g.traverse(o => {
        if (!o.isMesh) return;
        o.geometry.computeVertexNormals();
        o.material = new THREE.MeshStandardMaterial({ color: 0x667a55, roughness: 1, metalness: 0, side: THREE.DoubleSide });
        o.receiveShadow = true;
      });
      terrainMap = g;
      showMap = true;
      scene.add(g);
      console.log('MAP OK test_range');
      report('MAP OK test_range');
    } catch (e) {
      console.warn('map', e);
      report('MAP FAIL ' + e.message);
    } finally {
      mapLoading = false;
      updateHud(true);
    }
  }

  /** 读 suspension.json，画支撑点/带体中心线；仅调试显示，不参与物理。 */
  /** 物理速度驱动、按地形接触点变形的 3D 履带链节。 */
  function buildTrackChain() {
    if (!t90) return;
    const box = new THREE.Box3();
    t90TrackMeshes.length = 0;
    t90.traverse(o => {
      if (!o.isMesh || !o.material || !/track/i.test(o.material.name || '')) return;
      box.expandByObject(o);
      t90TrackMeshes.push(o);
    });
    if (box.isEmpty()) return;
    // 世界 bbox → vehicleRoot 局部
    const c = new THREE.Vector3();
    const lo = new THREE.Vector3(Infinity, Infinity, Infinity), hi = new THREE.Vector3(-Infinity, -Infinity, -Infinity);
    for (const x of [box.min.x, box.max.x]) for (const y of [box.min.y, box.max.y]) for (const z of [box.min.z, box.max.z]) {
      c.set(x, y, z); vehicleRoot.worldToLocal(c);
      lo.min(c); hi.max(c);
    }
    const z0 = lo.z + .06, z1 = hi.z - .06;
    const y0 = lo.y + .06, y1 = Math.min(hi.y - .08, y0 + 1.45);
    if (z1 - z0 < 1.5 || y1 - y0 < .25) return;
    const sideX = Math.abs(suspPoints.length ? suspPoints[0].side : 1.887);
    const width = Math.min(.62, Math.max(.42, (hi.x - lo.x) * .16));
    const linkLen = .36, thick = .10;
    const geo = new THREE.BoxGeometry(width, thick, linkLen);
    const mat = new THREE.MeshStandardMaterial({ color: 0x252b30, metalness: .65, roughness: .52 });
    const group = new THREE.Group(); group.name = 'trackChain3D';
    const dummy = new THREE.Object3D();
    const ray = new THREE.Raycaster();
    const down = new THREE.Vector3(0, -1, 0);
    const tmp = new THREE.Vector3();
    const count = 44;

    function groundLocal(x, z, fallback) {
      if (!terrainMap) return fallback;
      const origin = tmp.set(x, 4.0, z);
      vehicleRoot.localToWorld(origin);
      ray.set(origin, down);
      const hit = ray.intersectObject(terrainMap, true)[0];
      if (!hit) return fallback;
      const p = vehicleRoot.worldToLocal(hit.point.clone());
      return p.y + .06;
    }

    function makePath(x) {
      const pts = [];
      const N = 10;
      const yFront = groundLocal(x, z0, y0);
      const yRear = groundLocal(x, z1, y0);
      for (let i = 0; i <= N; i++) {
        const z = z0 + (z1 - z0) * i / N;
        pts.push({ y: groundLocal(x, z, y0), z });
      }
      const topY = Math.max(y1, yFront + .25, yRear + .25);
      // 后弧形：从接地后端抬到履带顶
      const rr = Math.max(.12, (topY - yRear) * .5);
      const ycR = (topY + yRear) * .5;
      for (let k = 1; k <= 10; k++) {
        const a = -Math.PI * .5 + Math.PI * k / 10;
        pts.push({ y: ycR + rr * Math.sin(a), z: z1 + rr * Math.cos(a) });
      }
      // 顶带：后 → 前
      for (let k = 1; k <= N; k++) {
        const z = z1 + (z0 - z1) * k / N;
        pts.push({ y: topY, z });
      }
      // 前弧形：顶 → 接地前端
      const rf = Math.max(.12, (topY - yFront) * .5);
      const ycF = (topY + yFront) * .5;
      for (let k = 1; k <= 10; k++) {
        const a = Math.PI * .5 - Math.PI * k / 10;
        pts.push({ y: ycF + rf * Math.sin(a), z: z0 + rf * Math.cos(a) });
      }
      const seg = [], cum = [0];
      for (let i = 0; i < pts.length - 1; i++) {
        const dy = pts[i + 1].y - pts[i].y, dz = pts[i + 1].z - pts[i].z;
        const l = Math.hypot(dy, dz);
        seg.push(l); cum.push(cum[i] + l);
      }
      return { pts, seg, cum, total: cum[cum.length - 1] };
    }

    function at(path, s) {
      s = ((s % path.total) + path.total) % path.total;
      let i = 0;
      while (i < path.seg.length - 1 && path.cum[i + 1] < s) i++;
      const l = Math.max(1e-6, path.seg[i]);
      const t = Math.min(1, Math.max(0, (s - path.cum[i]) / l));
      const a = path.pts[i], b = path.pts[i + 1];
      const dy = (b.y - a.y) / l, dz = (b.z - a.z) / l;
      return { y: a.y + (b.y - a.y) * t, z: a.z + (b.z - a.z) * t, ty: dy, tz: dz };
    }

    function addSide(x) {
      const inst = new THREE.InstancedMesh(geo, mat, count);
      inst.instanceMatrix.setUsage(THREE.DynamicDrawUsage);
      inst.frustumCulled = false;
      group.add(inst);
      trackChainSides.push({ mesh: inst, x, path: makePath(x) });
    }
    addSide(-sideX); addSide(sideX);

    function update() {
      for (const side of trackChainSides) {
        const path = makePath(side.x);
        for (let i = 0; i < count; i++) {
          const p = at(path, i * path.total / count + trackPhase);
          dummy.position.set(side.x, p.y, p.z);
          dummy.rotation.set(Math.atan2(p.ty, p.tz), 0, 0, 'XYZ');
          dummy.updateMatrix();
          side.mesh.setMatrixAt(i, dummy.matrix);
        }
        side.mesh.instanceMatrix.needsUpdate = true;
      }
    }
    group.userData.update = update;
    update();
    vehicleRoot.add(group);
    trackChain = group;
    for (const m of t90TrackMeshes) m.visible = !showChain;
    trackChain.visible = showChain && t90Mode;
    report('CHAIN 3D links=' + Math.round(count * 2) + ' side=' + sideX.toFixed(2));
  }

  function setChainVisible(on) {
    showChain = !!on;
    if (trackChain) trackChain.visible = showChain && t90Mode;
    for (const m of t90TrackMeshes) m.visible = !showChain;
    updateHud(true);
  }

  /** 读离线扫描结果；没有则回退到原网格 bbox（不崩）。 */
  async function loadTrackCfg() {
    try {
      const r = await fetch('../vehicles/_external/t90sm/track.json?v=1', { cache: 'no-store' });
      if (r.ok) trackCfg = await r.json();
    } catch (_) {}
  }

  /** 原履带几何 → vehicleRoot 局部的可变网格。上圆保持刚体，下方带按地面重排。 */
  async function buildTrackDeform() {
    if (!t90 || trackDeformGroup) return;
    await loadTrackCfg();
    t90TrackMeshes.length = 0;
    const worldBox = new THREE.Box3();
    t90.traverse(o => {
      if (!o.isMesh || !o.material || !/track/i.test(o.material.name || '')) return;
      t90TrackMeshes.push(o);
      worldBox.expandByObject(o);
    });
    if (!t90TrackMeshes.length || worldBox.isEmpty()) return;

    // bbox → vehicleRoot 局部（兼容物理首帧已转过的情况）
    const lo = new THREE.Vector3(Infinity, Infinity, Infinity);
    const hi = new THREE.Vector3(-Infinity, -Infinity, -Infinity);
    const c = new THREE.Vector3();
    for (const x of [worldBox.min.x, worldBox.max.x])
      for (const y of [worldBox.min.y, worldBox.max.y])
        for (const z of [worldBox.min.z, worldBox.max.z]) {
          c.set(x, y, z); vehicleRoot.worldToLocal(c); lo.min(c); hi.max(c);
        }
    const cfg = trackCfg && trackCfg.deform ? trackCfg : {
      bbox: { x0: lo.x, x1: hi.x, y0: lo.y, y1: hi.y, z0: lo.z, z1: hi.z },
      sides: {
        left: { xCenter: -Math.max(.5, (hi.x - lo.x) * .43) },
        right: { xCenter: Math.max(.5, (hi.x - lo.x) * .43) }
      },
      deform: { cutY: lo.y + Math.min(.42, Math.max(.26, (hi.y-lo.y)*.28)), z0: lo.z, z1: hi.z }
    };
    const bbox = cfg.bbox;
    const dcfg = cfg.deform;
    const group = new THREE.Group(); group.name = 'trackDeform';
    const converted = [];
    for (const src of t90TrackMeshes) {
      src.updateMatrixWorld(true);
      const geo = src.geometry.clone();
      const pos = geo.attributes.position;
      if (!pos) continue;
      const base = new Float32Array(pos.array.length);
      const v = new THREE.Vector3();
      for (let i = 0; i < pos.count; i++) {
        v.fromBufferAttribute(pos, i);
        src.localToWorld(v);
        vehicleRoot.worldToLocal(v);
        pos.setXYZ(i, v.x, v.y, v.z);
        base[i*3] = v.x; base[i*3+1] = v.y; base[i*3+2] = v.z;
      }
      geo.computeVertexNormals();
      const m = new THREE.Mesh(geo, src.material);
      m.frustumCulled = false;
      m.name = (src.name || 'track') + '_deform';
      group.add(m);
      converted.push({ src, mesh: m, pos, base, material: src.material });
    }
    if (!converted.length) return;
    vehicleRoot.add(group);
    trackDeformGroup = group;
    trackDeformMeshes = converted;
    for (const e of converted) e.src.visible = !showTrackDeform;
    group.visible = showTrackDeform && t90Mode;
    report('TRACK DEFORM cfg=' + (trackCfg ? 'track.json' : 'bbox') + ' meshes=' + converted.length + ' cut=' + dcfg.cutY.toFixed(2));
    updateTrackDeform(0);
  }

  async function loadWheelCfg() {
    try {
      const r = await fetch('../vehicles/_external/t90sm/wheels.json?v=1', { cache: 'no-store' });
      if (r.ok) wheelCfg = await r.json();
    } catch (_) {}
  }

  /** 原车体/轮组顶点按悬挂压缩量做垂直位移；优先用冷存顶点索引。 */
  async function buildWheelDeform() {
    if (!t90 || !suspPoints.length || wheelDeformMeshes.length) return;
    await loadWheelCfg();
    const up = new THREE.Vector3();
    const p = new THREE.Vector3(), q = new THREE.Vector3();
    const addRec = (o, groups) => {
      const geo = o.geometry, pos = geo.attributes.position;
      if (!pos || !groups.length) return;
      const base = new Float32Array(pos.array);
      // vehicleRoot 的 +Y 在 mesh local 中的方向（模型局部固定）。
      p.set(0, 0, 0); vehicleRoot.localToWorld(p); o.worldToLocal(p);
      q.set(0, 1, 0); vehicleRoot.localToWorld(q); o.worldToLocal(q);
      up.subVectors(q, p).normalize();
      const rec = { mesh: o, geo, pos, base, groups: [] };
      for (const g of groups) {
        if (!Array.isArray(g.indices) || !g.indices.length) continue;
        rec.groups.push({ wheel: g.wheel | 0, idx: g.indices, up: up.clone() });
      }
      if (rec.groups.length) wheelDeformMeshes.push(rec);
    };
    if (wheelCfg && Array.isArray(wheelCfg.meshes)) {
      for (const mcfg of wheelCfg.meshes) {
        const o = t90.getObjectByName(mcfg.name);
        if (o && o.isMesh) addRec(o, mcfg.groups || []);
      }
    }
    // 没有冷存索引才回退：运行时按悬挂点附近顶点分组。
    if (!wheelDeformMeshes.length) {
      t90.traverse(o => {
        if (!o.isMesh || !o.material || /track/i.test(o.material.name || '')) return;
        const pos = o.geometry.attributes.position;
        if (!pos) return;
        const v = new THREE.Vector3(), groups = [];
        for (let wi = 0; wi < suspPoints.length; wi++) {
          const sp = suspPoints[wi], cx = sp.side, cy = 0.52, cz = -sp.fwd;
          const idx = [];
          for (let i = 0; i < pos.count; i++) {
            v.fromBufferAttribute(pos, i); o.localToWorld(v); vehicleRoot.worldToLocal(v);
            if (Math.sign(v.x) !== Math.sign(cx) || Math.abs(v.x-cx) > .62 || Math.abs(v.z-cz) > .62) continue;
            const dy = v.y - cy;
            if (dy*dy + (v.z-cz)*(v.z-cz) > (sp.radius*1.15)**2) continue;
            idx.push(i);
          }
          if (idx.length) groups.push({ wheel: wi, indices: idx });
        }
        addRec(o, groups);
      });
    }
    if (!wheelDeformMeshes.length) return;
    wheelRestComp = null;
    report('WHEEL DEFORM cfg=' + (wheelCfg ? 'wheels.json' : 'scan') + ' verts=' +
      wheelDeformMeshes.reduce((n,r)=>n+r.groups.reduce((m,g)=>m+g.idx.length,0),0));
  }

  function updateWheelDeform() {
    if (!physWheels || !physWheels.length || !wheelDeformMeshes.length) return;
    if (!wheelRestComp) wheelRestComp = physWheels.map(w => w.comp || 0);
    const now = performance.now();
    for (const rec of wheelDeformMeshes) {
      const pos = rec.pos, base = rec.base;
      for (const g of rec.groups) {
        const w = physWheels[g.wheel];
        const d = w ? (w.comp - wheelRestComp[g.wheel]) : 0;
        const dy = Math.max(-0.25, Math.min(0.25, d));
        for (const i of g.idx) {
          pos.setXYZ(i,
            base[i*3] + g.up.x * dy,
            base[i*3+1] + g.up.y * dy,
            base[i*3+2] + g.up.z * dy);
        }
      }
      pos.needsUpdate = true;
      if (!rec.normalAt || now - rec.normalAt > 120) { rec.geo.computeVertexNormals(); rec.normalAt = now; }
    }
  }

  function setTrackDeformVisible(on) {
    showTrackDeform = !!on;
    if (trackDeformGroup) trackDeformGroup.visible = showTrackDeform && t90Mode;
    for (const e of trackDeformMeshes) e.src.visible = !showTrackDeform;
    updateHud(true);
  }

  const _trackRay = new THREE.Raycaster();
  const _trackDown = new THREE.Vector3(0, -1, 0);
  const _trackTmp = new THREE.Vector3();
  const _trackHit = new THREE.Vector3();
  let _trackNormalsAt = 0;

  function trackGroundLocal(x, z, fallback) {
    if (!terrainMap) return fallback;
    _trackTmp.set(x, 6.0, z);
    vehicleRoot.localToWorld(_trackTmp);
    _trackRay.set(_trackTmp, _trackDown);
    const hit = _trackRay.intersectObject(terrainMap, true)[0];
    if (!hit) return fallback;
    _trackHit.copy(hit.point);
    vehicleRoot.worldToLocal(_trackHit);
    return _trackHit.y + .035;
  }

  function updateTrackDeform(now) {
    if (!trackDeformGroup || !showTrackDeform || !trackCfg) return;
    const bb = trackCfg.bbox, df = trackCfg.deform;
    const z0 = df.z0, z1 = df.z1, y0 = bb.y0;
    const N = 14;
    const pl = new Float32Array(N + 1), pr = new Float32Array(N + 1);
    const xl = trackCfg.sides.left.xCenter, xr = trackCfg.sides.right.xCenter;
    for (let i = 0; i <= N; i++) {
      const z = z0 + (z1 - z0) * i / N;
      pl[i] = trackGroundLocal(xl, z, y0);
      pr[i] = trackGroundLocal(xr, z, y0);
    }
    function at(arr, z) {
      const t = Math.min(1, Math.max(0, (z - z0) / Math.max(1e-6, z1 - z0))) * N;
      const i = Math.min(N - 1, Math.floor(t)), f = t - i;
      return arr[i] * (1 - f) + arr[i + 1] * f;
    }
    for (const e of trackDeformMeshes) {
      const pos = e.pos, base = e.base;
      for (let i = 0; i < pos.count; i++) {
        const bx = base[i*3], by = base[i*3+1], bz = base[i*3+2];
        if (by <= df.cutY && bz >= z0 && bz <= z1) {
          const ground = bx < 0 ? at(pl, bz) : at(pr, bz);
          pos.setY(i, ground);
        } else {
          pos.setY(i, by);
        }
      }
      pos.needsUpdate = true;
      // 法线更新最多 10Hz，避免 39k 顶点每帧重算。
      if (now - _trackNormalsAt > 100) e.mesh.geometry.computeVertexNormals();
    }
    if (now - _trackNormalsAt > 100) _trackNormalsAt = now;
  }

  async function loadSuspensionVisual() {
    let d;
    try { d = await (await fetch('models/T-90SM/suspension.json?v=4', { cache: 'no-store' })).json(); }
    catch (_) { return; }
    suspOffset = Number.isFinite(d.offsetFwd) ? d.offsetFwd : 0;
    suspPoints = (d.points || []).map(p => ({
      name: p.name || ('P' + suspPoints.length), fwd: p.fwd + suspOffset,
      side: p.side, y: 0.12, radius: p.radius || 0.4
    }));
    if (!suspPoints.length) return;
    const sel = $('suspSel');
    if (sel) {
      sel.innerHTML = '<option value="-1">全体</option>' +
        suspPoints.map((p, i) => `<option value="${i}">${p.name}</option>`).join('');
      sel.value = String(suspSel);
    }
    rebuildSuspVisual();
  }

  function rebuildSuspVisual() {
    if (suspGroup) { vehicleRoot.remove(suspGroup); suspGroup = null; }
    if (!suspPoints.length) return;
    suspGroup = new THREE.Group();
    suspGroup.name = 'suspensionDots';
    const bySide = { '-1': [], '1': [] };
    for (let i = 0; i < suspPoints.length; i++) {
      const p = suspPoints[i];
      const left = p.side < 0;
      const x = p.side, y = p.y, z = -p.fwd;
      const dot = new THREE.Mesh(new THREE.SphereGeometry(0.10, 10, 8),
        new THREE.MeshBasicMaterial({ color: left ? 0x55aaff : 0xffaa33, depthTest: false }));
      dot.position.set(x, y, z);
      dot.renderOrder = 999;
      if (i === suspSel) dot.scale.setScalar(1.8);
      suspGroup.add(dot);
      bySide[String(left ? -1 : 1)].push(new THREE.Vector3(x, y, z));
    }
    for (const k of ['-1', '1']) {
      const arr = bySide[k].sort((a, b) => a.z - b.z);
      if (arr.length > 1) {
        const line = new THREE.Line(new THREE.BufferGeometry().setFromPoints(arr),
          new THREE.LineBasicMaterial({ color: k === '-1' ? 0x55aaff : 0xffaa33, transparent: true, opacity: .8 }));
        suspGroup.add(line);
      }
    }
    suspGroup.visible = showSusp && t90Mode;
    vehicleRoot.add(suspGroup);
  }

  function adjustSusp(op) {
    if (!suspPoints.length) return;
    const step = 0.05;
    const targets = suspSel < 0 ? suspPoints.map((_, i) => i) : [suspSel];
    for (const i of targets) {
      const p = suspPoints[i];
      if (op === 'x-') p.side -= step;
      else if (op === 'x+') p.side += step;
      else if (op === 'y-') p.y -= step;
      else if (op === 'y+') p.y += step;
      else if (op === 'z-') p.fwd += step;   // 视觉 z 减小 = 往前
      else if (op === 'z+') p.fwd -= step;   // 视觉 z 增大 = 往后
    }
    if (op === 'gapx-' || op === 'gapx+') {
      const sgn = op === 'gapx+' ? 1 : -1;
      for (const p of suspPoints) p.side += Math.sign(p.side || 1) * step * sgn;
    } else if (op === 'gapz-' || op === 'gapz+') {
      const k = op === 'gapz+' ? 1.03 : 0.97;
      for (const p of suspPoints) p.fwd *= k;
    }
    rebuildSuspVisual();
    if (suspSel < 0) {
      for (const p of suspPoints) {
        report(`SUSPADJ ${p.name} fwd=${p.fwd.toFixed(3)} side=${p.side.toFixed(3)} y=${p.y.toFixed(3)} op=ALL`);
      }
    } else {
      const p = suspPoints[suspSel];
      report(`SUSPADJ ${p.name} fwd=${p.fwd.toFixed(3)} side=${p.side.toFixed(3)} y=${p.y.toFixed(3)} op=${op}`);
    }
  }

  /** 载具包视角数据：位置写在 yaw=0 车体局部系，挂到 hull/turret/gun 后随对应部件动。 */
  async function loadViews() {
    for (const a of viewAnchors) if (a.parent) a.parent.remove(a);
    viewAnchors = [];
    viewMarkers = [];
    viewAim = [];
    viewLocal = [];
    viewRoots = [];
    const spec = await (await fetch('models/T-90SM/views.json?v=16', { cache: 'no-store' })).json();
    viewSpecs = spec.views || [];
    // 下拉顺序只从 views.json 来，避免 index.html 硬编码顺序和 id 错位（之前 driver/pano 就是这样反的）。
    const sel = $('viewSel');
    if (sel) {
      sel.innerHTML = '<option value="0">自由视角</option>' +
        viewSpecs.map((v, i) => `<option value="${i + 1}">${v.name}</option>`).join('');
      sel.value = String(viewMode);
    }
    // 数据是车体 yaw=0 局部系；挂点转换必须用炮塔/炮管零位，否则会把当前炮塔角烘进位置，转一下就漂。
    // 同时把 vehicleRoot 临时归零：模型加载可能晚于物理首帧，否则 yaw/pitch/roll 会被烘进视角。
    const savedRootPos = vehicleRoot.position.clone();
    const savedRootQuat = vehicleRoot.quaternion.clone();
    const savedTurretYaw = t90Turret ? t90Turret.rotation.y : 0;
    const savedGunX = t90GunPivot ? t90GunPivot.rotation.x : 0;
    const savedGunZ = t90GunPivot ? t90GunPivot.position.z : 0;
    vehicleRoot.position.set(0, 0, 0);
    vehicleRoot.quaternion.identity();
    if (t90Turret) t90Turret.rotation.y = 0;
    if (t90GunPivot) { t90GunPivot.rotation.x = 0; t90GunPivot.position.z = t90GunBaseZ; }
    vehicleRoot.updateMatrixWorld(true);
    const colors = [0xff5555, 0x55ff88, 0x66aaff, 0xffcc44];
    for (let i = 0; i < viewSpecs.length; i++) {
      const v = viewSpecs[i];
      viewAim.push({ yaw: v.yaw || 0, pitch: v.pitch || 0 });
      const root = bindRoot(v);
      if (!root) { viewAnchors.push(null); continue; }
      const world = new THREE.Vector3(v.pos[0], v.pos[1], v.pos[2]);
      vehicleRoot.localToWorld(world);
      // 语义根 + 零位局部坐标；相机每帧从 root 直接算世界位置，不依赖 attach 父链。
      const local = world.clone();
      root.worldToLocal(local);
      viewRoots.push(root);
      viewLocal.push(local);
      const a = new THREE.Object3D();
      a.position.copy(local);
      root.add(a);
      report('VIEWBIND ' + v.id + ' mount=' + viewMount(v) + ' root=' + (root.name || '?')
        + ' local=' + local.x.toFixed(2) + ',' + local.y.toFixed(2) + ',' + local.z.toFixed(2));

      viewAnchors.push(a);

      // 调试标点：球=位置，箭头=该挂点局部 -Z（前向）；自由视角下显示，方便校准 views.json。
      const col = colors[i % colors.length];
      const dot = new THREE.Mesh(new THREE.SphereGeometry(.16, 12, 8),
        new THREE.MeshBasicMaterial({ color: col, depthTest: false, transparent: true, opacity: .95 }));
      dot.renderOrder = 999;
      a.add(dot);
      const arrow = new THREE.ArrowHelper(new THREE.Vector3(0, 0, -1),
        new THREE.Vector3(0, 0, 0), 1.0, col, .22, .12);
      arrow.renderOrder = 999;
      a.add(arrow);
      arrow.quaternion.setFromEuler(new THREE.Euler(
        THREE.MathUtils.degToRad(viewAim[i].pitch), THREE.MathUtils.degToRad(viewAim[i].yaw), 0, 'YXZ'));
      viewMarkers.push({ dot, arrow, anchor: a });
    }
    if (t90Turret) t90Turret.rotation.y = savedTurretYaw;
    if (t90GunPivot) { t90GunPivot.rotation.x = savedGunX; t90GunPivot.position.z = savedGunZ; }
    vehicleRoot.position.copy(savedRootPos);
    vehicleRoot.quaternion.copy(savedRootQuat);
    vehicleRoot.updateMatrixWorld(true);
  }

  /** 选中视角位置/朝向微调：坐标落回 vehicleRoot 局部并写 8092 日志，供主代理固化 views.json。 */
  function adjustView(op, stepM = .05, stepDeg = 2) {
    const i = (viewMode > 0 ? viewMode : editView) - 1;
    if (i < 0 || !viewAnchors[i]) return;
    const a = viewAnchors[i];
    if (op === 'x-' || op === 'x+') a.position.x += (op === 'x+' ? stepM : -stepM);
    if (op === 'y-' || op === 'y+') a.position.y += (op === 'y+' ? stepM : -stepM);
    if (op === 'z-' || op === 'z+') a.position.z += (op === 'z+' ? stepM : -stepM);
    if (op === 'yaw-' || op === 'yaw+') viewAim[i].yaw += (op === 'yaw+' ? stepDeg : -stepDeg);
    if (op === 'pitch-' || op === 'pitch+') viewAim[i].pitch += (op === 'pitch+' ? stepDeg : -stepDeg);
    const arrow = viewMarkers[i] && viewMarkers[i].arrow;
    if (arrow) arrow.quaternion.setFromEuler(new THREE.Euler(
      THREE.MathUtils.degToRad(viewAim[i].pitch), THREE.MathUtils.degToRad(viewAim[i].yaw), 0, 'YXZ'));
    const p = new THREE.Vector3();
    a.getWorldPosition(p);
    vehicleRoot.worldToLocal(p);
    const msg = `VIEWADJ ${viewSpecs[i].name} mount=${viewSpecs[i].mount} pos=[${p.x.toFixed(3)},${p.y.toFixed(3)},${p.z.toFixed(3)}] yaw=${viewAim[i].yaw.toFixed(1)} pitch=${viewAim[i].pitch.toFixed(1)}`;
    report(msg);
    console.log(msg);
    updateHud(true);
  }

  function setViewMode(m) {
    viewMode = Math.max(0, Math.min(viewAnchors.length, m | 0));
    const sel = $('viewSel'); if (sel) sel.value = String(viewMode);
    if (viewMode > 0) editView = viewMode;
    const ed = $('viewEdit'); if (ed) ed.style.display = 'grid';
    updateHud(true);
  }

  function setViewDots(on) {
    showViewDots = on;
    updateHud(true);
  }

  function setT90Mode(on) {
    t90Mode = on;
    if (t90) t90.visible = on;
    if (t90Turret) t90Turret.visible = on;
    if (suspGroup) suspGroup.visible = on && showSusp;
    if (trackChain) trackChain.visible = on && showChain;
    if (trackDeformGroup) trackDeformGroup.visible = on && showTrackDeform;
    car.visible = !on;
    if (MSG && on) MSG.style.display = 'none';
    const b = $('bModel');
    if (b) b.textContent = on ? 'T-90SM' : 'T-34-85';
    document.title = on ? 'COFT · T-90SM Debug View' : 'COFT · T-34 Debug View';
    updateHud(true);
  }

  /** body.obj 没分组：按“位置连通分量”整体拆，避免把车体顶甲切成锯齿。 */
  function splitBody(root) {
    const tri = [], keyTri = [];
    root.updateMatrixWorld(true);
    root.traverse(o => {
      if (!o.isMesh) return;
      const g = o.geometry.index ? o.geometry.toNonIndexed() : o.geometry;
      const a = g.attributes.position;
      if (!a) return;
      const p = a.array;
      for (let i = 0; i + 8 < p.length; i += 9) {
        tri.push([p[i], p[i + 1], p[i + 2], p[i + 3], p[i + 4], p[i + 5], p[i + 6], p[i + 7], p[i + 8]]);
        keyTri.push(null);
      }
    });
    // 位置量化后做并查集：同一个物理点即使顶点索引不同也能连起来
    const idOf = new Map(), parent = [], rank = [];
    const node = (x, y, z) => {
      const k = Math.round(x * 1000) + ',' + Math.round(y * 1000) + ',' + Math.round(z * 1000);
      let id = idOf.get(k);
      if (id === undefined) { id = parent.length; idOf.set(k, id); parent.push(id); rank.push(0); }
      return id;
    };
    const find = (a) => { while (parent[a] !== a) { parent[a] = parent[parent[a]]; a = parent[a]; } return a; };
    const union = (a, b) => {
      a = find(a); b = find(b);
      if (a === b) return;
      if (rank[a] < rank[b]) { const t = a; a = b; b = t; }
      parent[b] = a; if (rank[a] === rank[b]) rank[a]++;
    };
    for (let i = 0; i < tri.length; i++) {
      const p = tri[i];
      const a = node(p[0], p[1], p[2]), b = node(p[3], p[4], p[5]), c = node(p[6], p[7], p[8]);
      union(a, b); union(a, c); keyTri[i] = a;
    }
    const stats = new Map();
    const stat = (rootId) => {
      let s = stats.get(rootId);
      if (!s) { s = { minX: Infinity, maxX: -Infinity, minY: Infinity, maxY: -Infinity,
        minZ: Infinity, maxZ: -Infinity, n: 0 }; stats.set(rootId, s); }
      return s;
    };
    for (let i = 0; i < tri.length; i++) {
      const p = tri[i], r = find(keyTri[i]), s = stat(r);
      for (let k = 0; k < 9; k += 3) {
        s.minX = Math.min(s.minX, p[k]); s.maxX = Math.max(s.maxX, p[k]);
        s.minY = Math.min(s.minY, p[k + 1]); s.maxY = Math.max(s.maxY, p[k + 1]);
        s.minZ = Math.min(s.minZ, p[k + 2]); s.maxZ = Math.max(s.maxZ, p[k + 2]);
      }
      s.n++;
    }
    const isTurretRoot = new Map();
    for (const [r, s] of stats) {
      const zc = (s.minZ + s.maxZ) * .5;
      // 炮塔主体/顶置件：整体都在车体顶以上，且在炮塔附近
      // 整个分量都必须落在炮塔投影内，避免把炮塔旁的车体工具/装饰件带走。
      const turretBody = s.minY > 1.62 && s.maxY > 1.75 &&
        s.minX > -1.36 && s.maxX < 1.36 &&
        s.minZ > -2.36 && s.maxZ < 1.55;
      // 炮管：窄、高、伸向前方（本模型前向是 -Z）
      const gun = s.minY > 2.05 && (s.maxX - s.minX) < .55 && s.minZ < -1.4;
      isTurretRoot.set(r, turretBody || gun);
    }
    // 炮塔顶上的小件：主炮塔已识别后，把“小 + 位于炮塔底以上 + 贴着炮塔投影”的分量并入，
    // 孤立的小装饰仍留在车体，不会被带走。
    let tb = null;
    for (const [r, s] of stats) {
      if (!isTurretRoot.get(r)) continue;
      const b = [s.minX, s.minY, s.minZ, s.maxX, s.maxY, s.maxZ];
      if (!tb) tb = b.slice();
      else {
        tb[0]=Math.min(tb[0],b[0]); tb[1]=Math.min(tb[1],b[1]); tb[2]=Math.min(tb[2],b[2]);
        tb[3]=Math.max(tb[3],b[3]); tb[4]=Math.max(tb[4],b[4]); tb[5]=Math.max(tb[5],b[5]);
      }
    }
    if (tb) {
      const totalTris = Math.max(1, tri.length);
      const margin = .12;
      const ref = [tb[0] - margin, tb[2] - margin, tb[3] + margin, tb[5] + margin]; // x0,z0,x1,z1
      const refArea = Math.max(1e-6, (ref[2] - ref[0]) * (ref[3] - ref[1]));
      for (const [r, s] of stats) {
        if (isTurretRoot.get(r)) continue;
        if (s.n > totalTris * .08) continue;          // 大块车体不靠重叠硬吞
        if (s.minY < tb[1] - .25) continue;           // 座圈以下不挂
        const area = Math.max(1e-6, (s.maxX - s.minX) * (s.maxZ - s.minZ));
        if (area > refArea * 1.25) continue;
        const ix = Math.max(0, Math.min(s.maxX, ref[2]) - Math.max(s.minX, ref[0]));
        const iz = Math.max(0, Math.min(s.maxZ, ref[3]) - Math.max(s.minZ, ref[1]));
        const ratio = (ix * iz) / area;
        const cx = (s.minX + s.maxX) * .5, cz = (s.minZ + s.maxZ) * .5;
        const inside = cx >= ref[0] && cx <= ref[2] && cz >= ref[1] && cz <= ref[3];
        // 以投影重叠率为主，中心点只做兜底；避免只看中心把车体装饰带走。
        if (ratio > .40 || (inside && ratio > .20)) isTurretRoot.set(r, true);
      }
    }
    const hull = [], tur = [];
    for (let i = 0; i < tri.length; i++) {
      const p = tri[i];
      const dst = isTurretRoot.get(find(keyTri[i])) ? tur : hull;
      for (let k = 0; k < 9; k++) dst.push(p[k]);
    }
    const mk = (arr, color) => {
      const geo = new THREE.BufferGeometry();
      geo.setAttribute('position', new THREE.Float32BufferAttribute(arr, 3));
      geo.computeVertexNormals();
      return new THREE.Mesh(geo, new THREE.MeshStandardMaterial({ color, roughness: .72, metalness: .25 }));
    };
    return { hull: mk(hull, 0x6f7f72), turret: tur.length ? mk(tur, 0x7f8f82) : null,
      hullTris: hull.length / 9, turretTris: tur.length / 9, hullPos: hull, turPos: tur };
  }

  function parseRig(text) {
    const r = { mass: 0, power: 0, hullL: 0, hullW: 0, hullH: 0, trackForce: 0,
      speedFwd: 0, comHeight: .9, armor: [], parts: [] };
    const nums = {};
    for (const raw of text.split(/\r?\n/)) {
      const line = raw.trim();
      if (!line || line.startsWith('#')) continue;
      const i = line.indexOf('=');
      if (i < 0) continue;
      const k = line.slice(0, i).trim(), v = line.slice(i + 1).trim();
      if (k.startsWith('armor.')) {
        const p = k.split('.');
        const idx = +p[1], f = p[2];
        const a = r.armor[idx] || (r.armor[idx] = { idx, turret: false });
        if (f === 'zone') { a.zone = v; a.turret = /^TURRET_|^GUN_MANTLET/.test(v); }
        else a[f] = isNaN(+v) ? v : +v;
      } else if (k.startsWith('part.')) {
        const p = k.split('.');
        const idx = +p[1], f = p[2];
        const o = r.parts[idx] || (r.parts[idx] = { idx });
        o[f] = f === 'kind' || f === 'name' ? v : (isNaN(+v) ? v : +v);
      } else {
        const map = { mass:'mass', power:'power', hullL:'hullL', hullW:'hullW', hullH:'hullH',
          trackForce:'trackForce', maxSpeedFwd:'speedFwd', comHeight:'comHeight' };
        if (map[k]) r[map[k]] = +v;
      }
    }
    r.armor = r.armor.filter(Boolean);
    r.parts = r.parts.filter(Boolean);
    return r;
  }

  /** 用车身三角按最近装甲板分组，生成贴合模型的彩色装甲面（不是盒子）。 */
  function buildArmorSurface(hullPos, turPos) {
    if (!rig) return;
    const cy = rig.comHeight || .9;
    const hullPlates = rig.armor.filter(a => !a.turret);
    const turPlates = rig.armor.filter(a => a.turret);
    const paint = (arr, plates, group) => {
      if (!plates.length || !arr.length) return;
      const buckets = plates.map(() => []);
      for (let i = 0; i + 8 < arr.length; i += 9) {
        const cx = (arr[i] + arr[i + 3] + arr[i + 6]) / 3;
        const cyy = (arr[i + 1] + arr[i + 4] + arr[i + 7]) / 3;
        const cz = (arr[i + 2] + arr[i + 5] + arr[i + 8]) / 3;
        let best = 0, bestD = Infinity;
        for (let k = 0; k < plates.length; k++) {
          const a = plates[k];
          const dx = cx - (a.x || 0);
          const dy = cyy - ((a.y || 0) + cy);
          const dz = cz - (-(a.z || 0));
          const d = dx * dx + dy * dy + dz * dz;
          if (d < bestD) { bestD = d; best = k; }
        }
        buckets[best].push(arr[i], arr[i + 1], arr[i + 2], arr[i + 3], arr[i + 4], arr[i + 5], arr[i + 6], arr[i + 7], arr[i + 8]);
      }
      for (let k = 0; k < plates.length; k++) {
        const pos = buckets[k];
        if (!pos.length) continue;
        const t = Math.max(10, plates[k].thicknessMm || 20);
        const color = new THREE.Color().setHSL(Math.max(0, .62 - t / 300), .78, .55);
        const geo = new THREE.BufferGeometry();
        geo.setAttribute('position', new THREE.Float32BufferAttribute(pos, 3));
        geo.computeVertexNormals();
        const mesh = new THREE.Mesh(geo, new THREE.MeshStandardMaterial({
          color, transparent: true, opacity: .62, roughness: .55, metalness: .1,
          depthWrite: false, side: THREE.DoubleSide, polygonOffset: true,
          polygonOffsetFactor: -1, polygonOffsetUnits: -1
        }));
        mesh.userData.zone = plates[k].zone;
        group.add(mesh);
      }
    };
    paint(hullPos, hullPlates, hullArmor);
    paint(turPos, turPlates, turretArmor);
  }

  function buildOverlays() {
    if (!rig) return;
    const cy = rig.comHeight || .9;
    const pc = { CREW: 0x7bf1a8, ENGINE: 0xff9f43, AMMO: 0xff5d73, FUEL: 0xffd166,
      TRACK: 0x5bc0ff, GUN: 0xc792ea, TURRET: 0xc792ea, OPTICS: 0x9ae6ff, TRANSMISSION: 0xff9f43 };
    for (const p of rig.parts) {
      const kind = (p.kind || 'GENERIC').toUpperCase();
      const color = kind.startsWith('CREW') ? pc.CREW : kind.includes('ENGINE') || kind.includes('TRANSMISSION') ? pc.ENGINE
        : kind.includes('AMMO') ? pc.AMMO : kind.includes('FUEL') ? pc.FUEL : kind.includes('TRACK') ? pc.TRACK
        : kind.includes('GUN') || kind.includes('TURRET') ? pc.GUN : kind.includes('OPTICS') ? pc.OPTICS : 0xb0bec5;
      const sph = new THREE.Mesh(new THREE.SphereGeometry(p.radius || .25, 12, 8),
        new THREE.MeshBasicMaterial({ color, wireframe: true, transparent: true, opacity: .8, depthWrite: false }));
      sph.position.set(p.x || 0, (p.y || 0) + cy, -(p.z || 0));
      const turret = /^CREW_(GUNNER|LOADER|COMMANDER)$|GUN_|TURRET_|OPTICS/.test(kind);
      (turret ? turretParts : hullParts).add(sph);
      partSpheres.push(sph);
    }
    hullArmor.visible = showArmor; turretArmor.visible = showArmor;
    hullParts.visible = showParts; turretParts.visible = showParts;
  }

  /** 点一下模型：显示命中的 Object/材质/父级，用来定位没跟随的灰色内面。 */
  function pickAt(cx, cy) {
    if (!t90Mode || !t90) return;
    const r = renderer.domElement.getBoundingClientRect();
    pointerNdc.x = ((cx - r.left) / r.width) * 2 - 1;
    pointerNdc.y = -((cy - r.top) / r.height) * 2 + 1;
    raycaster.setFromCamera(pointerNdc, camera);
    const hits = raycaster.intersectObjects([t90, t90Turret], true)
      .filter(h => h.object && h.object.isMesh && h.object.visible);
    if (!hits.length) { MSG.style.display = 'flex'; MSG.textContent = '拾取: 没命中'; return; }
    let o = hits[0].object, inTurret = false;
    for (let p = o; p; p = p.parent) if (p === t90Turret) { inTurret = true; break; }
    let named = o;
    while (named && !named.name && named.parent) named = named.parent;
    const mat = o.material && (o.material.name || (o.material.color && '#' + o.material.color.getHexString()));
    const wp = hits[0].point;
    MSG.style.display = 'flex';
    MSG.textContent = `拾取: ${named.name || '?'} | 材质 ${mat || '?'} | ${inTurret ? 'TURRET' : 'HULL'} | ` +
      `p=(${wp.x.toFixed(2)}, ${wp.y.toFixed(2)}, ${wp.z.toFixed(2)})`;
  }

  function bindInput() {
    const el = renderer.domElement;
    el.addEventListener('pointerdown', e => {
      dragging = true; lastX = downX = e.clientX; lastY = downY = e.clientY; movedPx = 0;
      el.setPointerCapture(e.pointerId);
    });
    el.addEventListener('pointerup', e => {
      dragging = false;
      try { el.releasePointerCapture(e.pointerId); } catch (_) {}
      if (movedPx < 6) pickAt(e.clientX, e.clientY);
    });
    el.addEventListener('pointermove', e => {
      if (!dragging) return;
      movedPx += Math.abs(e.clientX - lastX) + Math.abs(e.clientY - lastY);
      yawCam -= (e.clientX - lastX) * .006;
      pitchCam = Math.max(-.15, Math.min(1.2, pitchCam + (e.clientY - lastY) * .005));
      lastX = e.clientX; lastY = e.clientY;
      saveView();
    });
    el.addEventListener('wheel', e => { e.preventDefault(); dist = Math.max(4, Math.min(26, dist * (e.deltaY > 0 ? 1.1 : .9))); saveView(); }, { passive: false });
    el.addEventListener('contextmenu', e => e.preventDefault());
    el.addEventListener('touchmove', e => {
      if (e.touches.length === 2) {
        e.preventDefault();
        const d = Math.hypot(e.touches[0].clientX - e.touches[1].clientX, e.touches[0].clientY - e.touches[1].clientY);
        dist = Math.max(4, Math.min(26, dist * (d > (el._pd || d) ? .98 : 1.02))); el._pd = d; saveView();
      } else {
        e.preventDefault();
      }
    }, { passive: false });
    document.addEventListener('gesturestart', e => e.preventDefault());
    const key = (code) => {
      if (code === 'KeyA') { showArmor = !showArmor; hullArmor.visible = showArmor; turretArmor.visible = showArmor; }
      if (code === 'KeyP') { showParts = !showParts; hullParts.visible = showParts; turretParts.visible = showParts; }
      if (code === 'KeyT') spin = !spin;
      if (code === 'KeyR') { gunRecoil = Math.min(.45, gunRecoil + .32); }
      if (code === 'KeyF') fireAmmo();
      if (code === 'KeyW') { wire = !wire; [vehicleRoot, t90, t90Turret].forEach(g => g && g.traverse(o => { if (o.isMesh && o.material) o.material.wireframe = wire; })); }
      if (code === 'KeyH') { showHud = !showHud; HUD.style.display = showHud ? 'block' : 'none'; }
      if (code === 'KeyK') { loadTestMap(); }
      if (code === 'KeyL') { setTrackDeformVisible(!showTrackDeform); }
      if (code === 'KeyJ') { showSusp = !showSusp; if (suspGroup) suspGroup.visible = showSusp && t90Mode; const se=$('suspEdit'); if (se) se.style.display = showSusp ? 'grid' : 'none'; }
      if (/^Digit[1-6]$/.test(code)) setViewMode(+code.slice(5));
      if (code === 'Digit0') setViewMode(0);
      if (code === 'KeyM') setViewDots(!showViewDots);
      if (code === 'KeyC') toggleFollow();
      if (code === 'KeyV') { fwdSign = -fwdSign; }
      if (code === 'KeyX') resetDrive();
      updateHud(true);
    };
    const driveKey = (code) => code.startsWith('Arrow') || code === 'Space' || code === 'ShiftLeft' || code === 'KeyQ' || code === 'KeyE' || code === 'PageUp' || code === 'PageDown';
    addEventListener('keydown', e => {
      if (driveKey(e.code)) { e.preventDefault(); keys[e.code] = true; }
      if (!e.repeat) key(e.code);
    });
    addEventListener('keyup', e => { if (driveKey(e.code)) { e.preventDefault(); keys[e.code] = false; } });
    document.querySelectorAll('[data-key]').forEach(btn => {
      const k = btn.dataset.key;
      const on = (e) => { e.preventDefault(); keys[k] = true; try { btn.setPointerCapture(e.pointerId); } catch (_) {} };
      const off = (e) => { e.preventDefault(); keys[k] = false; };
      btn.addEventListener('pointerdown', on);
      btn.addEventListener('pointerup', off);
      btn.addEventListener('pointercancel', off);
      btn.addEventListener('pointerleave', off);
    });
    if ($('viewSel')) $('viewSel').onchange = e => setViewMode(+e.target.value);
    if ($('bViewDots')) $('bViewDots').onclick = () => setViewDots(!showViewDots);
    document.querySelectorAll('[data-vadj]').forEach(b => {
      b.onclick = (e) => { e.preventDefault(); adjustView(b.dataset.vadj); };
    });
    $('bResetTop').onclick = () => resetDrive();
    $('bFollow').onclick = () => toggleFollow();
    $('bPhys').onclick = () => { if (physicsMode) setPhysics(false); else probePhysics(); };
    $('bModel').onclick = () => { if (t90Mode) setT90Mode(false); else loadT90(); };
    $('bArmor').onclick = () => key('KeyA');
    $('bParts').onclick = () => key('KeyP');
    $('bSpin').onclick = () => key('KeyT');
    const hold = (id, k) => { const b=$(id); if(!b) return;
      b.addEventListener('pointerdown', e => { e.preventDefault(); keys[k]=true; });
      b.addEventListener('pointerup', () => { keys[k]=false; });
      b.addEventListener('pointercancel', () => { keys[k]=false; });
      b.addEventListener('pointerleave', () => { keys[k]=false; });
    };
    hold('bGunUp','PageUp'); hold('bGunDown','PageDown');
    $('bWire').onclick = () => key('KeyW');
    $('bHud').onclick = () => key('KeyH');
    $('bMap').onclick = () => loadTestMap();
    $('bChain').onclick = () => setTrackDeformVisible(!showTrackDeform);
    const bcf = $('bChainFloat'); if (bcf) bcf.onclick = () => setTrackDeformVisible(!showTrackDeform);
    $('bSusp').onclick = () => key('KeyJ');
    if ($('bFire')) $('bFire').onclick = () => fireAmmo();
    if ($('suspSel')) $('suspSel').onchange = e => { suspSel = +e.target.value; rebuildSuspVisual(); };
    for (const b of document.querySelectorAll('[data-sadj]')) b.onclick = () => adjustSusp(b.dataset.sadj);
    addEventListener('resize', () => {
      camera.aspect = innerWidth / innerHeight; camera.updateProjectionMatrix();
      renderer.setSize(innerWidth, innerHeight);
    });
  }

  async function probePhysics() {
    try {
      const r = await fetch(PHYS + '/health', { cache: 'no-store' });
      await r.text();
      if (!r.ok) throw new Error('health ' + r.status);
      physOk = true;
      if (!physicsMode) setPhysics(true, false);
    } catch (_) {
      physOk = false;
    }
    updateHud(true);
  }

  function setPhysics(on, announce = true) {
    physicsMode = on;
    if (on) {
      turretCommand = turretYaw;
      lastPoll = 0; lastSend = 0;
      const b = $('bPhys'); if (b) b.textContent = '物理 ✓';
      if (announce && MSG) { MSG.style.display = 'flex'; MSG.textContent = '物理模式：等待 8092…'; }
    } else {
      const b = $('bPhys'); if (b) b.textContent = '物理';
      if (MSG) MSG.style.display = 'none';
    }
    updateHud(true);
  }

  function applyPhysics(st) {
    physWheels = Array.isArray(st.wheels) ? st.wheels : null;
    if (!st) return;
    physState = st;
    physPrev = physNext || st;
    physNext = st;
    if (!Number.isFinite(renderStep) || renderStep < physPrev.step) renderStep = physPrev.step;
    driveYaw = THREE.MathUtils.degToRad(st.yaw);
    driveSpeed = st.speed;
    turretYaw = st.turret;
    physicsElev = st.elev || 0;
    if (!keys.KeyQ && !keys.KeyE && !spin) turretCommand = st.turret;
    if (MSG && MSG.style.display !== 'none' && physOk) MSG.style.display = 'none';
  }

  function turretRateInput() {
    if (!physicsMode) return 0;
    const rate = (rig && rig.turretRate) ? rig.turretRate : 24;
    let r = 0;
    if (keys.KeyE) r += rate;
    if (keys.KeyQ) r -= rate;
    if (spin) r += rate * 0.75;
    return r;
  }

  function sendPhysics(now) {
    if (inputBusy || now - lastSend < 33) return;
    lastSend = now;
    inputBusy = true;
    const thr = (keys.ArrowUp ? 1 : 0) - (keys.ArrowDown ? 1 : 0);
    const steer = (keys.ArrowLeft ? 1 : 0) - (keys.ArrowRight ? 1 : 0);
    const brake = keys.Space ? 1 : 0;
    const q = `throttle=${thr}&steer=${steer}&brake=${brake}` +
      `&turretRate=${turretRateInput().toFixed(2)}&turret=${turretCommand.toFixed(2)}&elev=${elevCommand.toFixed(1)}`;
    fetch(PHYS + '/input?' + q, { cache: 'no-store' })
      .then(r => r.text()).catch(() => { physOk = false; })
      .finally(() => { inputBusy = false; });
  }

  function pollPhysics(now) {
    if (physBusy || now - lastPoll < 30) return;
    physBusy = true; lastPoll = now;
    fetch(PHYS + '/state', { cache: 'no-store' })
      .then(r => r.json()).then(st => { physOk = true; applyPhysics(st); })
      .catch(() => { physOk = false; })
      .finally(() => { physBusy = false; });
  }

  function toggleFollow() {
    followCam = !followCam;
    const b = $('bFollow'); if (b) b.textContent = followCam ? '跟随' : '自由';
    updateHud(true);
  }

  function resetDrive() {
    vehicleRoot.position.set(0, 0, 0);
    physPrev = null; physNext = null; renderStep = 0;
    driveYaw = 0; driveSpeed = 0; turretYaw = 0; turretCommand = 0; elevCommand = 0; physicsElev = 0;
    vehicleRoot.rotation.y = 0;
    for (const k in keys) keys[k] = false;
    report('viewer resetDrive');
    if (physicsMode) fetch(PHYS + '/reset', { cache: 'no-store' }).then(r => r.text()).catch(() => {});
    saveView();
    updateHud(true);
  }

  function updateDrive(dt) {
    const thr = (keys.ArrowUp ? 1 : 0) - (keys.ArrowDown ? 1 : 0);
    const steer = (keys.ArrowLeft ? 1 : 0) - (keys.ArrowRight ? 1 : 0);
    const boost = keys.ShiftLeft ? 1.65 : 1;
    let target = thr > 0 ? 12 * boost : -4 * boost;
    if (thr === 0) target = 0;
    if (keys.Space) target = 0;
    const accel = keys.Space ? 18 : 8;
    driveSpeed += Math.max(-accel * dt, Math.min(accel * dt, target - driveSpeed));
    if (Math.abs(driveSpeed) < 0.02) driveSpeed = 0;
    driveYaw += steer * dt * 1.15 * (0.25 + Math.min(Math.abs(driveSpeed) / 4, 1));
    driveYaw = ((driveYaw % (Math.PI * 2)) + Math.PI * 2) % (Math.PI * 2);
    vehicleRoot.rotation.y = driveYaw;
    vehicleRoot.position.x += fwdSign * Math.sin(driveYaw) * driveSpeed * dt;
    vehicleRoot.position.z += fwdSign * Math.cos(driveYaw) * driveSpeed * dt;
    vehicleRoot.position.x = Math.max(-22, Math.min(22, vehicleRoot.position.x));
    vehicleRoot.position.z = Math.max(-22, Math.min(22, vehicleRoot.position.z));
  }

  /** 驾驶镜广角后处理：全屏渲染 + 桶形畸变/暗角/轻微色散，不做 letterbox。 */
  function ensureDriverPost() {
    if (driverRT) return;
    driverPostScene = new THREE.Scene();
    driverPostCam = new THREE.OrthographicCamera(-1, 1, 1, -1, 0, 1);
    driverPostMat = new THREE.ShaderMaterial({
      depthTest: false, depthWrite: false,
      uniforms: {
        tDiffuse: { value: null },
        uDistort: { value: 0.16 },
        uAspect: { value: 1.0 }
      },
      vertexShader: 'varying vec2 vUv; void main(){ vUv = uv; gl_Position = vec4(position.xy, 0.0, 1.0); }',
      fragmentShader: `
        uniform sampler2D tDiffuse;
        uniform float uDistort;
        uniform float uAspect;
        varying vec2 vUv;
        void main() {
          vec2 uv = vUv;
          vec2 c = uv * 2.0 - 1.0;
          c.x *= uAspect;
          float r2 = dot(c, c);
          c *= 1.0 + uDistort * r2;
          c.x /= uAspect;
          uv = c * 0.5 + 0.5;
          vec2 d = uv - 0.5;
          float ca = 0.0018;
          vec3 col;
          col.r = texture2D(tDiffuse, uv + d * ca).r;
          col.g = texture2D(tDiffuse, uv).g;
          col.b = texture2D(tDiffuse, uv - d * ca).b;
          float vig = smoothstep(1.35, 0.30, length(c));
          col *= mix(0.58, 1.0, vig);
          gl_FragColor = vec4(col, 1.0);
        }`
    });
    const quad = new THREE.Mesh(new THREE.PlaneGeometry(2, 2), driverPostMat);
    quad.frustumCulled = false;
    driverPostScene.add(quad);
  }

  function renderDriverPost() {
    ensureDriverPost();
    const size = new THREE.Vector2();
    renderer.getDrawingBufferSize(size);
    if (!driverRT || driverRT.width !== size.x || driverRT.height !== size.y) {
      if (driverRT) driverRT.dispose();
      driverRT = new THREE.WebGLRenderTarget(size.x, size.y, {
        minFilter: THREE.LinearFilter, magFilter: THREE.LinearFilter,
        format: THREE.RGBAFormat, depthBuffer: true
      });
    }
    renderer.setScissorTest(false);
    renderer.setViewport(0, 0, innerWidth, innerHeight);
    renderer.setRenderTarget(driverRT);
    renderer.render(scene, camera);
    renderer.setRenderTarget(null);
    driverPostMat.uniforms.tDiffuse.value = driverRT.texture;
    driverPostMat.uniforms.uAspect.value = camera.aspect;
    renderer.render(driverPostScene, driverPostCam);
  }

  function animate(now) {
    requestAnimationFrame(animate);
    now = now || performance.now();
    const dt = Math.min(.05, (now - last) / 1000);
    frameMs = frameMs * .9 + ((now - last) || 16.7) * .1;
    fps = fps * .9 + (1 / Math.max(.001, dt)) * .1;
    frames++;
    last = now;
    if (!physicsMode) updateDrive(dt);
    updateAmmo(dt);
    const turretRate = physicsMode ? ((rig && rig.turretRate) ? rig.turretRate : 24) : 70;
    if (keys.KeyQ) turretCommand -= dt * turretRate;
    if (keys.KeyE) turretCommand += dt * turretRate;
    if (keys.PageUp) elevCommand = Math.min(20, elevCommand + dt * 12);
    if (keys.PageDown) elevCommand = Math.max(-5, elevCommand - dt * 12);
    if (spin) turretCommand += dt * turretRate * 0.75;
    turretCommand = ((turretCommand % 360) + 360) % 360;
    if (physicsMode && !document.hidden) { sendPhysics(now); pollPhysics(now); }
    else turretYaw = turretCommand;
    turretPivot.rotation.y = THREE.MathUtils.degToRad(turretYaw);
    if (t90Turret) t90Turret.rotation.y = -THREE.MathUtils.degToRad(turretYaw);
    if (t90GunPivot) {
      const elev = physicsMode ? physicsElev : elevCommand;
      t90GunPivot.rotation.x = THREE.MathUtils.degToRad(elev) * gunElevSign;
      gunRecoil *= Math.exp(-dt * 12);
      t90GunPivot.position.z = t90GunBaseZ + gunRecoil * gunRecoilSign;
    }
    if (t90Mode) {
      // 物理速度积分成履带位移；正反车都能看见链节/花纹前后走。
      trackPhase -= driveSpeed * dt;
      if (showChain && trackChain && trackChain.userData.update) trackChain.userData.update();
      if (showTrackDeform) updateTrackDeform();
      updateWheelDeform();
    }
    if (t90TrackMats.length) {
      for (const m of t90TrackMats) {
        if (m.map) { m.map.offset.y = (m.map.offset.y - driveSpeed * dt * 0.35) % 1; }
        if (m.userData.trackShade) m.userData.trackShade.value = trackPhase;
      }
    }
    // 用服务端 step 做插值，不假设 45ms/HTTP 到达间隔；state 抖动不会变成速度脉冲。
    if (physicsMode && physPrev && physNext) {
      const span = Math.max(1, physNext.step - physPrev.step);
      // 允许最多外推 0.8 个快照间隔：state 抖动时不再一到 next.step 就冻结。
      renderStep = Math.min(physNext.step + span * .8, renderStep + dt * 60);
      if (renderStep < physPrev.step) renderStep = physPrev.step;
      const t = Math.min(1.8, Math.max(0, (renderStep - physPrev.step) / span));
      vehicleRoot.position.x = physPrev.x + (physNext.x - physPrev.x) * t;
      vehicleRoot.position.z = physPrev.z + (physNext.z - physPrev.z) * t;
      const gp0 = Number.isFinite(physPrev.ground) ? physPrev.ground : 0;
      const gp1 = Number.isFinite(physNext.ground) ? physNext.ground : gp0;
      vehicleRoot.position.y = gp0 + (gp1 - gp0) * t;
      const y0 = THREE.MathUtils.degToRad(physPrev.yaw + 180);
      const y1 = THREE.MathUtils.degToRad(physNext.yaw + 180);
      let dy = y1 - y0;
      dy = Math.atan2(Math.sin(dy), Math.cos(dy));
      const p0 = THREE.MathUtils.degToRad(physPrev.pitch || 0);
      const p1 = THREE.MathUtils.degToRad(physNext.pitch || 0);
      const r0 = THREE.MathUtils.degToRad(physPrev.roll || 0);
      const r1 = THREE.MathUtils.degToRad(physNext.roll || 0);
      vehicleRoot.rotation.set(
        p0 + (p1 - p0) * t,
        y0 + dy * t,
        -(r0 + (r1 - r0) * t),
        'YXZ'
      );
    }
    // 相机：默认跟随车体；C 切到原点自由视角
    const cy = t90Mode ? 1.2 : 1.1;
    if (followCam) camTarget.set(vehicleRoot.position.x, vehicleRoot.position.y + cy, vehicleRoot.position.z);
    else camTarget.set(0, cy, 0);
    const cp = Math.cos(pitchCam), sp = Math.sin(pitchCam);
    camera.position.set(camTarget.x + Math.sin(yawCam) * cp * dist,
      camTarget.y + 1.1 + sp * dist * .65, camTarget.z + Math.cos(yawCam) * cp * dist);
    camera.lookAt(camTarget);
    if (viewMode > 0 && viewRoots[viewMode - 1] && viewLocal[viewMode - 1]) {
      const anchor = viewAnchors[viewMode - 1];
      const root = viewRoots[viewMode - 1];
      camera.position.copy(viewLocal[viewMode - 1]);
      root.localToWorld(camera.position);
      const spec = viewSpecs[viewMode - 1] || {};
      const q = new THREE.Quaternion();
      const src = viewMount(spec) === 'gun' && t90GunPivot ? t90GunPivot
        : (viewMount(spec) === 'turret' ? t90Turret : vehicleRoot);
      src.getWorldQuaternion(q);
      const aim = viewAim[viewMode - 1] || { yaw: 0, pitch: 0 };
      // 驾驶镜是 hull 局部系；实测它的 yaw/pitch 与鼠标/世界方向符号相反。
      const aimSign = (spec.id === 'driver') ? -1 : 1;
      q.multiply(new THREE.Quaternion().setFromEuler(new THREE.Euler(
        THREE.MathUtils.degToRad(aim.pitch) * aimSign,
        THREE.MathUtils.degToRad(aim.yaw) * aimSign, 0, 'YXZ')));
      const fwd = new THREE.Vector3(0, 0, -1).applyQuaternion(q);
      camera.lookAt(camera.position.clone().add(fwd));
      if (spec.fov && camera.fov !== spec.fov) { camera.fov = spec.fov; camera.updateProjectionMatrix(); }
      // 驾驶镜要“垂直 60、水平 110”：Three.js 的 fov 是垂直的，用独立 hfov 反推 aspect。
      const canvasAspect = renderer.domElement.width / Math.max(1, renderer.domElement.height);
      const wantAspect = spec.hfov
        ? Math.tan(THREE.MathUtils.degToRad(spec.hfov) / 2) / Math.tan(THREE.MathUtils.degToRad(spec.fov || 60) / 2)
        : canvasAspect;
      if (Math.abs(camera.aspect - wantAspect) > 1e-4) {
        camera.aspect = wantAspect;
        camera.updateProjectionMatrix();
      }
      // 摄像头贴在观瞄窗上：裁掉镜头前 0.32m 内的玻璃/邻近外壳，等效“前方半球透明”。
      const wantNear = .32;
      if (Math.abs(camera.near - wantNear) > 1e-4) { camera.near = wantNear; camera.updateProjectionMatrix(); }
    } else {
      const canvasAspect = renderer.domElement.width / Math.max(1, renderer.domElement.height);
      if (camera.aspect !== canvasAspect) { camera.aspect = canvasAspect; camera.updateProjectionMatrix(); }
      if (camera.fov !== 55) { camera.fov = 55; camera.updateProjectionMatrix(); }
      if (Math.abs(camera.near - .05) > 1e-4) { camera.near = .05; camera.updateProjectionMatrix(); }
    }
    for (const m of viewMarkers) {
      m.dot.visible = showViewDots && viewMode === 0;
      m.arrow.visible = showViewDots && viewMode === 0;
    }
    if (viewMode > 0 && viewSpecs[viewMode - 1] && viewSpecs[viewMode - 1].id === 'driver') {
      renderDriverPost();
    } else {
      renderer.autoClear = true;
      renderer.setScissorTest(false);
      renderer.setViewport(0, 0, innerWidth, innerHeight);
      renderer.render(scene, camera);
    }
    if (showHud && now - hudAt > 220) { hudAt = now; updateHud(false); }
  }

  function updateHud(force) {
    if (!showHud || !rig) return;
    const info = renderer.info.render;
    const tris = info.triangles || 0;
    const calls = info.calls || 0;
    const modelLine = t90Mode
      ? `Model      T-90SM glTF   ${fmt(t90Tris)} tri / ${t90Meshes} meshes
`
      : `Model      hull ${fmt(hullTris)} tri   turret ${fmt(turretTris)} tri
`;
    HUD.innerHTML =
      `<b>COFT · ${t90Mode ? 'T-90SM' : 'T-34-85'} DEBUG</b>  <span class="warn">${BUILD}</span>\n` +
      `FPS        <span class="ok">${fps.toFixed(1)}</span>   frame ${frameMs.toFixed(2)} ms\n` +
      `Render     ${innerWidth}×${innerHeight} @${renderer.getPixelRatio().toFixed(1)}x\n` +
      `Triangles  ${fmt(tris)}   draw calls ${calls}\n` +
      `Frames     ${fmt(frames)}\n` +
      modelLine +
      `\n` +
      (t90Mode ? `License    CC-BY-4.0 · Muhamad Mirza Arrafi\n` : '') +
      `Mass       ${fmt(rig.mass)} kg\n` +
      `Power      ${fmt(rig.power)} kW\n` +
      `Hull       ${rig.hullL.toFixed(2)} × ${rig.hullW.toFixed(2)} × ${rig.hullH.toFixed(2)} m\n` +
      `TrackForce ${fmt(rig.trackForce)} N\n` +
      `Armor      ${rig.armor.length} plates   Parts ${rig.parts.length}\n` +
      `TurretEq   armor ${turretArmor.children.length}   parts ${turretParts.children.length}\n` +
      `Gun        elev ${(physicsMode ? physicsElev : elevCommand).toFixed(1)}°   cmd ${elevCommand.toFixed(1)}°   recoil ${(gunRecoil * 1000).toFixed(0)} mm   pivot ${t90GunPivot ? 'yes' : 'no'}\n` +
      `Turret     local ${turretYaw.toFixed(1)}°  world ${((driveYaw * 180 / Math.PI + turretYaw + 540) % 360).toFixed(1)}°  body ${(driveYaw * 180 / Math.PI).toFixed(1)}°  ${spin ? '<span class="ok">spinning</span>' : '<span class="warn">idle</span>'}  parent ${t90Mode ? (t90Turret && t90Turret.parent === vehicleRoot ? 'vehicleRoot' : '?') : (turretPivot && turretPivot.parent === car ? 'car' : '?')}\n` +
      `Drive      ${Math.abs(driveSpeed * 3.6).toFixed(1)} km/h   heading ${(driveYaw * 180 / Math.PI).toFixed(1)}°   fwd ${fwdSign < 0 ? '-Z' : '+Z'}\n` +
      `Physics    ${physicsMode ? (physOk ? '<span class="ok">8092 live</span>' : '<span class="warn">8092 offline</span>') : '<span class="warn">kinematic</span>'}   turretCmd ${turretCommand.toFixed(1)}°\n` +
      `Tracks     ${t90Mode ? (t90TrackMats.length ? 'UV+phase' : 'no track material') : 'merged mesh (static)'}   Deform ${trackDeformGroup ? (showTrackDeform ? 'on' : 'off') : '-'}   Susp ${suspGroup ? (showSusp ? 'on' : 'off') : '-'}   Map ${terrainMap ? (showMap ? 'test_range' : 'off') : '-'}\n` +
      `View       ${viewMode ? (viewSpecs[viewMode-1] ? viewSpecs[viewMode-1].name + ' [' + viewMount(viewSpecs[viewMode-1]) + '→' + (viewRoots[viewMode-1] ? viewRoots[viewMode-1].name : '?') + ']' : viewMode) : 'free'}   edit ${viewSpecs[editView-1] ? viewSpecs[editView-1].name : editView}   dots ${showViewDots ? 'on' : 'off'}   (1-6 / 下拉)
` +
      `Camera     ${followCam ? 'follow' : 'free'}  yaw ${yawCam.toFixed(2)}  pitch ${pitchCam.toFixed(2)}  dist ${dist.toFixed(2)}\n` +
      `\n` +
      `A 装甲 ${showArmor ? 'on' : 'off'}   P 部件 ${showParts ? 'on' : 'off'}   W 线框 ${wire ? 'on' : 'off'}`;
  }

  function fmt(n) { return (Math.round(n) || 0).toLocaleString('en-US'); }
})();
