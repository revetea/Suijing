from pathlib import Path
import os,sys,re,zipfile,hashlib,io
root=Path(__file__).resolve().parent
artifacts=root.parent/'.cache'
source=artifacts/'Source-v1.3.0.zip'
assert hashlib.sha256(source.read_bytes()).hexdigest()=='9be827cb6b509e812773a407038b20fa39a5f8e80f91a07617767535cb58f0fa'
z=zipfile.ZipFile(source)
assert z.comment==b'e29612f77065edcceb1f178c8432f290ac68a92e'
prefix='HorizonLens-FH6-1.3.0/'
def get(name):return z.read(prefix+name)
if not __debug__ or sys.version_info[:2] != (3,12): raise SystemExit('Use CPython 3.12 without -O')
if not (artifacts/'deps'/'aiohttp').is_dir(): raise SystemExit('Missing runtime dependencies')
data={}
def put(path,d):
    assert path not in data and '..' not in Path(path).parts and not Path(path).is_absolute()
    data[path]=d if isinstance(d,bytes) else d.encode('utf8')
official=artifacts/'python312-embed.zip'
assert hashlib.sha256(official.read_bytes()).hexdigest()=='4acbed6dd1c744b0376e3b1cf57ce906f9dc9e95e68824584c8099a63025a3c3'
with zipfile.ZipFile(official) as rt:
    for name in rt.namelist():
        if name not in ('python312._pth','pythonw.exe','python.cat'):put(name,rt.read(name))
put('python312._pth','python312.zip\npackages\n.\n')
for p in (artifacts/'deps').rglob('*'):
    if not p.is_file() or p.suffix in ('.pyc','.exe','.cmd') or '__pycache__' in p.parts:continue
    put('packages/'+p.relative_to(artifacts/'deps').as_posix(),p.read_bytes())
for n in z.namelist():
    if not n.startswith(prefix+'horizonlens/') or not n.endswith('.py'):continue
    name=n[len(prefix):]
    if Path(name).stem in ('cli','desktop','overlay','selftest'):continue
    content=z.read(n)
    if name.endswith(('/core.py','/server.py')):
        text=content.decode('utf8')
        text='# Suijing local integration, modified 2026-12-29: local-only service and reduced endpoints.\n'+text
        if name.endswith('/core.py'):
            assert 'self.server.run(host="0.0.0.0"' in text
            text=text.replace('self.server.run(host="0.0.0.0"','self.server.run(host="127.0.0.1"')
            text=text.replace('        self.refresh_companion()\n        self.server = None','        self.server = None')
            # Do not start unrelated vehicle, replay or animation features.
            text=text.replace('        self.air.start()\n','').replace('        self.anim.start()\n','')
        else:
            lines=text.splitlines(True)
            text=''.join(l for l in lines if 'self.app.router.add_' not in l or any(k in l for k in ('"/config.json"','"/health"','"/pose"','"/pair"')))
            assert text.count('self.app.router.add_')==4
            # Read-only view of the upstream application's own fresh camera status and
            # latest pose. Never return raw status, user data or pairing information.
            marker='            "cameraTarget": self.camera_target,'
            assert text.count(marker)==1
            text=text.replace(marker,marker+'\n            "view": self.suijing_view(),')
            marker='    def module_state(self) -> str:'
            assert text.count(marker)==1
            view=(root/'view.py').read_text(encoding='utf8')
            text=text.replace(marker,'\n'.join('    '+line for line in view.splitlines())+'\n\n'+marker)
            text=text.replace('host: str = "0.0.0.0"','host: str = "127.0.0.1"')
            text=text.replace('        self._tls_on = ssl_ctx is not None','        if ssl_ctx is None: raise RuntimeError("HTTPS unavailable")\n        self._tls_on = ssl_ctx is not None')
        content=text.encode('utf8')
    compile(content,name,'exec')
    put(name,content)
for name in ['vendor/companion/horizonlens_cam.dll','LICENSE','packaging/THIRD-PARTY-NOTICES.txt']:
    put(name,get(name))
put('host.py',(root/'host.py').read_bytes())
put('NOTICE.txt','Suijing 2.8, 2026-12-29. Embedded HorizonLens application components from DVS-code/HorizonLens-FH6 v1.3.0, GPL-3.0. See LICENSE. Local-only service changes in core.py and server.py. Vendor camera binary unchanged. CPython ships under LICENSE.txt. Dependency licenses in packages.\n')
with zipfile.ZipFile(artifacts/'engine.zip','w',compression=zipfile.ZIP_DEFLATED,compresslevel=6) as out:
    for name in sorted(data):out.writestr(name,data[name])
(artifacts/'engine.hashes').write_text(''.join(hashlib.sha256(d).hexdigest()+' '+p+'\n' for p,d in sorted(data.items())),encoding='ascii')
print('Runtime',len(data),'files, total',sum(len(x)for x in data.values()),'packed',(artifacts/'engine.zip').stat().st_size)
