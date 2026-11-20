#!/usr/bin/env python3
"""Test-only HTTP fixture. NOT a real APE server; binds only 127.0.0.1."""
import argparse
import http.server
import os
import re
import sys
import zipfile
from pathlib import Path


def manifest_version(jar):
    with zipfile.ZipFile(str(jar)) as f:
        manifest = f.read('META-INF/MANIFEST.MF').decode('utf-8', 'replace')
    m = re.search(r'^Implementation-Version:\s*([^\r\n]+)', manifest, re.M)
    if not m:
        raise ValueError('missing Implementation-Version')
    return m.group(1).strip()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--root', required=True)
    args = ap.parse_args()
    root = Path(args.root).resolve(strict=True)
    if os.geteuid() == 0 or not re.fullmatch(r'/tmp/ape-deploy-http-lab-[A-Za-z0-9_]+', str(root)):
        raise SystemExit('STOP: lab-only path and unprivileged user required')
    if not (root / '.ape-deploy-http-lab').is_file():
        raise SystemExit('STOP: missing lab marker')
    if not (root / 'ape.jar').is_symlink():
        raise SystemExit('STOP: missing active symlink')
    jar = (root / 'ape.jar').resolve(strict=True)
    if jar.parent != root / 'releases':
        raise SystemExit('STOP: active JAR outside lab releases')
    version = manifest_version(jar)
    # These are synthetic failure switches, not app or JVM logic.
    if version == '1.5.3':
        raise SystemExit('SIMULATED PROCESS STARTUP CRASH')
    healthy = version != '1.5.2'

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path == '/papers':
                self.send_response(200 if healthy else 503)
                self.send_header('Content-Type', 'text/html; charset=utf-8')
                self.end_headers()
                self.wfile.write(b'<html>papers-v2.css</html>' if healthy else b'Not ready')
            elif self.path == '/api/paperLogs':
                self.send_response(401 if healthy else 503)
                self.end_headers()
            else:
                self.send_response(404)
                self.end_headers()
        def log_message(self, *_args):
            pass

    srv = http.server.HTTPServer(('127.0.0.1', 0), Handler)
    portfile = root / '.port'
    with portfile.open('w', encoding='ascii') as f:
        os.fchmod(f.fileno(), 0o600)
        f.write(str(srv.server_port))
    try:
        srv.serve_forever(poll_interval=0.1)
    finally:
        try:
            portfile.unlink()
        except FileNotFoundError:
            pass


if __name__ == '__main__':
    main()
