/** Fields of a `SeadanseError`, as its constructor takes them. */
export interface SeadanseErrorDetails {
  status?: number | null;
  code: string;
  traceId?: string;
  retryAfterSeconds?: number;
  replayed?: boolean;
  requestId?: string;
  runId?: string;
  imageAssetId?: string;
  submissionUncertain?: boolean;
  cause?: unknown;
}

/**
 * The only error type this package throws on purpose.
 *
 * @example Continue waiting for a run after a timeout
 * ```ts
 * import { Seadanse, SeadanseError } from '@seadanse/seadanse';
 *
 * const seadanse = new Seadanse();
 * try {
 *   await seadanse.generateVideo({
 *     model: 'seedance-2.0-mini',
 *     prompt: 'The woman turns to the camera and smiles, slow push-in',
 *   });
 * } catch (error) {
 *   if (
 *     error instanceof SeadanseError &&
 *     error.code === 'WAIT_TIMEOUT' &&
 *     error.runId
 *   ) {
 *     await seadanse.waitForGeneration(error.runId);
 *   } else {
 *     throw error;
 *   }
 * }
 * ```
 */
export class SeadanseError extends Error {
  /** HTTP status, or `null` when no HTTP response caused the error. */
  readonly status: number | null;
  /** Code from the API, or one of the client codes listed in the README. */
  readonly code: string;
  /** Value of the `X-Request-Id` response header. Quote it to support. */
  readonly traceId?: string;
  /** Value of the `Retry-After` response header, in seconds. */
  readonly retryAfterSeconds?: number;
  /** True when the API repeated the stored answer to an earlier `requestId`. */
  readonly replayed: boolean;
  /** Idempotency key of the submission this error belongs to. */
  requestId?: string;
  /** Set once a run exists. Use it to check the run instead of resubmitting. */
  runId?: string;
  /** Set once an image has been uploaded, so it can be reused on a retry. */
  imageAssetId?: string;
  /**
   * True when the API may have accepted the submission although no answer
   * arrived. Repeat the call with the same `requestId` and parameters.
   */
  submissionUncertain: boolean;

  /** Used by the client. You only need it to fake a failure in a test. */
  constructor(message: string, details: SeadanseErrorDetails) {
    super(
      message,
      details.cause === undefined ? undefined : { cause: details.cause }
    );
    this.name = 'SeadanseError';
    this.status = details.status ?? null;
    this.code = details.code;
    this.traceId = details.traceId;
    this.retryAfterSeconds = details.retryAfterSeconds;
    this.replayed = details.replayed ?? false;
    this.requestId = details.requestId;
    this.runId = details.runId;
    this.imageAssetId = details.imageAssetId;
    this.submissionUncertain = details.submissionUncertain ?? false;
  }
}

export function invalidArgument(message: string): SeadanseError {
  return new SeadanseError(message, { code: 'INVALID_ARGUMENT' });
}

/**
 * Whether the same request may be sent again unchanged. A replayed answer is
 * final: the API stores it under the idempotency key and repeats it. So is
 * CONCURRENCY_LIMIT, which is a 429 that is stored like any other rejection.
 */
export function isRetryable(error: unknown): error is SeadanseError {
  if (!(error instanceof SeadanseError) || error.replayed) return false;
  if (
    [
      'NETWORK_ERROR',
      'REQUEST_TIMEOUT',
      'RATE_LIMITED',
      'SUBMISSION_PENDING',
      'INVALID_RESPONSE',
    ].includes(error.code)
  )
    return true;
  if (error.status === null) return false;
  return (
    error.status >= 500 || (error.status === 429 && error.code === 'HTTP_ERROR')
  );
}
