#!/usr/bin/env python3
"""A stand-in for GitHub's API on an emulator (update_test.sh): one release of Media Keep with its APK.

  python3 scripts/fake_github.py <port> <certificate.pem> <new.apk> <version> <flag file>

The release exists once the flag file does. Before that, it answers like a repository without one.
"""
import hashlib
import json
import ssl
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

port, certificate, apk, version, flag = int(sys.argv[1]), sys.argv[2], Path(sys.argv[3]).read_bytes(), sys.argv[4], Path(sys.argv[5])
release = json.dumps({
    "tag_name": f"v{version}",
    "html_url": "https://api.github.com/release",
    "published_at": "2026-01-01T00:00:00Z",
    "assets": [{
        "name": f"MediaKeep-{version}.apk",
        "browser_download_url": "https://api.github.com/new.apk",
        "size": len(apk),
        "digest": "sha256:" + hashlib.sha256(apk).hexdigest(),
    }],
}).encode()


class GitHub(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        body = None
        if self.path == "/new.apk":
            body = apk
        elif self.path == "/repos/RudolfHK/yt-dwnl-app/releases/latest" and flag.exists():
            body = release
        self.send_response(200 if body else 404)
        self.send_header("Content-Length", str(len(body or b"")))
        self.end_headers()
        self.wfile.write(body or b"")


server = ThreadingHTTPServer(("127.0.0.1", port), GitHub)
context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
context.load_cert_chain(certificate)
server.socket = context.wrap_socket(server.socket, server_side=True)
server.serve_forever()
