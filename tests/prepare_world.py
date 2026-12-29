"""Generate a test-only runtime from the release archive, omitting the camera binary."""
import zipfile, hashlib
from pathlib import Path
c=Path(__file__).resolve().parent
with zipfile.ZipFile(c.parent/'engine.zip') as source:
    blobs={n:source.read(n) for n in source.namelist() if not n.startswith('vendor/')}
# Retain the original test handshake, local TLS, stock HTTP/WS endpoints and server threads.
s=blobs['host.py'].decode('utf8')
s=s.replace('from horizonlens.core import Orchestrator','import world')
s=s.replace('if not test and sys.argv[1:]!=["--session"]:', 'if not test:')
s=s[:s.index('        else:\n            app=Orchestrator()')]+s[s.index('        try:\n            if service.tls_error'):]
s=s[:s.index('                if command=="CAMERA"')]+s[s.index('                if command=="CHECK"'):]
s=s.replace('service=server.HorizonServer(None,("127.0.0.1",0))','service=server.HorizonServer(world.fake,("127.0.0.1",0))\n            switcher=world.start(service)')
s=s.replace('            def release():','            def release():\n                switcher.stop()')
assert 'app.attach' not in s and 'if not test:' in s and 'world.start' in s
compile(s,'host.py','exec')
blobs['host.py']=s.encode('utf8')
blobs['world.py']=(c/'world.py').read_bytes()
with zipfile.ZipFile(c/'world.zip','w',compression=zipfile.ZIP_STORED) as t:
    for name,blob in blobs.items():t.writestr(name,blob)
(c/'world.hashes').write_text(''.join(hashlib.sha256(b).hexdigest()+' '+k+'\n' for k,b in sorted(blobs.items())),encoding='ascii')
(c/'world.jsonl').write_text('',encoding='ascii')
