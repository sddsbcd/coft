#!/usr/bin/env python3
"""Cold-save the T-90 turret ring pivot from geometry (not turret bbox center).

Algorithm: take the largest turret mesh (by vertex count), find its lowest
0.15 m band, and use that band's XZ bbox center + min Y. Convert to vehicleRoot
local coordinates after the loader's root centering. Writes turret.json.
"""
import argparse, json, struct, sys
from pathlib import Path

def mat_mul(a, b):
    c = [0.0] * 16
    for col in range(4):
        for row in range(4):
            c[col*4+row] = sum(a[k*4+row] * b[col*4+k] for k in range(4))
    return c
I = [1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1]

def node_local(n):
    if 'matrix' in n: return [float(x) for x in n['matrix']]
    t=n.get('translation',[0,0,0]); q=n.get('rotation',[0,0,0,1]); s=n.get('scale',[1,1,1])
    x,y,z,w=q; xx,yy,zz=x*x,y*y,z*z; xy,xz,yz=x*y,x*z,y*z; wx,wy,wz=w*x,w*y,w*z
    r=[1-2*(yy+zz),2*(xy+wz),2*(xz-wy), 2*(xy-wz),1-2*(xx+zz),2*(yz+wx), 2*(xz+wy),2*(yz-wx),1-2*(xx+yy)]
    return [r[0]*s[0],r[1]*s[0],r[2]*s[0],0, r[3]*s[1],r[4]*s[1],r[5]*s[1],0, r[6]*s[2],r[7]*s[2],r[8]*s[2],0, t[0],t[1],t[2],1]

def tp(m,p):
    x,y,z=p
    return [m[0]*x+m[4]*y+m[8]*z+m[12], m[1]*x+m[5]*y+m[9]*z+m[13], m[2]*x+m[6]*y+m[10]*z+m[14]]

def main():
    ap=argparse.ArgumentParser()
    ap.add_argument('--gltf', default='web-debug/models/T-90SM/scene.gltf')
    ap.add_argument('--scan', default='web-debug/models/T-90SM/scan.json')
    ap.add_argument('--out', default='web-debug/models/T-90SM/turret.json')
    ap.add_argument('--band', type=float, default=0.15)
    a=ap.parse_args()
    g=Path(a.gltf); d=json.loads(g.read_text()); bin_=g.with_suffix('.bin').read_bytes()
    scan=json.loads(Path(a.scan).read_text())
    turret_names={p['name'] for p in scan['parts'] if p.get('role')=='turret'}
    def acc_pos(ai):
        ac=d['accessors'][ai]; bv=d['bufferViews'][ac['bufferView']]
        off=bv.get('byteOffset',0)+ac.get('byteOffset',0); st=bv.get('byteStride',12)
        return [struct.unpack_from('<3f',bin_,off+i*st) for i in range(ac['count'])]
    def walk(i,par,out):
        n=d['nodes'][i]; w=mat_mul(par,node_local(n))
        if 'mesh' in n:
            for pr in d['meshes'][n['mesh']].get('primitives',[]):
                out.append((n.get('name',''), [tp(w,p) for p in acc_pos(pr['attributes']['POSITION'])]))
        for c in n.get('children',[]): walk(c,w,out)
    out=[]; walk(d['scenes'][d.get('scene',0)]['nodes'][0],I,out)
    b=scan['bbox']; root=[-(b[0]+b[3])/2, -b[1], -(b[2]+b[5])/2]  # same centering as viewer
    parts=[(n,v) for n,v in out if n in turret_names and v]
    if not parts: sys.exit('no turret meshes')
    name,vs=max(parts,key=lambda t:len(t[1]))
    w=[(p[0]+root[0],p[1]+root[1],p[2]+root[2]) for p in vs]
    miny=min(p[1] for p in w)
    band=[p for p in w if p[1]<=miny+a.band]
    x0=min(p[0] for p in band); x1=max(p[0] for p in band)
    z0=min(p[2] for p in band); z1=max(p[2] for p in band)
    pivot=[round((x0+x1)/2,4),round(miny,4),round((z0+z1)/2,4)]
    cfg={'frame':'vehicleRoot local: +X right, +Y up, -Z forward','pivot':pivot,
         'radius':round(max(x1-x0,z1-z0)/2,3),
         'source':'cold-saved ringFootprint: largest turret mesh, lowest %.2fm band' % a.band,
         'mesh':name,'note':'turret is not circular; do not derive from turret bbox/centroid at runtime'}
    Path(a.out).write_text(json.dumps(cfg,indent=2)+'\n')
    print('wrote',a.out,'mesh',name,'pivot',pivot,'band verts',len(band))

if __name__=='__main__': main()
