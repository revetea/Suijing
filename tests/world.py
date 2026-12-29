"""Isolated stand-in for an eye point, six camera choices and a parked vehicle.
Uses only the stock switcher's policy and free-camera vector math. There is no
game link, discovery, input device, reference to a game PID, or native camera.
"""
from pathlib import Path
from types import SimpleNamespace
import threading, math, ast, json, time

# Load just the math and switcher logic from the application's source.
# No code from arbitrary files or from the real game is loaded.
SPACE_WORLD=0
CAMERA_TARGET_INDICES={"driver":2,"follow_low":0,"copter":20}
DRIVING_CAMERA_COUNT=6
game=SimpleNamespace(game_pid=lambda:1)
def _press_tab(_):
    fake.index=0 if fake.index==2 else 2

def extract(file):
    tree=ast.parse((Path(__file__).parent/'horizonlens'/file).read_text(encoding='utf8'))
    nodes=[]
    for node in tree.body:
        if isinstance(node,ast.FunctionDef) and node.name in {'q_norm','q_mul','q_axes','axes_quat','level_frame','_combine'}:
            nodes.append(node)
        if isinstance(node,ast.ClassDef) and node.name=='CameraLink':
            nodes.append(next(m for m in node.body if getattr(m,'name',None)=='_freecam'))
        if isinstance(node,ast.ClassDef) and node.name=='CameraSwitcher':
            nodes.append(node)
    tree.body=nodes
    exec(compile(tree,file,'exec'),globals())

extract('camlink.py')
extract('core.py')

class FakeLink:
    _car_pose=SimpleNamespace(pos=(0.,0.,0.),axes=((1,0,0),(0,1,0),(0,0,1)),point_to_world=lambda p:p)
    _bounds=None
    _free=None
    index=2
    def __init__(self):
        self.born=time.monotonic()
        self.log=Path(__file__).resolve().parent.parent/'world.jsonl'
    def _eye(self):return (0.,1.1,0.)
    def status(self,timeout=0):
        name='driver' if self.index==2 else 'follow_low'
        return dict(active_camera=name,active_camera_kind=name,active_camera_index=self.index,
                    exterior_calibrated=time.monotonic()-self.born>.95,driver_lateral_m=.35,
                    freecam_drone_inertia_supported=True)
    def restore_camera(self):self.index=2
    def send_pose(self,p):
        now=time.monotonic()
        if p.kind==1 and p.mode==1:
            _,pos,quat=_freecam(self,p,now)
            row=dict(free=True,xyz=pos,t=now,fov=p.fov,index=self.index,move=p.move,reset=p.recenter)
        else:
            self._free=None
            row=dict(free=False,index=self.index,t=now,kind=p.kind)
        with self.log.open('a',encoding='ascii') as f:
            f.write(json.dumps(row)+'\n')
        return 1
fake=FakeLink()

def start(service):
    o=SimpleNamespace(server=service,link=fake)
    switcher=CameraSwitcher(o)
    service.switcher=switcher
    switcher.start()
    return switcher
