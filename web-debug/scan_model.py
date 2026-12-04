#!/usr/bin/env python3
"""One-click vehicle model scanner: glTF/OBJ -> parts + axis + role guesses."""
import json, math, os, sys, argparse

def mat_mul(a, b):
    # column-major 4x4
    c = [0.0] * 16
    for col in range(4):
        for row in range(4):
            c[col*4+row] = sum(a[k*4+row] * b[col*4+k] for k in range(4))
    return c

def mat_ident():
    return [1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1]

def node_local(n):
    if 'matrix' in n: return [float(x) for x in n['matrix']]
    t = n.get('translation',[0,0,0]); q = n.get('rotation',[0,0,0,1]); s = n.get('scale',[1,1,1])
    x,y,z,w = q
    xx,yy,zz = x*x,y*y,z*z; xy,xz,yz = x*y,x*z,y*z; wx,wy,wz = w*x,w*y,w*z
    r = [1-2*(yy+zz), 2*(xy+wz), 2*(xz-wy),
         2*(xy-wz), 1-2*(xx+zz), 2*(yz+wx),
         2*(xz+wy), 2*(yz-wx), 1-2*(xx+yy)]
    # column-major TRS
    return [r[0]*s[0], r[1]*s[0], r[2]*s[0], 0,
            r[3]*s[1], r[4]*s[1], r[5]*s[1], 0,
            r[6]*s[2], r[7]*s[2], r[8]*s[2], 0,
            t[0], t[1], t[2], 1]

def transform_point(m, p):
    x,y,z = p
    return [m[0]*x+m[4]*y+m[8]*z+m[12],
            m[1]*x+m[5]*y+m[9]*z+m[13],
            m[2]*x+m[6]*y+m[10]*z+m[14]]

def bbox_union(a,b):
    if a is None: return list(b)
    return [min(a[0],b[0]),min(a[1],b[1]),min(a[2],b[2]),max(a[3],b[3]),max(a[4],b[4]),max(a[5],b[5])]

def bbox_size(b): return [b[3]-b[0],b[4]-b[1],b[5]-b[2]]
def bbox_center(b): return [(b[0]+b[3])/2,(b[1]+b[4])/2,(b[2]+b[5])/2]
def area_xz(b): return max(0.0,b[3]-b[0])*max(0.0,b[5]-b[2])
def overlap_xz(a,b):
    dx=max(0.0,min(a[3],b[3])-max(a[0],b[0]))
    dz=max(0.0,min(a[5],b[5])-max(a[2],b[2]))
    return dx*dz
def expand_xz(b,m):
    return [b[0]-m,b[1],b[2]-m,b[3]+m,b[4],b[5]+m]

def estimate_ring(parts, total, h):
    """用大件水平截面找收窄的“颈部”；装饰小件不参与。"""
    if total is None: return total[1] + 0.5*h
    diag = math.sqrt(sum(v*v for v in bbox_size(total)))
    big = []
    for p in parts:
        b=p['bbox']; d=math.sqrt(sum(v*v for v in bbox_size(b)))
        if d > 0.08*diag and b[3]-b[0] > 0.02*diag:
            big.append(b)
    if not big: return total[1] + 0.55*h
    best_y = total[1] + 0.55*h; best_drop = 0.0; prev = None
    for k in range(1,80):
        y = total[1] + h*k/80.0
        xs=[]; zs=[]
        for b in big:
            if b[1] <= y <= b[4]:
                xs += [b[0],b[3]]; zs += [b[2],b[5]]
        if not xs: continue
        area = (max(xs)-min(xs)) * (max(zs)-min(zs))
        if prev is not None and 0.30 <= k/80.0 <= 0.80:
            drop = prev - area
            if drop > best_drop:
                best_drop = drop; best_y = y
        prev = area
    return best_y

def classify(parts):
    total = None
    for p in parts: total = bbox_union(total,p['bbox'])
    if not total: return total, parts
    s = bbox_size(total); h = max(1e-6,s[1]); W,L = max(s[0],1e-6),max(s[2],1e-6)
    hull_top = total[1] + 0.55 * h
    max_horiz = max(W,L)
    for p in parts:
        b=p['bbox']; sz=bbox_size(b); c=bbox_center(b)
        cy=(c[1]-total[1])/h
        nm=(p.get('name','')+' '+p.get('material','')).lower()
        role='hull'; conf=.35
        # 炮管：必须先足够长，避免车长塔/小舱盖被长宽比误判
        if (max(sz[0],sz[2]) > 2.2 * max(1e-6,min(sz[0],sz[2]))
                and max(sz[0],sz[2]) > 0.35*max_horiz
                and sz[1] < 0.35*h and cy > 0.25):
            role='gun'; conf=.8
        elif 'track' in nm or 'wheel' in nm:
            role='track'; conf=.9
        elif b[4] > hull_top + 0.25*h and max(sz[0],sz[2]) < 0.62*max_horiz and sz[1] < 0.65*h:
            role='turret'; conf=.65
        elif cy < 0.15 and (sz[0] > .45*W or sz[2] > .45*L) and sz[1] < .3*h:
            role='track'; conf=.4
        p['role']=role; p['confidence']=round(conf,2); p['cyNorm']=round(cy,3)

    # 小体积/附件：用“与炮塔簇 XZ 投影的重叠比例”判归属，而不是只看中心点。
    total_diag = math.sqrt(sum(v*v for v in s))
    tur = [p for p in parts if p['role']=='turret']
    if tur:
        tb = None
        for t in tur:
            tb = bbox_union(tb, t['bbox'])
        ring = min(t['bbox'][1] for t in tur)
        margin = max(0.04, 0.015*total_diag)
        ref = expand_xz(tb, margin)
        ref_area = max(1e-9, area_xz(ref))
        for p in parts:
            b=p['bbox']; diag=math.sqrt(sum(v*v for v in bbox_size(b)))
            if p['role'] in ('track','gun','turret'):
                continue
            # 垂直门槛：炮塔座圈以下的件一律不挂（顶甲/车体装饰留 hull）
            if b[1] < ring - max(0.08, 0.01*total_diag):
                continue
            # 过大件不靠重叠硬挂，避免整块车体上装甲被吞
            if area_xz(b) > 1.25*ref_area:
                continue
            ratio = overlap_xz(b, ref) / max(1e-9, area_xz(b))
            c = bbox_center(b)
            inside = (ref[0] <= c[0] <= ref[3] and ref[2] <= c[2] <= ref[5])
            p['turretOverlap'] = round(ratio, 3)
            if ratio > 0.40 or (inside and ratio > 0.20):
                p['role']='turret'; p['confidence']=.55
            elif diag < 0.04*total_diag or p.get('tris',0) < 30:
                p['role']='decor'; p['confidence']=.6
    return total, parts

def scan_gltf(path):
    d=json.load(open(path,encoding='utf-8'))
    nodes=d.get('nodes',[]); meshes=d.get('meshes',[]); mats=d.get('materials',[])
    parts=[]; total=None
    def walk(i, parent):
        nonlocal total
        n=nodes[i]; world=mat_mul(parent,node_local(n))
        if 'mesh' in n:
            m=meshes[n['mesh']]
            for prim in m.get('primitives',[]):
                acc=d['accessors'][prim['attributes']['POSITION']]
                mn=acc.get('min'); mx=acc.get('max')
                if not mn or not mx: continue
                b=None
                for x in (mn[0],mx[0]):
                    for y in (mn[1],mx[1]):
                        for z in (mn[2],mx[2]):
                            p=transform_point(world,[x,y,z]); bb=[p[0],p[1],p[2],p[0],p[1],p[2]]
                            b=bbox_union(b,bb)
                mi=prim.get('material'); mname=mats[mi].get('name','') if mi is not None and mi<len(mats) else ''
                parts.append({'name':n.get('name','node%d'%i),'mesh':n['mesh'],'material':mname,
                              'tris':acc.get('count',0)//3,'bbox':b})
        for c in n.get('children',[]): walk(c,world)
    for i in (d.get('scenes',[{}])[d.get('scene',0)].get('nodes',[]) if d.get('scenes') else []):
        walk(i,mat_ident())
    total,parts=classify(parts)
    tur = [p for p in parts if p['role']=='turret']
    ring = min(p['bbox'][1] for p in tur) if tur else estimate_ring(parts,total,(total[4]-total[1]) if total else 1)
    return {'format':'gltf','asset':d.get('asset',{}),'bbox':total,'size':bbox_size(total) if total else None,
            'ringY':ring,'parts':parts,'turretPivot':pivot(parts,ring)}

def scan_obj(path):
    vs=[]; faces=[]; groups=[]; cur={'name':'default'}
    for line in open(path,errors='ignore'):
        s=line.strip()
        if s.startswith('v '):
            p=s.split(); vs.append([float(p[1]),float(p[2]),float(p[3])])
        elif s.startswith('f '):
            idx=[]
            for t in s.split()[1:]:
                a=int(t.split('/')[0]); idx.append(a-1 if a>0 else len(vs)+a)
            faces.append((cur,len(idx),idx))
        elif s.startswith('o ') or s.startswith('g '):
            cur={'name':s[2:].strip()}; groups.append(cur)
    # union by shared vertex index within each group
    parts=[]
    bygroup={}
    for g,n,idx in faces: bygroup.setdefault(id(g),[]).append((n,idx))
    for g,fs in bygroup.items():
        parent={}
        def find(x):
            parent.setdefault(x,x)
            while parent[x]!=x:
                parent[x]=parent[parent[x]]; x=parent[x]
            return x
        def uni(a,b):
            ra,rb=find(a),find(b)
            if ra!=rb: parent[rb]=ra
        for n,idx in fs:
            for k in idx[1:]: uni(idx[0],k)
        comps={}
        for n,idx in fs:
            r=find(idx[0]); comps.setdefault(r,[]).extend(idx)
        for r,ids in comps.items():
            b=None
            for i in set(ids):
                p=vs[i]; b=bbox_union(b,[p[0],p[1],p[2],p[0],p[1],p[2]])
            parts.append({'name':g.get('name','obj'),'material':'','tris':len(ids)//3,'bbox':b})
    total,parts=classify(parts)
    tur = [p for p in parts if p['role']=='turret']
    ring = min(p['bbox'][1] for p in tur) if tur else estimate_ring(parts,total,(total[4]-total[1]) if total else 1)
    return {'format':'obj','bbox':total,'size':bbox_size(total) if total else None,
            'ringY':ring,'parts':parts,'turretPivot':pivot(parts,ring)}

def pivot(parts, ring=None):
    tur=[p for p in parts if p['role']=='turret']
    if not tur: return None
    b=None
    for p in tur: b=bbox_union(b,p['bbox'])
    c=bbox_center(b)
    y = ring if ring is not None else c[1]
    return [round(c[0],3),round(y,3),round(c[2],3)]

def scan_suspension(parts, total, per_side=6):
    """从 track 部件 bbox 推支撑带；不写死整车型号/偏移。"""
    tracks=[p for p in parts if p.get('role')=='track' and p.get('bbox')]
    if not tracks: return None
    tb=None
    for p in tracks: tb=bbox_union(tb,p['bbox'])
    sz=bbox_size(tb); cx=(tb[0]+tb[3])*0.5; cz=(tb[2]+tb[5])*0.5
    # 支撑点落在履带接地带内：去掉前后端盖，左右取履带中心线附近。
    # 由 T-90 手动校准反推的比例：不是固定坐标，换车仍按各自 track bbox 缩放。
    span=sz[2]*0.690
    zc=cz + sz[2]*0.1580
    z0=zc-span*0.5; z1=zc+span*0.5
    half=sz[0]*0.5*0.872
    radius=max(0.18, min(0.8, sz[1]*0.26))
    travel=max(0.08, radius*0.6)
    pts=[]
    for side,name in ((-1.0,'L'),(1.0,'R')):
        for i in range(per_side):
            z=z0+(z1-z0)*i/(per_side-1)
            fwd=cz-z
            pts.append({'name':name+str(i+1),'fwd':round(fwd,3),'side':round(side*half,3),
                        'radius':round(radius,3),'travel':round(travel,3),
                        'springK':300000,'damperC':40000})
    return {'source':'scan_model.py','points':pts,'offsetFwd':0.0,
            'trackBbox':[round(v,3) for v in tb]}

def main():
    ap=argparse.ArgumentParser(); ap.add_argument('model'); ap.add_argument('--out'); ap.add_argument('--suspension-out'); ap.add_argument('--top',type=int,default=40)
    a=ap.parse_args()
    path=a.model
    if path.endswith(('.gltf','.glb')): r=scan_gltf(path)
    elif path.endswith('.obj'): r=scan_obj(path)
    else: raise SystemExit('只支持 .gltf/.glb/.obj')
    r['source']=os.path.abspath(path)
    r['suspension']=scan_suspension(r.get('parts',[]), r.get('bbox'))
    if a.out: json.dump(r,open(a.out,'w'),ensure_ascii=False,indent=2)
    if a.suspension_out and r.get('suspension'):
        json.dump(r['suspension'],open(a.suspension_out,'w'),ensure_ascii=False,indent=2)
    print('source',r['source']); print('format',r['format'],'bbox',r['bbox'],'size',r['size'])
    if r.get('asset'): print('asset',json.dumps(r['asset'],ensure_ascii=False))
    print('turretPivot',r['turretPivot'])
    sus=r.get('suspension')
    if sus: print('suspension points',len(sus['points']),'z',sus['trackBbox'][2],'..',sus['trackBbox'][5])
    for p in sorted(r['parts'],key=lambda x:-(x['bbox'][4]-x['bbox'][1]) if x['bbox'] else 0)[:a.top]:
        print(f"{p['role']:6s} {p['confidence']:.2f} tris={p['tris']:6d} mat={p['material'][:18]:18s} name={p['name'][:40]:40s} bbox=" +
              ','.join(f'{v:.2f}' for v in p['bbox']))
if __name__=='__main__': main()
