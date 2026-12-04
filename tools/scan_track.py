#!/usr/bin/env python3
"""Offline scan of the T-90 track geometry -> cold track.json.

Track meshes are identified from scan.json roles. The output is in
vehicleRoot-local coordinates after the viewer's root centering:
  x = lateral, y = vertical, z = longitudinal.
No runtime bbox/axis guessing is needed by the viewer when this file exists.
"""
import argparse, json, math, struct
from pathlib import Path


def mat_mul(a, b):
    c = [0.0] * 16
    for col in range(4):
        for row in range(4):
            c[col*4+row] = sum(a[k*4+row] * b[col*4+k] for k in range(4))
    return c


def node_local(n):
    if 'matrix' in n:
        return [float(x) for x in n['matrix']]
    t = n.get('translation', [0, 0, 0])
    q = n.get('rotation', [0, 0, 0, 1])
    s = n.get('scale', [1, 1, 1])
    x, y, z, w = q
    xx, yy, zz = x*x, y*y, z*z
    xy, xz, yz = x*y, x*z, y*z
    wx, wy, wz = w*x, w*y, w*z
    r = [1-2*(yy+zz), 2*(xy+wz), 2*(xz-wy),
         2*(xy-wz), 1-2*(xx+zz), 2*(yz+wx),
         2*(xz+wy), 2*(yz-wx), 1-2*(xx+yy)]
    return [r[0]*s[0], r[1]*s[0], r[2]*s[0], 0,
            r[3]*s[1], r[4]*s[1], r[5]*s[1], 0,
            r[6]*s[2], r[7]*s[2], r[8]*s[2], 0,
            t[0], t[1], t[2], 1]


def tp(m, p):
    x, y, z = p
    return [m[0]*x + m[4]*y + m[8]*z + m[12],
            m[1]*x + m[5]*y + m[9]*z + m[13],
            m[2]*x + m[6]*y + m[10]*z + m[14]]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--gltf', default='web-debug/models/T-90SM/scene.gltf')
    ap.add_argument('--scan', default='web-debug/models/T-90SM/scan.json')
    ap.add_argument('--susp', default='web-debug/models/T-90SM/suspension.json')
    ap.add_argument('--out', default='vehicles/_external/t90sm/track.json')
    a = ap.parse_args()
    g = Path(a.gltf)
    d = json.loads(g.read_text())
    binary = g.with_suffix('.bin').read_bytes()
    scan = json.loads(Path(a.scan).read_text())
    track_names = {p['name'] for p in scan['parts'] if p.get('role') == 'track'}

    def acc_pos(ai):
        ac = d['accessors'][ai]
        bv = d['bufferViews'][ac['bufferView']]
        off = bv.get('byteOffset', 0) + ac.get('byteOffset', 0)
        stride = bv.get('byteStride', 12)
        return [struct.unpack_from('<3f', binary, off + i*stride) for i in range(ac['count'])]

    def walk(i, parent, out):
        n = d['nodes'][i]
        world = mat_mul(parent, node_local(n))
        if 'mesh' in n:
            for prim in d['meshes'][n['mesh']].get('primitives', []):
                name = n.get('name', '')
                if name in track_names:
                    out.append((name, [tp(world, p) for p in acc_pos(prim['attributes']['POSITION'])]))
        for c in n.get('children', []):
            walk(c, world, out)

    out = []
    roots = d.get('scenes', [{}])[d.get('scene', 0)].get('nodes', [])
    for r in roots:
        walk(r, [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1], out)
    if not out:
        raise SystemExit('no track meshes found')

    # Same centering as viewer: x/z center, y to bottom.
    b = scan['bbox']
    root = [-(b[0]+b[3])/2, -b[1], -(b[2]+b[5])/2]
    pts = []
    names = []
    for name, vs in out:
        names.append(name)
        pts += [(p[0]+root[0], p[1]+root[1], p[2]+root[2]) for p in vs]

    def box_of(q):
        xs = [p[0] for p in q]; ys = [p[1] for p in q]; zs = [p[2] for p in q]
        return {'x0': min(xs), 'x1': max(xs), 'y0': min(ys), 'y1': max(ys), 'z0': min(zs), 'z1': max(zs)}

    bb = box_of(pts)
    left = [p for p in pts if p[0] < (bb['x0']+bb['x1'])*0.5]
    right = [p for p in pts if p[0] >= (bb['x0']+bb['x1'])*0.5]
    lb, rb = box_of(left), box_of(right)
    # Lower deformable strip: everything below the wheel hub band. The upper
    # arcs (idler/sprocket) remain rigid.
    cut = bb['y0'] + min(0.42, max(0.26, (bb['y1']-bb['y0']) * 0.28))
    cfg = {
        'format': 'coft-track-deform-v1',
        'source': 'tools/scan_track.py',
        'frame': 'vehicleRoot local: x lateral, y up, z longitudinal',
        'meshes': sorted(names),
        'vertexCount': len(pts),
        'bbox': {k: round(v, 4) for k, v in bb.items()},
        'sides': {
            'left': {'xCenter': round((lb['x0']+lb['x1'])/2, 4), 'xMin': round(lb['x0'], 4), 'xMax': round(lb['x1'], 4)},
            'right': {'xCenter': round((rb['x0']+rb['x1'])/2, 4), 'xMin': round(rb['x0'], 4), 'xMax': round(rb['x1'], 4)}
        },
        'deform': {
            'cutY': round(cut, 4),
            'z0': round(bb['z0'] + 0.06, 4),
            'z1': round(bb['z1'] - 0.06, 4),
            'linkWidth': round(min(0.62, max(0.42, (rb['x1']-rb['x0'])*0.28)), 4)
        }
    }
    # Suspension wheel centers are useful for future rigid arc translation.
    try:
        susp = json.loads(Path(a.susp).read_text())
        cfg['suspension'] = susp.get('points', [])
    except Exception:
        cfg['suspension'] = []
    Path(a.out).parent.mkdir(parents=True, exist_ok=True)
    Path(a.out).write_text(json.dumps(cfg, indent=2) + '\n')
    print('wrote', a.out, 'meshes', len(names), 'verts', len(pts), 'bbox', cfg['bbox'], 'cut', cfg['deform']['cutY'])


if __name__ == '__main__':
    main()
