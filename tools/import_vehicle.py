#!/usr/bin/env python3
"""Offline vehicle importer: OBJ (assimp output) -> coft vehicle pack.

No third-party deps. Keeps the visual mesh, builds a voxel-surface collision
mesh per part, guesses hull/turret/gun by connected components, writes a pack.

Usage:
  python3 tools/import_vehicle.py /path/to/vehicle.obj --id sample_vehicle --mass 32000
"""
import argparse, json, math, os, shutil, sys
from collections import defaultdict

def log(*a):
    print(*a, file=sys.stderr)

def load_obj(path):
    raw_v = []
    raw_f = []
    raw_g = []
    gnames = []
    gid = -1
    with open(path, 'r', encoding='utf-8', errors='replace') as f:
        for line in f:
            if line.startswith('v '):
                p = line.split()
                raw_v.append((float(p[1]), float(p[2]), float(p[3])))
            elif line.startswith('f '):
                idx = []
                for tok in line.split()[1:]:
                    i = int(tok.split('/')[0])
                    idx.append(i - 1 if i > 0 else len(raw_v) + i)
                for k in range(1, len(idx) - 1):
                    raw_f.append((idx[0], idx[k], idx[k + 1]))
                    raw_g.append(gid)
            elif line.startswith('g ') or line.startswith('o '):
                gnames.append(line.split(None, 1)[1].strip())
                if gid < 0:
                    gid = 0
                else:
                    gid += 1
    # weld by position (assimp writes unshared vertices); 0.1 mm in cm input
    q = 0.01
    keymap = {}
    remap = [0] * len(raw_v)
    verts = []
    for i, (x, y, z) in enumerate(raw_v):
        key = (round(x / q), round(y / q), round(z / q))
        j = keymap.get(key)
        if j is None:
            j = len(verts)
            keymap[key] = j
            verts.append((x, y, z))
        remap[i] = j
    faces = [(remap[a], remap[b], remap[c]) for a, b, c in raw_f]
    return verts, faces, raw_g, gnames

class UF:
    def __init__(self, n):
        self.p = list(range(n))
        self.r = [0] * n
    def find(self, a):
        p = self.p
        while p[a] != a:
            p[a] = p[p[a]]
            a = p[a]
        return a
    def union(self, a, b):
        a, b = self.find(a), self.find(b)
        if a == b:
            return
        if self.r[a] < self.r[b]:
            a, b = b, a
        self.p[b] = a
        if self.r[a] == self.r[b]:
            self.r[a] += 1

def components(nv, faces):
    uf = UF(nv)
    for a, b, c in faces:
        uf.union(a, b)
        uf.union(b, c)
    cmap = {}
    out = [0] * nv
    for i in range(nv):
        r = uf.find(i)
        k = cmap.get(r)
        if k is None:
            k = len(cmap)
            cmap[r] = k
        out[i] = k
    return out, len(cmap)

def comp_stats(verts, faces, comp, nc):
    boxes = [[1e30, 1e30, 1e30, -1e30, -1e30, -1e30, 0] for _ in range(nc)]
    for a, b, c in faces:
        k = comp[a]
        bx = boxes[k]
        for v in (a, b, c):
            x, y, z = verts[v]
            if x < bx[0]: bx[0] = x
            if y < bx[1]: bx[1] = y
            if z < bx[2]: bx[2] = z
            if x > bx[3]: bx[3] = x
            if y > bx[4]: bx[4] = y
            if z > bx[5]: bx[5] = z
        bx[6] += 1
    return boxes

def norm_tri(p, a, b, c):
    # distance^2 from p to triangle abc (Ericson)
    abx, aby, abz = b[0]-a[0], b[1]-a[1], b[2]-a[2]
    acx, acy, acz = c[0]-a[0], c[1]-a[1], c[2]-a[2]
    apx, apy, apz = p[0]-a[0], p[1]-a[1], p[2]-a[2]
    d1 = abx*apx + aby*apy + abz*apz
    d2 = acx*apx + acy*apy + acz*apz
    if d1 <= 0 and d2 <= 0:
        return apx*apx + apy*apy + apz*apz
    bpx, bpy, bpz = p[0]-b[0], p[1]-b[1], p[2]-b[2]
    d3 = abx*bpx + aby*bpy + abz*bpz
    d4 = acx*bpx + acy*bpy + acz*bpz
    if d3 >= 0 and d4 <= d3:
        return bpx*bpx + bpy*bpy + bpz*bpz
    vc = d1*d4 - d3*d2
    if vc <= 0 and d1 >= 0 and d3 <= 0:
        v = d1 / (d1 - d3)
        dx, dy, dz = apx - v*abx, apy - v*aby, apz - v*abz
        return dx*dx + dy*dy + dz*dz
    cpx, cpy, cpz = p[0]-c[0], p[1]-c[1], p[2]-c[2]
    d5 = abx*cpx + aby*cpy + abz*cpz
    d6 = acx*cpx + acy*cpy + acz*cpz
    if d6 >= 0 and d5 <= d6:
        return cpx*cpx + cpy*cpy + cpz*cpz
    vb = d5*d2 - d1*d6
    if vb <= 0 and d2 >= 0 and d6 <= 0:
        w = d2 / (d2 - d6)
        dx, dy, dz = apx - w*acx, apy - w*acy, apz - w*acz
        return dx*dx + dy*dy + dz*dz
    va = d3*d6 - d5*d4
    if va <= 0 and (d4 - d3) >= 0 and (d5 - d6) >= 0:
        w = (d4 - d3) / ((d4 - d3) + (d5 - d6))
        dx = bpx + w*(cpx - bpx)
        dy = bpy + w*(cpy - bpy)
        dz = bpz + w*(cpz - bpz)
        return dx*dx + dy*dy + dz*dz
    den = 1.0 / (va + vb + vc)
    v = vb * den
    w = vc * den
    dx = apx - (v*abx + w*acx)
    dy = apy - (v*aby + w*acy)
    dz = apz - (v*abz + w*acz)
    return dx*dx + dy*dy + dz*dz

def voxel_surface(tris, vox):
    # tris: list of ((x,y,z),(x,y,z),(x,y,z)) in meters
    occ = set()
    inv = 1.0 / vox
    rad = 0.60 * vox
    for a, b, c in tris:
        minx = min(a[0], b[0], c[0]); maxx = max(a[0], b[0], c[0])
        miny = min(a[1], b[1], c[1]); maxy = max(a[1], b[1], c[1])
        minz = min(a[2], b[2], c[2]); maxz = max(a[2], b[2], c[2])
        i0 = int(math.floor((minx - rad) * inv)); i1 = int(math.floor((maxx + rad) * inv))
        j0 = int(math.floor((miny - rad) * inv)); j1 = int(math.floor((maxy + rad) * inv))
        k0 = int(math.floor((minz - rad) * inv)); k1 = int(math.floor((maxz + rad) * inv))
        # skip absurdly large candidate sets (bad triangle / degenerate)
        if (i1-i0+1)*(j1-j0+1)*(k1-k0+1) > 200000:
            continue
        for i in range(i0, i1 + 1):
            cx = (i + 0.5) * vox
            for j in range(j0, j1 + 1):
                cy = (j + 0.5) * vox
                for k in range(k0, k1 + 1):
                    p = (cx, cy, (k + 0.5) * vox)
                    if norm_tri(p, a, b, c) <= rad * rad:
                        occ.add((i, j, k))
    return occ

def write_surface(occ, vox, path):
    verts = []
    faces = []
    index = {}
    def vid(p):
        key = (round(p[0], 6), round(p[1], 6), round(p[2], 6))
        v = index.get(key)
        if v is None:
            v = len(verts) + 1
            index[key] = v
            verts.append(key)
        return v
    dirs = [((1,0,0),((1,0,0),(1,1,0),(1,1,1),(1,0,1))),
            ((-1,0,0),((0,0,1),(0,1,1),(0,1,0),(0,0,0))),
            ((0,1,0),((0,1,0),(0,1,1),(1,1,1),(1,1,0))),
            ((0,-1,0),((0,0,0),(1,0,0),(1,0,1),(0,0,1))),
            ((0,0,1),((0,0,1),(1,0,1),(1,1,1),(0,1,1))),
            ((0,0,-1),((0,0,0),(0,1,0),(1,1,0),(1,0,0)))]
    for (i, j, k) in sorted(occ):
        for (di, dj, dk), corners in dirs:
            if (i + di, j + dj, k + dk) in occ:
                continue
            q = []
            for cx, cy, cz in corners:
                q.append(vid(((i + cx) * vox, (j + cy) * vox, (k + cz) * vox)))
            faces.append((q[0], q[1], q[2], q[3]))
    with open(path, 'w', encoding='utf-8') as f:
        f.write('# coft collision (voxel surface), voxel=%.4f m\n' % vox)
        for v in verts:
            f.write('v %.6f %.6f %.6f\n' % v)
        for q in faces:
            f.write('f %d %d %d %d\n' % q)
    return len(verts), len(faces)

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('obj')
    ap.add_argument('--id', required=True)
    ap.add_argument('--out', default='vehicles/_external')
    ap.add_argument('--mass', type=float, default=32000)
    ap.add_argument('--voxel', type=float, default=0.25)
    ap.add_argument('--max-hull', type=float, default=0.0, help='max collision quads for hull (0=no cap)')
    args = ap.parse_args()

    log('load', args.obj)
    verts, faces, fg, gnames = load_obj(args.obj)
    log('verts', len(verts), 'tris', len(faces), 'groups', len(gnames))
    ng = max(1, len(gnames))
    boxes = [[1e30, 1e30, 1e30, -1e30, -1e30, -1e30, 0] for _ in range(ng)]
    for (a, b, c), g in zip(faces, fg):
        k = 0 if g < 0 else min(g, ng - 1)
        bx = boxes[k]
        for v in (a, b, c):
            x, y, z = verts[v]
            if x < bx[0]: bx[0] = x
            if y < bx[1]: bx[1] = y
            if z < bx[2]: bx[2] = z
            if x > bx[3]: bx[3] = x
            if y > bx[4]: bx[4] = y
            if z > bx[5]: bx[5] = z
        bx[6] += 1
    valid = [i for i in range(ng) if boxes[i][6] > 0]
    if not valid:
        raise SystemExit('no triangles')
    hull_c = max(valid, key=lambda i: (boxes[i][3]-boxes[i][0])*(boxes[i][4]-boxes[i][1])*(boxes[i][5]-boxes[i][2]))
    hb = boxes[hull_c]
    ground_y = min(verts[v][1] for v in range(len(verts)))
    hull_miny = ground_y
    hull_h = hb[4] - ground_y
    hull_maxy = hb[4]
    hull_foot = (hb[3]-hb[0]) * (hb[5]-hb[2])
    # normalize: cm -> m, rotate old +X to +Z (yaw -90), origin at hull base center
    cx = (hb[0] + hb[3]) * 0.5
    cz = (hb[2] + hb[5]) * 0.5
    def tr(p):
        x, y, z = p
        x = (x - cx) * 0.01
        y = (y - hull_miny) * 0.01
        z = (z - cz) * 0.01
        return (z, y, -x)  # old +X -> new +Z
    nverts = [tr(p) for p in verts]
    # classify components
    parts = {'hull': [], 'turret': [], 'gun': [], 'gear': []}
    part_of_group = {}
    part_info = {}
    for i in valid:
        b = boxes[i]
        sx = (b[3]-b[0])*0.01; sy = (b[4]-b[1])*0.01; sz = (b[5]-b[2])*0.01
        dims = sorted([sx, sy, sz])
        long_axis = max(sx, sy, sz)
        miny = (b[1]-hull_miny)*0.01
        rel_h = miny / max(0.01, hull_h * 0.01)
        foot = (b[3]-b[0])*(b[5]-b[2])*1e-4
        name = 'hull'
        horiz = sorted([sx, sz])
        if i != hull_c and miny > hull_maxy - 0.05 and tris < 1000:
            name = 'detail'
        elif i != hull_c and long_axis > 1.4 and dims[1] < 0.40 and miny > 0.4:
            name = 'gun'
        elif (i != hull_c and rel_h > 0.50 and 0.45 < sy < 1.6
              and horiz[1] < 4.5 and horiz[0] > 1.1 and foot < hull_foot * 0.75):
            name = 'turret'
        elif i != hull_c and miny < hull_h * 0.35 and long_axis > 1.6:
            name = 'gear'
        parts[name].append(i)
        part_of_group[i] = name
        part_info[i] = {'name': name, 'group': gnames[i] if i < len(gnames) else str(i),
                        'tris': b[6], 'dims': [round(sx,3), round(sy,3), round(sz,3)],
                        'miny': round(miny,3), 'foot_m2': round(foot,2)}
    os.makedirs(args.out, exist_ok=True)
    pack = os.path.join(args.out, args.id)
    os.makedirs(pack, exist_ok=True)
    # transformed visual obj + mtl
    src_dir = os.path.dirname(os.path.abspath(args.obj))
    with open(os.path.join(pack, 'body.obj'), 'w', encoding='utf-8') as f:
        f.write('# coft vehicle body (normalized: m, +Z forward)\n')
        for x, y, z in nverts:
            f.write('v %.5f %.5f %.5f\n' % (x, y, z))
        for a, b, c in faces:
            f.write('f %d %d %d\n' % (a + 1, b + 1, c + 1))
    mtl = os.path.splitext(os.path.abspath(args.obj))[0] + '.mtl'
    if os.path.exists(mtl):
        shutil.copy(mtl, os.path.join(pack, 'body.mtl'))
    # collision per part (face list by component membership)
    tri_by_part = defaultdict(list)
    for (a, b, c), g in zip(faces, fg):
        k = 0 if g < 0 else min(g, ng - 1)
        nm = part_of_group.get(k, 'hull')
        tri_by_part[nm].append((nverts[a], nverts[b], nverts[c]))
    report = {'source': os.path.abspath(args.obj), 'vertices': len(verts), 'triangles': len(faces),
              'groups': len(gnames), 'voxel_m': args.voxel, 'parts': {}}
    for nm, tris in tri_by_part.items():
        log('voxelize', nm, len(tris), 'tris')
        occ = voxel_surface(tris, args.voxel)
        nv, nq = write_surface(occ, args.voxel, os.path.join(pack, 'collision_%s.obj' % nm))
        report['parts'][nm] = {'tris': len(tris), 'collision_vertices': nv, 'collision_quads': nq}
    # rig
    hull_dims = [round((hb[3]-hb[0])*0.01,3), round((hb[5]-hb[2])*0.01,3), round(hull_h*0.01,3)]
    with open(os.path.join(pack, 'manifest.txt'), 'w', encoding='utf-8') as f:
        f.write('kind = vehicle\nid = %s\nname = %s (external)\nrig = vehicle.rig\nbody = body.obj\n' % (args.id, args.id))
    with open(os.path.join(pack, 'vehicle.rig'), 'w', encoding='utf-8') as f:
        f.write('# placeholder rig; tune mass/power/geometry from mesh\n')
        f.write('mass = %.0f\n' % args.mass)
        f.write('hullL = %.3f\nhullW = %.3f\nhullH = %.3f\n' % (hull_dims[0], hull_dims[1], hull_dims[2]))
        f.write('muzzleSpeed = 792\nshellMass = 9.2\ncaliber = 85\n')
    with open(os.path.join(pack, 'parts.json'), 'w', encoding='utf-8') as f:
        json.dump({'parts': {str(k): v for k, v in part_info.items()},
                   'groups': {nm: [int(i) for i in v] for nm, v in parts.items()}}, f, indent=1)
    with open(os.path.join(pack, 'LICENSE-NOTES.txt'), 'w', encoding='utf-8') as f:
        f.write('EXTERNAL ASSET - NOT FOR DISTRIBUTION.\nSource: %s\n'
                'License status unknown; confirm with the author before any release.\n'
                'Excluded from release packaging by default.\n' % os.path.abspath(args.obj))
    report['hull_dims_m'] = hull_dims
    with open(os.path.join(pack, 'import_report.json'), 'w', encoding='utf-8') as f:
        json.dump(report, f, indent=1)
    log(json.dumps(report, indent=1))

if __name__ == '__main__':
    main()
