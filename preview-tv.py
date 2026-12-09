"""Local visual-review harness; native playback is deliberately stubbed."""
from http.server import ThreadingHTTPServer, SimpleHTTPRequestHandler
from pathlib import Path
import json
import urllib.request

ASSETS = Path(__file__).parent / 'app/src/main/assets'
class Preview(SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(ASSETS), **kwargs)
    def do_GET(self):
        if self.path == '/':
            body=(ASSETS/'tv.html').read_text().replace("default-src 'none';", "default-src 'none'; connect-src 'self';").replace('<script defer src="guide-model.js">','<script src="preview-bridge.js"></script><script defer src="guide-model.js">').replace('<body>','<body style="background:#081b43">').encode()
            mime='text/html'
        elif self.path == '/preview-bridge.js':
            body=b"window.TV={ready:async()=>{try{setChannels(await (await fetch('/api/channels')).json(),'http://localhost:8787')}catch(e){message('Preview gateway unavailable')}},rect:()=>{},play:i=>{playing(i);message('Visual preview only - install APK to play')},fullscreen:()=>{},settings:()=>{},refresh:()=>TV.ready()};"
            mime='application/javascript'
        elif self.path == '/api/channels':
            with urllib.request.urlopen('http://localhost:8787/api/channels', timeout=60) as response:
                channels=json.load(response)
            numbers=json.loads((ASSETS/'channel-numbers.json').read_text())
            for c in channels:
                if c['provider']!='freeview':c['number']=numbers.get(c['name'].lower())
            channels=[c for c in channels if c['name'].lower()!='csi channel']
            channels.sort(key=lambda c:float(c.get('number') or 9999))
            body=json.dumps(channels).encode();mime='application/json'
        else:
            return super().do_GET()
        self.send_response(200);self.send_header('Content-Type',mime);self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body)

if __name__=='__main__':ThreadingHTTPServer(('127.0.0.1',8790),Preview).serve_forever()
