# seadanse

[Seadanse](https://seadanse.com) is a web service that makes AI videos from text prompts and images. This module is the official Go client for its public API: it uploads a starting image, submits a video, waits for it and downloads the MP4.

- [API guide](https://seadanse.com/developers/api-guide.md)
- [OpenAPI description](https://seadanse.com/developers/openapi.json)
- [Pricing](https://seadanse.com/pricing)
- [Source code](https://github.com/opensource-works/seadanse/tree/main/sdk/go)

The API runs the Seedance 2.5 and Seedance 2.0 Mini video models. Seedance is made by ByteDance; Seadanse is an independent service that runs it.

## Requirements

- Go 1.21 or later. The module uses only the standard library.
- A Seadanse account that has made a purchase. The API requires one for generating and downloading, and each video uses credits. See [pricing](https://seadanse.com/pricing).
- An API key from [Settings → Security](https://seadanse.com/settings/security), under Developer API.

Use the client on a server or in a script. An API key spends your credits, so keep it out of programs you hand to others and out of public repositories.

## Install

```sh
go get github.com/opensource-works/seadanse/sdk/go
export SEADANSE_API_KEY="sd_live_..."
```

The package name is `seadanse`.

## Make a video from an image

```go
package main

import (
	"context"
	"fmt"
	"log"

	seadanse "github.com/opensource-works/seadanse/sdk/go"
)

func main() {
	ctx := context.Background()
	client, err := seadanse.NewClient() // reads SEADANSE_API_KEY
	if err != nil {
		log.Fatal(err)
	}

	// A quote is free and reserves nothing.
	quote, err := client.Quote(ctx, seadanse.QuoteParams{
		Model:           seadanse.ModelSeedance20Mini,
		DurationSeconds: 4,
		Resolution:      "480p",
	})
	if err != nil {
		log.Fatal(err)
	}

	video, err := client.GenerateVideo(ctx, seadanse.GenerateVideoParams{
		Model:           seadanse.ModelSeedance20Mini,
		DurationSeconds: 4,
		Resolution:      "480p",
		Prompt:          "The woman turns to the camera and smiles, slow push-in",
		Image:           seadanse.ImageFile("./photo.jpg"),
		MaxCredits:      &quote.Credits,
		RequestID:       "order-1042-video-1",
		OutputPath:      "./video.mp4",
	})
	if err != nil {
		log.Fatal(err)
	}
	fmt.Println(video.RunID, video.Credits)
}
```

Leave out `Image` for text to video. `video.Video` holds the MP4 bytes, so `OutputPath` is optional.

- `Image` takes `seadanse.ImageFile(path)` or `seadanse.ImageBytes(data)`. It must be a JPEG, PNG or WebP of at most 10 MiB. Convert or resize other images first.
- `MaxCredits` is your spending limit. If the video would cost more, the API rejects the request before it holds any credits. It is a pointer, because 0 is a limit too: use `&quote.Credits` or `seadanse.Int(100)`.
- `RequestID` identifies this one video. See [Retries](#retries-without-paying-twice).

## Run the steps yourself

`GenerateVideo` keeps the goroutine waiting until the video is done. In a queue or a web request, submit first and collect the video later:

```go
image, err := client.UploadImage(ctx, seadanse.ImageFile("./photo.jpg"))
if err != nil {
	return err
}
submission, err := client.CreateGeneration(ctx, seadanse.GenerationParams{
	Model:           seadanse.ModelSeedance20Mini,
	Prompt:          "The woman turns to the camera and smiles",
	DurationSeconds: 4,
	Resolution:      "480p",
	ImageAssetID:    image.AssetID,
	MaxCredits:      seadanse.Int(100),
	RequestID:       "order-1042-video-1",
})
if err != nil {
	return err
}
// Store submission.RunID, then continue here or in another process.

generation, err := client.WaitForGeneration(ctx, submission.RunID, nil)
if err != nil {
	return err
}
mp4, err := client.DownloadFile(ctx, generation.RunID, generation.Files[0].ID)
if err != nil {
	return err
}
return os.WriteFile("video.mp4", mp4, 0o644)
```

An uploaded image can start new videos for 24 hours. To be called when a video finishes instead of polling, set `WebhookURL`; the [API guide](https://seadanse.com/developers/api-guide.md) explains how to verify the signature.

## Methods

| Method | Endpoint | Returns |
| --- | --- | --- |
| `GetAccount(ctx)` | `GET /me` | Account ID and key scopes |
| `ListModels(ctx)` | `GET /models` | Models with resolutions and duration bounds |
| `GetCredits(ctx)` | `GET /credits` | Spendable credits and API eligibility |
| `Quote(ctx, params)` | `POST /quotes` | Price in credits |
| `CreateUpload(ctx, params)` | `POST /uploads` | Upload address and token |
| `UploadImage(ctx, image)` | `POST /uploads`, then the upload | `AssetID` |
| `CreateGeneration(ctx, params)` | `POST /generations` | `RunID` and held credits |
| `GetGeneration(ctx, runID)` | `GET /generations/{runId}` | Status and files |
| `WaitForGeneration(ctx, runID, options)` | `GET /generations/{runId}`, repeated | The finished generation |
| `GetDownloadURL(ctx, runID, fileID)` | `GET /generations/{runId}/files/{fileId}` | Temporary media address |
| `DownloadFile(ctx, runID, fileID)` | Same, then the download | MP4 bytes |
| `GenerateVideo(ctx, params)` | All of the above | MP4 bytes, `RunID`, credits |

Every method takes a `context.Context`. Cancelling it stops the client, not a run that has been submitted.

## Waiting and timeouts

`WaitForGeneration` and `GenerateVideo` check the run every 10 seconds for up to 30 minutes. Change this with `Interval` and `WaitTimeout`, and set `OnUpdate` to see each status.

When the time is up they return a `WAIT_TIMEOUT` error. The run is not cancelled: Seadanse keeps processing it, and it still uses the credits held for it. Continue with the run ID from the error:

```go
_, err := client.GenerateVideo(ctx, params)
var apiErr *seadanse.Error
if errors.As(err, &apiErr) && apiErr.Code == seadanse.CodeWaitTimeout {
	_, err = client.WaitForGeneration(ctx, apiErr.RunID, nil)
}
return err
```

## Retries without paying twice

The client retries lost connections, timeouts, rate limits and 5xx answers twice, and follows `Retry-After`. It sends the same `RequestID` (the `Idempotency-Key` header) and the same body each time, so a submission that did arrive returns its original run.

Use one `RequestID` per video, such as your own order or job number, and store it before you submit. Then a job that crashed can be repeated safely:

- Repeat the call with the same `RequestID` and the same parameters when `SubmissionUncertain` is true on the error, or when your process stopped before it got an answer.
- With an image, repeat with `ImageAssetID` instead of `Image`. A second upload gets a new asset ID, which the API treats as different parameters. `ImageAssetID` on the error holds the ID; if your own process may stop, call `UploadImage` first and store the ID.
- After a clear rejection, such as `BUDGET_EXCEEDED` or `CONCURRENCY_LIMIT`, fix the cause and submit with a new `RequestID`. The API repeats its stored answer for the old one.

If `RequestID` is left out, the client creates a random one and returns it in the result and in errors.

## Errors

Every failure is a `*seadanse.Error` with `Status` (HTTP status or 0), `Code` and `Message`. Where known it also has `RequestID`, `RunID`, `ImageAssetID`, `RetryAfter` and `TraceID`, the `X-Request-Id` to quote to support. Read it with `errors.As`. Each code below has a constant, such as `seadanse.CodeBudgetExceeded`.

| Code | Status | What to do |
| --- | --- | --- |
| `UNAUTHORIZED` | 401 | Check the key; it may be expired or revoked |
| `FORBIDDEN` | 403 | Create a key with the missing scope |
| `PAYMENT_REQUIRED` | 402 | Make a purchase before using the generation API |
| `INSUFFICIENT_CREDITS` | 402 | Add credits |
| `CONTENT_BLOCKED` | 403 | Change the prompt or image |
| `BUDGET_EXCEEDED` | 409 | Request a new quote and raise `MaxCredits` |
| `IDEMPOTENCY_CONFLICT` | 409 | This `RequestID` belongs to other parameters; use a new one |
| `SUBMISSION_PENDING` | 409 | Repeat the same call after `RetryAfter` |
| `VALIDATION_ERROR` | 422 | Fix the parameters named in the message |
| `CONCURRENCY_LIMIT` | 429 | Wait for a running video to finish |
| `RATE_LIMITED` | 429 | Send fewer requests per minute |
| `GENERATION_FAILED` | 0 | The held credits are released; submit again with a new `RequestID` |

The client adds these codes: `INVALID_ARGUMENT`, `UNSUPPORTED_IMAGE_TYPE`, `IMAGE_TOO_LARGE`, `UPLOAD_FAILED`, `DOWNLOAD_FAILED`, `NO_OUTPUT_FILE`, `FILE_WRITE_FAILED`, `NETWORK_ERROR`, `REQUEST_TIMEOUT`, `WAIT_TIMEOUT`, `ABORTED`, `INVALID_RESPONSE` and `HTTP_ERROR`. `ABORTED` means the context was cancelled or reached its deadline.

## Client options

```go
client, err := seadanse.NewClient(
	seadanse.WithAPIKey("sd_live_..."),           // default: SEADANSE_API_KEY
	seadanse.WithTimeout(2*time.Minute),          // one API request
	seadanse.WithTransferTimeout(10*time.Minute), // one image upload or video download
	seadanse.WithMaxRetries(2),
)
```

`WithBaseURL`, `WithRetryDelay` and `WithHTTPClient` can be used as well, for example to test against a local mock server.

The API key is sent to the Seadanse API only. Image uploads use a one-time upload token, and videos are downloaded from a temporary address without the key.

## Support

Email [support@seadanse.com](mailto:support@seadanse.com) and include the `TraceID` of the failed request. For a bug in this module, [open an issue](https://github.com/opensource-works/seadanse/issues). Never post your API key there.

## License

[MIT](./LICENSE)
