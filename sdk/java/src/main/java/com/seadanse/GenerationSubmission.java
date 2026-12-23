package com.seadanse;

/** An accepted generation. */
public final class GenerationSubmission {
  private final String runId;
  private final String status;
  private final long credits;
  private final String statusUrl;
  private final String requestId;
  private final boolean replayed;

  GenerationSubmission(
      String runId,
      String status,
      long credits,
      String statusUrl,
      String requestId,
      boolean replayed) {
    this.runId = runId;
    this.status = status;
    this.credits = credits;
    this.statusUrl = statusUrl;
    this.requestId = requestId;
    this.replayed = replayed;
  }

  /**
   * ID of the run. Store it to collect the video later.
   *
   * @return the run ID
   */
  public String getRunId() {
    return runId;
  }

  /**
   * Status at submission, {@code queued}.
   *
   * @return the status
   */
  public String getStatus() {
    return status;
  }

  /**
   * Credits held for this run.
   *
   * @return the credits
   */
  public long getCredits() {
    return credits;
  }

  /**
   * API path of the run.
   *
   * @return the path
   */
  public String getStatusUrl() {
    return statusUrl;
  }

  /**
   * Idempotency key this run was submitted with.
   *
   * @return the request ID
   */
  public String getRequestId() {
    return requestId;
  }

  /**
   * True when the API returned the stored result of an earlier request.
   *
   * @return whether this is an earlier result
   */
  public boolean isReplayed() {
    return replayed;
  }

  @Override
  public String toString() {
    return "GenerationSubmission{runId="
        + runId
        + ", status="
        + status
        + ", credits="
        + credits
        + ", requestId="
        + requestId
        + ", replayed="
        + replayed
        + "}";
  }
}
