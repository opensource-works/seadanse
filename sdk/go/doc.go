// Package seadanse is the official Go client for the public API of Seadanse
// (https://seadanse.com), a web service that makes AI videos from text prompts
// and images. It uploads a starting image, submits a video, waits for it and
// downloads the MP4.
//
// The API runs the Seedance 2.5 and Seedance 2.0 Mini video models. Seedance is
// made by ByteDance; Seadanse is an independent service that runs it.
//
// # Getting started
//
// The API requires a Seadanse account that has made a purchase, and each video
// uses credits. Create an API key at https://seadanse.com/settings/security and
// set it as SEADANSE_API_KEY, or pass it with [WithAPIKey]:
//
//	client, err := seadanse.NewClient()
//
// [Client.GenerateVideo] does everything in one call. To submit first and
// collect the video later, use [Client.UploadImage], [Client.CreateGeneration],
// [Client.WaitForGeneration] and [Client.DownloadFile].
//
// # Retries without paying twice
//
// The client retries lost connections, timeouts, rate limits and 5xx answers
// twice, and follows Retry-After. A submission is sent with the same RequestID
// (the Idempotency-Key header) and the same body each time, so one that did
// arrive returns its original run. Use one RequestID per video, such as your own
// order or job number, and store it before you submit.
//
// # Errors
//
// Every failure is an [*Error]. Read it with [errors.As] and compare its Code:
//
//	var apiErr *seadanse.Error
//	if errors.As(err, &apiErr) && apiErr.Code == seadanse.CodeWaitTimeout {
//		// The run was not cancelled. Continue with apiErr.RunID.
//	}
//
// When SubmissionUncertain is true the API may have accepted the submission
// although no answer arrived. Repeat the call with the same RequestID and the
// same parameters.
//
// # Contexts
//
// Every call takes a [context.Context]. Cancelling it stops the client, not a
// run that has been submitted.
//
// # API key
//
// The API key is sent to the Seadanse API only: never to the upload address, the
// download address or a redirect target. Printing a [Client] does not show it.
//
// The full HTTP API is described at
// https://seadanse.com/developers/api-guide.md.
package seadanse
