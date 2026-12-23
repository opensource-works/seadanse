package seadanse_test

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"reflect"
	"regexp"
	"strings"
	"testing"
	"time"

	seadanse "github.com/opensource-works/seadanse/sdk/go"
)

const (
	submitRoute = "POST /api/v1/generations"
	statusRoute = "GET /api/v1/generations/" + runID
	fileRoute   = statusRoute + "/files/" + fileID
)

var (
	apiKey = "sd_live_" + strings.Repeat("k", 43)
	png    = append([]byte("\x89PNG\r\n\x1a\n"), bytes.Repeat([]byte{1}, 24)...)
	jpeg   = append([]byte("\xff\xd8\xff"), make([]byte, 9)...)
	webp   = []byte("RIFF\x10\x00\x00\x00WEBPVP8 ")
	ctx    = context.Background()
)

func job() seadanse.GenerationParams {
	return seadanse.GenerationParams{
		Model:      seadanse.ModelSeedance20Mini,
		Prompt:     "A sunrise",
		MaxCredits: seadanse.Int(24),
	}
}

// videoJob is the same job for GenerateVideo, with changes.
func videoJob(change func(*seadanse.GenerateVideoParams)) seadanse.GenerateVideoParams {
	params := seadanse.GenerateVideoParams{
		Model:      seadanse.ModelSeedance20Mini,
		Prompt:     "A sunrise",
		MaxCredits: seadanse.Int(24),
		Interval:   time.Millisecond,
	}
	if change != nil {
		change(&params)
	}
	return params
}

func setup(t *testing.T, answers script, options ...seadanse.Option) (*seadanse.Client, *mock) {
	t.Helper()
	m := startMock(t, answers)
	client, err := seadanse.NewClient(append([]seadanse.Option{
		seadanse.WithAPIKey(apiKey),
		seadanse.WithBaseURL(m.baseURL),
		seadanse.WithRetryDelay(time.Millisecond),
	}, options...)...)
	if err != nil {
		t.Fatal(err)
	}
	return client, m
}

// rejected expects an *Error with this code and returns it for inspection.
func rejected(t *testing.T, err error, code string) *seadanse.Error {
	t.Helper()
	var e *seadanse.Error
	if !errors.As(err, &e) {
		t.Fatalf("expected %s, got %v", code, err)
	}
	if e.Code != code {
		t.Fatalf("expected %s, got %v", code, e)
	}
	if e.Error() != "seadanse: "+e.Message+" ("+code+")" {
		t.Errorf("unexpected text %q", e.Error())
	}
	for cause := error(e); cause != nil; cause = errors.Unwrap(cause) {
		if text := fmt.Sprintf("%v %+v %#v", cause, cause, cause); strings.Contains(text, apiKey) {
			t.Fatal("the error exposes the API key")
		}
	}
	return e
}

func equal(t *testing.T, got, want any) {
	t.Helper()
	if !reflect.DeepEqual(got, want) {
		t.Errorf("got %#v, want %#v", got, want)
	}
}

func contains(t *testing.T, text, part string) {
	t.Helper()
	if !strings.Contains(text, part) {
		t.Errorf("%q does not contain %q", text, part)
	}
}

func equalJSON(t *testing.T, got []byte, want string) {
	t.Helper()
	var left, right any
	if err := json.Unmarshal(got, &left); err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal([]byte(want), &right); err != nil {
		t.Fatal(err)
	}
	equal(t, left, right)
}

func must[T any](t *testing.T) func(T, error) T {
	return func(value T, err error) T {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
		return value
	}
}

func TestAccountModelsCreditsAndQuote(t *testing.T) {
	client, m := setup(t, nil)
	equal(t, must[*seadanse.Account](t)(client.GetAccount(ctx)),
		&seadanse.Account{ID: "user-1", Scopes: []string{"account:read"}})
	equal(t, must[[]seadanse.Model](t)(client.ListModels(ctx)), []seadanse.Model{{
		ID:              "seedance-2.0-mini",
		Operations:      []string{"text-to-video", "image-to-video"},
		Resolutions:     []string{"480p", "720p"},
		DurationSeconds: seadanse.DurationBounds{Min: 4, Max: 15},
	}})
	equal(t, must[*seadanse.Credits](t)(client.GetCredits(ctx)),
		&seadanse.Credits{Credits: 500, CanDownload: true})
	quote := must[*seadanse.Quote](t)(client.Quote(ctx, seadanse.QuoteParams{
		Model:           "seedance-2.0-mini",
		DurationSeconds: 4,
		Resolution:      "480p",
	}))
	equal(t, quote, &seadanse.Quote{Credits: 24, Currency: "credits"})
	equalJSON(t, m.to("POST /api/v1/quotes")[0].body,
		`{"model":"seedance-2.0-mini","durationSeconds":4,"resolution":"480p"}`)
	equal(t, len(m.apiRequests()), 4)
	for _, request := range m.apiRequests() {
		equal(t, request.header.Get("Authorization"), "Bearer "+apiKey)
		equal(t, request.header.Get("User-Agent"), "seadanse-go/"+seadanse.Version)
	}
}

func TestImageToMP4SendsTheAPIKeyToTheAPIOnly(t *testing.T) {
	client, m := setup(t, nil)
	folder := t.TempDir()
	image := filepath.Join(folder, "photo.png")
	outputPath := filepath.Join(folder, "video.mp4")
	if err := os.WriteFile(image, png, 0o600); err != nil {
		t.Fatal(err)
	}
	var statuses []string
	result := must[*seadanse.GeneratedVideo](t)(client.GenerateVideo(ctx,
		videoJob(func(p *seadanse.GenerateVideoParams) {
			p.DurationSeconds = 4
			p.Resolution = "480p"
			p.AspectRatio = "9:16"
			p.Image = seadanse.ImageFile(image)
			p.OutputPath = outputPath
			p.RequestID = "order-0001"
			p.OnUpdate = func(g seadanse.Generation) { statuses = append(statuses, g.Status) }
		})))

	equal(t, result, &seadanse.GeneratedVideo{
		RunID:        runID,
		RequestID:    "order-0001",
		Credits:      24,
		FileID:       fileID,
		Video:        mp4,
		ImageAssetID: assetID,
	})
	equal(t, must[[]byte](t)(os.ReadFile(outputPath)), mp4)
	equal(t, len(must[[]os.DirEntry](t)(os.ReadDir(folder))), 2)
	equal(t, statuses, []string{"queued", "queued", "processing", "succeeded"})

	equalJSON(t, m.to("POST /api/v1/uploads")[0].body,
		fmt.Sprintf(`{"contentType":"image/png","contentLength":%d}`, len(png)))
	submit := m.to(submitRoute)[0]
	equal(t, submit.header.Get("Idempotency-Key"), "order-0001")
	equalJSON(t, submit.body, `{"model":"seedance-2.0-mini","prompt":"A sunrise","maxCredits":24,
		"durationSeconds":4,"resolution":"480p","aspectRatio":"9:16","imageAssetId":"`+assetID+`"}`)

	external := m.externalRequests()
	if len(external) != 2 {
		t.Fatalf("%d external requests", len(external))
	}
	upload, media := external[0], external[1]
	equal(t, upload.path, "/upload")
	equal(t, upload.header.Get("X-Upload-Token"), "upload-token")
	equal(t, upload.header.Get("Content-Type"), "image/png")
	equal(t, upload.contentLength, int64(len(png)))
	equal(t, upload.body, png)
	equal(t, media.path, "/media/video.mp4?grant=signed")
	for _, request := range external {
		equal(t, request.header.Values("Authorization"), []string(nil))
		if strings.Contains(fmt.Sprint(request.header), apiKey) {
			t.Error("an external address saw the API key")
		}
	}
	for _, request := range m.apiRequests() {
		equal(t, request.header.Get("Authorization"), "Bearer "+apiKey)
	}
}

func TestOptionalParameters(t *testing.T) {
	client, m := setup(t, nil)
	params := job()
	params.Prompt = "<a> & \"b\""
	params.MaxCredits = seadanse.Int(0)
	params.WebhookURL = "https://example.com/hook?a=1&b=2"
	must[*seadanse.GenerationSubmission](t)(client.CreateGeneration(ctx, params))
	params.MaxCredits = nil
	must[*seadanse.GenerationSubmission](t)(client.CreateGeneration(ctx, params))
	// A limit of 0 is a limit. Only nil leaves it out.
	equal(t, string(m.to(submitRoute)[0].body),
		`{"model":"seedance-2.0-mini","prompt":"<a> & \"b\"","maxCredits":0,"webhookUrl":"https://example.com/hook?a=1&b=2"}`)
	equal(t, string(m.to(submitRoute)[1].body),
		`{"model":"seedance-2.0-mini","prompt":"<a> & \"b\"","webhookUrl":"https://example.com/hook?a=1&b=2"}`)
}

func TestRedirectsAreNotFollowed(t *testing.T) {
	followed := false
	custom := &http.Client{
		CheckRedirect: func(*http.Request, []*http.Request) error {
			followed = true
			return nil
		},
	}
	for _, status := range []int{301, 302, 303, 307, 308} {
		for name, options := range map[string][]seadanse.Option{
			"default client": {seadanse.WithMaxRetries(0)},
			"custom client":  {seadanse.WithMaxRetries(0), seadanse.WithHTTPClient(custom)},
		} {
			t.Run(fmt.Sprintf("%d %s", status, name), func(t *testing.T) {
				var m *mock
				// To another host, where no request may arrive at all.
				away := func(w http.ResponseWriter, r *http.Request) {
					redirect(status, m.external.URL+"/steal")(w, r)
				}
				client, started := setup(t, script{
					"GET /api/v1/me": {away},
					submitRoute:      {away},
					"POST /upload":   {away},
				}, options...)
				m = started

				_, err := client.GetAccount(ctx)
				equal(t, rejected(t, err, "INVALID_RESPONSE").Status, status)
				_, err = client.CreateGeneration(ctx, job())
				equal(t, rejected(t, err, "INVALID_RESPONSE").SubmissionUncertain, true)
				equal(t, len(m.externalRequests()), 0)
				_, err = client.UploadImage(ctx, seadanse.ImageBytes(png))
				equal(t, rejected(t, err, "UPLOAD_FAILED").Status, status)
				equal(t, len(m.to("POST /upload")), 1)
				equal(t, len(m.externalRequests()), 1)
			})
			t.Run(fmt.Sprintf("%d %s, same host", status, name), func(t *testing.T) {
				// net/http keeps the Authorization header on the same host.
				client, m := setup(t, script{
					"GET /api/v1/me":       {redirect(status, "/api/v1/credits")},
					"GET /media/video.mp4": {redirect(status, "/elsewhere")},
				}, options...)
				_, err := client.GetAccount(ctx)
				rejected(t, err, "INVALID_RESPONSE")
				equal(t, len(m.to("GET /api/v1/credits")), 0)
				_, err = client.DownloadFile(ctx, runID, fileID)
				equal(t, rejected(t, err, "DOWNLOAD_FAILED").Status, status)
				equal(t, len(m.to("GET /elsewhere")), 0)
			})
		}
	}
	if followed || custom.CheckRedirect == nil {
		t.Error("the caller's redirect policy was used or changed")
	}
}

func TestInvalidExternalAddressesAreRefused(t *testing.T) {
	for _, address := range []string{
		"", "/relative", "//host/path", "ftp://example.com/x", "javascript:alert(1)",
		"https://", "https://user:pass@example.com/x", "https://user@example.com/x", "http://[::1",
	} {
		client, m := setup(t, script{
			"POST /api/v1/uploads": {ticket(address)},
			fileRoute:              {redirect(307, address)},
		}, seadanse.WithMaxRetries(0))
		_, err := client.UploadImage(ctx, seadanse.ImageBytes(png))
		rejected(t, err, "INVALID_RESPONSE")
		if address != "http://[::1" { // net/http itself refuses this one
			_, err = client.GetDownloadURL(ctx, runID, fileID)
			rejected(t, err, "INVALID_RESPONSE")
		}
		equal(t, len(m.externalRequests()), 0)
	}
}

// secureAPI stands in for https://seadanse.com, so that the rules for an https
// base URL can be tested.
type secureAPI map[string]step

func (s secureAPI) RoundTrip(r *http.Request) (*http.Response, error) {
	answer, known := s[r.Method+" "+r.URL.String()]
	if !known {
		return nil, fmt.Errorf("unexpected request to %s", r.URL)
	}
	recorder := newRecorder()
	answer(recorder, r)
	return recorder.response(r), nil
}

type recorder struct {
	header http.Header
	status int
	body   bytes.Buffer
}

func newRecorder() *recorder                       { return &recorder{header: http.Header{}, status: 200} }
func (r *recorder) Header() http.Header            { return r.header }
func (r *recorder) WriteHeader(status int)         { r.status = status }
func (r *recorder) Write(data []byte) (int, error) { return r.body.Write(data) }
func (r *recorder) response(request *http.Request) *http.Response {
	return &http.Response{
		StatusCode: r.status, Header: r.header, Request: request, Body: io.NopCloser(&r.body),
	}
}

func TestPlainHTTPAddressesAreRefusedByAnHTTPSClient(t *testing.T) {
	const base = "https://seadanse.com/api/v1"
	client := must[*seadanse.Client](t)(seadanse.NewClient(
		seadanse.WithAPIKey(apiKey),
		seadanse.WithMaxRetries(0),
		seadanse.WithHTTPClient(&http.Client{Transport: secureAPI{
			"POST " + base + "/uploads":                                  ticket("http://127.0.0.1/upload"),
			"GET " + base + "/generations/" + runID + "/files/" + fileID: redirect(307, "http://media.example/x"),
		}}),
	))
	_, err := client.UploadImage(ctx, seadanse.ImageBytes(png))
	contains(t, rejected(t, err, "INVALID_RESPONSE").Message, "invalid address")
	_, err = client.DownloadFile(ctx, runID, fileID)
	contains(t, rejected(t, err, "INVALID_RESPONSE").Message, "invalid address")
}

func TestALostAnswerIsRetriedWithTheSameRequestIDAndBody(t *testing.T) {
	client, m := setup(t, script{submitRoute: {
		drop,
		fail(500, "SERVER_ERROR"),
		accepted("Idempotency-Replayed", "true"),
	}})
	submission := must[*seadanse.GenerationSubmission](t)(client.CreateGeneration(ctx, job()))
	attempts := m.to(submitRoute)
	equal(t, len(attempts), 3)
	equal(t, submission, &seadanse.GenerationSubmission{
		RunID:     runID,
		Status:    "queued",
		Credits:   24,
		StatusURL: "/api/v1/generations/" + runID,
		RequestID: submission.RequestID,
		Replayed:  true,
	})
	if !regexp.MustCompile(`^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$`).MatchString(submission.RequestID) {
		t.Errorf("request ID %q", submission.RequestID)
	}
	for _, attempt := range attempts {
		equal(t, attempt.header.Get("Idempotency-Key"), submission.RequestID)
		equal(t, attempt.body, attempts[0].body)
	}
}

func TestHalfAnAnswerIsRetried(t *testing.T) {
	client, m := setup(t, script{submitRoute: {cut, accepted()}})
	equal(t, must[*seadanse.GenerationSubmission](t)(client.CreateGeneration(ctx, job())).RunID, runID)
	equal(t, len(m.to(submitRoute)), 2)
}

// net/http repeats some lost requests by itself on a kept-alive connection. This
// client must see every lost submission, or it cannot report it.
func TestNetHTTPDoesNotRepeatASubmissionBehindOurBack(t *testing.T) {
	client, m := setup(t, script{submitRoute: {drop, fail(402, "INSUFFICIENT_CREDITS")}},
		seadanse.WithMaxRetries(0))
	must[*seadanse.Account](t)(client.GetAccount(ctx)) // leaves an open connection
	_, err := client.CreateGeneration(ctx, job())
	equal(t, rejected(t, err, "NETWORK_ERROR").SubmissionUncertain, true)
	equal(t, len(m.to(submitRoute)), 1)
}

func TestARejectionAfterALostAnswerIsStillUncertain(t *testing.T) {
	client, _ := setup(t, script{submitRoute: {drop, fail(402, "INSUFFICIENT_CREDITS")}})
	_, err := client.CreateGeneration(ctx, job())
	e := rejected(t, err, "INSUFFICIENT_CREDITS")
	equal(t, e.SubmissionUncertain, true)
	equal(t, e.Status, 402)
	equal(t, e.TraceID, "trace-1")

	// A stored answer settles what happened to the first attempt.
	client, _ = setup(t, script{submitRoute: {
		drop, fail(402, "INSUFFICIENT_CREDITS", "Idempotency-Replayed", "true"),
	}})
	_, err = client.CreateGeneration(ctx, job())
	equal(t, rejected(t, err, "INSUFFICIENT_CREDITS").SubmissionUncertain, false)
}

func TestSubmissionPendingHonorsRetryAfterAndKeepsTheRequestID(t *testing.T) {
	client, m := setup(t, script{submitRoute: {
		fail(409, "SUBMISSION_PENDING", "Retry-After", "1"), accepted(),
	}})
	params := job()
	params.RequestID = "order-0002"
	startedAt := time.Now()
	must[*seadanse.GenerationSubmission](t)(client.CreateGeneration(ctx, params))
	if elapsed := time.Since(startedAt); elapsed < 950*time.Millisecond {
		t.Errorf("retried after %s", elapsed)
	}
	equal(t, len(m.to(submitRoute)), 2)
	for _, attempt := range m.to(submitRoute) {
		equal(t, attempt.header.Get("Idempotency-Key"), "order-0002")
	}
}

func TestAnUnresolvedSubmissionReportsHowToResumeIt(t *testing.T) {
	client, m := setup(t, script{submitRoute: {drop}}, seadanse.WithMaxRetries(1))
	_, err := client.GenerateVideo(ctx, videoJob(func(p *seadanse.GenerateVideoParams) {
		p.Image = seadanse.ImageBytes(png)
		p.RequestID = "order-0003"
	}))
	e := rejected(t, err, "NETWORK_ERROR")
	equal(t, len(m.to(submitRoute)), 2)
	equal(t, e.SubmissionUncertain, true)
	equal(t, e.RequestID, "order-0003")
	equal(t, e.ImageAssetID, assetID)
	contains(t, e.Message, "order-0003")
	contains(t, e.Message, assetID)
}

func TestAStoredRejectionIsFinal(t *testing.T) {
	client, m := setup(t, script{submitRoute: {
		fail(503, "SUBMISSION_INTERRUPTED", "Idempotency-Replayed", "true"),
	}})
	_, err := client.CreateGeneration(ctx, job())
	e := rejected(t, err, "SUBMISSION_INTERRUPTED")
	equal(t, len(m.to(submitRoute)), 1)
	equal(t, e.Replayed, true)
	equal(t, e.SubmissionUncertain, false)
}

func TestRejectionsAreReportedOnceWithoutARetry(t *testing.T) {
	for _, c := range []struct {
		status int
		code   string
	}{
		{400, "INVALID_JSON"},
		{401, "UNAUTHORIZED"},
		{402, "PAYMENT_REQUIRED"},
		{402, "INSUFFICIENT_CREDITS"},
		{403, "FORBIDDEN"},
		{403, "CONTENT_BLOCKED"},
		{404, "NOT_FOUND"},
		{409, "BUDGET_EXCEEDED"},
		{409, "IDEMPOTENCY_CONFLICT"},
		{409, "ASSET_NOT_READY"},
		{413, "PAYLOAD_TOO_LARGE"},
		{422, "VALIDATION_ERROR"},
		{429, "CONCURRENCY_LIMIT"},
	} {
		t.Run(fmt.Sprintf("%d %s", c.status, c.code), func(t *testing.T) {
			client, m := setup(t, script{submitRoute: {fail(c.status, c.code)}})
			params := job()
			params.RequestID = "order-0004"
			_, err := client.CreateGeneration(ctx, params)
			e := rejected(t, err, c.code)
			equal(t, e.Status, c.status)
			equal(t, e.Message, "Reason: "+c.code)
			equal(t, e.TraceID, "trace-1")
			equal(t, e.RequestID, "order-0004")
			equal(t, e.SubmissionUncertain, false)
			equal(t, len(m.to(submitRoute)), 1)
		})
	}
}

func TestRateLimitedIsRetriedThenReported(t *testing.T) {
	limited := fail(429, "RATE_LIMITED", "Retry-After", "0")
	client, m := setup(t, script{
		"GET /api/v1/me":      {limited, ok(`{"id":"user-1","scopes":[]}`)},
		"GET /api/v1/credits": {limited},
	}, seadanse.WithRetryDelay(time.Minute))
	// A Retry-After of 0 means now, not the retry delay of a minute.
	ctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	equal(t, must[*seadanse.Account](t)(client.GetAccount(ctx)).ID, "user-1")
	_, err := client.GetCredits(ctx)
	e := rejected(t, err, "RATE_LIMITED")
	equal(t, e.Status, 429)
	equal(t, e.RetryAfter, time.Duration(0))
	equal(t, len(m.to("GET /api/v1/credits")), 3)

	client, _ = setup(t, script{
		"GET /api/v1/models": {fail(429, "RATE_LIMITED", "Retry-After", "7")},
	}, seadanse.WithMaxRetries(0))
	_, err = client.ListModels(ctx)
	equal(t, rejected(t, err, "RATE_LIMITED").RetryAfter, 7*time.Second)
}

func TestANonJSONErrorPageBecomesHTTPError(t *testing.T) {
	client, m := setup(t, script{
		"GET /api/v1/me":      {raw(502, []byte("<html>bad gateway</html>"))},
		"GET /api/v1/credits": {raw(429, nil)},
		"GET /api/v1/models":  {reply(418, `{"error":"text"}`)},
	}, seadanse.WithMaxRetries(1))
	_, err := client.GetAccount(ctx)
	e := rejected(t, err, "HTTP_ERROR")
	equal(t, e.Status, 502)
	equal(t, e.Message, "The request failed (HTTP 502).")
	equal(t, len(m.to("GET /api/v1/me")), 2)
	_, err = client.GetCredits(ctx)
	rejected(t, err, "HTTP_ERROR")
	equal(t, len(m.to("GET /api/v1/credits")), 2)
	_, err = client.ListModels(ctx)
	rejected(t, err, "HTTP_ERROR")
	equal(t, len(m.to("GET /api/v1/models")), 1)
}

func TestAnIncompleteAnswerIsInvalid(t *testing.T) {
	for _, answer := range []step{
		ok(`{"credits":500}`), ok(`{"credits":null,"canDownload":true}`), ok(`{"credits":"5","canDownload":true}`),
		ok(`null`), ok(`[]`), reply(200, `{"success":false}`), reply(200, `{}`), reply(200, `not json`),
		raw(204, nil),
	} {
		client, _ := setup(t, script{"GET /api/v1/credits": {answer}}, seadanse.WithMaxRetries(0))
		_, err := client.GetCredits(ctx)
		rejected(t, err, "INVALID_RESPONSE")
	}

	// A known run ID is never thrown away over another field.
	client, m := setup(t, script{submitRoute: {ok(`{"runId":"` + runID + `","credits":24.5}`)}})
	equal(t, must[*seadanse.GenerationSubmission](t)(client.CreateGeneration(ctx, job())).RunID, runID)
	equal(t, len(m.to(submitRoute)), 1)
	client, m = setup(t, script{submitRoute: {ok(`{"status":"queued"}`)}})
	_, err := client.CreateGeneration(ctx, job())
	equal(t, rejected(t, err, "INVALID_RESPONSE").SubmissionUncertain, true)
	equal(t, len(m.to(submitRoute)), 3)
}

func TestASilentAPIEndsInRequestTimeout(t *testing.T) {
	client, m := setup(t, script{"GET /api/v1/me": {hang}},
		seadanse.WithTimeout(40*time.Millisecond), seadanse.WithMaxRetries(1))
	_, err := client.GetAccount(ctx)
	e := rejected(t, err, "REQUEST_TIMEOUT")
	contains(t, e.Message, "40ms")
	equal(t, len(m.to("GET /api/v1/me")), 2)
}

func TestWaitingStopsAtTheDeadlineAndNamesTheUncancelledRun(t *testing.T) {
	client, m := setup(t, script{statusRoute: {processing}})
	_, err := client.GenerateVideo(ctx, videoJob(func(p *seadanse.GenerateVideoParams) {
		p.Interval = 100 * time.Millisecond
		p.WaitTimeout = time.Second
	}))
	e := rejected(t, err, "WAIT_TIMEOUT")
	equal(t, e.RunID, runID)
	contains(t, e.Message, runID)
	contains(t, e.Message, "not cancelled")
	equal(t, len(m.to(submitRoute)), 1)
	if polls := len(m.to(statusRoute)); polls < 2 || polls > 11 {
		t.Errorf("%d polls", polls)
	}
}

func TestASilentStatusCheckEndsWithTheWait(t *testing.T) {
	client, _ := setup(t, script{statusRoute: {hang}})
	startedAt := time.Now()
	_, err := client.WaitForGeneration(ctx, runID, &seadanse.WaitOptions{WaitTimeout: 100 * time.Millisecond})
	e := rejected(t, err, "WAIT_TIMEOUT")
	rejected(t, errors.Unwrap(e), "REQUEST_TIMEOUT")
	if elapsed := time.Since(startedAt); elapsed > 5*time.Second {
		t.Errorf("waited %s", elapsed)
	}
}

func TestAFailedStatusCheckDoesNotAbandonTheRun(t *testing.T) {
	client, _ := setup(t, script{statusRoute: {
		drop,
		fail(503, "SERVICE_UNAVAILABLE"),
		fail(429, "RATE_LIMITED", "Retry-After", "0"),
		ok(`{"runId":"` + runID + `","status":"succeeded","files":[]}`),
	}}, seadanse.WithMaxRetries(0))
	generation := must[*seadanse.Generation](t)(client.WaitForGeneration(ctx, runID,
		&seadanse.WaitOptions{Interval: time.Millisecond}))
	equal(t, generation.Status, seadanse.StatusSucceeded)

	client, _ = setup(t, script{statusRoute: {fail(404, "NOT_FOUND")}})
	_, err := client.WaitForGeneration(ctx, runID, nil)
	equal(t, rejected(t, err, "NOT_FOUND").RunID, runID)
}

func TestAFailedRunReturnsItsRunID(t *testing.T) {
	client, _ := setup(t, script{statusRoute: {ok(`{"runId":"` + runID +
		`","status":"failed","files":[],"error":{"code":"GENERATION_FAILED","message":"Generation failed."}}`)}})
	_, err := client.GenerateVideo(ctx, videoJob(nil))
	e := rejected(t, err, "GENERATION_FAILED")
	equal(t, e.RunID, runID)
	equal(t, e.Status, 0)
}

func TestARunWithoutAFile(t *testing.T) {
	client, _ := setup(t, script{statusRoute: {ok(`{"runId":"` + runID + `","status":"succeeded","files":[]}`)}})
	_, err := client.GenerateVideo(ctx, videoJob(nil))
	equal(t, rejected(t, err, "NO_OUTPUT_FILE").RunID, runID)
}

func TestAnExpiredMediaAddressIsReplacedByAFreshOne(t *testing.T) {
	client, m := setup(t, script{"GET /media/video.mp4": {drop, raw(403, nil), raw(200, mp4)}})
	equal(t, must[[]byte](t)(client.DownloadFile(ctx, runID, fileID)), mp4)
	equal(t, len(m.to(fileRoute)), 3)
}

func TestARefusedDownloadKeepsTheRunID(t *testing.T) {
	client, _ := setup(t, script{fileRoute: {fail(402, "PAYMENT_REQUIRED")}})
	_, err := client.GenerateVideo(ctx, videoJob(nil))
	equal(t, rejected(t, err, "PAYMENT_REQUIRED").RunID, runID)
}

func TestAFailedDownloadDoesNotExposeTheSignedAddress(t *testing.T) {
	client, _ := setup(t, script{"GET /media/video.mp4": {drop}})
	_, err := client.DownloadFile(ctx, runID, fileID)
	e := rejected(t, err, "DOWNLOAD_FAILED")
	equal(t, e.RunID, runID)
	for cause := error(e); cause != nil; cause = errors.Unwrap(cause) {
		if strings.Contains(cause.Error(), "grant=") {
			t.Errorf("%q shows the signed address", cause)
		}
	}
}

func TestImageTypesAreRecognizedFromTheirBytes(t *testing.T) {
	client, _ := setup(t, nil)
	for want, data := range map[string][]byte{
		"image/jpeg": jpeg, "image/png": png, "image/webp": webp,
	} {
		equal(t, must[*seadanse.UploadedImage](t)(client.UploadImage(ctx, seadanse.ImageBytes(data))),
			&seadanse.UploadedImage{AssetID: assetID, ContentType: want, ContentLength: len(data)})
	}
}

func TestImagesAreCheckedBeforeAnythingIsSent(t *testing.T) {
	client, m := setup(t, nil)
	const limit = 10 * 1024 * 1024
	sized := func(size int) []byte {
		data := make([]byte, size)
		copy(data, png)
		return data
	}
	tooLarge := filepath.Join(t.TempDir(), "large.png")
	if err := os.WriteFile(tooLarge, sized(limit+1), 0o600); err != nil {
		t.Fatal(err)
	}
	for _, c := range []struct {
		image seadanse.Image
		code  string
	}{
		{seadanse.ImageBytes([]byte("GIF89a..........")), "UNSUPPORTED_IMAGE_TYPE"},
		{seadanse.ImageBytes([]byte("RIFF")), "UNSUPPORTED_IMAGE_TYPE"},
		{seadanse.ImageBytes(sized(limit + 1)), "IMAGE_TOO_LARGE"},
		{seadanse.ImageFile(tooLarge), "IMAGE_TOO_LARGE"},
		{seadanse.ImageBytes(nil), "INVALID_ARGUMENT"},
		{seadanse.ImageBytes([]byte{}), "INVALID_ARGUMENT"},
		{seadanse.ImageFile("/no/such.png"), "INVALID_ARGUMENT"},
		{seadanse.ImageFile(""), "INVALID_ARGUMENT"},
	} {
		_, err := client.UploadImage(ctx, c.image)
		rejected(t, err, c.code)
		_, err = client.GenerateVideo(ctx, videoJob(func(p *seadanse.GenerateVideoParams) { p.Image = c.image }))
		rejected(t, err, c.code)
	}
	_, err := client.UploadImage(ctx, seadanse.ImageFile("/no/such.png"))
	equal(t, errors.Is(err, os.ErrNotExist), true)
	_, err = client.UploadImage(ctx, nil)
	rejected(t, err, "INVALID_ARGUMENT")
	_, err = client.CreateUpload(ctx, seadanse.UploadParams{ContentType: "image/gif", ContentLength: 9})
	rejected(t, err, "UNSUPPORTED_IMAGE_TYPE")
	equal(t, len(m.apiRequests()), 0)
	equal(t, must[*seadanse.UploadedImage](t)(client.UploadImage(ctx, seadanse.ImageBytes(sized(limit)))).ContentLength, limit)
}

func TestARejectedUploadStopsBeforeTheGeneration(t *testing.T) {
	client, m := setup(t, script{"POST /upload": {reply(401, `{"error":"content_length_mismatch"}`)}})
	_, err := client.GenerateVideo(ctx, videoJob(func(p *seadanse.GenerateVideoParams) {
		p.Image = seadanse.ImageBytes(png)
	}))
	e := rejected(t, err, "UPLOAD_FAILED")
	equal(t, e.Status, 401)
	contains(t, e.Message, "content_length_mismatch")
	equal(t, len(m.to("POST /upload")), 1)
	equal(t, len(m.to(submitRoute)), 0)
}

func TestBadArgumentsAreCaughtBeforeSpending(t *testing.T) {
	client, m := setup(t, nil)
	readOnly := filepath.Join(t.TempDir(), "read-only")
	if err := os.Mkdir(readOnly, 0o500); err != nil {
		t.Fatal(err)
	}
	changes := map[string]func(*seadanse.GenerateVideoParams){
		"request ID": func(p *seadanse.GenerateVideoParams) { p.RequestID = "short" },
		"line break": func(p *seadanse.GenerateVideoParams) { p.RequestID = "order-0005\n" },
		"two images": func(p *seadanse.GenerateVideoParams) {
			p.Image = seadanse.ImageBytes(png)
			p.ImageAssetID = assetID
		},
		"folder":       func(p *seadanse.GenerateVideoParams) { p.OutputPath = "/no/such/folder/video.mp4" },
		"interval":     func(p *seadanse.GenerateVideoParams) { p.Interval = -1 },
		"wait timeout": func(p *seadanse.GenerateVideoParams) { p.WaitTimeout = -1 },
	}
	if os.Geteuid() > 0 { // root may write anywhere, Windows has no such ID
		changes["read-only folder"] = func(p *seadanse.GenerateVideoParams) {
			p.OutputPath = filepath.Join(readOnly, "video.mp4")
		}
	}
	for name, change := range changes {
		t.Run(name, func(t *testing.T) {
			_, err := client.GenerateVideo(ctx, videoJob(change))
			rejected(t, err, "INVALID_ARGUMENT")
		})
	}
	_, err := client.GetGeneration(ctx, "../me")
	rejected(t, err, "INVALID_ARGUMENT")
	_, err = client.WaitForGeneration(ctx, runID+"/files", nil)
	rejected(t, err, "INVALID_ARGUMENT")
	_, err = client.WaitForGeneration(ctx, runID, &seadanse.WaitOptions{Interval: -1})
	rejected(t, err, "INVALID_ARGUMENT")
	_, err = client.GetDownloadURL(ctx, runID, "../me")
	rejected(t, err, "INVALID_ARGUMENT")
	params := job()
	params.RequestID = "short"
	_, err = client.CreateGeneration(ctx, params)
	rejected(t, err, "INVALID_ARGUMENT")
	equal(t, len(m.apiRequests()), 0)
}

func TestAVideoThatCannotBeWrittenKeepsItsIDs(t *testing.T) {
	client, _ := setup(t, nil)
	_, err := client.GenerateVideo(ctx, videoJob(func(p *seadanse.GenerateVideoParams) {
		p.OutputPath = t.TempDir() // the folder is fine, the name is taken by a folder
	}))
	e := rejected(t, err, "FILE_WRITE_FAILED")
	equal(t, e.RunID, runID)
	contains(t, e.Message, fileID)
}

func TestACancelledContextStopsTheWaitAndKeepsTheRunID(t *testing.T) {
	client, _ := setup(t, script{statusRoute: {processing}})
	cancellable, cancel := context.WithCancel(ctx)
	defer cancel()
	_, err := client.GenerateVideo(cancellable, videoJob(func(p *seadanse.GenerateVideoParams) {
		p.Interval = time.Minute
		p.OnUpdate = func(g seadanse.Generation) {
			if g.Status == "processing" {
				cancel()
			}
		}
	}))
	equal(t, rejected(t, err, "ABORTED").RunID, runID)
	equal(t, errors.Is(err, context.Canceled), true)
}

func TestContextsDuringASubmission(t *testing.T) {
	client, m := setup(t, script{submitRoute: {hang}})
	reason := errors.New("shutting down")
	cancelled, cancel := context.WithCancelCause(ctx)
	cancel(reason)
	_, err := client.CreateGeneration(cancelled, job())
	equal(t, rejected(t, err, "ABORTED").SubmissionUncertain, false)
	equal(t, errors.Is(err, context.Canceled) && errors.Is(err, reason), true)
	equal(t, len(m.apiRequests()), 0)

	// The request went out, so the run may exist.
	short, stop := context.WithTimeout(ctx, 100*time.Millisecond)
	defer stop()
	params := job()
	params.RequestID = "order-0006"
	_, err = client.CreateGeneration(short, params)
	e := rejected(t, err, "ABORTED")
	equal(t, e.SubmissionUncertain, true)
	equal(t, e.RequestID, "order-0006")
	equal(t, errors.Is(err, context.DeadlineExceeded), true)
	equal(t, len(m.to(submitRoute)), 1)
}

func TestClientOptionsAreValidated(t *testing.T) {
	t.Setenv("SEADANSE_API_KEY", "")
	_, err := seadanse.NewClient()
	contains(t, rejected(t, err, "INVALID_ARGUMENT").Message, "SEADANSE_API_KEY")
	t.Setenv("SEADANSE_API_KEY", apiKey)
	must[*seadanse.Client](t)(seadanse.NewClient())

	for _, option := range []seadanse.Option{
		seadanse.WithAPIKey(""),
		seadanse.WithAPIKey("Bearer " + apiKey),
		seadanse.WithAPIKey(apiKey + "\n"),
		seadanse.WithBaseURL(""),
		seadanse.WithBaseURL("seadanse.com/api/v1"),
		seadanse.WithBaseURL("http://example.com/api/v1"),
		seadanse.WithBaseURL("http://localhost.example.com/api/v1"),
		seadanse.WithBaseURL("http://127.0.0.1@example.com/api/v1"),
		seadanse.WithBaseURL("ftp://localhost/api/v1"),
		seadanse.WithTimeout(0),
		seadanse.WithTransferTimeout(-1),
		seadanse.WithRetryDelay(0),
		seadanse.WithMaxRetries(-1),
	} {
		_, err := seadanse.NewClient(option)
		rejected(t, err, "INVALID_ARGUMENT")
	}
	for _, baseURL := range []string{
		"http://localhost:8080/api/v1", "http://127.0.0.1/api/v1", "http://[::1]:8080/api/v1/", "https://example.com/api/v1",
	} {
		must[*seadanse.Client](t)(seadanse.NewClient(seadanse.WithBaseURL(baseURL)))
	}
}

func TestPrintingAClientDoesNotShowTheAPIKey(t *testing.T) {
	client, _ := setup(t, nil)
	type service struct {
		Public  *seadanse.Client
		private *seadanse.Client
		value   seadanse.Client
	}
	holder := service{Public: client, private: client, value: *client}
	for _, value := range []any{client, *client, holder, &holder, []any{client}, seadanse.WithAPIKey(apiKey)} {
		for _, verb := range []string{"%v", "%+v", "%#v", "%s", "%q", "%x", "%d"} {
			text := fmt.Sprintf(verb, value)
			if strings.Contains(text, apiKey) || strings.Contains(text, fmt.Sprintf("%x", apiKey)) {
				t.Errorf("%s of %T shows the API key", verb, value)
			}
		}
	}
	contains(t, fmt.Sprintf("%+v", client), "seadanse.Client(http://127.0.0.1:")
	encoded := must[[]byte](t)(json.Marshal(client))
	equal(t, string(encoded), "{}")
}

func TestOneClientServesManyGoroutines(t *testing.T) {
	client, _ := setup(t, script{statusRoute: {succeeded}})
	results := make(chan error)
	for i := 0; i < 8; i++ {
		go func() {
			_, err := client.GenerateVideo(ctx, videoJob(func(p *seadanse.GenerateVideoParams) {
				p.Image = seadanse.ImageBytes(png)
			}))
			results <- err
		}()
	}
	for i := 0; i < 8; i++ {
		if err := <-results; err != nil {
			t.Error(err)
		}
	}
}

// toMock sends every request of the default transport to the mock. Anything the
// mock does not stand in for fails, so nothing can reach the real API.
type toMock struct {
	m    *mock
	next http.RoundTripper
}

func (rewrite toMock) RoundTrip(r *http.Request) (*http.Response, error) {
	target := map[string]string{
		"seadanse.com":  rewrite.m.api.URL,
		"media.example": rewrite.m.external.URL,
	}[r.URL.Host]
	if target == "" {
		return nil, fmt.Errorf("unexpected host %s", r.URL.Host)
	}
	r = r.Clone(r.Context())
	r.URL.Scheme = "http"
	r.URL.Host = strings.TrimPrefix(target, "http://")
	return rewrite.next.RoundTrip(r)
}

func TestTheExamplesRun(t *testing.T) {
	m := startMock(t, script{
		"POST /api/v1/uploads": {ticket("https://media.example/upload")},
		statusRoute:            {succeeded},
		fileRoute:              {redirect(307, "https://media.example/media/video.mp4")},
	})
	original := http.DefaultTransport
	http.DefaultTransport = toMock{m, original}
	defer func() { http.DefaultTransport = original }()
	t.Setenv("SEADANSE_API_KEY", apiKey)
	home := must[string](t)(os.Getwd())
	if err := os.Chdir(t.TempDir()); err != nil {
		t.Fatal(err)
	}
	defer func() { _ = os.Chdir(home) }()
	if err := os.WriteFile("photo.jpg", jpeg, 0o600); err != nil {
		t.Fatal(err)
	}

	Example()
	equal(t, must[[]byte](t)(os.ReadFile("video.mp4")), mp4)
	ExampleClient_CreateGeneration()
	ExampleError()
	equal(t, len(m.to(submitRoute)), 3)
}
