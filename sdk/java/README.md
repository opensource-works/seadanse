# seadanse

[Seadanse](https://seadanse.com) is a web service that makes AI videos from text prompts and images. This package is the official Java client for its public API: it uploads a starting image, submits a video, waits for it and downloads the MP4.

- [API guide](https://seadanse.com/developers/api-guide.md)
- [OpenAPI description](https://seadanse.com/developers/openapi.json)
- [Pricing](https://seadanse.com/pricing)
- [Source code](https://github.com/opensource-works/seadanse/tree/main/sdk/java)

The API runs the Seedance 2.5 and Seedance 2.0 Mini video models. Seedance is made by ByteDance; Seadanse is an independent service that runs it.

## Requirements

- Java 8 or later, or Android 8.0 (API level 26) or later. The package has one runtime dependency, [Gson](https://github.com/google/gson).
- A Seadanse account that has made a purchase. The API requires one for generating and downloading, and each video uses credits. See [pricing](https://seadanse.com/pricing).
- An API key from [Settings → Security](https://seadanse.com/settings/security), under Developer API.

Use the client on a server or in a script. An API key spends your credits, so keep it out of public repositories and out of every app you hand to users, including Android apps: anyone can take the key out of an installed app. Let the app call your own server, and use the client there.

## Install

Maven:

```xml
<dependency>
  <groupId>com.seadanse</groupId>
  <artifactId>seadanse</artifactId>
  <version>0.1.2</version>
</dependency>
```

Gradle, Kotlin DSL (`build.gradle.kts`):

```kotlin
dependencies {
    implementation("com.seadanse:seadanse:0.1.2")
}
```

Gradle, Groovy DSL (`build.gradle`):

```groovy
dependencies {
    implementation 'com.seadanse:seadanse:0.1.2'
}
```

Then set the key where your program runs:

```sh
export SEADANSE_API_KEY="sd_live_..."
```

## Make a video from an image

```java
import com.seadanse.GenerateVideoParams;
import com.seadanse.GeneratedVideo;
import com.seadanse.QuoteParams;
import com.seadanse.Seadanse;
import java.nio.file.Paths;

Seadanse seadanse = new Seadanse(); // reads SEADANSE_API_KEY

QuoteParams settings =
    QuoteParams.builder()
        .model("seedance-2.0-mini")
        .durationSeconds(4)
        .resolution("480p")
        .build();

// A quote is free and reserves nothing.
long credits = seadanse.quote(settings).getCredits();

GeneratedVideo result =
    seadanse.generateVideo(
        GenerateVideoParams.builder()
            .settings(settings)
            .prompt("The woman turns to the camera and smiles, slow push-in")
            .image(Paths.get("photo.jpg"))
            .maxCredits(credits)
            .requestId("order-1042-video-1")
            .outputPath(Paths.get("video.mp4"))
            .build());

System.out.println(result.getRunId() + " " + result.getCredits());
```

Leave out `image` for text to video. `result.getVideo()` holds the MP4 bytes, so `outputPath` is optional.

- `image` takes a `Path` or a `byte[]`. It must be a JPEG, PNG or WebP of at most 10 MiB. Convert or resize other images first.
- `maxCredits` is your spending limit. If the video would cost more, the API rejects the request before it holds any credits.
- `requestId` identifies this one video. See [Retries](#retries-without-paying-twice).

## Run the steps yourself

`generateVideo()` blocks until the video is done. In a queue or a web request, submit first and collect the video later:

```java
import com.seadanse.Generation;
import com.seadanse.GenerationParams;
import com.seadanse.GenerationSubmission;
import com.seadanse.UploadedImage;

UploadedImage image = seadanse.uploadImage(Paths.get("photo.jpg"));

GenerationSubmission submission =
    seadanse.createGeneration(
        GenerationParams.builder()
            .model("seedance-2.0-mini")
            .prompt("The woman turns to the camera and smiles")
            .durationSeconds(4)
            .resolution("480p")
            .imageAssetId(image.getAssetId())
            .maxCredits(100)
            .requestId("order-1042-video-1")
            .build());
String runId = submission.getRunId();
// Store runId, then continue here or in another process.

Generation generation = seadanse.waitForGeneration(runId);
byte[] mp4 = seadanse.downloadFile(runId, generation.getFiles().get(0).getId());
```

An uploaded image can start new videos for 24 hours. To be called when a video finishes instead of polling, pass `webhookUrl`; the [API guide](https://seadanse.com/developers/api-guide.md) explains how to verify the signature.

## Methods

| Method | Endpoint | Returns |
| --- | --- | --- |
| `getAccount()` | `GET /me` | Account ID and key scopes |
| `listModels()` | `GET /models` | Models with resolutions and duration bounds |
| `getCredits()` | `GET /credits` | Spendable credits and API eligibility |
| `quote(params)` | `POST /quotes` | Price in credits |
| `createUpload(contentType, contentLength)` | `POST /uploads` | Upload address and token |
| `uploadImage(image)` | `POST /uploads`, then the upload | Asset ID |
| `createGeneration(params)` | `POST /generations` | Run ID and held credits |
| `getGeneration(runId)` | `GET /generations/{runId}` | Status and files |
| `waitForGeneration(runId, options)` | `GET /generations/{runId}`, repeated | The finished generation |
| `getDownloadUrl(runId, fileId)` | `GET /generations/{runId}/files/{fileId}` | Temporary media address |
| `downloadFile(runId, fileId)` | Same, then the download | MP4 bytes |
| `generateVideo(params)` | All of the above | MP4 bytes, run ID, credits |

Calls are synchronous. To abort one, interrupt the thread it runs on; the call then throws `ABORTED`. Aborting stops the client, not a run that has been submitted.

## Waiting and timeouts

`waitForGeneration()` and `generateVideo()` check the run every 10 seconds for up to 30 minutes. Change this with `interval` and `waitTimeout`, and pass `onUpdate` to see each status.

When the time is up they throw `WAIT_TIMEOUT`. The run is not cancelled: Seadanse keeps processing it, and it still uses the credits held for it. Continue with the run ID from the error:

```java
import com.seadanse.SeadanseException;

try {
  seadanse.generateVideo(params);
} catch (SeadanseException error) {
  if (!error.getCode().equals("WAIT_TIMEOUT")) throw error;
  seadanse.waitForGeneration(error.getRunId());
}
```

## Retries without paying twice

The client retries lost connections, timeouts, rate limits and 5xx answers twice, and follows `Retry-After`. It sends the same `requestId` (the `Idempotency-Key` header) and the same body each time, so a submission that did arrive returns its original run.

Use one `requestId` per video, such as your own order or job number, and store it before you submit. Then a job that crashed can be repeated safely:

- Repeat the call with the same `requestId` and the same parameters when `error.isSubmissionUncertain()` is true, or when your process stopped before it got an answer.
- With an image, repeat with `imageAssetId` instead of `image`. A second upload gets a new asset ID, which the API treats as different parameters. `error.getImageAssetId()` holds the ID; if your own process may stop, call `uploadImage()` first and store the ID.
- After a clear rejection, such as `BUDGET_EXCEEDED` or `CONCURRENCY_LIMIT`, fix the cause and submit with a new `requestId`. The API repeats its stored answer for the old one.

If `requestId` is left out, the client creates a random one and returns it in the result and in errors.

## Errors

Every failure is a `SeadanseException`, which is unchecked, with `getStatus()` (HTTP status or `null`), `getCode()` and `getMessage()`. Where known it also has `getRequestId()`, `getRunId()`, `getImageAssetId()`, `getRetryAfterSeconds()` and `getTraceId()`, the `X-Request-Id` to quote to support.

| Code | Status | What to do |
| --- | --- | --- |
| `UNAUTHORIZED` | 401 | Check the key; it may be expired or revoked |
| `FORBIDDEN` | 403 | Create a key with the missing scope |
| `PAYMENT_REQUIRED` | 402 | Make a purchase before using the generation API |
| `INSUFFICIENT_CREDITS` | 402 | Add credits |
| `CONTENT_BLOCKED` | 403 | Change the prompt or image |
| `BUDGET_EXCEEDED` | 409 | Request a new quote and raise `maxCredits` |
| `IDEMPOTENCY_CONFLICT` | 409 | This `requestId` belongs to other parameters; use a new one |
| `SUBMISSION_PENDING` | 409 | Repeat the same call after `getRetryAfterSeconds()` |
| `VALIDATION_ERROR` | 422 | Fix the parameters named in the message |
| `CONCURRENCY_LIMIT` | 429 | Wait for a running video to finish |
| `RATE_LIMITED` | 429 | Send fewer requests per minute |
| `GENERATION_FAILED` | `null` | The held credits are released; submit again with a new `requestId` |

The client adds these codes: `INVALID_ARGUMENT`, `UNSUPPORTED_IMAGE_TYPE`, `IMAGE_TOO_LARGE`, `UPLOAD_FAILED`, `DOWNLOAD_FAILED`, `NO_OUTPUT_FILE`, `FILE_WRITE_FAILED`, `NETWORK_ERROR`, `REQUEST_TIMEOUT`, `WAIT_TIMEOUT`, `ABORTED`, `INVALID_RESPONSE` and `HTTP_ERROR`.

## Client options

```java
import java.time.Duration;

Seadanse seadanse =
    Seadanse.builder()
        .apiKey("sd_live_...") // default: SEADANSE_API_KEY
        .timeout(Duration.ofSeconds(120)) // one API request
        .transferTimeout(Duration.ofSeconds(600)) // one image upload or video download
        .maxRetries(2)
        .build();
```

`baseUrl`, `retryDelay` and `connectionFactory` can be replaced as well, for example to test against a local mock server.

The API key is sent to the Seadanse API only. Image uploads use a one-time upload token, and videos are downloaded from a temporary address without the key.

## Support

Email [support@seadanse.com](mailto:support@seadanse.com) and include the trace ID of the failed request. For a bug in this package, [open an issue](https://github.com/opensource-works/seadanse/issues). Never post your API key there.

## License

[MIT](./LICENSE)
