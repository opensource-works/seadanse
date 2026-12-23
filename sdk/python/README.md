# seadanse

[Seadanse](https://seadanse.com) is a web service that makes AI videos from text prompts and images. This package is the official Python client for its public API: it uploads a starting image, submits a video, waits for it and downloads the MP4.

- [API guide](https://seadanse.com/developers/api-guide.md)
- [OpenAPI description](https://seadanse.com/developers/openapi.json)
- [Pricing](https://seadanse.com/pricing)
- [Source code](https://github.com/opensource-works/seadanse/tree/main/sdk/python)

The API runs the Seedance 2.5 and Seedance 2.0 Mini video models. Seedance is made by ByteDance; Seadanse is an independent service that runs it.

## Requirements

- Python 3.9 or later. The package uses the standard library only.
- A Seadanse account that has made a purchase. The API requires one for generating and downloading, and each video uses credits. See [pricing](https://seadanse.com/pricing).
- An API key from [Settings → Security](https://seadanse.com/settings/security), under Developer API.

An API key spends your credits, so keep it out of public repositories and notebooks you share.

## Install

```sh
pip install seadanse
export SEADANSE_API_KEY="sd_live_..."
```

## Make a video from an image

```python
from seadanse import Seadanse

client = Seadanse()  # reads SEADANSE_API_KEY

settings = {
    "model": "seedance-2.0-mini",
    "duration_seconds": 4,
    "resolution": "480p",
}

# A quote is free and reserves nothing.
quote = client.quote(**settings)

result = client.generate_video(
    **settings,
    prompt="The woman turns to the camera and smiles, slow push-in",
    image="photo.jpg",
    max_credits=quote.credits,
    request_id="order-1042-video-1",
    output_path="video.mp4",
)

print(result.run_id, result.credits)
```

Leave out `image` for text to video. `result.video` holds the MP4 bytes, so `output_path` is optional.

- `image` takes a file path or the image bytes. It must be a JPEG, PNG or WebP of at most 10 MiB. Convert or resize other images first.
- `max_credits` is your spending limit. If the video would cost more, the API rejects the request before it holds any credits.
- `request_id` identifies this one video. See [Retries](#retries-without-paying-twice).

## Run the steps yourself

`generate_video()` blocks until the video is done. In a queue or a web request, submit first and collect the video later:

```python
image = client.upload_image("photo.jpg")

submission = client.create_generation(
    model="seedance-2.0-mini",
    prompt="The woman turns to the camera and smiles",
    duration_seconds=4,
    resolution="480p",
    image_asset_id=image.asset_id,
    max_credits=100,
    request_id="order-1042-video-1",
)
# Store submission.run_id, then continue here or in another process.

generation = client.wait_for_generation(submission.run_id)
mp4 = client.download_file(submission.run_id, generation.files[0].id)
```

An uploaded image can start new videos for 24 hours. To be called when a video finishes instead of polling, pass `webhook_url`; the [API guide](https://seadanse.com/developers/api-guide.md) explains how to verify the signature.

## Methods

| Method | Endpoint | Returns |
| --- | --- | --- |
| `get_account()` | `GET /me` | Account ID and key scopes |
| `list_models()` | `GET /models` | Models with resolutions and duration bounds |
| `get_credits()` | `GET /credits` | Spendable credits and API eligibility |
| `quote(...)` | `POST /quotes` | Price in credits |
| `create_upload(...)` | `POST /uploads` | Upload address and token |
| `upload_image(image)` | `POST /uploads`, then the upload | `asset_id` |
| `create_generation(...)` | `POST /generations` | `run_id` and held credits |
| `get_generation(run_id)` | `GET /generations/{runId}` | Status and files |
| `wait_for_generation(run_id)` | `GET /generations/{runId}`, repeated | The finished generation |
| `get_download_url(run_id, file_id)` | `GET /generations/{runId}/files/{fileId}` | Temporary media address |
| `download_file(run_id, file_id)` | Same, then the download | MP4 bytes |
| `generate_video(...)` | All of the above | MP4 bytes, `run_id`, credits |

Results are dataclasses, and the package ships type hints. Calls are synchronous; in `asyncio` code, run them with `asyncio.to_thread()`.

## Waiting and timeouts

`wait_for_generation()` and `generate_video()` check the run every 10 seconds for up to 30 minutes. Change this with `interval` and `wait_timeout` (both in seconds), and pass `on_update` to see each status.

When the time is up they raise `WAIT_TIMEOUT`. The run is not cancelled: Seadanse keeps processing it, and it still uses the credits held for it. Continue with the run ID from the error:

```python
from seadanse import SeadanseError

try:
    client.generate_video(**params)
except SeadanseError as error:
    if error.code != "WAIT_TIMEOUT":
        raise
    client.wait_for_generation(error.run_id)
```

## Retries without paying twice

The client retries lost connections, timeouts, rate limits and 5xx answers twice, and follows `Retry-After`. It sends the same `request_id` (the `Idempotency-Key` header) and the same body each time, so a submission that did arrive returns its original run.

Use one `request_id` per video, such as your own order or job number, and store it before you submit. Then a job that crashed can be repeated safely:

- Repeat the call with the same `request_id` and the same parameters when `error.submission_uncertain` is true, or when your process stopped before it got an answer.
- With an image, repeat with `image_asset_id` instead of `image`. A second upload gets a new asset ID, which the API treats as different parameters. `error.image_asset_id` holds the ID; if your own process may stop, call `upload_image()` first and store the ID.
- After a clear rejection, such as `BUDGET_EXCEEDED` or `CONCURRENCY_LIMIT`, fix the cause and submit with a new `request_id`. The API repeats its stored answer for the old one.

If `request_id` is left out, the client creates a random one and returns it in the result and in errors.

## Errors

Every failure is a `SeadanseError` with `status` (HTTP status or `None`), `code` and `message`. Where known it also has `request_id`, `run_id`, `image_asset_id`, `retry_after` and `trace_id`, the `X-Request-Id` to quote to support.

| Code | Status | What to do |
| --- | --- | --- |
| `UNAUTHORIZED` | 401 | Check the key; it may be expired or revoked |
| `FORBIDDEN` | 403 | Create a key with the missing scope |
| `PAYMENT_REQUIRED` | 402 | Make a purchase before using the generation API |
| `INSUFFICIENT_CREDITS` | 402 | Add credits |
| `CONTENT_BLOCKED` | 403 | Change the prompt or image |
| `BUDGET_EXCEEDED` | 409 | Request a new quote and raise `max_credits` |
| `IDEMPOTENCY_CONFLICT` | 409 | This `request_id` belongs to other parameters; use a new one |
| `SUBMISSION_PENDING` | 409 | Repeat the same call after `retry_after` seconds |
| `VALIDATION_ERROR` | 422 | Fix the parameters named in the message |
| `CONCURRENCY_LIMIT` | 429 | Wait for a running video to finish |
| `RATE_LIMITED` | 429 | Send fewer requests per minute |
| `GENERATION_FAILED` | `None` | The held credits are released; submit again with a new `request_id` |

The client adds these codes: `INVALID_ARGUMENT`, `UNSUPPORTED_IMAGE_TYPE`, `IMAGE_TOO_LARGE`, `UPLOAD_FAILED`, `DOWNLOAD_FAILED`, `NO_OUTPUT_FILE`, `FILE_WRITE_FAILED`, `NETWORK_ERROR`, `REQUEST_TIMEOUT`, `WAIT_TIMEOUT`, `INVALID_RESPONSE` and `HTTP_ERROR`.

## Client options

```python
Seadanse(
    "sd_live_...",         # default: SEADANSE_API_KEY
    timeout=120,           # seconds without network activity, API requests
    transfer_timeout=120,  # the same for image uploads and video downloads
    max_retries=2,
)
```

`base_url` and `retry_delay` can be changed as well, for example to test against a local mock server.

The API key is sent to the Seadanse API only. Image uploads use a one-time upload token, and videos are downloaded from a temporary address without the key.

## Support

Email [support@seadanse.com](mailto:support@seadanse.com) and include the `trace_id` of the failed request. For a bug in this package, [open an issue](https://github.com/opensource-works/seadanse/issues). Never post your API key there.

## License

MIT
