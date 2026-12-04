#!/usr/bin/env python3
"""COFT procedural test range generator.

Outputs one height source for both physics and rendering:
  heightmap.png  16-bit grayscale, row-major (z rows, x cols)
  terrain.obj    low-poly visual mesh sampled from the same grid
  terrain.mtl    neutral material
  meta.json      world size, origin, height range, spawn, seed
Use --help for options. No external assets; deterministic by seed.
"""
import argparse, json, math, os
from PIL import Image

def smooth(t):
    t = max(0.0, min(1.0, t))
    return t * t * (3.0 - 2.0 * t)

def hash2(ix, iz, seed):
    h = (ix * 374761393 + iz * 668265263 + seed * 1442695041) & 0xffffffff
    h = ((h ^ (h >> 13)) * 1274126177) & 0xffffffff
    h ^= h >> 16
    return (h & 0x7fffffff) / 0x7fffffff

def noise(x, z, seed):
    xi, zi = math.floor(x), math.floor(z)
    fx, fz = x - xi, z - zi
    u, v = smooth(fx), smooth(fz)
    a = hash2(xi, zi, seed); b = hash2(xi + 1, zi, seed)
    c = hash2(xi, zi + 1, seed); d = hash2(xi + 1, zi + 1, seed)
    return (a + (b - a) * u) * (1 - v) + (c + (d - c) * u) * v

def fbm(x, z, seed):
    h = 0.0; amp = 1.0; norm = 0.0
    for o in range(4):
        h += amp * (noise(x * (0.012 * (2 ** o)), z * (0.012 * (2 ** o)), seed + o * 17) - 0.5)
        norm += amp; amp *= 0.5
    return h / norm

def height(x, z, seed=1337, size=512.0):
    # rolling ground, roughly -12..+12 m before features
    h = fbm(x, z, seed) * 26.0
    # flat spawn pad around origin
    r = math.hypot(x, z)
    flat = 1.0 - smooth((r - 22.0) / 26.0)
    h *= (1.0 - flat)
    # anti-tank ditch across the front lane (z ~ -85)
    if -150 <= x <= 150:
        d = abs(z + 85.0)
        if d < 14.0:
            trench = 5.5 * (1.0 - smooth(d / 14.0))
            # keep a crossing ramp at x ~ 55..75
            if not (50 <= x <= 80):
                h -= trench
    # assault ramp on the right side of spawn
    if 40 <= z <= 85 and -35 <= x <= -5:
        t = smooth((z - 40.0) / 45.0)
        h += 6.0 * t
    # target lane: gentle flat strip at z ~ 120
    if 95 <= z <= 145 and -120 <= x <= 120:
        t = 1.0 - smooth(abs(z - 120.0) / 25.0)
        h = h * (1.0 - 0.65 * t) + 1.0 * t
    # 边界土堤：防止测试车开出视觉地形后悬空；留 10m 缓冲。
    half = size * 0.5
    edge = max(abs(x), abs(z))
    wall = 20.0 * smooth((edge - (half - 12.0)) / 12.0)
    h += wall
    return h

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--out', default='maps/test_range')
    ap.add_argument('--size', type=float, default=512.0, help='world size meters')
    ap.add_argument('--res', type=int, default=257, help='heightmap samples per side')
    ap.add_argument('--seg', type=int, default=128, help='visual mesh segments per side')
    ap.add_argument('--seed', type=int, default=1337)
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    n = a.res
    half = a.size * 0.5
    step = a.size / (n - 1)
    hs = []
    lo, hi = 1e9, -1e9
    for iz in range(n):
        z = -half + iz * step
        row = []
        for ix in range(n):
            x = -half + ix * step
            v = height(x, z, a.seed, a.size)
            row.append(v); lo = min(lo, v); hi = max(hi, v)
        hs.append(row)
    # 16-bit normalized PNG
    img = Image.new('I;16', (n, n))
    px = img.load()
    for iz in range(n):
        for ix in range(n):
            px[ix, iz] = int(round((hs[iz][ix] - lo) / max(1e-9, hi - lo) * 65535.0))
    img.save(os.path.join(a.out, 'heightmap.png'))
    # visual OBJ from same heights (bilinear sample)
    seg = a.seg
    verts = []
    for iz in range(seg + 1):
        z = -half + a.size * iz / seg
        for ix in range(seg + 1):
            x = -half + a.size * ix / seg
            fx = (x + half) / step; fz = (z + half) / step
            ix0 = min(n - 2, max(0, int(fx))); iz0 = min(n - 2, max(0, int(fz)))
            tx = fx - ix0; tz = fz - iz0
            h00 = hs[iz0][ix0]; h10 = hs[iz0][ix0 + 1]
            h01 = hs[iz0 + 1][ix0]; h11 = hs[iz0 + 1][ix0 + 1]
            h = (h00 * (1 - tx) + h10 * tx) * (1 - tz) + (h01 * (1 - tx) + h11 * tx) * tz
            verts.append((x, h, z))
    def vid(ix, iz): return iz * (seg + 1) + ix + 1
    obj = ['# COFT procedural test range', 'mtllib terrain.mtl', 'o terrain', 'usemtl terrain_mat']
    for v in verts: obj.append('v %.4f %.4f %.4f' % v)
    for iz in range(seg):
        for ix in range(seg):
            a0 = vid(ix, iz); b0 = vid(ix + 1, iz); c0 = vid(ix + 1, iz + 1); d0 = vid(ix, iz + 1)
            # CCW from above (+Y): a->d->c and a->c->b
            obj.append('f %d %d %d' % (a0, d0, c0)); obj.append('f %d %d %d' % (a0, c0, b0))
    open(os.path.join(a.out, 'terrain.obj'), 'w').write('\n'.join(obj) + '\n')
    open(os.path.join(a.out, 'terrain.mtl'), 'w').write('newmtl terrain_mat\nKd 0.38 0.44 0.32\nKa 0.1 0.1 0.1\nKs 0.05 0.05 0.05\nNs 8\n')
    meta = {
        'format': 'coft-terrain-v1', 'seed': a.seed,
        'worldSizeM': a.size, 'originM': [-half, -half],
        'heightmap': {'file': 'heightmap.png', 'res': n, 'minHeightM': lo, 'maxHeightM': hi, 'stepM': step},
        'visual': {'file': 'terrain.obj', 'segments': seg, 'tris': seg * seg * 2},
        'spawn': {'x': 0.0, 'y': 0.0, 'z': 0.0},
        'notes': 'heightmap rows are +Z, cols are +X; height = min + (pixel/65535)*(max-min)'
    }
    json.dump(meta, open(os.path.join(a.out, 'meta.json'), 'w'), ensure_ascii=False, indent=2)
    open(os.path.join(a.out, 'README.md'), 'w').write('# COFT test range\n\nProcedural, deterministic (seed %d). No external assets.\n\n- heightmap.png: 16-bit, %d x %d, %gm world.\n- terrain.obj/mtl: visual mesh sampled from the same height grid.\n- meta.json: heights, origin, spawn, seed.\n\nLicense: original procedural output, CC0-1.0.\n' % (a.seed, n, n, a.size))
    open(os.path.join(a.out, 'LICENSE'), 'w').write('CC0-1.0\nGenerated by tools/gen_terrain.py; no third-party assets.\n')
    print('wrote', a.out, 'res', n, 'height', round(lo, 2), '..', round(hi, 2), 'tris', seg * seg * 2)

if __name__ == '__main__':
    main()
