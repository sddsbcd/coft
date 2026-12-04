#!/usr/bin/env python3
"""Cold-save wheel COMPONENTS for T-90 (not arbitrary vertices).

Each connected component near a suspension point is classified as a wheel
part; side skirts / hull strips are rejected by size and longitudinal extent.
Runtime only moves the indexed components; no runtime geometry guessing.
"""
import argparse, json, struct
from pathlib import Path
import scan_model as sm


def mat_walk(d, binary, i, parent, out):
    n = d['nodes'][i]
    w = sm.mat_mul(parent, sm.node_local(n))
    if 'mesh' in n:
        for pr in d['meshes'][n['mesh']].get('primitives', []):
            mat = d['materials'][pr['material']].get('name', '') if 'material' in pr else ''
            if 'track' in mat.lower():
                continue
            ac = d['accessors'][pr['attributes']['POSITION']]
            bv = d['bufferViews'][ac['bufferView']]
            off = bv.get('byteOffset', 0) + ac.get('byteOffset', 0)
            st = bv.get('byteStride', 12)
            vs = [sm.transform_point(w, struct.unpack_from('<3f', binary, off + k*st)) for k in range(ac['count'])]
            ind = None
            if 'indices' in pr:
                ia = d['accessors'][pr['indices']]
                ib = d['bufferViews'][ia['bufferView']]
                io = ib.get('byteOffset', 0) + ia.get('byteOffset', 0)
                fmt = {5123: 'H', 5125: 'I'}[ia['componentType']]
                sz = 2 if ia['componentType'] == 5123 else 4
                ind = [struct.unpack_from('<' + fmt, binary, io + k*sz)[0] for k in range(ia['count'])]
            out.append((n.get('name', ''), vs, ind))
    for c in n.get('children', []):
        mat_walk(d, binary, c, w, out)


def components(vs, ind):
    n = len(vs)
    parent = list(range(n))
    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x
    def uni(a, b):
        ra, rb = find(a), find(b)
        if ra != rb: parent[rb] = ra
    if ind:
        for i in range(0, len(ind), 3):
            a, b, c = ind[i:i+3]
            uni(a, b); uni(a, c); uni(b, c)
    out = {}
    for i in range(n):
        out.setdefault(find(i), []).append(i)
    return list(out.values())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--gltf', default='web-debug/models/T-90SM/scene.gltf')
    ap.add_argument('--scan', default='web-debug/models/T-90SM/scan.json')
    ap.add_argument('--susp', default='web-debug/models/T-90SM/suspension.json')
    ap.add_argument('--out', default='vehicles/_external/t90sm/wheels.json')
    a = ap.parse_args()
    g = Path(a.gltf); d = json.loads(g.read_text()); binary = g.with_suffix('.bin').read_bytes()
    scan = json.loads(Path(a.scan).read_text()); susp = json.loads(Path(a.susp).read_text())
    b = scan['bbox']; root = [-(b[0]+b[3])/2, -b[1], -(b[2]+b[5])/2]
    meshes = []
    for r in d['scenes'][d.get('scene', 0)]['nodes']:
        mat_walk(d, binary, r, [1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1], meshes)
    points = susp['points']
    result = []
    total = 0
    for name, vs, ind in meshes:
        local = [(p[0]+root[0], p[1]+root[1], p[2]+root[2]) for p in vs]
        groups = []
        for comp in components(local, ind):
            xs = [local[i][0] for i in comp]; ys = [local[i][1] for i in comp]; zs = [local[i][2] for i in comp]
            x0,x1 = min(xs),max(xs); y0,y1 = min(ys),max(ys); z0,z1 = min(zs),max(zs)
            cx,cy,cz = (x0+x1)/2,(y0+y1)/2,(z0+z1)/2
            sx,sy,sz = x1-x0,y1-y0,z1-z0
            # Wheel parts are compact; side skirts are long in z and rejected.
            if sy < .18 or sz < .18 or sz > 1.25 or sy > 1.1 or sx > .65: continue
            if cy > 1.45 or cy < .05: continue
            # nearest suspension point on same side
            best = None; bd = 1e9
            for wi, sp in enumerate(points):
                if (cx < 0) != (sp['side'] < 0): continue
                d2 = ((cx-sp['side'])/.7) ** 2 + ((cz + sp['fwd'])/.75) ** 2
                if d2 < bd: bd = d2; best = wi
            if best is None or bd > 1.0: continue
            groups.append({'wheel': best, 'indices': comp, 'center': [round(cx,3), round(cy,3), round(cz,3)]})
            total += len(comp)
        if groups: result.append({'name': name, 'groups': groups})
    cfg = {'format': 'coft-wheel-deform-v2', 'frame': 'vehicleRoot local',
           'source': 'tools/scan_wheels.py', 'meshes': result}
    Path(a.out).parent.mkdir(parents=True, exist_ok=True)
    Path(a.out).write_text(json.dumps(cfg, separators=(',', ':')) + '\n')
    print('wrote', a.out, 'meshes', len(result), 'components', sum(len(m['groups']) for m in result), 'verts', total)
    for m in result:
        print(' ', m['name'], 'groups', [(g['wheel'], len(g['indices']), g['center']) for g in m['groups']])


if __name__ == '__main__':
    main()
