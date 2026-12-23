package com.seadanse;

/** Permission to upload one image. */
public final class UploadTicket {
  private final String assetId;
  private final String uploadUrl;
  private final String token;
  private final String expiresAt;

  UploadTicket(String assetId, String uploadUrl, String token, String expiresAt) {
    this.assetId = assetId;
    this.uploadUrl = uploadUrl;
    this.token = token;
    this.expiresAt = expiresAt;
  }

  /**
   * ID to pass as {@code imageAssetId} once the image is uploaded.
   *
   * @return the asset ID
   */
  public String getAssetId() {
    return assetId;
  }

  /**
   * Address that takes the image bytes.
   *
   * @return the address
   */
  public String getUploadUrl() {
    return uploadUrl;
  }

  /**
   * Authorizes this one upload. Sent as {@code X-Upload-Token}.
   *
   * @return the token
   */
  public String getToken() {
    return token;
  }

  /**
   * When the upload address stops working.
   *
   * @return an ISO 8601 date and time
   */
  public String getExpiresAt() {
    return expiresAt;
  }

  /** Leaves out the token. */
  @Override
  public String toString() {
    return "UploadTicket{assetId=" + assetId + ", expiresAt=" + expiresAt + "}";
  }
}
