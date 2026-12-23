package seadanse

import "time"

// Model IDs accepted by the API. [Client.ListModels] returns the live list with
// the bounds of each one; a newer ID can be passed as a plain string.
const (
	ModelSeedance25     = "seedance-2.5"
	ModelSeedance20Mini = "seedance-2.0-mini"
)

// Image types accepted by the API.
const (
	ContentTypeJPEG = "image/jpeg"
	ContentTypePNG  = "image/png"
	ContentTypeWebP = "image/webp"
)

// Values of Generation.Status.
const (
	StatusQueued     = "queued"
	StatusProcessing = "processing"
	StatusSucceeded  = "succeeded"
	StatusFailed     = "failed"
)

// Account is the answer of [Client.GetAccount].
type Account struct {
	ID string `json:"id"`
	// Scopes are the scopes granted to this API key.
	Scopes []string `json:"scopes"`
}

// Model describes one available model.
type Model struct {
	ID string `json:"id"`
	// Operations holds "text-to-video", "image-to-video" or both.
	Operations      []string       `json:"operations"`
	Resolutions     []string       `json:"resolutions"`
	DurationSeconds DurationBounds `json:"durationSeconds"`
}

// DurationBounds are the shortest and longest video of a model, in seconds.
type DurationBounds struct {
	Min int `json:"min"`
	Max int `json:"max"`
}

// Credits is the answer of [Client.GetCredits].
type Credits struct {
	// Credits the account can spend now.
	Credits int `json:"credits"`
	// CanDownload tells whether the account is eligible to generate and download
	// through the API.
	CanDownload bool `json:"canDownload"`
}

// QuoteParams are the settings that decide the price of a video. Optional
// fields are left to the API when they are empty.
type QuoteParams struct {
	// Model is required, for example [ModelSeedance20Mini].
	Model string `json:"model"`
	// DurationSeconds is a number of whole seconds. The API default is 5.
	DurationSeconds int `json:"durationSeconds,omitempty"`
	// Resolution is "480p", "720p" or "1080p". The API default is "720p".
	Resolution string `json:"resolution,omitempty"`
	// AspectRatio is "16:9", "9:16", "1:1", "4:3", "3:4" or "21:9". The API
	// default is "16:9".
	AspectRatio string `json:"aspectRatio,omitempty"`
}

// Quote is the price of a generation.
type Quote struct {
	Credits int `json:"credits"`
	// Currency is always "credits".
	Currency string `json:"currency"`
}

// UploadParams describe the image an upload is reserved for.
type UploadParams struct {
	// ContentType is [ContentTypeJPEG], [ContentTypePNG] or [ContentTypeWebP].
	ContentType string `json:"contentType"`
	// ContentLength is the exact size of the image in bytes, at most 10 MiB.
	ContentLength int `json:"contentLength"`
}

// UploadTicket authorizes one image upload.
type UploadTicket struct {
	AssetID   string `json:"assetId"`
	UploadURL string `json:"uploadUrl"`
	// Token authorizes this one upload. Send it as X-Upload-Token.
	Token     string `json:"token"`
	ExpiresAt string `json:"expiresAt"`
}

// UploadedImage is the answer of [Client.UploadImage].
type UploadedImage struct {
	// AssetID can start new videos for 24 hours. Pass it as ImageAssetID.
	AssetID       string
	ContentType   string
	ContentLength int
}

// GenerationParams describe the video that [Client.CreateGeneration] starts.
// Optional fields are left to the API when they are empty.
type GenerationParams struct {
	// Model is required, for example [ModelSeedance20Mini].
	Model string `json:"model"`
	// DurationSeconds is a number of whole seconds. The API default is 5.
	DurationSeconds int `json:"durationSeconds,omitempty"`
	// Resolution is "480p", "720p" or "1080p". The API default is "720p".
	Resolution string `json:"resolution,omitempty"`
	// AspectRatio is "16:9", "9:16", "1:1", "4:3", "3:4" or "21:9". The API
	// default is "16:9".
	AspectRatio string `json:"aspectRatio,omitempty"`
	// Prompt is required and has 1 to 4000 characters.
	Prompt string `json:"prompt"`
	// ImageAssetID uses an uploaded image as the starting image. See
	// [Client.UploadImage].
	ImageAssetID string `json:"imageAssetId,omitempty"`
	// MaxCredits rejects the request before any credits are held if it would
	// cost more. Nil means no limit; see [Int].
	MaxCredits *int `json:"maxCredits,omitempty"`
	// WebhookURL is a public HTTPS address that receives the completion event.
	WebhookURL string `json:"webhookUrl,omitempty"`

	// RequestID identifies this one video. It is sent as the Idempotency-Key
	// header, so repeating a call with the same RequestID and parameters returns
	// the original run instead of starting and charging a second one. 8 to 128
	// letters, digits, ".", "_", ":" or "-". A random UUID is used if empty.
	RequestID string `json:"-"`
}

// Int returns a pointer to value, for GenerationParams.MaxCredits.
func Int(value int) *int { return &value }

// GenerationSubmission is the answer of [Client.CreateGeneration].
type GenerationSubmission struct {
	RunID  string `json:"runId"`
	Status string `json:"status"`
	// Credits held for this run.
	Credits   int    `json:"credits"`
	StatusURL string `json:"statusUrl"`
	RequestID string `json:"-"`
	// Replayed is true when the API returned the stored result of an earlier
	// request.
	Replayed bool `json:"-"`
}

// Generation is the state of one run.
type Generation struct {
	RunID string `json:"runId"`
	// Status is [StatusQueued], [StatusProcessing], [StatusSucceeded] or
	// [StatusFailed].
	Status string           `json:"status"`
	Files  []GenerationFile `json:"files"`
	// Error is set when the run failed.
	Error *GenerationFailure `json:"error,omitempty"`
}

// GenerationFile is one finished file of a run.
type GenerationFile struct {
	ID string `json:"id"`
	// DownloadURL is an API path that needs the API key. Use
	// [Client.DownloadFile] to fetch it.
	DownloadURL string `json:"downloadUrl"`
}

// GenerationFailure tells why a run failed.
type GenerationFailure struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

// WaitOptions change how [Client.WaitForGeneration] waits.
type WaitOptions struct {
	// Interval is the pause between status checks. 0 means 10 seconds.
	Interval time.Duration
	// WaitTimeout is the total time to wait. 0 means 30 minutes.
	WaitTimeout time.Duration
	// OnUpdate is called after every status check.
	OnUpdate func(Generation)
}

// GenerateVideoParams describe the video that [Client.GenerateVideo] makes.
// Optional fields are left to the API when they are empty.
type GenerateVideoParams struct {
	// Model is required, for example [ModelSeedance20Mini].
	Model string
	// Prompt is required and has 1 to 4000 characters.
	Prompt string
	// DurationSeconds is a number of whole seconds. The API default is 5.
	DurationSeconds int
	// Resolution is "480p", "720p" or "1080p". The API default is "720p".
	Resolution string
	// AspectRatio is "16:9", "9:16", "1:1", "4:3", "3:4" or "21:9". The API
	// default is "16:9".
	AspectRatio string
	// Image is uploaded first and used as the starting image: [ImageFile] or
	// [ImageBytes]. Use either Image or ImageAssetID.
	Image Image
	// ImageAssetID uses an image that is already uploaded.
	ImageAssetID string
	// MaxCredits rejects the request before any credits are held if it would
	// cost more. Nil means no limit; see [Int].
	MaxCredits *int
	// WebhookURL is a public HTTPS address that receives the completion event.
	WebhookURL string
	// RequestID identifies this one video. See GenerationParams.RequestID.
	RequestID string
	// OutputPath also writes the MP4 to this path. The folder must already
	// exist.
	OutputPath string
	// Interval is the pause between status checks. 0 means 10 seconds.
	Interval time.Duration
	// WaitTimeout is the total time to wait for the run. 0 means 30 minutes.
	WaitTimeout time.Duration
	// OnUpdate is called after the submission and after every status check.
	OnUpdate func(Generation)
}

// GeneratedVideo is the answer of [Client.GenerateVideo].
type GeneratedVideo struct {
	RunID     string
	RequestID string
	// Credits held at submission.
	Credits int
	FileID  string
	// Video holds the MP4 bytes.
	Video []byte
	// ImageAssetID is set when an image was used.
	ImageAssetID string
}
