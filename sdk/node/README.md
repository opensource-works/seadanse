# seadanse

[Seadanse](https://seadanse.com) is a web service that makes AI videos from text prompts and images. This package is the official JavaScript and TypeScript client for its public API: it uploads a starting image, submits a video, waits for it and downloads the MP4.

- [API guide](https://seadanse.com/developers/api-guide.md)
- [OpenAPI description](https://seadanse.com/developers/openapi.json)
- [Pricing](https://seadanse.com/pricing)
- [Source code](https://github.com/opensource-works/seadanse/tree/main/sdk/node)

The API runs the Seedance 2.5 and Seedance 2.0 Mini video models. Seedance is made by ByteDance; Seadanse is an independent service that runs it.

## Requirements

- Node.js 20 or later, Deno 2.4 or later, or Bun. The package has no runtime dependencies.
- A Seadanse account that has made a purchase. The API requires one for generating and downloading, and each video uses credits. See [pricing](https://seadanse.com/pricing).
- An API key from [Settings → Security](https://seadanse.com/settings/security), under Developer API.

Use the client on a server or in a script. An API key spends your credits, so keep it out of browser code and public repositories.

## Install

The package is called `seadanse` on [npm](https://www.npmjs.com/package/seadanse) and `@seadanse/seadanse` on [JSR](https://jsr.io/@seadanse/seadanse). Both are built from the same source. Use the line for your package manager:

```sh
npm install seadanse
pnpm add seadanse                 # pnpm
yarn add seadanse                 # Yarn
bun add seadanse                  # Bun
deno add jsr:@seadanse/seadanse   # Deno
```

Then set your API key:

```sh
export SEADANSE_API_KEY="sd_live_..."
```

The examples below import from `'seadanse'`. If you installed from JSR, import from `'@seadanse/seadanse'` instead.

Deno asks for each permission the client needs. To allow them up front:

```sh
deno run --allow-net --allow-env=SEADANSE_API_KEY --allow-read --allow-write --allow-sys=uid,gid video.ts
```

`--allow-read` is for an `image` given as a path. `outputPath` needs `--allow-read`, `--allow-write` and `--allow-sys=uid,gid`, because the client checks that the folder is writable before it submits. Without file paths, `--allow-net` and `--allow-env=SEADANSE_API_KEY` are enough.

The package is an ES module. In a CommonJS file, load it with `const { Seadanse } = await import('seadanse')` inside an async function.

## Make a video from an image

```js
import { Seadanse } from 'seadanse';

const seadanse = new Seadanse(); // reads SEADANSE_API_KEY

const settings = {
  model: 'seedance-2.0-mini',
  durationSeconds: 4,
  resolution: '480p',
};

// A quote is free and reserves nothing.
const { credits } = await seadanse.quote(settings);

const result = await seadanse.generateVideo({
  ...settings,
  prompt: 'The woman turns to the camera and smiles, slow push-in',
  image: './photo.jpg',
  maxCredits: credits,
  requestId: 'order-1042-video-1',
  outputPath: './video.mp4',
});

console.log(result.runId, result.credits);
```

Leave out `image` for text to video. `result.video` holds the MP4 bytes, so `outputPath` is optional.

- `image` takes a file path, a `file:` URL, a `Uint8Array`, an `ArrayBuffer` or a `Blob`. It must be a JPEG, PNG or WebP of at most 10 MiB. Convert or resize other images first.
- `maxCredits` is your spending limit. If the video would cost more, the API rejects the request before it holds any credits.
- `requestId` identifies this one video. See [Retries](#retries-without-paying-twice).

## Run the steps yourself

`generateVideo()` keeps the process waiting until the video is done. In a queue or a web request, submit first and collect the video later:

```js
const { assetId } = await seadanse.uploadImage('./photo.jpg');

const { runId } = await seadanse.createGeneration(
  {
    model: 'seedance-2.0-mini',
    prompt: 'The woman turns to the camera and smiles',
    durationSeconds: 4,
    resolution: '480p',
    imageAssetId: assetId,
    maxCredits: 100,
  },
  { requestId: 'order-1042-video-1' }
);
// Store runId, then continue here or in another process.

const generation = await seadanse.waitForGeneration(runId);
const mp4 = await seadanse.downloadFile(runId, generation.files[0].id);
```

An uploaded image can start new videos for 24 hours. To be called when a video finishes instead of polling, pass `webhookUrl`; the [API guide](https://seadanse.com/developers/api-guide.md) explains how to verify the signature.

## Methods

| Method | Endpoint | Returns |
| --- | --- | --- |
| `getAccount()` | `GET /me` | Account ID and key scopes |
| `listModels()` | `GET /models` | Models with resolutions and duration bounds |
| `getCredits()` | `GET /credits` | Spendable credits and API eligibility |
| `quote(params)` | `POST /quotes` | Price in credits |
| `createUpload(params)` | `POST /uploads` | Upload address and token |
| `uploadImage(image)` | `POST /uploads`, then the upload | `assetId` |
| `createGeneration(params, { requestId })` | `POST /generations` | `runId` and held credits |
| `getGeneration(runId)` | `GET /generations/{runId}` | Status and files |
| `waitForGeneration(runId, options)` | `GET /generations/{runId}`, repeated | The finished generation |
| `getDownloadUrl(runId, fileId)` | `GET /generations/{runId}/files/{fileId}` | Temporary media address |
| `downloadFile(runId, fileId)` | Same, then the download | MP4 bytes |
| `generateVideo(params)` | All of the above | MP4 bytes, `runId`, credits |

Every method accepts a `signal` to abort it. For `generateVideo()` it is part of the parameters. Aborting stops the client, not a run that has been submitted.

## Waiting and timeouts

`waitForGeneration()` and `generateVideo()` check the run every 10 seconds for up to 30 minutes. Change this with `intervalMs` and `waitTimeoutMs`, and pass `onUpdate` to see each status.

When the time is up they throw `WAIT_TIMEOUT`. The run is not cancelled: Seadanse keeps processing it, and it still uses the credits held for it. Continue with the run ID from the error:

```js
import { SeadanseError } from 'seadanse';

try {
  await seadanse.generateVideo(params);
} catch (error) {
  if (error instanceof SeadanseError && error.code === 'WAIT_TIMEOUT') {
    await seadanse.waitForGeneration(error.runId);
  } else {
    throw error;
  }
}
```

## Retries without paying twice

The client retries lost connections, timeouts, rate limits and 5xx answers twice, and follows `Retry-After`. It sends the same `requestId` (the `Idempotency-Key` header) and the same body each time, so a submission that did arrive returns its original run.

Use one `requestId` per video, such as your own order or job number, and store it before you submit. Then a job that crashed can be repeated safely:

- Repeat the call with the same `requestId` and the same parameters when `error.submissionUncertain` is true, or when your process stopped before it got an answer.
- With an image, repeat with `imageAssetId` instead of `image`. A second upload gets a new asset ID, which the API treats as different parameters. `error.imageAssetId` holds the ID; if your own process may stop, call `uploadImage()` first and store the ID.
- After a clear rejection, such as `BUDGET_EXCEEDED` or `CONCURRENCY_LIMIT`, fix the cause and submit with a new `requestId`. The API repeats its stored answer for the old one.

If `requestId` is left out, the client creates a random one and returns it in the result and in errors.

## Errors

Every failure is a `SeadanseError` with `status` (HTTP status or `null`), `code` and `message`. Where known it also has `requestId`, `runId`, `imageAssetId`, `retryAfterSeconds` and `traceId`, the `X-Request-Id` to quote to support.

| Code | Status | What to do |
| --- | --- | --- |
| `UNAUTHORIZED` | 401 | Check the key; it may be expired or revoked |
| `FORBIDDEN` | 403 | Create a key with the missing scope |
| `PAYMENT_REQUIRED` | 402 | Make a purchase before using the generation API |
| `INSUFFICIENT_CREDITS` | 402 | Add credits |
| `CONTENT_BLOCKED` | 403 | Change the prompt or image |
| `BUDGET_EXCEEDED` | 409 | Request a new quote and raise `maxCredits` |
| `IDEMPOTENCY_CONFLICT` | 409 | This `requestId` belongs to other parameters; use a new one |
| `SUBMISSION_PENDING` | 409 | Repeat the same call after `retryAfterSeconds` |
| `VALIDATION_ERROR` | 422 | Fix the parameters named in the message |
| `CONCURRENCY_LIMIT` | 429 | Wait for a running video to finish |
| `RATE_LIMITED` | 429 | Send fewer requests per minute |
| `GENERATION_FAILED` | `null` | The held credits are released; submit again with a new `requestId` |

The client adds these codes: `INVALID_ARGUMENT`, `UNSUPPORTED_IMAGE_TYPE`, `IMAGE_TOO_LARGE`, `UPLOAD_FAILED`, `DOWNLOAD_FAILED`, `NO_OUTPUT_FILE`, `FILE_WRITE_FAILED`, `NETWORK_ERROR`, `REQUEST_TIMEOUT`, `WAIT_TIMEOUT`, `ABORTED`, `INVALID_RESPONSE` and `HTTP_ERROR`.

## Client options

```js
new Seadanse({
  apiKey: 'sd_live_...', // default: SEADANSE_API_KEY
  timeoutMs: 120_000, // one API request
  transferTimeoutMs: 600_000, // one image upload or video download
  maxRetries: 2,
});
```

`baseUrl`, `retryDelayMs` and `fetch` can be replaced as well, for example to test against a local mock server.

The API key is sent to the Seadanse API only. Image uploads use a one-time upload token, and videos are downloaded from a temporary address without the key.

## Support

Email [support@seadanse.com](mailto:support@seadanse.com) and include the `traceId` of the failed request. For a bug in this package, [open an issue](https://github.com/opensource-works/seadanse/issues). Never post your API key there.

## License

[MIT](./LICENSE)
