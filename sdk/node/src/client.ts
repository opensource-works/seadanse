import { randomUUID } from 'node:crypto';
import { constants, access, readFile, stat, writeFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { SeadanseError, invalidArgument, isRetryable } from './errors.ts';
import type {
  Account,
  CreateGenerationOptions,
  Credits,
  GenerateVideoParams,
  GeneratedVideo,
  Generation,
  GenerationParams,
  GenerationSubmission,
  ImageContentType,
  ImageInput,
  Model,
  Quote,
  QuoteParams,
  RequestOptions,
  SeadanseOptions,
  UploadParams,
  UploadTicket,
  UploadedImage,
  WaitOptions,
} from './types.ts';
import { VERSION } from './version.ts';

const DEFAULT_BASE_URL = 'https://seadanse.com/api/v1';
const MAX_IMAGE_BYTES = 10 * 1024 * 1024;
const MAX_RETRY_DELAY_MS = 120_000;
const IMAGE_TYPES: readonly string[] = [
  'image/jpeg',
  'image/png',
  'image/webp',
];
const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const REQUEST_ID = /^[a-zA-Z0-9._:-]{8,128}$/;

interface Exchange {
  response: Response;
  body: Uint8Array;
}

/**
 * Client for the Seadanse API. Use it on a server or in a script: an API key
 * spends your credits, so keep it out of browser code.
 *
 * @example Submit now, collect the video later
 * ```ts
 * import { Seadanse } from '@seadanse/seadanse';
 *
 * const seadanse = new Seadanse(); // reads SEADANSE_API_KEY
 * const { runId } = await seadanse.createGeneration(
 *   {
 *     model: 'seedance-2.0-mini',
 *     prompt: 'The woman turns to the camera and smiles',
 *     durationSeconds: 4,
 *     resolution: '480p',
 *     maxCredits: 100,
 *   },
 *   { requestId: 'order-1042-video-1' }
 * );
 *
 * const { files } = await seadanse.waitForGeneration(runId);
 * const mp4 = await seadanse.downloadFile(runId, files[0].id);
 * ```
 */
export class Seadanse {
  // Private fields stay out of console.log() and JSON.stringify().
  readonly #apiKey: string;
  readonly #baseUrl: string;
  readonly #allowHttp: boolean;
  readonly #timeoutMs: number;
  readonly #transferTimeoutMs: number;
  readonly #maxRetries: number;
  readonly #retryDelayMs: number;
  readonly #fetch: typeof globalThis.fetch;

  /**
   * Checks the options and sends nothing. Throws `INVALID_ARGUMENT` if there is
   * no API key.
   */
  constructor(options: SeadanseOptions = {}) {
    const apiKey = options.apiKey ?? process.env.SEADANSE_API_KEY;
    if (!apiKey)
      throw invalidArgument(
        'Missing API key. Pass apiKey or set SEADANSE_API_KEY. Create a key at https://seadanse.com/settings/security'
      );
    if (!/^[\x21-\x7e]+$/.test(apiKey))
      throw invalidArgument(
        'The API key contains spaces or line breaks. Pass the key alone, without "Bearer".'
      );
    const base = parseUrl(options.baseUrl ?? DEFAULT_BASE_URL);
    const loopback =
      base !== null &&
      ['localhost', '127.0.0.1', '[::1]'].includes(base.hostname);
    if (!base || !(base.protocol === 'https:' || isLocalHttp(base, loopback)))
      throw invalidArgument('baseUrl must be an https:// address.');
    this.#apiKey = apiKey;
    this.#baseUrl = base.href.replace(/\/+$/, '');
    this.#allowHttp = isLocalHttp(base, loopback);
    this.#timeoutMs = positive('timeoutMs', options.timeoutMs ?? 120_000);
    this.#transferTimeoutMs = positive(
      'transferTimeoutMs',
      options.transferTimeoutMs ?? 600_000
    );
    this.#maxRetries = options.maxRetries ?? 2;
    if (!Number.isInteger(this.#maxRetries) || this.#maxRetries < 0)
      throw invalidArgument('maxRetries must be 0 or a positive integer.');
    this.#retryDelayMs = positive('retryDelayMs', options.retryDelayMs ?? 1000);
    this.#fetch = options.fetch ?? globalThis.fetch;
  }

  /** `GET /me`: the account and the scopes of this key. */
  getAccount(options: RequestOptions = {}): Promise<Account> {
    return this.#json<Account>('GET', '/me', options);
  }

  /** `GET /models`: available models with their resolutions and durations. */
  async listModels(options: RequestOptions = {}): Promise<Model[]> {
    const data = await this.#json<{ models: Model[] }>(
      'GET',
      '/models',
      options
    );
    return data.models;
  }

  /** `GET /credits`: spendable credits and API eligibility. */
  getCredits(options: RequestOptions = {}): Promise<Credits> {
    return this.#json<Credits>('GET', '/credits', options);
  }

  /** `POST /quotes`: the credit price of a generation. Spends nothing. */
  quote(params: QuoteParams, options: RequestOptions = {}): Promise<Quote> {
    return this.#json<Quote>('POST', '/quotes', {
      ...options,
      body: quoteBody(params),
    });
  }

  /**
   * `POST /uploads`: reserves an upload. Most callers want `uploadImage()`,
   * which also sends the bytes.
   */
  async createUpload(
    params: UploadParams,
    options: RequestOptions = {}
  ): Promise<UploadTicket> {
    const { contentType, contentLength } = params;
    if (!IMAGE_TYPES.includes(contentType)) throw unsupportedImage();
    checkImageSize(contentLength);
    return this.#json<UploadTicket>('POST', '/uploads', {
      ...options,
      body: { contentType, contentLength },
    });
  }

  /**
   * Uploads a JPEG, PNG or WebP image of at most 10 MiB. The type is read from
   * the image bytes, not from the file name.
   */
  async uploadImage(
    image: ImageInput,
    options: RequestOptions = {}
  ): Promise<UploadedImage> {
    const bytes = await readImage(image);
    checkImageSize(bytes.byteLength);
    const contentType = detectImageType(bytes);
    const contentLength = bytes.byteLength;
    const ticket = await this.createUpload(
      { contentType, contentLength },
      options
    );
    const url = this.#externalUrl(ticket.uploadUrl);
    await this.#retry(options.signal, async () => {
      // The upload token is the only credential this address may see.
      const exchange = await this.#send(
        url,
        {
          method: 'POST',
          headers: {
            'Content-Type': contentType,
            'X-Upload-Token': ticket.token,
          },
          body: bytes as Uint8Array<ArrayBuffer>,
        },
        this.#transferTimeoutMs,
        options.signal
      );
      if (!exchange.response.ok) throw uploadError(exchange);
    });
    return { assetId: ticket.assetId, contentType, contentLength };
  }

  /**
   * `POST /generations`: starts a video and holds its credits. Lost answers
   * are retried with the same idempotency key and the same body.
   */
  async createGeneration(
    params: GenerationParams,
    options: CreateGenerationOptions = {}
  ): Promise<GenerationSubmission> {
    const requestId = options.requestId ?? randomUUID();
    checkRequestId(requestId);
    if (options.signal?.aborted) throw aborted(options.signal);
    // Serialized once, so every attempt sends identical bytes.
    const body = JSON.stringify({
      ...quoteBody(params),
      prompt: params.prompt,
      imageAssetId: params.imageAssetId,
      maxCredits: params.maxCredits,
      webhookUrl: params.webhookUrl,
    });
    let uncertain = false;
    try {
      return await this.#retry(options.signal, async () => {
        try {
          const exchange = await this.#api('POST', '/generations', {
            body,
            signal: options.signal,
            headers: { 'Idempotency-Key': requestId },
          });
          const data =
            readData<Omit<GenerationSubmission, 'requestId'>>(exchange);
          if (typeof data.runId !== 'string')
            throw invalidResponse(exchange.response);
          return {
            runId: data.runId,
            status: data.status,
            credits: data.credits,
            statusUrl: data.statusUrl,
            requestId,
            replayed: isReplayed(exchange.response),
          };
        } catch (error) {
          if (leavesSubmissionUncertain(error)) uncertain = true;
          // A stored answer settles what happened to earlier attempts.
          if (error instanceof SeadanseError && error.replayed)
            uncertain = false;
          throw error;
        }
      });
    } catch (error) {
      if (!(error instanceof SeadanseError)) throw error;
      if (!uncertain) throw withContext(error, { requestId });
      const image = params.imageAssetId
        ? `, imageAssetId "${params.imageAssetId}"`
        : '';
      throw new SeadanseError(
        `${error.message} The generation may have been accepted. Repeat the call with requestId "${requestId}"${image} and otherwise the same parameters to get its run without starting a second one.`,
        {
          status: error.status,
          code: error.code,
          traceId: error.traceId,
          retryAfterSeconds: error.retryAfterSeconds,
          requestId,
          submissionUncertain: true,
          cause: error.cause ?? error,
        }
      );
    }
  }

  /** `GET /generations/{runId}`: current status and finished files. */
  getGeneration(
    runId: string,
    options: RequestOptions = {}
  ): Promise<Generation> {
    checkUuid('runId', runId);
    return this.#json<Generation>('GET', `/generations/${runId}`, options);
  }

  /**
   * Checks a run until it succeeds. Throws `GENERATION_FAILED` if it fails and
   * `WAIT_TIMEOUT` if it is still running at the deadline; the run itself is
   * not cancelled by a timeout.
   */
  async waitForGeneration(
    runId: string,
    options: WaitOptions = {}
  ): Promise<Generation> {
    checkUuid('runId', runId);
    const intervalMs = positive('intervalMs', options.intervalMs ?? 10_000);
    const waitTimeoutMs = positive(
      'waitTimeoutMs',
      options.waitTimeoutMs ?? 1_800_000
    );
    const deadline = Date.now() + waitTimeoutMs;
    let lastError: SeadanseError | undefined;
    while (true) {
      let pause = intervalMs;
      let generation: Generation | undefined;
      try {
        const remaining = Math.max(1, deadline - Date.now());
        generation = readData<Generation>(
          await this.#api('GET', `/generations/${runId}`, {
            signal: options.signal,
            timeoutMs: Math.min(this.#timeoutMs, remaining),
          })
        );
        lastError = undefined;
      } catch (error) {
        // A failed status check says nothing about the run; keep checking.
        if (!isRetryable(error)) throw withContext(error, { runId });
        lastError = error;
        pause = Math.max(pause, (error.retryAfterSeconds ?? 0) * 1000);
      }
      if (generation) {
        options.onUpdate?.(generation);
        if (generation.status === 'succeeded') return generation;
        if (generation.status === 'failed')
          throw new SeadanseError(
            generation.error?.message ?? 'Generation failed.',
            { code: generation.error?.code ?? 'GENERATION_FAILED', runId }
          );
      }
      const remaining = deadline - Date.now();
      if (remaining <= 0)
        throw new SeadanseError(
          `Stopped waiting for run ${runId} after ${waitTimeoutMs} ms. The run was not cancelled and is still processed by Seadanse. Call waitForGeneration("${runId}") to continue; do not submit it again.`,
          { code: 'WAIT_TIMEOUT', runId, cause: lastError }
        );
      await sleep(Math.min(pause, remaining), options.signal);
    }
  }

  /**
   * `GET /generations/{runId}/files/{fileId}`: a private media address that
   * works for about two minutes without the API key. Do not store it.
   */
  async getDownloadUrl(
    runId: string,
    fileId: string,
    options: RequestOptions = {}
  ): Promise<string> {
    checkUuid('runId', runId);
    checkUuid('fileId', fileId);
    const exchange = await this.#retry(options.signal, () =>
      this.#api('GET', `/generations/${runId}/files/${fileId}`, {
        signal: options.signal,
      })
    );
    const location = exchange.response.headers.get('location');
    if (exchange.response.status !== 307 || !location)
      throw invalidResponse(exchange.response);
    return this.#externalUrl(location);
  }

  /** Downloads one finished MP4. Each attempt asks for a fresh address. */
  downloadFile(
    runId: string,
    fileId: string,
    options: RequestOptions = {}
  ): Promise<Uint8Array> {
    return this.#retry(
      options.signal,
      async () => {
        const url = await this.getDownloadUrl(runId, fileId, options);
        // The address carries its own signature. The API key stays here.
        const exchange = await this.#send(
          url,
          { method: 'GET' },
          this.#transferTimeoutMs,
          options.signal
        ).catch((cause) => {
          if (!isRetryable(cause)) throw cause;
          throw new SeadanseError(`Video download failed: ${cause.message}`, {
            code: 'DOWNLOAD_FAILED',
            runId,
            cause,
          });
        });
        if (exchange.response.status !== 200 || !exchange.body.byteLength)
          throw new SeadanseError(
            `Video download failed (HTTP ${exchange.response.status}).`,
            { status: exchange.response.status, code: 'DOWNLOAD_FAILED', runId }
          );
        return exchange.body;
      },
      (error) =>
        error instanceof SeadanseError && error.code === 'DOWNLOAD_FAILED'
    );
  }

  /**
   * Uploads the optional image, starts the generation, waits for it and
   * downloads the MP4. Errors carry `requestId`, `runId` and `imageAssetId` as
   * far as they are known, so an interrupted job can be continued.
   */
  async generateVideo(params: GenerateVideoParams): Promise<GeneratedVideo> {
    const { signal, outputPath, onUpdate } = params;
    const requestId = params.requestId ?? randomUUID();
    let imageAssetId = params.imageAssetId;
    let runId: string | undefined;
    try {
      // Everything that can be checked locally is checked before spending.
      checkRequestId(requestId);
      positive('intervalMs', params.intervalMs ?? 10_000);
      positive('waitTimeoutMs', params.waitTimeoutMs ?? 1_800_000);
      if (params.image !== undefined && imageAssetId !== undefined)
        throw invalidArgument('Pass either image or imageAssetId, not both.');
      if (outputPath !== undefined) await checkOutputPath(outputPath);
      if (params.image !== undefined)
        imageAssetId = (await this.uploadImage(params.image, { signal }))
          .assetId;

      const submission = await this.createGeneration(
        { ...params, imageAssetId },
        { requestId, signal }
      );
      runId = submission.runId;
      onUpdate?.({ runId, status: submission.status, files: [] });
      const generation = await this.waitForGeneration(runId, {
        intervalMs: params.intervalMs,
        waitTimeoutMs: params.waitTimeoutMs,
        signal,
        onUpdate,
      });
      const file = generation.files[0];
      if (!file)
        throw new SeadanseError(`Run ${runId} succeeded without a file.`, {
          code: 'NO_OUTPUT_FILE',
        });
      const video = await this.downloadFile(runId, file.id, { signal });
      if (outputPath !== undefined) {
        try {
          await writeFile(outputPath, video);
        } catch (cause) {
          throw new SeadanseError(
            `The video is ready but could not be written to ${outputPath}. Use downloadFile("${runId}", "${file.id}") to fetch it again.`,
            { code: 'FILE_WRITE_FAILED', cause }
          );
        }
      }
      return {
        runId,
        requestId,
        credits: submission.credits,
        fileId: file.id,
        video,
        imageAssetId,
      };
    } catch (error) {
      throw withContext(error, { requestId, runId, imageAssetId });
    }
  }

  async #json<T>(
    method: string,
    path: string,
    options: RequestOptions & { body?: unknown }
  ): Promise<T> {
    const body =
      options.body === undefined ? undefined : JSON.stringify(options.body);
    return this.#retry(options.signal, async () =>
      readData<T>(
        await this.#api(method, path, { body, signal: options.signal })
      )
    );
  }

  /** One authenticated request to the API itself. Throws on 4xx and 5xx. */
  async #api(
    method: string,
    path: string,
    options: {
      body?: string;
      signal?: AbortSignal;
      timeoutMs?: number;
      headers?: Record<string, string>;
    }
  ): Promise<Exchange> {
    const exchange = await this.#send(
      `${this.#baseUrl}${path}`,
      {
        method,
        body: options.body,
        headers: {
          ...options.headers,
          Accept: 'application/json',
          Authorization: `Bearer ${this.#apiKey}`,
          ...(options.body === undefined
            ? {}
            : { 'Content-Type': 'application/json' }),
        },
      },
      options.timeoutMs ?? this.#timeoutMs,
      options.signal
    );
    if (exchange.response.status >= 400) throw apiError(exchange);
    return exchange;
  }

  /** One HTTP exchange, body included, under one time limit. */
  async #send(
    url: string,
    init: RequestInit & { headers?: Record<string, string> },
    timeoutMs: number,
    signal?: AbortSignal
  ): Promise<Exchange> {
    if (signal?.aborted) throw aborted(signal);
    const controller = new AbortController();
    const onAbort = () => controller.abort();
    signal?.addEventListener('abort', onAbort, { once: true });
    let timedOut = false;
    const timer = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, timeoutMs);
    try {
      const response = await this.#fetch(url, {
        ...init,
        headers: { 'User-Agent': `seadanse-node/${VERSION}`, ...init.headers },
        // Never let fetch carry a credential on to another address.
        redirect: 'manual',
        signal: controller.signal,
      });
      return { response, body: new Uint8Array(await response.arrayBuffer()) };
    } catch (cause) {
      if (signal?.aborted) throw aborted(signal);
      if (timedOut)
        throw new SeadanseError(`No complete answer within ${timeoutMs} ms.`, {
          code: 'REQUEST_TIMEOUT',
        });
      throw new SeadanseError('The connection failed.', {
        code: 'NETWORK_ERROR',
        cause,
      });
    } finally {
      clearTimeout(timer);
      signal?.removeEventListener('abort', onAbort);
    }
  }

  async #retry<T>(
    signal: AbortSignal | undefined,
    attempt: () => Promise<T>,
    shouldRetry: (error: unknown) => boolean = isRetryable
  ): Promise<T> {
    for (let retries = 0; ; retries += 1) {
      try {
        return await attempt();
      } catch (error) {
        if (retries >= this.#maxRetries || !shouldRetry(error)) throw error;
        const seconds = (error as SeadanseError).retryAfterSeconds;
        const delay =
          seconds === undefined
            ? this.#retryDelayMs * 2 ** retries
            : seconds * 1000;
        await sleep(Math.min(delay, MAX_RETRY_DELAY_MS), signal);
      }
    }
  }

  /** Checks an upload or media address handed out by the API. */
  #externalUrl(value: string): string {
    const url = parseUrl(value);
    if (
      !url ||
      url.username ||
      url.password ||
      !(url.protocol === 'https:' || isLocalHttp(url, this.#allowHttp))
    )
      throw new SeadanseError('The API returned an invalid address.', {
        code: 'INVALID_RESPONSE',
      });
    return url.href;
  }
}

function parseUrl(value: string): URL | null {
  try {
    return new URL(value);
  } catch {
    return null;
  }
}

/** Plain http is only for a mock server on this machine. */
function isLocalHttp(url: URL, allowed: boolean): boolean {
  return allowed && url.protocol === 'http:';
}

function positive(name: string, value: number): number {
  if (!Number.isFinite(value) || value <= 0)
    throw invalidArgument(`${name} must be greater than 0.`);
  return value;
}

function checkUuid(name: string, value: string): void {
  if (typeof value !== 'string' || !UUID.test(value))
    throw invalidArgument(`${name} must be a UUID returned by the API.`);
}

function checkRequestId(value: string): void {
  if (typeof value !== 'string' || !REQUEST_ID.test(value))
    throw invalidArgument(
      'requestId must be 8 to 128 letters, digits, ".", "_", ":" or "-".'
    );
}

function quoteBody(params: QuoteParams) {
  return {
    model: params.model,
    durationSeconds: params.durationSeconds,
    resolution: params.resolution,
    aspectRatio: params.aspectRatio,
  };
}

function unsupportedImage(): SeadanseError {
  return new SeadanseError('The image must be a JPEG, PNG or WebP file.', {
    code: 'UNSUPPORTED_IMAGE_TYPE',
  });
}

function checkImageSize(size: number): void {
  if (size > MAX_IMAGE_BYTES)
    throw new SeadanseError('The image must be at most 10 MiB.', {
      code: 'IMAGE_TOO_LARGE',
    });
  if (!Number.isInteger(size) || size <= 0)
    throw invalidArgument('The image is empty.');
}

async function readImage(image: ImageInput): Promise<Uint8Array> {
  if (image instanceof Uint8Array) return image;
  if (image instanceof ArrayBuffer) return new Uint8Array(image);
  if (image instanceof Blob) return new Uint8Array(await image.arrayBuffer());
  try {
    checkImageSize((await stat(image)).size);
    return await readFile(image);
  } catch (cause) {
    if (cause instanceof SeadanseError) throw cause;
    throw new SeadanseError(`The image file could not be read: ${image}`, {
      code: 'INVALID_ARGUMENT',
      cause,
    });
  }
}

function detectImageType(bytes: Uint8Array): ImageContentType {
  const startsWith = (signature: number[], offset = 0) =>
    signature.every((byte, index) => bytes[offset + index] === byte);
  if (startsWith([0xff, 0xd8, 0xff])) return 'image/jpeg';
  if (startsWith([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]))
    return 'image/png';
  // "RIFF" <size> "WEBP"
  if (
    startsWith([0x52, 0x49, 0x46, 0x46]) &&
    startsWith([0x57, 0x45, 0x42, 0x50], 8)
  )
    return 'image/webp';
  throw unsupportedImage();
}

async function checkOutputPath(outputPath: string): Promise<void> {
  try {
    await access(dirname(resolve(outputPath)), constants.W_OK);
  } catch (cause) {
    throw new SeadanseError(
      `The folder of outputPath does not exist or is not writable: ${outputPath}`,
      { code: 'INVALID_ARGUMENT', cause }
    );
  }
}

function parseJson(body: Uint8Array): unknown {
  try {
    return JSON.parse(new TextDecoder().decode(body));
  } catch {
    return undefined;
  }
}

function isReplayed(response: Response): boolean {
  return response.headers.get('idempotency-replayed') === 'true';
}

function invalidResponse(response: Response): SeadanseError {
  return new SeadanseError(
    `The API returned an unexpected answer (HTTP ${response.status}).`,
    {
      status: response.status,
      code: 'INVALID_RESPONSE',
      traceId: response.headers.get('x-request-id') ?? undefined,
    }
  );
}

function readData<T>({ response, body }: Exchange): T {
  const payload = parseJson(body) as
    | { success?: boolean; data?: T }
    | undefined;
  if (
    !response.ok ||
    payload?.success !== true ||
    typeof payload.data !== 'object' ||
    payload.data === null
  )
    throw invalidResponse(response);
  return payload.data;
}

function apiError({ response, body }: Exchange): SeadanseError {
  const payload = parseJson(body) as
    | { error?: { code?: unknown; message?: unknown } }
    | undefined;
  const { code, message } = payload?.error ?? {};
  const retryAfter = Number(response.headers.get('retry-after') ?? Number.NaN);
  return new SeadanseError(
    typeof message === 'string'
      ? message
      : `The request failed (HTTP ${response.status}).`,
    {
      status: response.status,
      code: typeof code === 'string' ? code : 'HTTP_ERROR',
      traceId: response.headers.get('x-request-id') ?? undefined,
      retryAfterSeconds:
        Number.isFinite(retryAfter) && retryAfter >= 0 ? retryAfter : undefined,
      replayed: isReplayed(response),
    }
  );
}

/** The upload host answers `{ "error": "some_reason" }`, not the API shape. */
function uploadError({ response, body }: Exchange): SeadanseError {
  const payload = parseJson(body) as { error?: unknown } | undefined;
  const reason = typeof payload?.error === 'string' ? `: ${payload.error}` : '';
  return new SeadanseError(
    `Image upload failed (HTTP ${response.status})${reason}.`,
    { status: response.status, code: 'UPLOAD_FAILED' }
  );
}

/** No answer, or an answer that does not say whether a run was created. */
function leavesSubmissionUncertain(error: unknown): boolean {
  return (
    (isRetryable(error) && error.status !== 429) ||
    (error instanceof SeadanseError && error.code === 'ABORTED')
  );
}

function withContext(
  error: unknown,
  context: { requestId?: string; runId?: string; imageAssetId?: string }
): unknown {
  if (error instanceof SeadanseError) {
    error.requestId ??= context.requestId;
    error.runId ??= context.runId;
    error.imageAssetId ??= context.imageAssetId;
  }
  return error;
}

function aborted(signal: AbortSignal): SeadanseError {
  return new SeadanseError('The call was aborted.', {
    code: 'ABORTED',
    cause: signal.reason,
  });
}

function sleep(milliseconds: number, signal?: AbortSignal): Promise<void> {
  return new Promise((done, reject) => {
    if (signal?.aborted) return reject(aborted(signal));
    const onAbort = () => {
      clearTimeout(timer);
      reject(aborted(signal as AbortSignal));
    };
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', onAbort);
      done();
    }, milliseconds);
    signal?.addEventListener('abort', onAbort, { once: true });
  });
}
