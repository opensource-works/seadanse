/**
 * Model IDs accepted by the API. `listModels()` returns the live list with the
 * bounds of each one; a newer ID can be passed as a plain string.
 */
export type ModelId = 'seedance-2.5' | 'seedance-2.0-mini' | (string & {});
export type Resolution = '480p' | '720p' | '1080p';
export type AspectRatio = '16:9' | '9:16' | '1:1' | '4:3' | '3:4' | '21:9';
export type ImageContentType = 'image/jpeg' | 'image/png' | 'image/webp';
export type GenerationStatus = 'queued' | 'processing' | 'succeeded' | 'failed';

/** A file path, a `file:` URL, or the image bytes themselves. */
export type ImageInput = string | URL | Uint8Array | ArrayBuffer | Blob;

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

export interface RequestOptions {
  signal?: AbortSignal;
}

export interface Account {
  id: string;
  /** Scopes granted to this API key. */
  scopes: string[];
}

export interface Model {
  id: string;
  operations: ('text-to-video' | 'image-to-video')[];
  resolutions: string[];
  durationSeconds: { min: number; max: number };
}

export interface Credits {
  /** Credits the account can spend now. */
  credits: number;
  /** Whether the account is eligible to generate and download through the API. */
  canDownload: boolean;
}

export interface QuoteParams {
  model: ModelId;
  /** Whole seconds. The API default is 5. */
  durationSeconds?: number;
  /** The API default is `720p`. */
  resolution?: Resolution;
  /** The API default is `16:9`. */
  aspectRatio?: AspectRatio;
}

export interface Quote {
  credits: number;
  currency: 'credits';
}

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

export interface UploadParams {
  contentType: ImageContentType;
  /** Exact size of the image in bytes, at most 10 MiB. */
  contentLength: number;
}

export interface UploadTicket {
  assetId: string;
  uploadUrl: string;
  /** Authorizes this one upload. Sent as `X-Upload-Token`. */
  token: string;
  expiresAt: string;
}

export interface UploadedImage {
  assetId: string;
  contentType: ImageContentType;
  contentLength: number;
}

export interface CreateGenerationOptions extends RequestOptions {
  /**
   * Identifies this one video. Sent as the `Idempotency-Key` header, so
   * repeating a call with the same `requestId` and parameters returns the
   * original run instead of starting and charging a second one. 8 to 128
   * letters, digits, `.`, `_`, `:` or `-`. A random UUID is used if omitted.
   */
  requestId?: string;
}

export interface GenerationSubmission {
  runId: string;
  status: 'queued';
  /** Credits held for this run. */
  credits: number;
  statusUrl: string;
  requestId: string;
  /** True when the API returned the stored result of an earlier request. */
  replayed: boolean;
}

export interface GenerationFile {
  id: string;
  /** API path that needs the API key. Use `downloadFile()` to fetch it. */
  downloadUrl: string;
}

export interface Generation {
  runId: string;
  status: GenerationStatus;
  files: GenerationFile[];
  error?: { code: string; message: string };
}

export interface WaitOptions extends RequestOptions {
  /** Pause between status checks. Default 10000. */
  intervalMs?: number;
  /** Total time to wait. Default 1800000 (30 minutes). */
  waitTimeoutMs?: number;
  /** Called after every status check. */
  onUpdate?: (generation: Generation) => void;
}

export interface GenerateVideoParams
  extends GenerationParams,
    CreateGenerationOptions,
    WaitOptions {
  /** Uploads this image first. Use either `image` or `imageAssetId`. */
  image?: ImageInput;
  /** Also writes the MP4 to this path. The folder must already exist. */
  outputPath?: string;
}

export interface GeneratedVideo {
  runId: string;
  requestId: string;
  /** Credits held at submission. */
  credits: number;
  fileId: string;
  /** MP4 bytes. */
  video: Uint8Array;
  /** Set when an image was used. */
  imageAssetId?: string;
}
