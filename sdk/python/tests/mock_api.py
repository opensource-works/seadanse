"""Two local HTTP servers: one stands in for the API, the other for the upload
and media hosts. Every request is recorded so tests can inspect headers."""

import json
import threading
from dataclasses import dataclass
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

RUN_ID = "589c6998-b288-467f-bcb5-4abf8a5ab7e1"
FILE_ID = "5aff93de-6204-4fea-91dc-910c7cb8a783"
ASSET_ID = "f8ecfbeb-98bb-45ad-ab96-0bc791b8b542"
MP4 = b"\0\0\0\x18ftypmp42 test video"


@dataclass
class Seen:
    method: str
    path: str
    headers: dict
    body: bytes


def raw(status, body=b"", headers=None):
    def answer(handler):
        handler.send_response(status)
        for name, value in (headers or {}).items():
            handler.send_header(name, value)
        handler.send_header("Content-Length", str(len(body)))
        handler.end_headers()
        handler.wfile.write(body)

    return answer


def reply(status, body, headers=None):
    return raw(
        status,
        json.dumps(body).encode(),
        {
            "Content-Type": "application/json",
            "X-Request-Id": "trace-1",
            **(headers or {}),
        },
    )


def ok(data, status=200, headers=None):
    return reply(status, {"success": True, "data": data}, headers)


def fail(status, code, message=None, headers=None):
    error = {"code": code, "message": message or code}
    return reply(status, {"success": False, "error": error}, headers)


def drop(handler):
    """Accepts the request, then closes the connection without an answer."""
    handler.close_connection = True


def hang(handler):
    """Accepts the request and stays silent until the server stops."""
    handler.server.stopping.wait(5)
    handler.close_connection = True


def generation(status, files=()):
    return ok({"runId": RUN_ID, "status": status, "files": list(files)})


QUEUED = generation("queued")
PROCESSING = generation("processing")
SUCCEEDED = generation(
    "succeeded",
    [
        {
            "id": FILE_ID,
            "downloadUrl": f"/api/v1/generations/{RUN_ID}/files/{FILE_ID}",
        }
    ],
)


def accepted(headers=None):
    return ok(
        {
            "runId": RUN_ID,
            "status": "queued",
            "credits": 24,
            "statusUrl": f"/api/v1/generations/{RUN_ID}",
        },
        202,
        headers,
    )


class _Server(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, choose):
        self.requests = []
        self.stopping = threading.Event()

        class Handler(BaseHTTPRequestHandler):
            def _handle(self):
                length = int(self.headers.get("Content-Length") or 0)
                seen = Seen(
                    self.command,
                    self.path,
                    {name.lower(): value for name, value in self.headers.items()},
                    self.rfile.read(length),
                )
                self.server.requests.append(seen)
                choose(seen)(self)

            do_GET = do_POST = _handle

            def log_message(self, *args):
                pass

        super().__init__(("127.0.0.1", 0), Handler)
        self.url = f"http://127.0.0.1:{self.server_address[1]}"
        threading.Thread(target=self.serve_forever, args=(0.01,), daemon=True).start()

    def close(self):
        self.stopping.set()
        self.shutdown()
        self.server_close()


class MockApi:
    """``script`` maps "METHOD /path" to a list of answers; the last repeats.

    Routes that are not listed use the successful defaults below.
    """

    def __init__(self, script=None):
        self._script = script or {}
        self._counters = {}
        self.api = _Server(self._choose)
        self.external = _Server(self._choose)
        self.base_url = f"{self.api.url}/api/v1"
        file_path = f"/api/v1/generations/{RUN_ID}/files/{FILE_ID}"
        self._defaults = {
            "GET /api/v1/me": [ok({"id": "user-1", "scopes": ["account:read"]})],
            "GET /api/v1/models": [
                ok(
                    {
                        "models": [
                            {
                                "id": "seedance-2.0-mini",
                                "operations": ["text-to-video", "image-to-video"],
                                "resolutions": ["480p", "720p"],
                                "durationSeconds": {"min": 4, "max": 15},
                            }
                        ]
                    }
                )
            ],
            "GET /api/v1/credits": [ok({"credits": 500, "canDownload": True})],
            "POST /api/v1/quotes": [ok({"credits": 24, "currency": "credits"})],
            "POST /api/v1/uploads": [
                ok(
                    {
                        "assetId": ASSET_ID,
                        "uploadUrl": f"{self.external.url}/upload",
                        "token": "upload-token",
                        "expiresAt": "2030-01-01T00:00:00.000Z",
                    }
                )
            ],
            "POST /upload": [ok({"url": "https://media.example/x", "key": "x"})],
            "POST /api/v1/generations": [accepted()],
            f"GET /api/v1/generations/{RUN_ID}": [QUEUED, PROCESSING, SUCCEEDED],
            f"GET {file_path}": [
                raw(
                    307,
                    headers={
                        "Location": f"{self.external.url}/media/video.mp4?grant=signed"
                    },
                )
            ],
            "GET /media/video.mp4": [raw(200, MP4, {"Content-Type": "video/mp4"})],
        }

    def _choose(self, seen):
        route = f"{seen.method} {seen.path.split('?')[0]}"
        steps = (
            self._script.get(route)
            or self._defaults.get(route)
            or [fail(404, "NOT_FOUND")]
        )
        index = self._counters.get(route, 0)
        self._counters[route] = index + 1
        return steps[min(index, len(steps) - 1)]

    def to(self, route):
        return [
            seen
            for seen in self.api.requests + self.external.requests
            if f"{seen.method} {seen.path.split('?')[0]}" == route
        ]

    def close(self):
        self.api.close()
        self.external.close()
