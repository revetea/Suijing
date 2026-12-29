"""Assertions on world-space movement from the loopback service test."""
import itertools,json,math
from pathlib import Path
rows=[json.loads(s) for s in Path(__file__).with_name('world.jsonl').read_text().splitlines()]
legs=[list(g) for free,g in itertools.groupby(rows,lambda r:r['free']) if free]
assert len(legs)==2
a,b=legs
assert all(any(r['index']==2 for r in leg) and any(r['index']==0 for r in leg) for leg in legs)
assert all(not any(row['move']) for row in rows if row['free'] and row['index']==2)
assert any(not r['free'] and r['kind']==1 for r in rows)
runs=[list(g) for key,g in itertools.groupby(a,lambda r:r['reset'])]
assert len(runs)==2
before,returned=runs
start=next(row['xyz'] for row in before if row['index']==0 and math.hypot(*row['move'])>.1)
finish=before[-1]['xyz']
home=returned[-1]['xyz']
dx,dy,dz=(finish[i]-start[i] for i in range(3))
assert start[1]>2 and start[2]<-4
assert dx>.4 and dy>.4 and dz>.4,(dx,dy,dz)
assert math.hypot(*before[-1]['move'])<.05
assert math.dist(finish,before[-6]['xyz'])<.04
assert math.dist(home,start)<.22
assert b[-1]['xyz'][2]<-6
low,high=min(r['fov'] for r in before),max(r['fov'] for r in before)
assert low<42 and high>70
print(f"PASS simulated FH6, actual HorizonLens endpoint, poses {len(rows)}, start {start[1]:.2f}m high {abs(start[2]):.2f}m behind")
print(f"PASS dx={dx:.2f}, dy={dy:.2f}, dz={dz:.2f}; hover, recenter, return, reverse, requested FOV {low:.1f}..{high:.1f}")
