package com.seadanse;

/**
 * The parameters shared by the builders of {@link GenerationParams} and {@link
 * GenerateVideoParams}.
 *
 * @param <B> the concrete builder
 */
public abstract class GenerationBuilder<B extends GenerationBuilder<B>>
    extends SettingsBuilder<B> {
  String prompt;
  String imageAssetId;
  Long maxCredits;
  String webhookUrl;
  String requestId;

  GenerationBuilder() {}

  /**
   * What the video shows, in 1 to 4000 characters.
   *
   * @param prompt the prompt
   * @return this builder
   */
  public B prompt(String prompt) {
    this.prompt = prompt;
    return self();
  }

  /**
   * Uses an uploaded image as the starting image. See {@code uploadImage(...)}.
   *
   * @param imageAssetId the asset ID, or {@code null} for none
   * @return this builder
   */
  public B imageAssetId(String imageAssetId) {
    this.imageAssetId = imageAssetId;
    return self();
  }

  /**
   * Rejects the request before any credits are held if it would cost more.
   *
   * @param maxCredits the limit
   * @return this builder
   */
  public B maxCredits(long maxCredits) {
    this.maxCredits = maxCredits;
    return self();
  }

  /**
   * Public HTTPS address that receives the completion event.
   *
   * @param webhookUrl the address
   * @return this builder
   */
  public B webhookUrl(String webhookUrl) {
    this.webhookUrl = webhookUrl;
    return self();
  }

  /**
   * Identifies this one video. Sent as the {@code Idempotency-Key} header, so repeating a call with
   * the same {@code requestId} and parameters returns the original run instead of starting and
   * charging a second one. 8 to 128 letters, digits, {@code .}, {@code _}, {@code :} or {@code -}.
   * A random UUID is used if omitted.
   *
   * @param requestId the request ID
   * @return this builder
   */
  public B requestId(String requestId) {
    this.requestId = requestId;
    return self();
  }
}
