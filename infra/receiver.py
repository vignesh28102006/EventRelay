"""Isolated demo receiver. Its in-memory receipts reset on restart."""
import hashlib
import hmac
import json
import os
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

receipts = {}
calls = {}
lock = threading.Lock()
key = os.environ["SIGNING_KEY"].encode()


class Handler(BaseHTTPRequestHandler):
    def reply(self, status, data=None):
        body = json.dumps(data).encode() if data is not None else b""
        self.send_response(status)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        with lock:
            self.reply(200, {"unique": len(receipts), "duplicates": sum(receipts.values())-len(receipts)})

    def do_POST(self):
        subscriber = self.path.lstrip("/")
        if subscriber not in ("email", "analytics"):
            return self.reply(404)
        body = self.rfile.read(int(self.headers["Content-Length"]))
        ts = self.headers.get("X-Timestamp", "")
        uid = self.headers.get("X-Delivery-Id", "")
        signed = f"{ts}.{uid}.{subscriber}.".encode() + body
        digest = hmac.new(key, signed, hashlib.sha256).hexdigest()
        if not hmac.compare_digest(digest, self.headers.get("X-Signature", "")):
            return self.reply(401)
        if abs(time.time()-int(ts)) > 300:
            return self.reply(401)
        mode = json.loads(body)["payload"].get("simulation")
        with lock:
            n = calls[uid] = calls.get(uid, 0)+1
            if mode == "flaky" and n <= 2:
                return self.reply(503)
            if mode == "outage" and n <= 5:
                return self.reply(503)
            if mode == "reject":
                return self.reply(422)
            receipts[uid] = receipts.get(uid, 0)+1
        if mode == "slow" and n == 1:
            time.sleep(6)
        self.reply(204)

    def log_message(self, *args):
        pass


ThreadingHTTPServer(("0.0.0.0", 8000), Handler).serve_forever()
