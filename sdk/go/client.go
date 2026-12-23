package seadanse

import (
	"context"
	"crypto/rand"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"time"
)

const (
	defaultInterval    = 10 * time.Second
	defaultWaitTimeout = 30 * time.Minute
)

var (
	uuidPattern      = regexp.MustCompile(`^(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$`)
	requestIDPattern = regexp.MustCompile(`^[a-zA-Z0-9._:-]{8,128}$`)
)

// Client calls the Seadanse API. Create it with [NewClient]. It is safe for use
// by several goroutines at once.
type Client struct {
	// A closure keeps the API key out of fmt, reflection-based dumpers and
	// encoding/json, also when a Client sits inside another struct.
	authorize       func(http.Header)
	baseURL         string
	allowHTTP       bool
	timeout         time.Duration
	transferTimeout time.Duration
	maxRetries      int
	retryDelay      time.Duration
	http            *http.Client
}

// String describes the client without its API key.
func (c Client) String() string { return fmt.Sprintf("seadanse.Client(%s)", c.baseURL) }

// GoString describes the client without its API key.
func (c Client) GoString() string { return c.String() }

// GetAccount returns the account and the scopes of this key (GET /me).
func (c *Client) GetAccount(ctx context.Context) (*Account, error) {
	return call[Account](ctx, c, http.MethodGet, "/me", nil, "id", "scopes")
}

// ListModels returns the available models with their resolutions and durations
// (GET /models).
func (c *Client) ListModels(ctx context.Context) ([]Model, error) {
	data, err := call[struct {
		Models []Model `json:"models"`
	}](ctx, c, http.MethodGet, "/models", nil, "models")
	if err != nil {
		return nil, err
	}
	return data.Models, nil
}

// GetCredits returns the spendable credits and the API eligibility
// (GET /credits).
func (c *Client) GetCredits(ctx context.Context) (*Credits, error) {
	return call[Credits](ctx, c, http.MethodGet, "/credits", nil, "credits", "canDownload")
}

// Quote returns the credit price of a generation (POST /quotes). It spends
// nothing.
func (c *Client) Quote(ctx context.Context, params QuoteParams) (*Quote, error) {
	return call[Quote](ctx, c, http.MethodPost, "/quotes", params, "credits", "currency")
}

// CreateUpload reserves an upload (POST /uploads). Most callers want
// [Client.UploadImage], which also sends the bytes.
func (c *Client) CreateUpload(ctx context.Context, params UploadParams) (*UploadTicket, error) {
	switch params.ContentType {
	case ContentTypeJPEG, ContentTypePNG, ContentTypeWebP:
	default:
		return nil, unsupportedImage()
	}
	if err := checkImageSize(int64(params.ContentLength)); err != nil {
		return nil, err
	}
	return call[UploadTicket](ctx, c, http.MethodPost, "/uploads", params,
		"assetId", "uploadUrl", "token", "expiresAt")
}

// UploadImage uploads a JPEG, PNG or WebP image of at most 10 MiB. Pass
// [ImageFile] or [ImageBytes].
func (c *Client) UploadImage(ctx context.Context, image Image) (*UploadedImage, error) {
	if image == nil {
		return nil, invalidArgument("The image is missing. Pass ImageFile or ImageBytes.")
	}
	data, err := image.read()
	if err != nil {
		return nil, err
	}
	if err := checkImageSize(int64(len(data))); err != nil {
		return nil, err
	}
	contentType, err := detectImageType(data)
	if err != nil {
		return nil, err
	}
	ticket, err := c.CreateUpload(ctx, UploadParams{
		ContentType:   contentType,
		ContentLength: len(data),
	})
	if err != nil {
		return nil, err
	}
	if err := c.checkExternalURL(ticket.UploadURL); err != nil {
		return nil, err
	}
	return retry(ctx, c, isRetryable, func() (*UploadedImage, error) {
		// The upload token is the only credential this address may see.
		answer, err := c.send(ctx, http.MethodPost, ticket.UploadURL, http.Header{
			"Content-Type":   {contentType},
			"X-Upload-Token": {ticket.Token},
		}, data, c.transferTimeout)
		if err != nil {
			return nil, err
		}
		if !answer.ok() {
			return nil, uploadError(answer)
		}
		return &UploadedImage{
			AssetID:       ticket.AssetID,
			ContentType:   contentType,
			ContentLength: len(data),
		}, nil
	})
}

// CreateGeneration starts a video and holds its credits (POST /generations).
// Lost answers are retried with the same idempotency key and the same body.
func (c *Client) CreateGeneration(ctx context.Context, params GenerationParams) (*GenerationSubmission, error) {
	requestID, err := resolveRequestID(params.RequestID)
	if err != nil {
		return nil, err
	}
	if expired(ctx) {
		return nil, aborted(ctx)
	}
	// Serialized once, so every attempt sends identical bytes.
	body, err := encode(params)
	if err != nil {
		return nil, err
	}
	uncertain := false
	submission, err := retry(ctx, c, isRetryable, func() (*GenerationSubmission, error) {
		submission, err := c.submit(ctx, body, requestID)
		var e *Error
		if errors.As(err, &e) {
			if leavesSubmissionUncertain(e) {
				uncertain = true
			}
			// A stored answer settles what happened to earlier attempts.
			if e.Replayed {
				uncertain = false
			}
		}
		return submission, err
	})
	if err == nil {
		return submission, nil
	}
	var e *Error
	if !uncertain || !errors.As(err, &e) {
		return nil, withContext(err, requestID, "", "")
	}
	image := ""
	if params.ImageAssetID != "" {
		image = fmt.Sprintf(", ImageAssetID %q", params.ImageAssetID)
	}
	cause := e.cause
	if cause == nil {
		cause = e
	}
	return nil, &Error{
		Message:             fmt.Sprintf("%s The generation may have been accepted. Repeat the call with RequestID %q%s and otherwise the same parameters to get its run without starting a second one.", e.Message, requestID, image),
		Status:              e.Status,
		Code:                e.Code,
		TraceID:             e.TraceID,
		RetryAfter:          e.RetryAfter,
		hasRetryAfter:       e.hasRetryAfter,
		RequestID:           requestID,
		SubmissionUncertain: true,
		cause:               cause,
	}
}

func (c *Client) submit(ctx context.Context, body []byte, requestID string) (*GenerationSubmission, error) {
	answer, err := c.api(ctx, http.MethodPost, "/generations", body, requestID, c.timeout)
	if err != nil {
		return nil, err
	}
	data, err := readData(answer)
	if err != nil {
		return nil, err
	}
	var submission GenerationSubmission
	// The run ID is what matters here. Losing it over another field that has an
	// unexpected type would hide a run that already holds credits.
	_ = json.Unmarshal(data, &submission)
	if submission.RunID == "" {
		return nil, invalidResponse(answer)
	}
	submission.RequestID = requestID
	submission.Replayed = isReplayed(answer)
	return &submission, nil
}

// GetGeneration returns the current status and the finished files of a run
// (GET /generations/{runId}).
func (c *Client) GetGeneration(ctx context.Context, runID string) (*Generation, error) {
	if err := checkUUID("The run ID", runID); err != nil {
		return nil, err
	}
	return call[Generation](ctx, c, http.MethodGet, "/generations/"+runID, nil, generationFields...)
}

var generationFields = []string{"runId", "status", "files"}

// WaitForGeneration checks a run until it succeeds. It returns a
// [CodeGenerationFailed] error if the run fails and a [CodeWaitTimeout] error if
// it is still going at the deadline; the run itself is not cancelled by a
// timeout. Options may be nil.
func (c *Client) WaitForGeneration(ctx context.Context, runID string, options *WaitOptions) (*Generation, error) {
	if err := checkUUID("The run ID", runID); err != nil {
		return nil, err
	}
	if options == nil {
		options = &WaitOptions{}
	}
	interval, waitTimeout, err := waitTimes(options.Interval, options.WaitTimeout)
	if err != nil {
		return nil, err
	}
	deadline := time.Now().Add(waitTimeout)
	for {
		pause := interval
		// Kept for the cause of a timeout.
		var lastError error
		generation, err := c.checkGeneration(ctx, runID, max(time.Millisecond, time.Until(deadline)))
		if err != nil {
			// A failed status check says nothing about the run; keep checking.
			var e *Error
			if !errors.As(err, &e) || !isRetryable(e) {
				return nil, withContext(err, "", runID, "")
			}
			lastError = err
			pause = max(pause, e.RetryAfter)
		} else {
			if options.OnUpdate != nil {
				options.OnUpdate(*generation)
			}
			switch generation.Status {
			case StatusSucceeded:
				return generation, nil
			case StatusFailed:
				failure := &Error{Code: CodeGenerationFailed, Message: "Generation failed.", RunID: runID}
				if reason := generation.Error; reason != nil {
					if reason.Code != "" {
						failure.Code = reason.Code
					}
					if reason.Message != "" {
						failure.Message = reason.Message
					}
				}
				return nil, failure
			}
		}
		remaining := time.Until(deadline)
		if remaining <= 0 {
			return nil, &Error{
				Code:    CodeWaitTimeout,
				Message: fmt.Sprintf("Stopped waiting for run %s after %s. The run was not cancelled and is still processed by Seadanse. Call WaitForGeneration with this run ID to continue; do not submit it again.", runID, waitTimeout),
				RunID:   runID,
				cause:   lastError,
			}
		}
		if err := sleep(ctx, min(pause, remaining)); err != nil {
			return nil, withContext(err, "", runID, "")
		}
	}
}

// checkGeneration asks for the status once, without a retry.
func (c *Client) checkGeneration(ctx context.Context, runID string, limit time.Duration) (*Generation, error) {
	answer, err := c.api(ctx, http.MethodGet, "/generations/"+runID, nil, "", min(c.timeout, limit))
	if err != nil {
		return nil, err
	}
	return decode[Generation](answer, generationFields...)
}

// GetDownloadURL returns a private media address that works for about two
// minutes without the API key (GET /generations/{runId}/files/{fileId}). Do not
// store it.
func (c *Client) GetDownloadURL(ctx context.Context, runID, fileID string) (string, error) {
	if err := checkUUID("The run ID", runID); err != nil {
		return "", err
	}
	if err := checkUUID("The file ID", fileID); err != nil {
		return "", err
	}
	answer, err := retry(ctx, c, isRetryable, func() (*exchange, error) {
		return c.api(ctx, http.MethodGet, "/generations/"+runID+"/files/"+fileID, nil, "", c.timeout)
	})
	if err != nil {
		return "", err
	}
	location := answer.header.Get("Location")
	if answer.status != http.StatusTemporaryRedirect || location == "" {
		return "", invalidResponse(answer)
	}
	if err := c.checkExternalURL(location); err != nil {
		return "", err
	}
	return location, nil
}

// DownloadFile downloads one finished MP4. Each attempt asks for a fresh
// address.
func (c *Client) DownloadFile(ctx context.Context, runID, fileID string) ([]byte, error) {
	downloadFailed := func(e *Error) bool { return e.Code == CodeDownloadFailed }
	return retry(ctx, c, downloadFailed, func() ([]byte, error) {
		address, err := c.GetDownloadURL(ctx, runID, fileID)
		if err != nil {
			return nil, err
		}
		// The address carries its own signature. The API key stays here.
		answer, err := c.send(ctx, http.MethodGet, address, http.Header{}, nil, c.transferTimeout)
		var e *Error
		if errors.As(err, &e) && isRetryable(e) {
			return nil, &Error{
				Code:    CodeDownloadFailed,
				Message: "Video download failed: " + e.Message,
				RunID:   runID,
				cause:   e,
			}
		}
		if err != nil {
			return nil, err
		}
		if answer.status != http.StatusOK || len(answer.body) == 0 {
			return nil, &Error{
				Status:  answer.status,
				Code:    CodeDownloadFailed,
				Message: fmt.Sprintf("Video download failed (HTTP %d).", answer.status),
				RunID:   runID,
			}
		}
		return answer.body, nil
	})
}

// GenerateVideo uploads the optional image, starts the generation, waits for it
// and downloads the MP4. Errors carry RequestID, RunID and ImageAssetID as far as
// they are known, so an interrupted job can be continued.
func (c *Client) GenerateVideo(ctx context.Context, params GenerateVideoParams) (*GeneratedVideo, error) {
	video := GeneratedVideo{RequestID: params.RequestID, ImageAssetID: params.ImageAssetID}
	if err := c.generateVideo(ctx, params, &video); err != nil {
		return nil, withContext(err, video.RequestID, video.RunID, video.ImageAssetID)
	}
	return &video, nil
}

// generateVideo fills in video step by step, so that the caller knows how far it
// came when it fails.
func (c *Client) generateVideo(ctx context.Context, params GenerateVideoParams, video *GeneratedVideo) error {
	// Everything that can be checked locally is checked before spending.
	requestID, err := resolveRequestID(params.RequestID)
	if err != nil {
		return err
	}
	video.RequestID = requestID
	if _, _, err := waitTimes(params.Interval, params.WaitTimeout); err != nil {
		return err
	}
	if params.Image != nil && params.ImageAssetID != "" {
		return invalidArgument("Pass either Image or ImageAssetID, not both.")
	}
	if params.OutputPath != "" {
		if err := checkOutputPath(params.OutputPath); err != nil {
			return err
		}
	}
	if params.Image != nil {
		uploaded, err := c.UploadImage(ctx, params.Image)
		if err != nil {
			return err
		}
		video.ImageAssetID = uploaded.AssetID
	}

	submission, err := c.CreateGeneration(ctx, GenerationParams{
		Model:           params.Model,
		DurationSeconds: params.DurationSeconds,
		Resolution:      params.Resolution,
		AspectRatio:     params.AspectRatio,
		Prompt:          params.Prompt,
		ImageAssetID:    video.ImageAssetID,
		MaxCredits:      params.MaxCredits,
		WebhookURL:      params.WebhookURL,
		RequestID:       requestID,
	})
	if err != nil {
		return err
	}
	video.RunID = submission.RunID
	video.Credits = submission.Credits
	if params.OnUpdate != nil {
		params.OnUpdate(Generation{
			RunID:  submission.RunID,
			Status: submission.Status,
			Files:  []GenerationFile{},
		})
	}
	generation, err := c.WaitForGeneration(ctx, submission.RunID, &WaitOptions{
		Interval:    params.Interval,
		WaitTimeout: params.WaitTimeout,
		OnUpdate:    params.OnUpdate,
	})
	if err != nil {
		return err
	}
	if len(generation.Files) == 0 {
		return &Error{
			Code:    CodeNoOutputFile,
			Message: fmt.Sprintf("Run %s succeeded without a file.", submission.RunID),
		}
	}
	video.FileID = generation.Files[0].ID
	video.Video, err = c.DownloadFile(ctx, video.RunID, video.FileID)
	if err != nil {
		return err
	}
	if params.OutputPath != "" {
		if err := os.WriteFile(params.OutputPath, video.Video, 0o666); err != nil {
			return &Error{
				Code:    CodeFileWriteFailed,
				Message: fmt.Sprintf("The video is ready but could not be written to %s. Use DownloadFile with run ID %q and file ID %q to fetch it again.", params.OutputPath, video.RunID, video.FileID),
				cause:   err,
			}
		}
	}
	return nil
}

// checkExternalURL checks an upload or media address handed out by the API.
func (c *Client) checkExternalURL(value string) error {
	address, err := url.Parse(value)
	if err != nil || address.Hostname() == "" || address.User != nil ||
		!(address.Scheme == "https" || (c.allowHTTP && address.Scheme == "http")) {
		return &Error{
			Code:    CodeInvalidResponse,
			Message: "The API returned an invalid address.",
		}
	}
	return nil
}

func checkUUID(name, value string) error {
	if !uuidPattern.MatchString(value) {
		return invalidArgument(name + " must be a UUID returned by the API.")
	}
	return nil
}

// resolveRequestID checks value, or makes a random ID when it is empty.
func resolveRequestID(value string) (string, error) {
	if value == "" {
		return newUUID()
	}
	if !requestIDPattern.MatchString(value) {
		return "", invalidArgument(`The request ID must be 8 to 128 letters, digits, ".", "_", ":" or "-".`)
	}
	return value, nil
}

// newUUID returns a random (version 4) UUID.
func newUUID() (string, error) {
	var b [16]byte
	if _, err := rand.Read(b[:]); err != nil {
		failure := invalidArgument("No random request ID could be made. Pass a RequestID.")
		failure.cause = err
		return "", failure
	}
	b[6] = b[6]&0x0f | 0x40
	b[8] = b[8]&0x3f | 0x80
	return fmt.Sprintf("%x-%x-%x-%x-%x", b[0:4], b[4:6], b[6:8], b[8:10], b[10:16]), nil
}

// waitTimes fills in the defaults.
func waitTimes(interval, waitTimeout time.Duration) (time.Duration, time.Duration, error) {
	if interval == 0 {
		interval = defaultInterval
	}
	if waitTimeout == 0 {
		waitTimeout = defaultWaitTimeout
	}
	if err := positive("Interval", interval); err != nil {
		return 0, 0, err
	}
	return interval, waitTimeout, positive("WaitTimeout", waitTimeout)
}

// checkOutputPath creates and removes an empty file next to path, which is the
// one check of write access that works on every system.
func checkOutputPath(path string) error {
	probe, err := os.CreateTemp(filepath.Dir(path), ".seadanse-*")
	if err != nil {
		failure := invalidArgument("The folder of OutputPath does not exist or is not writable: " + path)
		failure.cause = err
		return failure
	}
	_ = probe.Close()
	_ = os.Remove(probe.Name())
	return nil
}
