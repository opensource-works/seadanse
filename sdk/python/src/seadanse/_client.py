from __future__ import annotations

import http.client
import json
import math
import os
import re
import socket
import time
import urllib.error
import urllib.request
import uuid
from dataclasses import dataclass
from typing import Any, Callable, Dict, List, Mapping, Optional, TypeVar, Union
from urllib.parse import SplitResult, urlsplit

from ._errors import SeadanseError, invalid_argument, is_retryable
from ._types import (
    Account,
    Credits,
    GeneratedVideo,
    Generation,
    GenerationFailure,
    GenerationFile,
    GenerationSubmission,
    ImageInput,
    Model,
    Quote,
    UploadedImage,
    UploadTicket,
)
from ._version import __version__

_DEFAULT_BASE_URL = "https://seadanse.com/api/v1"
_MAX_IMAGE_BYTES = 10 * 1024 * 1024
_MAX_RETRY_DELAY = 120.0
_IMAGE_TYPES = ("image/jpeg", "image/png", "image/webp")
_UUID = re.compile(r"[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", re.IGNORECASE)
_REQUEST_ID = re.compile(r"[a-zA-Z0-9._:-]{8,128}")

T = TypeVar("T")


@dataclass(frozen=True)
class _Response:
    status: int
    headers: Mapping[str, str]
    body: bytes


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """urllib would forward the Authorization header to the redirect target."""

    def redirect_request(self, *args: Any, **kwargs: Any) -> None:
        return None


class Seadanse:
    """Client for the Seadanse API.

    Args:
        api_key: Defaults to the ``SEADANSE_API_KEY`` environment variable.
        base_url: Defaults to ``https://seadanse.com/api/v1``.
        timeout: Seconds without any network activity before an API request is
            given up.
        transfer_timeout: The same limit for image uploads and video downloads.
        max_retries: Extra attempts after a retryable failure.
        retry_delay: First backoff step in seconds when the response has no
            ``Retry-After``. It doubles on each attempt.
    """

    def __init__(
        self,
        api_key: Optional[str] = None,
        *,
        base_url: str = _DEFAULT_BASE_URL,
        timeout: float = 120.0,
        transfer_timeout: float = 120.0,
        max_retries: int = 2,
        retry_delay: float = 1.0,
    ) -> None:
        key = os.environ.get("SEADANSE_API_KEY") if api_key is None else api_key
        if not key:
            raise invalid_argument(
                "Missing API key. Pass api_key or set SEADANSE_API_KEY. "
                "Create a key at https://seadanse.com/settings/security"
            )
        if not re.fullmatch(r"[\x21-\x7e]+", key):
            raise invalid_argument(
                "The API key contains spaces or line breaks. Pass the key alone, "
                'without "Bearer".'
            )
        parts = _split_url(base_url)
        # Plain http is only for a mock server on this machine.
        self._allow_http = parts.scheme == "http" and parts.hostname in (
            "localhost",
            "127.0.0.1",
            "::1",
        )
        if not parts.hostname or not (parts.scheme == "https" or self._allow_http):
            raise invalid_argument("base_url must be an https:// address.")
        if not isinstance(max_retries, int) or max_retries < 0:
            raise invalid_argument("max_retries must be 0 or a positive integer.")
        self._api_key = key
        self._base_url = base_url.rstrip("/")
        self._timeout = _positive("timeout", timeout)
        self._transfer_timeout = _positive("transfer_timeout", transfer_timeout)
        self._max_retries = max_retries
        self._retry_delay = _positive("retry_delay", retry_delay)
        self._opener = urllib.request.build_opener(_NoRedirect)

    def __repr__(self) -> str:
        return f"Seadanse(base_url={self._base_url!r})"

    def get_account(self) -> Account:
        """``GET /me``: the account and the scopes of this key."""
        return self._call(
            "GET",
            "/me",
            lambda data: Account(id=data["id"], scopes=list(data["scopes"])),
        )

    def list_models(self) -> List[Model]:
        """``GET /models``: models with their resolutions and durations."""
        return self._call(
            "GET",
            "/models",
            lambda data: [
                Model(
                    id=item["id"],
                    operations=list(item["operations"]),
                    resolutions=list(item["resolutions"]),
                    min_duration_seconds=item["durationSeconds"]["min"],
                    max_duration_seconds=item["durationSeconds"]["max"],
                )
                for item in data["models"]
            ],
        )

    def get_credits(self) -> Credits:
        """``GET /credits``: spendable credits and API eligibility."""
        return self._call(
            "GET",
            "/credits",
            lambda data: Credits(
                credits=data["credits"], can_download=data["canDownload"]
            ),
        )

    def quote(
        self,
        *,
        model: str,
        duration_seconds: Optional[int] = None,
        resolution: Optional[str] = None,
        aspect_ratio: Optional[str] = None,
    ) -> Quote:
        """``POST /quotes``: the credit price of a generation. Spends nothing."""
        return self._call(
            "POST",
            "/quotes",
            lambda data: Quote(credits=data["credits"], currency=data["currency"]),
            _without_none(
                model=model,
                durationSeconds=duration_seconds,
                resolution=resolution,
                aspectRatio=aspect_ratio,
            ),
        )

    def create_upload(self, *, content_type: str, content_length: int) -> UploadTicket:
        """``POST /uploads``: reserves an upload.

        Most callers want :meth:`upload_image`, which also sends the bytes.
        """
        if content_type not in _IMAGE_TYPES:
            raise _unsupported_image()
        _check_image_size(content_length)
        return self._call(
            "POST",
            "/uploads",
            lambda data: UploadTicket(
                asset_id=data["assetId"],
                upload_url=data["uploadUrl"],
                token=data["token"],
                expires_at=data["expiresAt"],
            ),
            {"contentType": content_type, "contentLength": content_length},
        )

    def upload_image(self, image: ImageInput) -> UploadedImage:
        """Uploads a JPEG, PNG or WebP image of at most 10 MiB.

        The type is read from the image bytes, not from the file name.
        """
        content = _read_image(image)
        _check_image_size(len(content))
        content_type = _detect_image_type(content)
        ticket = self.create_upload(
            content_type=content_type, content_length=len(content)
        )
        url = self._external_url(ticket.upload_url)

        def attempt() -> None:
            # The upload token is the only credential this address may see.
            response = self._send(
                "POST",
                url,
                {"Content-Type": content_type, "X-Upload-Token": ticket.token},
                content,
                self._transfer_timeout,
            )
            if not 200 <= response.status < 300:
                raise _upload_error(response)

        self._retry(attempt)
        return UploadedImage(
            asset_id=ticket.asset_id,
            content_type=content_type,
            content_length=len(content),
        )

    def create_generation(
        self,
        *,
        model: str,
        prompt: str,
        duration_seconds: Optional[int] = None,
        resolution: Optional[str] = None,
        aspect_ratio: Optional[str] = None,
        image_asset_id: Optional[str] = None,
        max_credits: Optional[int] = None,
        webhook_url: Optional[str] = None,
        request_id: Optional[str] = None,
    ) -> GenerationSubmission:
        """``POST /generations``: starts a video and holds its credits.

        ``request_id`` identifies this one video and is sent as the
        ``Idempotency-Key`` header: repeating a call with the same
        ``request_id`` and parameters returns the original run instead of
        starting and charging a second one. A random UUID is used if omitted.
        Lost answers are retried with the same key and the same body.
        """
        key = str(uuid.uuid4()) if request_id is None else request_id
        _check_request_id(key)
        # Serialized once, so every attempt sends identical bytes.
        body = _encode(
            _without_none(
                model=model,
                durationSeconds=duration_seconds,
                resolution=resolution,
                aspectRatio=aspect_ratio,
                prompt=prompt,
                imageAssetId=image_asset_id,
                maxCredits=max_credits,
                webhookUrl=webhook_url,
            )
        )
        uncertain = False

        def attempt() -> GenerationSubmission:
            nonlocal uncertain
            try:
                response = self._api(
                    "POST", "/generations", body, {"Idempotency-Key": key}
                )
                return _parse(
                    response,
                    lambda data: GenerationSubmission(
                        run_id=data["runId"],
                        status=data["status"],
                        credits=data["credits"],
                        status_url=data["statusUrl"],
                        request_id=key,
                        replayed=_is_replayed(response),
                    ),
                )
            except SeadanseError as error:
                # No answer, or one that does not say whether a run exists.
                if is_retryable(error) and error.status != 429:
                    uncertain = True
                # A stored answer settles what happened to earlier attempts.
                if error.replayed:
                    uncertain = False
                raise

        try:
            return self._retry(attempt)
        except SeadanseError as error:
            error._add_context(request_id=key)
            if not uncertain:
                raise
            image = f', image_asset_id "{image_asset_id}"' if image_asset_id else ""
            raise SeadanseError(
                f"{error.message} The generation may have been accepted. Repeat the "
                f'call with request_id "{key}"{image} and otherwise the same '
                "parameters to get its run without starting a second one.",
                code=error.code,
                status=error.status,
                trace_id=error.trace_id,
                retry_after=error.retry_after,
                request_id=key,
                submission_uncertain=True,
            ) from error

    def get_generation(self, run_id: str) -> Generation:
        """``GET /generations/{runId}``: current status and finished files."""
        _check_uuid("run_id", run_id)
        return self._call("GET", f"/generations/{run_id}", _to_generation)

    def wait_for_generation(
        self,
        run_id: str,
        *,
        interval: float = 10.0,
        wait_timeout: float = 1800.0,
        on_update: Optional[Callable[[Generation], Any]] = None,
    ) -> Generation:
        """Checks a run until it succeeds.

        Raises ``GENERATION_FAILED`` if it fails and ``WAIT_TIMEOUT`` if it is
        still running after ``wait_timeout`` seconds; the run itself is not
        cancelled by a timeout. ``on_update`` is called after every check.
        """
        _check_uuid("run_id", run_id)
        _positive("interval", interval)
        _positive("wait_timeout", wait_timeout)
        deadline = time.monotonic() + wait_timeout
        while True:
            pause = interval
            generation: Optional[Generation] = None
            last_error: Optional[SeadanseError] = None
            try:
                remaining = max(0.001, deadline - time.monotonic())
                generation = _parse(
                    self._api(
                        "GET",
                        f"/generations/{run_id}",
                        timeout=min(self._timeout, remaining),
                    ),
                    _to_generation,
                )
            except SeadanseError as error:
                # A failed status check says nothing about the run; keep checking.
                if not is_retryable(error):
                    error._add_context(run_id=run_id)
                    raise
                last_error = error
                pause = max(pause, error.retry_after or 0.0)
            if generation is not None:
                if on_update is not None:
                    on_update(generation)
                if generation.status == "succeeded":
                    return generation
                if generation.status == "failed":
                    failure = generation.error or GenerationFailure(
                        "GENERATION_FAILED", "Generation failed."
                    )
                    raise SeadanseError(
                        failure.message, code=failure.code, run_id=run_id
                    )
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise SeadanseError(
                    f"Stopped waiting for run {run_id} after {wait_timeout:g} seconds. "
                    "The run was not cancelled and is still processed by Seadanse. "
                    f'Call wait_for_generation("{run_id}") to continue; do not submit '
                    "it again.",
                    code="WAIT_TIMEOUT",
                    run_id=run_id,
                ) from last_error
            time.sleep(min(pause, remaining))

    def get_download_url(self, run_id: str, file_id: str) -> str:
        """``GET /generations/{runId}/files/{fileId}``: a private media address.

        It works for about two minutes without the API key. Do not store it.
        """
        _check_uuid("run_id", run_id)
        _check_uuid("file_id", file_id)
        response = self._retry(
            lambda: self._api("GET", f"/generations/{run_id}/files/{file_id}")
        )
        location = response.headers.get("location")
        if response.status != 307 or not location:
            raise _invalid_response(response)
        return self._external_url(location)

    def download_file(self, run_id: str, file_id: str) -> bytes:
        """Downloads one finished MP4. Each attempt asks for a fresh address."""

        def attempt() -> bytes:
            url = self.get_download_url(run_id, file_id)
            try:
                # The address carries its own signature. The API key stays here.
                response = self._send("GET", url, {}, None, self._transfer_timeout)
            except SeadanseError as error:
                raise SeadanseError(
                    f"Video download failed: {error.message}",
                    code="DOWNLOAD_FAILED",
                    run_id=run_id,
                ) from error
            if response.status != 200 or not response.body:
                raise SeadanseError(
                    f"Video download failed (HTTP {response.status}).",
                    code="DOWNLOAD_FAILED",
                    status=response.status,
                    run_id=run_id,
                )
            return response.body

        return self._retry(attempt, lambda error: error.code == "DOWNLOAD_FAILED")

    def generate_video(
        self,
        *,
        model: str,
        prompt: str,
        duration_seconds: Optional[int] = None,
        resolution: Optional[str] = None,
        aspect_ratio: Optional[str] = None,
        image: Optional[ImageInput] = None,
        image_asset_id: Optional[str] = None,
        max_credits: Optional[int] = None,
        webhook_url: Optional[str] = None,
        request_id: Optional[str] = None,
        output_path: Optional[Union[str, "os.PathLike[str]"]] = None,
        interval: float = 10.0,
        wait_timeout: float = 1800.0,
        on_update: Optional[Callable[[Generation], Any]] = None,
    ) -> GeneratedVideo:
        """Uploads the optional image, starts the generation, waits for it and
        downloads the MP4.

        Errors carry ``request_id``, ``run_id`` and ``image_asset_id`` as far as
        they are known, so an interrupted job can be continued. The folder of
        ``output_path`` must already exist.
        """
        key = str(uuid.uuid4()) if request_id is None else request_id
        run_id: Optional[str] = None
        try:
            # Everything that can be checked locally is checked before spending.
            _check_request_id(key)
            _positive("interval", interval)
            _positive("wait_timeout", wait_timeout)
            if image is not None and image_asset_id is not None:
                raise invalid_argument("Pass either image or image_asset_id, not both.")
            if output_path is not None:
                _check_output_path(output_path)
            if image is not None:
                image_asset_id = self.upload_image(image).asset_id

            submission = self.create_generation(
                model=model,
                prompt=prompt,
                duration_seconds=duration_seconds,
                resolution=resolution,
                aspect_ratio=aspect_ratio,
                image_asset_id=image_asset_id,
                max_credits=max_credits,
                webhook_url=webhook_url,
                request_id=key,
            )
            run_id = submission.run_id
            if on_update is not None:
                on_update(Generation(run_id=run_id, status=submission.status, files=[]))
            generation = self.wait_for_generation(
                run_id,
                interval=interval,
                wait_timeout=wait_timeout,
                on_update=on_update,
            )
            if not generation.files:
                raise SeadanseError(
                    f"Run {run_id} succeeded without a file.", code="NO_OUTPUT_FILE"
                )
            file_id = generation.files[0].id
            video = self.download_file(run_id, file_id)
            if output_path is not None:
                try:
                    with open(output_path, "wb") as output:
                        output.write(video)
                except OSError as error:
                    raise SeadanseError(
                        f"The video is ready but could not be written to {output_path}. "
                        f'Use download_file("{run_id}", "{file_id}") to fetch it again.',
                        code="FILE_WRITE_FAILED",
                    ) from error
            return GeneratedVideo(
                run_id=run_id,
                request_id=key,
                credits=submission.credits,
                file_id=file_id,
                video=video,
                image_asset_id=image_asset_id,
            )
        except SeadanseError as error:
            error._add_context(
                request_id=key, run_id=run_id, image_asset_id=image_asset_id
            )
            raise

    def _call(
        self,
        method: str,
        path: str,
        convert: Callable[[Dict[str, Any]], T],
        body: Optional[Dict[str, Any]] = None,
    ) -> T:
        encoded = None if body is None else _encode(body)
        return self._retry(lambda: _parse(self._api(method, path, encoded), convert))

    def _api(
        self,
        method: str,
        path: str,
        body: Optional[bytes] = None,
        headers: Optional[Dict[str, str]] = None,
        timeout: Optional[float] = None,
    ) -> _Response:
        """One authenticated request to the API itself. Raises on 4xx and 5xx."""
        all_headers = {
            **(headers or {}),
            "Accept": "application/json",
            "Authorization": f"Bearer {self._api_key}",
        }
        if body is not None:
            all_headers["Content-Type"] = "application/json"
        response = self._send(
            method,
            self._base_url + path,
            all_headers,
            body,
            self._timeout if timeout is None else timeout,
        )
        if response.status >= 400:
            raise _api_error(response)
        return response

    def _send(
        self,
        method: str,
        url: str,
        headers: Dict[str, str],
        body: Optional[bytes],
        timeout: float,
    ) -> _Response:
        """One HTTP exchange, body included. Returns every status."""
        request = urllib.request.Request(
            url,
            data=body,
            method=method,
            headers={"User-Agent": f"seadanse-python/{__version__}", **headers},
        )
        try:
            try:
                raw = self._opener.open(request, timeout=timeout)
            except urllib.error.HTTPError as error:
                raw = error  # Also a readable response.
            with raw:
                return _Response(
                    status=raw.status if hasattr(raw, "status") else raw.code,
                    headers={
                        name.lower(): value for name, value in raw.headers.items()
                    },
                    body=raw.read(),
                )
        except (OSError, http.client.HTTPException) as error:
            reason = getattr(error, "reason", error)
            if isinstance(reason, (socket.timeout, TimeoutError)):
                raise SeadanseError(
                    f"No answer within {timeout:g} seconds.", code="REQUEST_TIMEOUT"
                ) from error
            raise SeadanseError(
                "The connection failed.", code="NETWORK_ERROR"
            ) from error

    def _retry(
        self,
        attempt: Callable[[], T],
        should_retry: Callable[[SeadanseError], bool] = is_retryable,
    ) -> T:
        retries = 0
        while True:
            try:
                return attempt()
            except SeadanseError as error:
                if retries >= self._max_retries or not should_retry(error):
                    raise
                delay = (
                    self._retry_delay * 2**retries
                    if error.retry_after is None
                    else error.retry_after
                )
            time.sleep(min(delay, _MAX_RETRY_DELAY))
            retries += 1

    def _external_url(self, value: Any) -> str:
        """Checks an upload or media address handed out by the API."""
        parts = _split_url(value) if isinstance(value, str) else None
        if (
            parts is None
            or not parts.hostname
            or parts.username is not None
            or parts.password is not None
            or not (
                parts.scheme == "https" or (parts.scheme == "http" and self._allow_http)
            )
        ):
            raise SeadanseError(
                "The API returned an invalid address.", code="INVALID_RESPONSE"
            )
        return str(value)


def _split_url(value: str) -> SplitResult:
    """Splits an address. One that cannot be read has no hostname."""
    try:
        return urlsplit(value)
    except ValueError:
        return urlsplit("")


def _positive(name: str, value: float) -> float:
    if not math.isfinite(value) or value <= 0:
        raise invalid_argument(f"{name} must be greater than 0.")
    return value


def _check_uuid(name: str, value: str) -> None:
    if not isinstance(value, str) or not _UUID.fullmatch(value):
        raise invalid_argument(f"{name} must be a UUID returned by the API.")


def _check_request_id(value: str) -> None:
    if not isinstance(value, str) or not _REQUEST_ID.fullmatch(value):
        raise invalid_argument(
            'request_id must be 8 to 128 letters, digits, ".", "_", ":" or "-".'
        )


def _without_none(**values: Any) -> Dict[str, Any]:
    return {name: value for name, value in values.items() if value is not None}


def _encode(body: Dict[str, Any]) -> bytes:
    return json.dumps(body, ensure_ascii=False).encode("utf-8")


def _unsupported_image() -> SeadanseError:
    return SeadanseError(
        "The image must be a JPEG, PNG or WebP file.", code="UNSUPPORTED_IMAGE_TYPE"
    )


def _check_image_size(size: int) -> None:
    if size > _MAX_IMAGE_BYTES:
        raise SeadanseError("The image must be at most 10 MiB.", code="IMAGE_TOO_LARGE")
    if size <= 0:
        raise invalid_argument("The image is empty.")


def _read_image(image: ImageInput) -> bytes:
    if isinstance(image, (bytes, bytearray, memoryview)):
        return bytes(image)
    try:
        _check_image_size(os.stat(image).st_size)
        with open(image, "rb") as source:
            return source.read()
    except OSError as error:
        raise invalid_argument(f"The image file could not be read: {image}") from error


def _detect_image_type(content: bytes) -> str:
    if content.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    if content.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if content[:4] == b"RIFF" and content[8:12] == b"WEBP":
        return "image/webp"
    raise _unsupported_image()


def _check_output_path(output_path: Union[str, "os.PathLike[str]"]) -> None:
    folder = os.path.dirname(os.path.abspath(output_path))
    if not os.path.isdir(folder) or not os.access(folder, os.W_OK):
        raise invalid_argument(
            "The folder of output_path does not exist or is not writable: "
            f"{output_path}"
        )


def _to_generation(data: Dict[str, Any]) -> Generation:
    failure = data.get("error")
    return Generation(
        run_id=data["runId"],
        status=data["status"],
        files=[
            GenerationFile(id=item["id"], download_url=item["downloadUrl"])
            for item in data["files"]
        ],
        error=GenerationFailure(code=failure["code"], message=failure["message"])
        if failure
        else None,
    )


def _load_json(body: bytes) -> Dict[str, Any]:
    try:
        payload = json.loads(body)
    except ValueError:
        return {}
    return payload if isinstance(payload, dict) else {}


def _is_replayed(response: _Response) -> bool:
    return response.headers.get("idempotency-replayed") == "true"


def _invalid_response(response: _Response) -> SeadanseError:
    return SeadanseError(
        f"The API returned an unexpected answer (HTTP {response.status}).",
        code="INVALID_RESPONSE",
        status=response.status,
        trace_id=response.headers.get("x-request-id"),
    )


def _parse(response: _Response, convert: Callable[[Dict[str, Any]], T]) -> T:
    payload = _load_json(response.body)
    if not 200 <= response.status < 300 or payload.get("success") is not True:
        raise _invalid_response(response)
    try:
        return convert(payload["data"])
    except (KeyError, TypeError, AttributeError) as error:
        raise _invalid_response(response) from error


def _api_error(response: _Response) -> SeadanseError:
    details = _load_json(response.body).get("error")
    if not isinstance(details, dict):
        details = {}
    code = details.get("code")
    message = details.get("message")
    retry_after: Optional[float]
    try:
        retry_after = float(response.headers.get("retry-after", ""))
    except ValueError:
        retry_after = None
    if retry_after is not None and not (
        math.isfinite(retry_after) and retry_after >= 0
    ):
        retry_after = None
    return SeadanseError(
        message
        if isinstance(message, str)
        else f"The request failed (HTTP {response.status}).",
        code=code if isinstance(code, str) else "HTTP_ERROR",
        status=response.status,
        trace_id=response.headers.get("x-request-id"),
        retry_after=retry_after,
        replayed=_is_replayed(response),
    )


def _upload_error(response: _Response) -> SeadanseError:
    # The upload host answers {"error": "some_reason"}, not the API shape.
    reason = _load_json(response.body).get("error")
    detail = f": {reason}" if isinstance(reason, str) else ""
    return SeadanseError(
        f"Image upload failed (HTTP {response.status}){detail}.",
        code="UPLOAD_FAILED",
        status=response.status,
    )
