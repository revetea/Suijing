"""Suijing's owner for the upstream HorizonLens 1.3 application session.
GPL-3.0-only. Only the embedded copy's own session is used. No other app's
pairing information is read. All camera I/O belongs to the upstream library.
"""
import os, sys, asyncio, threading, socket, ssl, hashlib, tempfile
from pathlib import Path

channel=sys.stdout
def reply(msg):
    channel.write(msg+"\n")
    channel.flush()
sys.stdout=sys.stderr
def run():
    # No service starts merely from importing the application or opening its UI.
    if sys.stdin.readline().strip()!="SUijing local camera 23":
        return
    test=sys.argv[1:]==["--test-service"]
    if not test and sys.argv[1:]!=["--session"]:
        return
    with tempfile.TemporaryDirectory(prefix="SuijingCamera-") as session:
        if test: os.environ["LOCALAPPDATA"]=session
        from horizonlens import config,server,tls
        from horizonlens.core import Orchestrator
        config.data_dir=lambda:Path(session)
        server.relay.frame_presets_path=lambda:Path(session)/"session-frames.json"
        config.primary_lan_ip=lambda:"127.0.0.1"
        config.lan_ipv4s=lambda:["127.0.0.1"]
        with socket.socket(socket.AF_INET,socket.SOCK_STREAM) as local:
            local.bind(("127.0.0.1",0))
            config.WEB_PORT=local.getsockname()[1]
        cert,_=tls.ensure_cert()
        identity=hashlib.sha256(ssl.PEM_cert_to_DER_cert(Path(cert).read_text(encoding="ascii"))).hexdigest().upper()
        if test:
            server._game_label=lambda:"Forza Horizon 6"
            # No camera link and no game discovery. Only validate the real
            # application's phone protocol and TLS session.
            service=server.HorizonServer(None,("127.0.0.1",0))
            loop=asyncio.SelectorEventLoop()
            runner=loop.run_until_complete(service.run(host="127.0.0.1",port=config.WEB_PORT))
            thread=threading.Thread(target=loop.run_forever,daemon=True)
            thread.start()
            def release():
                asyncio.run_coroutine_threadsafe(runner.cleanup(),loop).result(3)
                loop.call_soon_threadsafe(loop.stop)
                thread.join(timeout=2)
                loop.close()
        else:
            app=Orchestrator()
            release=app.stop
            try:
                app.start(start_capture=False)
                service=app.server
                if service is None or app.status().get("server_error"):
                    raise RuntimeError("local service")
            except Exception:
                release()
                raise
        try:
            if service.tls_error or not service._tls_on:
                raise RuntimeError("secure service")
            # Parent receives the credentials for this freshly created private
            # session over the inherited output pipe. No secret is logged.
            reply("SESSION {} {} {}".format(config.WEB_PORT,identity,service.pair_code))
            for command in sys.stdin:
                command=command.strip()
                if command=="END":
                    break
                if command=="CAMERA" and not test:
                    try:
                        # The same public application action used by the desktop's
                        # Take camera button. The vendor implementation is unchanged.
                        if not app.refresh_companion():
                            success,_=app.attach_companion()
                            if not success:
                                reply("UNAVAILABLE")
                                continue
                        reply("READY")
                    except Exception:
                        reply("UNAVAILABLE")
                if command=="CHECK" and test:
                    reply("TEST-ONLY")
        finally:
            release()
    reply("ENDED")
if __name__=="__main__":
    try:
        run()
    except (EOFError,BrokenPipeError):
        pass
    except Exception as exc:
        try:reply("ERROR "+type(exc).__name__)
        except OSError:pass
        if sys.argv[1:]==["--test-service"]:
            import traceback
            traceback.print_exc()
        sys.exit(1)
