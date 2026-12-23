package com.seadanse;

/** A finished video file. */
public final class GenerationFile {
  private final String id;
  private final String downloadUrl;

  GenerationFile(String id, String downloadUrl) {
    this.id = id;
    this.downloadUrl = downloadUrl;
  }

  /**
   * File ID, as passed to {@code downloadFile(...)}.
   *
   * @return the file ID
   */
  public String getId() {
    return id;
  }

  /**
   * API path that needs the API key. Use {@code downloadFile(...)} to fetch it.
   *
   * @return the path
   */
  public String getDownloadUrl() {
    return downloadUrl;
  }

  @Override
  public String toString() {
    return "GenerationFile{id=" + id + ", downloadUrl=" + downloadUrl + "}";
  }
}
