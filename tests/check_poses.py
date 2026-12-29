"""Offline test of phone samples with the bundled v1.3.0 parsing and FOV math.
Run after checks/run.ps1. No network, game process or lens service is needed.
"""
import ast, json, math, threading, time, types, zipfile
from pathlib import Path

folder = Path(__file__).resolve().parent
archive = zipfile.ZipFile(folder.parent / 'Source-v1.3.0.zip')
root = archive.namelist()[0].split('/')[0] + '/horizonlens/'

def definitions(name, constants, classes, funcs, **context):
    # Isolate standalone pure data/pose code. Don't load the server or any imported modules.
    tree = ast.parse(archive.read(root+name+'.py').decode('utf-8-sig'))
    selected = []
    for node in tree.body:
        if isinstance(node, ast.Assign) and any(isinstance(t,ast.Name) and t.id in constants for t in node.targets):
            ast.literal_eval(node.value)
            selected.append(node)
        if isinstance(node, ast.FunctionDef) and node.name in funcs:
            selected.append(node)
        if isinstance(node, ast.ClassDef) and node.name in classes:
            if classes[node.name]:
                node.body = [f for f in node.body if isinstance(f,ast.FunctionDef) and f.name in classes[node.name]]
            selected.append(node)
    tree.body = selected
    target = types.ModuleType(name)
    target.__dict__.update(dict(math=math, time=time), **context)
    exec(compile(tree,name,'exec'),target.__dict__)
    return target

relay = definitions('relay', {'NATIVE_FOV','GAP_START_MPH','GAP_MAX_OUT','STABILIZATION_SECONDS',
    'HELD_MOVEMENT_SECONDS','RAW_FREECAM_MOVEMENT_LIMIT','CONTROL_FREECAM_MOVE',
    'CONTROL_FREECAM_OPTIONS','CONTROL_RECENTER','CONTROL_MODE','CONTROL_FRAME_NUDGE','CONTROL_YAW'},
    {'PhoneControls':None,'HandheldFx':None,'FreecamOptions':None},{'lens_fov'})
players = definitions('playertrack',{'RANGE_DEFAULT_M','SMOOTH_SETTLE_S','SMOOTH_DEFAULT'}, {},set())
server = definitions('server',set(),{'HorizonServer':{'_ingest','_finite'}},set(),relay=relay,playertrack=players)
s = server.HorizonServer()
s._lock, s._events, s._control_sequence = threading.Lock(), [], None
p, opts = relay.PhoneControls(), relay.FreecamOptions()
angles=[]
moved=stopped=seat=False
off=0
for line in (folder/'sim-poses.jsonl').read_text('utf-8-sig').splitlines():
    s._ingest(json.loads(line))
    sample = s._sample
    p.set_freecam(sample['freecam'])
    for key,value,movement in s._events:
        p.control(key,value,movement,time.time())
        opts.control(key,value)
        if key==5:
            assert p.car, 'seat command in free flight'
            seat=True
    s._events.clear()
    if not sample['tracking']:
        off+=1
        continue
    if sample['freecam']:
        assert not p.car and sample["position"]==(0,1.55,5.4)
        angles.append(relay.lens_fov(sample['zoom_free'],sample['fov_base']))
        if p.movement[2]>0:
            moved=True
        elif moved and p.movement==(0,0,0):
            stopped=True
assert off==2 and seat and moved and stopped and not opts.drone_inertia
assert min(angles)<angles[0]-5 and max(angles)>angles[0]+5
print('PASS upstream v1.3.0 parsing, free movement, stop, cabin, releases; requested FOV %.1f -> %.1f / %.1f deg'%(angles[0],min(angles),max(angles)))
