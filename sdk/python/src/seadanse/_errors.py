from __future__ import annotations

from typing import Optional

_RETRYABLE_CODES = frozenset(
    {
        "NETWORK_ERROR",
        "REQUEST_TIMEOUT",
        "RATE_LIMITED",
        "SUBMISSION_PENDING",
        "INVALID_RESPONSE",
    }
)


class SeadanseError(Exception):
    """The only error type this package raises on purpose.

    Attributes:
        status: HTTP status, or ``None`` when no HTTP response caused the error.
        code: Code from the API, or one of the client codes in the README.
        message: Human-readable description.
        trace_id: ``X-Request-Id`` response header. Quote it to support.
        retry_after: Seconds from the ``Retry-After`` header, if sent.
        replayed: True when the API repeated the stored answer to an earlier
            ``request_id``.
        request_id: Idempotency key of the submission this error belongs to.
        run_id: Set once a run exists. Check that run instead of resubmitting.
        image_asset_id: Set once an image is uploaded, for reuse on a retry.
        submission_uncertain: True when the API may have accepted the
            submission although no answer arrived. Repeat the call with the
            same ``request_id`` and parameters.
    """

    def __init__(
        self,
        message: str,
        *,
        code: str,
        status: Optional[int] = None,
        trace_id: Optional[str] = None,
        retry_after: Optional[float] = None,
        replayed: bool = False,
        request_id: Optional[str] = None,
        run_id: Optional[str] = None,
        image_asset_id: Optional[str] = None,
        submission_uncertain: bool = False,
    ) -> None:
        super().__init__(message)
        self.message = message
        self.code = code
        self.status = status
        self.trace_id = trace_id
        self.retry_after = retry_after
        self.replayed = replayed
        self.request_id = request_id
        self.run_id = run_id
        self.image_asset_id = image_asset_id
        self.submission_uncertain = submission_uncertain

    def __str__(self) -> str:
        label = (
            self.code if self.status is None else f"{self.code} (HTTP {self.status})"
        )
        return f"{label}: {self.message}"

    def _add_context(
        self,
        *,
        request_id: Optional[str] = None,
        run_id: Optional[str] = None,
        image_asset_id: Optional[str] = None,
    ) -> None:
        self.request_id = self.request_id or request_id
        self.run_id = self.run_id or run_id
        self.image_asset_id = self.image_asset_id or image_asset_id


def invalid_argument(message: str) -> SeadanseError:
    return SeadanseError(message, code="INVALID_ARGUMENT")


def is_retryable(error: SeadanseError) -> bool:
    """Whether the same request may be sent again unchanged.

    A replayed answer is final: the API stores it under the idempotency key and
    repeats it. So is CONCURRENCY_LIMIT, a 429 stored like any other rejection.
    """
    if error.replayed:
        return False
    if error.code in _RETRYABLE_CODES:
        return True
    if error.status is None:
        return False
    return error.status >= 500 or (error.status == 429 and error.code == "HTTP_ERROR")
