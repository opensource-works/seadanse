package seadanse_test

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
)

const (
	runID   = "589c6998-b288-467f-bcb5-4abf8a5ab7e1"
	fileID  = "5aff93de-6204-4fea-91dc-910c7cb8a783"
	assetID = "f8ecfbeb-98bb-45ad-ab96-0bc791b8b542"
)

var mp4 = []byte("\x00\x00\x00\x18ftypmp42 test video")

// seen is one recorded request.
type seen struct {
	method        string
	path          string // with the query
	header        http.Header
	contentLength int64
	body          []byte
}

func (s seen) route() string {
	path, _, _ := strings.Cut(s.path, "?")
	return s.method + " " + path
}

type (
	step func(http.ResponseWriter, *http.Request)
	// script maps "METHOD /path" to a list of answers. The last one repeats.
	// Routes that are not listed use the successful defaults of startMock.
	script map[string][]step
)

// mock is two local HTTP servers: one stands in for the API, the other for the
// upload and media hosts. Every request is recorded so tests can inspect it.
type mock struct {
	api, external *httptest.Server
	baseURL       string

	mu       sync.Mutex
	apiSeen  []seen
	extSeen  []seen
	counters map[string]int
	script   script
	defaults script
}

func startMock(t *testing.T, answers script) *mock {
	t.Helper()
	m := &mock{counters: map[string]int{}, script: answers}
	m.api = httptest.NewServer(m.handler(&m.apiSeen))
	m.external = httptest.NewServer(m.handler(&m.extSeen))
	t.Cleanup(func() {
		for _, server := range []*httptest.Server{m.api, m.external} {
			server.CloseClientConnections()
			server.Close()
		}
	})
	m.baseURL = m.api.URL + "/api/v1"
	m.mu.Lock()
	defer m.mu.Unlock()
	m.defaults = script{
		"GET /api/v1/me": {ok(`{"id":"user-1","scopes":["account:read"]}`)},
		"GET /api/v1/models": {ok(`{"models":[{"id":"seedance-2.0-mini",
			"operations":["text-to-video","image-to-video"],
			"resolutions":["480p","720p"],"durationSeconds":{"min":4,"max":15}}]}`)},
		"GET /api/v1/credits":      {ok(`{"credits":500,"canDownload":true}`)},
		"POST /api/v1/quotes":      {ok(`{"credits":24,"currency":"credits"}`)},
		"POST /api/v1/uploads":     {ticket(m.external.URL + "/upload")},
		"POST /upload":             {ok(`{"url":"https://media.example/x","key":"x"}`)},
		"POST /api/v1/generations": {accepted()},
		statusRoute:                {queued, processing, succeeded},
		fileRoute:                  {redirect(307, m.external.URL+"/media/video.mp4?grant=signed")},
		"GET /media/video.mp4":     {raw(200, mp4)},
	}
	return m
}

func (m *mock) handler(record *[]seen) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		request := seen{r.Method, r.RequestURI, r.Header.Clone(), r.ContentLength, body}
		route := request.route()

		m.mu.Lock()
		*record = append(*record, request)
		steps := m.script[route]
		if steps == nil {
			steps = m.defaults[route]
		}
		if steps == nil {
			steps = []step{fail(404, "NOT_FOUND")}
		}
		index := m.counters[route]
		m.counters[route]++
		m.mu.Unlock()

		if index >= len(steps) {
			index = len(steps) - 1
		}
		steps[index](w, r)
	}
}

// to returns the requests that reached a route, on either server.
func (m *mock) to(route string) []seen {
	var found []seen
	for _, request := range append(m.apiRequests(), m.externalRequests()...) {
		if request.route() == route {
			found = append(found, request)
		}
	}
	return found
}

func (m *mock) apiRequests() []seen {
	m.mu.Lock()
	defer m.mu.Unlock()
	return append([]seen(nil), m.apiSeen...)
}

func (m *mock) externalRequests() []seen {
	m.mu.Lock()
	defer m.mu.Unlock()
	return append([]seen(nil), m.extSeen...)
}

// reply answers with JSON. Headers are name, value pairs.
func reply(status int, body string, headers ...string) step {
	return func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		w.Header().Set("X-Request-Id", "trace-1")
		for i := 0; i < len(headers); i += 2 {
			w.Header().Set(headers[i], headers[i+1])
		}
		w.WriteHeader(status)
		_, _ = io.WriteString(w, body)
	}
}

func ok(data string) step { return reply(200, `{"success":true,"data":`+data+`}`) }

func fail(status int, code string, headers ...string) step {
	body, _ := json.Marshal(map[string]any{
		"success": false,
		"error":   map[string]string{"code": code, "message": "Reason: " + code},
	})
	return reply(status, string(body), headers...)
}

func raw(status int, body []byte) step {
	return func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(status)
		_, _ = w.Write(body)
	}
}

func redirect(status int, location string) step {
	return func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Location", location)
		w.WriteHeader(status)
	}
}

func ticket(uploadURL string) step {
	return ok(`{"assetId":"` + assetID + `","uploadUrl":"` + uploadURL +
		`","token":"upload-token","expiresAt":"2030-01-01T00:00:00.000Z"}`)
}

// drop accepts the request, then closes the connection without an answer.
func drop(http.ResponseWriter, *http.Request) { panic(http.ErrAbortHandler) }

// hang accepts the request and never answers.
func hang(_ http.ResponseWriter, r *http.Request) { <-r.Context().Done() }

// cut sends half of an answer, then closes the connection.
func cut(w http.ResponseWriter, _ *http.Request) {
	w.Header().Set("Content-Length", "1000")
	w.WriteHeader(202)
	_, _ = io.WriteString(w, `{"success":true,`)
	w.(http.Flusher).Flush()
	panic(http.ErrAbortHandler)
}

var (
	queued     = ok(`{"runId":"` + runID + `","status":"queued","files":[]}`)
	processing = ok(`{"runId":"` + runID + `","status":"processing","files":[]}`)
	succeeded  = ok(`{"runId":"` + runID + `","status":"succeeded","files":[{"id":"` + fileID +
		`","downloadUrl":"/api/v1/generations/` + runID + `/files/` + fileID + `"}]}`)
)

func accepted(headers ...string) step {
	return reply(202, `{"success":true,"data":{"runId":"`+runID+
		`","status":"queued","credits":24,"statusUrl":"/api/v1/generations/`+runID+`"}}`, headers...)
}
