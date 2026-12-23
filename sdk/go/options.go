package seadanse

import (
	"net/http"
	"net/url"
	"os"
	"strings"
	"time"
)

const defaultBaseURL = "https://seadanse.com/api/v1"

// Option changes a setting of [NewClient].
type Option func(*settings)

type settings struct {
	apiKey          string
	baseURL         string
	timeout         time.Duration
	transferTimeout time.Duration
	maxRetries      int
	retryDelay      time.Duration
	httpClient      *http.Client
}

// WithAPIKey sets the API key. Default: the SEADANSE_API_KEY environment
// variable.
func WithAPIKey(key string) Option {
	return func(s *settings) { s.apiKey = key }
}

// WithBaseURL replaces https://seadanse.com/api/v1, for example to test against
// a local mock server. Plain http is accepted for this machine only.
func WithBaseURL(baseURL string) Option {
	return func(s *settings) { s.baseURL = baseURL }
}

// WithTimeout limits one API request, answer included. Default: 2 minutes.
func WithTimeout(timeout time.Duration) Option {
	return func(s *settings) { s.timeout = timeout }
}

// WithTransferTimeout limits one image upload or video download. Default: 10
// minutes.
func WithTransferTimeout(timeout time.Duration) Option {
	return func(s *settings) { s.transferTimeout = timeout }
}

// WithMaxRetries sets the number of extra attempts after a retryable failure.
// Default: 2.
func WithMaxRetries(retries int) Option {
	return func(s *settings) { s.maxRetries = retries }
}

// WithRetryDelay sets the first pause before a retry when the response has no
// Retry-After. It doubles on each attempt. Default: 1 second.
func WithRetryDelay(delay time.Duration) Option {
	return func(s *settings) { s.retryDelay = delay }
}

// WithHTTPClient replaces the HTTP client, for example to use another
// transport. The client is copied, and the copy never follows redirects.
func WithHTTPClient(client *http.Client) Option {
	return func(s *settings) { s.httpClient = client }
}

// NewClient returns a client for the Seadanse API. Without options it reads the
// API key from the SEADANSE_API_KEY environment variable.
func NewClient(options ...Option) (*Client, error) {
	s := settings{
		apiKey:          os.Getenv("SEADANSE_API_KEY"),
		baseURL:         defaultBaseURL,
		timeout:         2 * time.Minute,
		transferTimeout: 10 * time.Minute,
		maxRetries:      2,
		retryDelay:      time.Second,
	}
	for _, option := range options {
		option(&s)
	}

	if s.apiKey == "" {
		return nil, invalidArgument("Missing API key. Pass WithAPIKey or set SEADANSE_API_KEY. Create a key at https://seadanse.com/settings/security")
	}
	for i := 0; i < len(s.apiKey); i++ {
		if s.apiKey[i] < 0x21 || s.apiKey[i] > 0x7e {
			return nil, invalidArgument(`The API key contains spaces or line breaks. Pass the key alone, without "Bearer".`)
		}
	}
	base, err := url.Parse(s.baseURL)
	if err != nil || base.Hostname() == "" || base.User != nil ||
		!(base.Scheme == "https" || isLocalHTTP(base)) {
		return nil, invalidArgument("The base URL must be an https:// address.")
	}
	if s.maxRetries < 0 {
		return nil, invalidArgument("The number of retries must be 0 or a positive integer.")
	}
	for _, check := range []struct {
		name  string
		value time.Duration
	}{
		{"The timeout", s.timeout},
		{"The transfer timeout", s.transferTimeout},
		{"The retry delay", s.retryDelay},
	} {
		if err := positive(check.name, check.value); err != nil {
			return nil, err
		}
	}

	var httpClient http.Client
	if s.httpClient != nil {
		httpClient = *s.httpClient
	}
	// net/http would carry the upload token, and on the same host the API key,
	// on to the target of a redirect.
	httpClient.CheckRedirect = func(*http.Request, []*http.Request) error {
		return http.ErrUseLastResponse
	}
	authorization := "Bearer " + s.apiKey
	return &Client{
		authorize:       func(header http.Header) { header.Set("Authorization", authorization) },
		baseURL:         strings.TrimRight(s.baseURL, "/"),
		allowHTTP:       isLocalHTTP(base),
		timeout:         s.timeout,
		transferTimeout: s.transferTimeout,
		maxRetries:      s.maxRetries,
		retryDelay:      s.retryDelay,
		http:            &httpClient,
	}, nil
}

// isLocalHTTP reports whether address is plain http to a mock server on this
// machine.
func isLocalHTTP(address *url.URL) bool {
	if address.Scheme != "http" {
		return false
	}
	switch strings.ToLower(address.Hostname()) {
	case "localhost", "127.0.0.1", "::1":
		return true
	}
	return false
}

func positive(name string, value time.Duration) error {
	if value <= 0 {
		return invalidArgument(name + " must be greater than 0.")
	}
	return nil
}
