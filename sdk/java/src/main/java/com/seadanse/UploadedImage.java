package com.seadanse;

/** An image that can start a video. */
public final class UploadedImage {
  private final String assetId;
  private final String contentType;
  private final long contentLength;

  UploadedImage(String assetId, String contentType, long contentLength) {
    this.assetId = assetId;
    this.contentType = contentType;
    this.contentLength = contentLength;
  }

  /**
   * ID to pass as {@code imageAssetId}.
   *
   * @return the asset ID
   */
  public String getAssetId() {
    return assetId;
  }

  /**
   * Type found in the image bytes.
   *
   * @return {@code image/jpeg}, {@code image/png} or {@code image/webp}
   */
  public String getContentType() {
    return contentType;
  }

  /**
   * Size of the image.
   *
   * @return the size in bytes
   */
  public long getContentLength() {
    return contentLength;
  }

  @Override
  public String toString() {
    return "UploadedImage{assetId="
        + assetId
        + ", contentType="
        + contentType
        + ", contentLength="
        + contentLength
        + "}";
  }
}
