package seadanse

import (
	"errors"
	"time"
)

// Codes sent by the API. The API may send others; Error.Code holds whatever
// arrived.
const (
	// CodeUnauthorized: check the key; it may be expired or revoked.
	CodeUnauthorized = "UNAUTHORIZED"
	// CodeForbidden: create a key with the missing scope.
	CodeForbidden = "FORBIDDEN"
	// CodePaymentRequired: make a purchase before using the generation API.
	CodePaymentRequired = "PAYMENT_REQUIRED"
	// CodeInsufficientCredits: add credits.
	CodeInsufficientCredits = "INSUFFICIENT_CREDITS"
	// CodeContentBlocked: change the prompt or image.
	CodeContentBlocked = "CONTENT_BLOCKED"
	// CodeBudgetExceeded: request a new quote and raise MaxCredits.
	CodeBudgetExceeded = "BUDGET_EXCEEDED"
	// CodeIdempotencyConflict: the RequestID belongs to other parameters.
	CodeIdempotencyConflict = "IDEMPOTENCY_CONFLICT"
	// CodeSubmissionPending: repeat the same call after RetryAfter.
	CodeSubmissionPending = "SUBMISSION_PENDING"
	// CodeValidationError: fix the parameters named in the message.
	CodeValidationError = "VALIDATION_ERROR"
	// CodeConcurrencyLimit: wait for a running video to finish.
	CodeConcurrencyLimit = "CONCURRENCY_LIMIT"
	// CodeRateLimited: send fewer requests per minute.
	CodeRateLimited = "RATE_LIMITED"
	// CodeGenerationFailed: the run failed and its held credits are released.
	CodeGenerationFailed = "GENERATION_FAILED"
)

// Codes added by this client.
const (
	// CodeInvalidArgument: an argument was rejected before anything was sent.
	CodeInvalidArgument = "INVALID_ARGUMENT"
	// CodeUnsupportedImageType: the image is not a JPEG, PNG or WebP file.
	CodeUnsupportedImageType = "UNSUPPORTED_IMAGE_TYPE"
	// CodeImageTooLarge: the image is larger than 10 MiB.
	CodeImageTooLarge = "IMAGE_TOO_LARGE"
	// CodeUploadFailed: the upload address refused the image.
	CodeUploadFailed = "UPLOAD_FAILED"
	// CodeDownloadFailed: the finished video could not be downloaded.
	CodeDownloadFailed = "DOWNLOAD_FAILED"
	// CodeNoOutputFile: the run succeeded without a file.
	CodeNoOutputFile = "NO_OUTPUT_FILE"
	// CodeFileWriteFailed: the video could not be written to OutputPath.
	CodeFileWriteFailed = "FILE_WRITE_FAILED"
	// CodeNetworkError: the connection failed.
	CodeNetworkError = "NETWORK_ERROR"
	// CodeRequestTimeout: one HTTP request took longer than its limit.
	CodeRequestTimeout = "REQUEST_TIMEOUT"
	// CodeWaitTimeout: the run was still going when the wait ended. It was not
	// cancelled.
	CodeWaitTimeout = "WAIT_TIMEOUT"
	// CodeAborted: the context was cancelled or reached its deadline.
	CodeAborted = "ABORTED"
	// CodeInvalidResponse: the API sent an answer this client cannot read.
	CodeInvalidResponse = "INVALID_RESPONSE"
	// CodeHTTPError: an HTTP error without a code from the API.
	CodeHTTPError = "HTTP_ERROR"
)

// Error is the only error type this package returns. Use [errors.As] to get it
// from an error, and [errors.Unwrap] or [errors.Is] to inspect the cause, for
// example [context.Canceled].
type Error struct {
	// Status is the HTTP status, or 0 when no HTTP response caused the error.
	Status int
	// Code comes from the API, or is one of the client codes of this package.
	Code string
	// Message is a description for people.
	Message string
	// TraceID is the X-Request-Id response header. Quote it to support.
	TraceID string
	// RetryAfter is the Retry-After response header, or 0 if there was none.
	RetryAfter time.Duration
	// Replayed is true when the API repeated the stored answer to an earlier
	// RequestID.
	Replayed bool
	// RequestID is the idempotency key of the submission this error belongs to.
	RequestID string
	// RunID is set once a run exists. Use it to check the run instead of
	// submitting again.
	RunID string
	// ImageAssetID is set once an image has been uploaded, so it can be reused
	// on a retry.
	ImageAssetID string
	// SubmissionUncertain is true when the API may have accepted the submission
	// although no answer arrived. Repeat the call with the same RequestID and
	// parameters.
	SubmissionUncertain bool

	// A Retry-After of 0 means "now", which differs from no header at all.
	hasRetryAfter bool
	cause         error
}

// Error returns the message and the code.
func (e *Error) Error() string {
	return "seadanse: " + e.Message + " (" + e.Code + ")"
}

// Unwrap returns the underlying error, if any.
func (e *Error) Unwrap() error { return e.cause }

func invalidArgument(message string) *Error {
	return &Error{Code: CodeInvalidArgument, Message: message}
}

// isRetryable reports whether the same request may be sent again unchanged. A
// replayed answer is final: the API stores it under the idempotency key and
// repeats it. So is CONCURRENCY_LIMIT, which is a 429 that is stored like any
// other rejection.
func isRetryable(e *Error) bool {
	if e.Replayed {
		return false
	}
	switch e.Code {
	case CodeNetworkError, CodeRequestTimeout, CodeRateLimited,
		CodeSubmissionPending, CodeInvalidResponse:
		return true
	}
	return e.Status >= 500 || (e.Status == 429 && e.Code == CodeHTTPError)
}

// leavesSubmissionUncertain reports whether there was no answer, or one that
// does not say whether a run was created.
func leavesSubmissionUncertain(e *Error) bool {
	return (isRetryable(e) && e.Status != 429) || e.Code == CodeAborted
}

// withContext fills in the IDs that err does not carry yet.
func withContext(err error, requestID, runID, imageAssetID string) error {
	var e *Error
	if errors.As(err, &e) {
		if e.RequestID == "" {
			e.RequestID = requestID
		}
		if e.RunID == "" {
			e.RunID = runID
		}
		if e.ImageAssetID == "" {
			e.ImageAssetID = imageAssetID
		}
	}
	return err
}
