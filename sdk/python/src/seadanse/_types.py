from __future__ import annotations

import os
from dataclasses import dataclass, field
from typing import List, Optional, Union

# A file path or the image bytes themselves.
ImageInput = Union[str, "os.PathLike[str]", bytes, bytearray, memoryview]


@dataclass(frozen=True)
class Account:
    id: str
    #: Scopes granted to this API key.
    scopes: List[str]


@dataclass(frozen=True)
class Model:
    id: str
    #: ``text-to-video`` and/or ``image-to-video``.
    operations: List[str]
    resolutions: List[str]
    min_duration_seconds: int
    max_duration_seconds: int


@dataclass(frozen=True)
class Credits:
    #: Credits the account can spend now.
    credits: int
    #: Whether the account is eligible to generate and download through the API.
    can_download: bool


@dataclass(frozen=True)
class Quote:
    credits: int
    currency: str


@dataclass(frozen=True)
class UploadTicket:
    asset_id: str
    upload_url: str
    #: Authorizes this one upload. Sent as ``X-Upload-Token``.
    token: str = field(repr=False)
    expires_at: str


@dataclass(frozen=True)
class UploadedImage:
    asset_id: str
    content_type: str
    content_length: int


@dataclass(frozen=True)
class GenerationSubmission:
    run_id: str
    status: str
    #: Credits held for this run.
    credits: int
    status_url: str
    request_id: str
    #: True when the API returned the stored result of an earlier request.
    replayed: bool


@dataclass(frozen=True)
class GenerationFile:
    id: str
    #: API path that needs the API key. Use ``download_file()`` to fetch it.
    download_url: str


@dataclass(frozen=True)
class GenerationFailure:
    code: str
    message: str


@dataclass(frozen=True)
class Generation:
    run_id: str
    #: ``queued``, ``processing``, ``succeeded`` or ``failed``.
    status: str
    files: List[GenerationFile]
    error: Optional[GenerationFailure] = None


@dataclass(frozen=True)
class GeneratedVideo:
    run_id: str
    request_id: str
    #: Credits held at submission.
    credits: int
    file_id: str
    #: MP4 bytes.
    video: bytes = field(repr=False)
    #: Set when an image was used.
    image_asset_id: Optional[str] = None
