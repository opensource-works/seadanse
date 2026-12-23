package com.seadanse;

import java.util.List;

/** Status and files of a run. */
public final class Generation {
  private final String runId;
  private final String status;
  private final List<GenerationFile> files;
  private final GenerationFailure error;

  Generation(String runId, String status, List<GenerationFile> files, GenerationFailure error) {
    this.runId = runId;
    this.status = status;
    this.files = files;
    this.error = error;
  }

  /**
   * ID of the run.
   *
   * @return the run ID
   */
  public String getRunId() {
    return runId;
  }

  /**
   * {@code queued}, {@code processing}, {@code succeeded} or {@code failed}.
   *
   * @return the status
   */
  public String getStatus() {
    return status;
  }

  /**
   * Finished files. Empty until the run has succeeded.
   *
   * @return an unmodifiable list
   */
  public List<GenerationFile> getFiles() {
    return files;
  }

  /**
   * Why the run failed.
   *
   * @return the reason, or {@code null}
   */
  public GenerationFailure getError() {
    return error;
  }

  @Override
  public String toString() {
    return "Generation{runId="
        + runId
        + ", status="
        + status
        + ", files="
        + files
        + ", error="
        + error
        + "}";
  }
}
