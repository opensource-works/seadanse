/**
 * Model IDs accepted by the API. `listModels()` returns the live list with the
 * bounds of each one; a newer ID can be passed as a plain string.
 */
export type ModelId = 'seedance-2.5' | 'seedance-2.0-mini' | (string & {});
/** Output resolution. `listModels()` returns what each model supports. */
export type Resolution = '480p' | '720p' | '1080p';
/** Shape of the video, as width to height. */
export type AspectRatio = '16:9' | '9:16' | '1:1' | '4:3' | '3:4' | '21:9';
/** Image types the API accepts as a starting image. */
export type ImageContentType = 'image/jpeg' | 'image/png' | 'image/webp';
/** Where a run is. `succeeded` and `failed` are final. */
export type GenerationStatus = 'queued' | 'processing' | 'succeeded' | 'failed';

/** A file path, a `file:` URL, or the image bytes themselves. */
export type ImageInput = string | URL | Uint8Array | ArrayBuffer | Blob;

/** Options of the `Seadanse` constructor. All of them are optional. */
export interface SeadanseOptions {
  /** Defaults to the `SEADANSE_API_KEY` environment variable. */
  apiKey?: string;
  /** Defaults to `https://seadanse.com/api/v1`. */
  baseUrl?: string;
  /** Limit for one API request, in milliseconds. Default 120000. */
  timeoutMs?: number;
  /** Limit for one image upload or video download. Default 600000. */
  transferTimeoutMs?: number;
  /** Extra attempts after a retryable failure. Default 2. */
  maxRetries?: number;
  /**
   * First backoff step in milliseconds when the response has no `Retry-After`.
   * It doubles on each attempt. Default 1000.
   */
  retryDelayMs?: number;
  /** Replaces the built-in `fetch`, for example to route through a proxy. */
  fetch?: typeof globalThis.fetch;
}

/** Options every method accepts. */
export interface RequestOptions {
  /** Stops the client. A run that has been submitted is not cancelled. */
  signal?: AbortSignal;
}

/** The account behind the API key, from `getAccount()`. */
export interface Account {
  /** Account ID. */
  id: string;
  /** Scopes granted to this API key. */
  scopes: string[];
}

/** One available model, from `listModels()`. */
export interface Model {
  /** Model ID to pass as `model`. */
  id: string;
  /** Whether the model starts from text only, from an image, or both. */
  operations: ('text-to-video' | 'image-to-video')[];
  /** Resolutions this model can render. */
  resolutions: string[];
  /** Shortest and longest video in seconds. */
  durationSeconds: { min: number; max: number };
}

/** The balance of the account, from `getCredits()`. */
export interface Credits {
  /** Credits the account can spend now. */
  credits: number;
  /** Whether the account is eligible to generate and download through the API. */
  canDownload: boolean;
}

/** The settings that decide the price of a video. */
export interface QuoteParams {
  /** Model to use. */
  model: ModelId;
  /** Whole seconds. The API default is 5. */
  durationSeconds?: number;
  /** The API default is `720p`. */
  resolution?: Resolution;
  /** The API default is `16:9`. */
  aspectRatio?: AspectRatio;
}

/** The price of a video, from `quote()`. */
export interface Quote {
  /** Price in credits. Can be passed as `maxCredits`. */
  credits: number;
  /** Always `credits`. */
  currency: 'credits';
}

/** What to generate, for `createGeneration()`. */
export interface GenerationParams extends QuoteParams {
  /** 1 to 4000 characters. */
  prompt: string;
  /** Uses an uploaded image as the starting image. See `uploadImage()`. */
  imageAssetId?: string;
  /** Rejects the request before any credits are held if it would cost more. */
  maxCredits?: number;
  /** Public HTTPS address that receives the completion event. */
  webhookUrl?: string;
}

/** The image an upload is reserved for, for `createUpload()`. */
export interface UploadParams {
  /** Type of the image. */
  contentType: ImageContentType;
  /** Exact size of the image in bytes, at most 10 MiB. */
  contentLength: number;
}

/** A reserved upload, from `createUpload()`. */
export interface UploadTicket {
  /** Pass it as `imageAssetId` once the image has been uploaded. */
  assetId: string;
  /** Address that takes the image bytes. Never send the API key to it. */
  uploadUrl: string;
  /** Authorizes this one upload. Sent as `X-Upload-Token`. */
  token: string;
  /** When the token stops working. */
  expiresAt: string;
}

/** An uploaded image, from `uploadImage()`. */
export interface UploadedImage {
  /** Pass it as `imageAssetId`. */
  assetId: string;
  /** Type read from the image bytes. */
  contentType: ImageContentType;
  /** Size of the image in bytes. */
  contentLength: number;
}

/** Options of `createGeneration()`. */
export interface CreateGenerationOptions extends RequestOptions {
  /**
   * Identifies this one video. Sent as the `Idempotency-Key` header, so
   * repeating a call with the same `requestId` and parameters returns the
   * original run instead of starting and charging a second one. 8 to 128
   * letters, digits, `.`, `_`, `:` or `-`. A random UUID is used if omitted.
   */
  requestId?: string;
}

/** An accepted submission, from `createGeneration()`. */
export interface GenerationSubmission {
  /** ID of the run. Store it to collect the video later. */
  runId: string;
  /** A submission always starts in the queue. */
  status: 'queued';
  /** Credits held for this run. */
  credits: number;
  /** API path of the run status. `getGeneration()` reads it for you. */
  statusUrl: string;
  /** Idempotency key this run was submitted with. */
  requestId: string;
  /** True when the API returned the stored result of an earlier request. */
  replayed: boolean;
}

/** One finished file of a run. */
export interface GenerationFile {
  /** File ID to pass to `downloadFile()`. */
  id: string;
  /** API path that needs the API key. Use `downloadFile()` to fetch it. */
  downloadUrl: string;
}

/** The state of a run, from `getGeneration()` and `waitForGeneration()`. */
export interface Generation {
  /** ID of the run. */
  runId: string;
  /** Where the run is now. */
  status: GenerationStatus;
  /** Finished files. */
  files: GenerationFile[];
  /** Why the run failed. */
  error?: { code: string; message: string };
}

/** Options of `waitForGeneration()`. */
export interface WaitOptions extends RequestOptions {
  /** Pause between status checks. Default 10000. */
  intervalMs?: number;
  /** Total time to wait. Default 1800000 (30 minutes). */
  waitTimeoutMs?: number;
  /** Called after every status check. */
  onUpdate?: (generation: Generation) => void;
}

/** Everything `generateVideo()` accepts. */
export interface GenerateVideoParams
  extends GenerationParams,
    CreateGenerationOptions,
    WaitOptions {
  /** Uploads this image first. Use either `image` or `imageAssetId`. */
  image?: ImageInput;
  /** Also writes the MP4 to this path. The folder must already exist. */
  outputPath?: string;
}

/** The finished video, from `generateVideo()`. */
export interface GeneratedVideo {
  /** ID of the run. */
  runId: string;
  /** Idempotency key the run was submitted with. */
  requestId: string;
  /** Credits held at submission. */
  credits: number;
  /** ID of the downloaded file. */
  fileId: string;
  /** MP4 bytes. */
  video: Uint8Array;
  /** Set when an image was used. */
  imageAssetId?: string;
}
