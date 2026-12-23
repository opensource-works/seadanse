package com.seadanse;

/** A finished video and what is needed to find it again. */
public final class GeneratedVideo {
  private final String runId;
  private final String requestId;
  private final long credits;
  private final String fileId;
  private final byte[] video;
  private final String imageAssetId;

  GeneratedVideo(
      String runId,
      String requestId,
      long credits,
      String fileId,
      byte[] video,
      String imageAssetId) {
    this.runId = runId;
    this.requestId = requestId;
    this.credits = credits;
    this.fileId = fileId;
    this.video = video;
    this.imageAssetId = imageAssetId;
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
   * Idempotency key this run was submitted with.
   *
   * @return the request ID
   */
  public String getRequestId() {
    return requestId;
  }

  /**
   * Credits held at submission.
   *
   * @return the credits
   */
  public long getCredits() {
    return credits;
  }

  /**
   * ID of the downloaded file.
   *
   * @return the file ID
   */
  public String getFileId() {
    return fileId;
  }

  /**
   * MP4 bytes. This is the array itself, not a copy.
   *
   * @return the video
   */
  public byte[] getVideo() {
    return video;
  }

  /**
   * Set when an image was used.
   *
   * @return the asset ID, or {@code null}
   */
  public String getImageAssetId() {
    return imageAssetId;
  }

  @Override
  public String toString() {
    return "GeneratedVideo{runId="
        + runId
        + ", requestId="
        + requestId
        + ", credits="
        + credits
        + ", fileId="
        + fileId
        + ", video="
        + video.length
        + " bytes, imageAssetId="
        + imageAssetId
        + "}";
  }
}
