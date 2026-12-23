package seadanse

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"
)

const maxRetryDelay = 2 * time.Minute

// exchange is one complete HTTP answer.
type exchange struct {
	status int
	header http.Header
	body   []byte
}

func (x *exchange) ok() bool { return x.status >= 200 && x.status < 300 }

// call makes one API request with retries and returns the data of the answer. A
// nil params sends no body.
func call[T any](ctx context.Context, c *Client, method, path string, params any, required ...string) (*T, error) {
	var body []byte
	if params != nil {
		var err error
		if body, err = encode(params); err != nil {
			return nil, err
		}
	}
	return retry(ctx, c, isRetryable, func() (*T, error) {
		answer, err := c.api(ctx, method, path, body, "", c.timeout)
		if err != nil {
			return nil, err
		}
		return decode[T](answer, required...)
	})
}

// api makes one authenticated request to the API itself. It returns an error for
// 4xx and 5xx.
func (c *Client) api(ctx context.Context, method, path string, body []byte, requestID string, timeout time.Duration) (*exchange, error) {
	header := http.Header{"Accept": {"application/json"}}
	c.authorize(header)
	if body != nil {
		header.Set("Content-Type", "application/json")
	}
	if requestID != "" {
		// Lower case on purpose. When net/http sees "Idempotency-Key" it may
		// repeat a lost request by itself, and this client would never learn that
		// a first submission went out. See SubmissionUncertain.
		header["idempotency-key"] = []string{requestID}
	}
	answer, err := c.send(ctx, method, c.baseURL+path, header, body, timeout)
	if err != nil {
		return nil, err
	}
	if answer.status >= 400 {
		return nil, apiError(answer)
	}
	return answer, nil
}

// send makes one HTTP exchange, body included, under one time limit.
func (c *Client) send(ctx context.Context, method, address string, header http.Header, body []byte, timeout time.Duration) (*exchange, error) {
	if expired(ctx) {
		return nil, aborted(ctx)
	}
	limited, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	answer, err := c.roundTrip(limited, method, address, header, body)
	switch {
	case err == nil:
		return answer, nil
	case expired(ctx):
		return nil, aborted(ctx)
	case expired(limited):
		return nil, &Error{
			Code:    CodeRequestTimeout,
			Message: fmt.Sprintf("No complete answer within %s.", timeout),
			cause:   context.DeadlineExceeded,
		}
	}
	// *url.Error repeats the address, which may be a signed media address.
	var wrapped *url.Error
	if errors.As(err, &wrapped) {
		err = wrapped.Err
	}
	return nil, &Error{Code: CodeNetworkError, Message: "The connection failed.", cause: err}
}

func (c *Client) roundTrip(ctx context.Context, method, address string, header http.Header, body []byte) (*exchange, error) {
	var reader io.Reader
	if body != nil {
		reader = bytes.NewReader(body)
	}
	request, err := http.NewRequestWithContext(ctx, method, address, reader)
	if err != nil {
		return nil, err
	}
	header.Set("User-Agent", "seadanse-go/"+Version)
	request.Header = header
	response, err := c.http.Do(request)
	if err != nil {
		return nil, err
	}
	defer response.Body.Close()
	content, err := io.ReadAll(response.Body)
	if err != nil {
		return nil, err
	}
	return &exchange{status: response.StatusCode, header: response.Header, body: content}, nil
}

func retry[T any](ctx context.Context, c *Client, shouldRetry func(*Error) bool, attempt func() (T, error)) (T, error) {
	backoff := c.retryDelay
	for retries := 0; ; retries++ {
		result, err := attempt()
		if err == nil {
			return result, nil
		}
		var e *Error
		if retries >= c.maxRetries || !errors.As(err, &e) || !shouldRetry(e) {
			return result, err
		}
		delay := min(backoff, maxRetryDelay)
		backoff = 2 * delay
		if e.hasRetryAfter {
			delay = min(e.RetryAfter, maxRetryDelay)
		}
		if err := sleep(ctx, delay); err != nil {
			return result, err
		}
	}
}

func sleep(ctx context.Context, duration time.Duration) error {
	if expired(ctx) {
		return aborted(ctx)
	}
	timer := time.NewTimer(duration)
	defer timer.Stop()
	select {
	case <-ctx.Done():
		return aborted(ctx)
	case <-timer.C:
		return nil
	}
}

// expired reports whether ctx is over. A network operation can notice a deadline
// a moment before ctx itself does, so the clock is checked too.
func expired(ctx context.Context) bool {
	if ctx.Err() != nil {
		return true
	}
	deadline, ok := ctx.Deadline()
	return ok && !time.Now().Before(deadline)
}

func aborted(ctx context.Context) *Error {
	cause := ctx.Err()
	if cause == nil {
		cause = context.DeadlineExceeded
	}
	if reason := context.Cause(ctx); reason != nil && !errors.Is(cause, reason) {
		cause = fmt.Errorf("%w: %w", cause, reason)
	}
	return &Error{Code: CodeAborted, Message: "The call was aborted.", cause: cause}
}

func encode(params any) ([]byte, error) {
	var buffer bytes.Buffer
	encoder := json.NewEncoder(&buffer)
	encoder.SetEscapeHTML(false)
	if err := encoder.Encode(params); err != nil {
		failure := invalidArgument("The parameters could not be encoded.")
		failure.cause = err
		return nil, failure
	}
	return bytes.TrimRight(buffer.Bytes(), "\n"), nil
}

// readData returns the data object of a successful answer.
func readData(answer *exchange) (json.RawMessage, error) {
	var payload struct {
		Success bool            `json:"success"`
		Data    json.RawMessage `json:"data"`
	}
	err := json.Unmarshal(answer.body, &payload)
	if err != nil || !answer.ok() || !payload.Success || !bytes.HasPrefix(payload.Data, []byte("{")) {
		return nil, invalidResponse(answer)
	}
	return payload.Data, nil
}

// decode reads the data object into a T. Go would turn a missing field into a
// zero, such as a price of 0 credits, so the required ones are checked.
func decode[T any](answer *exchange, required ...string) (*T, error) {
	data, err := readData(answer)
	if err != nil {
		return nil, err
	}
	var fields map[string]json.RawMessage
	if err := json.Unmarshal(data, &fields); err != nil {
		return nil, invalidResponse(answer)
	}
	for _, name := range required {
		if value, ok := fields[name]; !ok || string(value) == "null" {
			return nil, invalidResponse(answer)
		}
	}
	result := new(T)
	if err := json.Unmarshal(data, result); err != nil {
		return nil, invalidResponse(answer)
	}
	return result, nil
}

func isReplayed(answer *exchange) bool {
	return answer.header.Get("Idempotency-Replayed") == "true"
}

func invalidResponse(answer *exchange) *Error {
	return &Error{
		Status:  answer.status,
		Code:    CodeInvalidResponse,
		Message: fmt.Sprintf("The API returned an unexpected answer (HTTP %d).", answer.status),
		TraceID: answer.header.Get("X-Request-Id"),
	}
}

func apiError(answer *exchange) *Error {
	// Fields that are missing or have another type keep the defaults below.
	var payload struct {
		Error struct {
			Code    any `json:"code"`
			Message any `json:"message"`
		} `json:"error"`
	}
	_ = json.Unmarshal(answer.body, &payload)
	failure := &Error{
		Status:   answer.status,
		Code:     CodeHTTPError,
		Message:  fmt.Sprintf("The request failed (HTTP %d).", answer.status),
		TraceID:  answer.header.Get("X-Request-Id"),
		Replayed: isReplayed(answer),
	}
	if code, ok := payload.Error.Code.(string); ok {
		failure.Code = code
	}
	if message, ok := payload.Error.Message.(string); ok {
		failure.Message = message
	}
	failure.RetryAfter, failure.hasRetryAfter = parseRetryAfter(answer.header.Get("Retry-After"))
	return failure
}

// parseRetryAfter reads a number of seconds. The API does not send dates.
func parseRetryAfter(value string) (time.Duration, bool) {
	seconds, err := strconv.ParseFloat(strings.TrimSpace(value), 64)
	if err != nil || math.IsNaN(seconds) || math.IsInf(seconds, 0) || seconds < 0 {
		return 0, false
	}
	// A time.Duration ends at about 292 years.
	const limit = float64(math.MaxInt64 / int64(time.Second))
	return time.Duration(math.Min(seconds, limit) * float64(time.Second)), true
}

// uploadError reads the answer of the upload host, which is
// { "error": "some_reason" } and not the API shape.
func uploadError(answer *exchange) *Error {
	var payload struct {
		Error any `json:"error"`
	}
	_ = json.Unmarshal(answer.body, &payload)
	reason := ""
	if text, ok := payload.Error.(string); ok {
		reason = ": " + text
	}
	return &Error{
		Status:  answer.status,
		Code:    CodeUploadFailed,
		Message: fmt.Sprintf("Image upload failed (HTTP %d)%s.", answer.status, reason),
	}
}
