package com.seadanse;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * The only exception this package throws on purpose. Getters return {@code null} when a value is
 * not known.
 */
public final class SeadanseException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  private static final Set<String> RETRYABLE_CODES =
      Collections.unmodifiableSet(
          new HashSet<>(
              Arrays.asList(
                  "NETWORK_ERROR",
                  "REQUEST_TIMEOUT",
                  "RATE_LIMITED",
                  "SUBMISSION_PENDING",
                  "INVALID_RESPONSE")));

  private final String code;
  private Integer status;
  private String traceId;
  private Double retryAfterSeconds;
  private boolean replayed;
  private String requestId;
  private String runId;
  private String imageAssetId;
  private boolean submissionUncertain;

  SeadanseException(String code, String message) {
    this(code, message, null);
  }

  SeadanseException(String code, String message, Throwable cause) {
    super(message, cause);
    this.code = code;
  }

  static SeadanseException invalidArgument(String message) {
    return new SeadanseException("INVALID_ARGUMENT", message);
  }

  /**
   * Code from the API, or one of the client codes listed in the README.
   *
   * @return the code, never {@code null}
   */
  public String getCode() {
    return code;
  }

  /**
   * HTTP status.
   *
   * @return the status, or {@code null} when no HTTP response caused the error
   */
  public Integer getStatus() {
    return status;
  }

  /**
   * Value of the {@code X-Request-Id} response header. Quote it to support.
   *
   * @return the trace ID, or {@code null}
   */
  public String getTraceId() {
    return traceId;
  }

  /**
   * Seconds from the {@code Retry-After} response header.
   *
   * @return the seconds, or {@code null} if the header was not sent
   */
  public Double getRetryAfterSeconds() {
    return retryAfterSeconds;
  }

  /**
   * Whether the API repeated the stored answer to an earlier {@code requestId}.
   *
   * @return true for a repeated answer
   */
  public boolean isReplayed() {
    return replayed;
  }

  /**
   * Idempotency key of the submission this error belongs to.
   *
   * @return the request ID, or {@code null}
   */
  public String getRequestId() {
    return requestId;
  }

  /**
   * Set once a run exists. Use it to check the run instead of resubmitting.
   *
   * @return the run ID, or {@code null}
   */
  public String getRunId() {
    return runId;
  }

  /**
   * Set once an image has been uploaded, so it can be reused on a retry.
   *
   * @return the asset ID, or {@code null}
   */
  public String getImageAssetId() {
    return imageAssetId;
  }

  /**
   * True when the API may have accepted the submission although no answer arrived. Repeat the call
   * with the same {@code requestId} and parameters.
   *
   * @return whether a run may exist
   */
  public boolean isSubmissionUncertain() {
    return submissionUncertain;
  }

  /** Includes the code, so that it shows up in logs and stack traces. */
  @Override
  public String toString() {
    String http = status == null ? "" : " (HTTP " + status + ")";
    return getClass().getName() + ": " + code + http + ": " + getMessage();
  }

  /**
   * Whether the same request may be sent again unchanged. A replayed answer is final: the API
   * stores it under the idempotency key and repeats it. So is CONCURRENCY_LIMIT, which is a 429
   * that is stored like any other rejection.
   */
  boolean isRetryable() {
    if (replayed) return false;
    if (RETRYABLE_CODES.contains(code)) return true;
    if (status == null) return false;
    return status >= 500 || (status == 429 && code.equals("HTTP_ERROR"));
  }

  SeadanseException withResponse(int status, String traceId) {
    this.status = status;
    this.traceId = traceId;
    return this;
  }

  SeadanseException withRejection(Double retryAfterSeconds, boolean replayed) {
    this.retryAfterSeconds = retryAfterSeconds;
    this.replayed = replayed;
    return this;
  }

  /** Fills in what is not known yet. */
  SeadanseException withContext(String requestId, String runId, String imageAssetId) {
    if (this.requestId == null) this.requestId = requestId;
    if (this.runId == null) this.runId = runId;
    if (this.imageAssetId == null) this.imageAssetId = imageAssetId;
    return this;
  }

  /** The same failure, for a submission that may have been accepted. */
  SeadanseException asUncertainSubmission(String message, String requestId) {
    SeadanseException error =
        new SeadanseException(code, message, getCause() == null ? this : getCause());
    error.status = status;
    error.traceId = traceId;
    error.retryAfterSeconds = retryAfterSeconds;
    error.requestId = requestId;
    error.submissionUncertain = true;
    return error;
  }
}
