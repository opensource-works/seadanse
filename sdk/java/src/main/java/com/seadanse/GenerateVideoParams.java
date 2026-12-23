package com.seadanse;

import java.nio.file.Path;
import java.time.Duration;

/** Parameters of {@link Seadanse#generateVideo(GenerateVideoParams)}. */
public final class GenerateVideoParams extends GenerationSettings {
  final Path imagePath;
  final byte[] imageBytes;
  final Path outputPath;
  final WaitOptions waitOptions;

  private GenerateVideoParams(Builder builder) {
    super(builder);
    imagePath = builder.imagePath;
    imageBytes = builder.imageBytes;
    outputPath = builder.outputPath;
    waitOptions = builder.waitOptions.build();
  }

  /**
   * Starts a new set of parameters.
   *
   * @return a builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /** Builds {@link GenerateVideoParams}. */
  public static final class Builder extends GenerationBuilder<Builder> {
    private Path imagePath;
    private byte[] imageBytes;
    private Path outputPath;
    private final WaitOptions.Builder waitOptions = WaitOptions.builder();

    Builder() {}

    @Override
    Builder self() {
      return this;
    }

    /**
     * Uploads this image first. Use either {@code image} or {@code imageAssetId}.
     *
     * @param image path of a JPEG, PNG or WebP file of at most 10 MiB
     * @return this builder
     */
    public Builder image(Path image) {
      imagePath = image;
      imageBytes = null;
      return this;
    }

    /**
     * Uploads this image first. Use either {@code image} or {@code imageAssetId}.
     *
     * @param image bytes of a JPEG, PNG or WebP file of at most 10 MiB
     * @return this builder
     */
    public Builder image(byte[] image) {
      imageBytes = image;
      imagePath = null;
      return this;
    }

    /**
     * Also writes the MP4 to this path. The folder must already exist.
     *
     * @param outputPath path of the new file
     * @return this builder
     */
    public Builder outputPath(Path outputPath) {
      this.outputPath = outputPath;
      return this;
    }

    /**
     * Pause between status checks. Default 10 seconds.
     *
     * @param interval the pause
     * @return this builder
     */
    public Builder interval(Duration interval) {
      waitOptions.interval(interval);
      return this;
    }

    /**
     * Total time to wait for the run. Default 30 minutes.
     *
     * @param waitTimeout the time
     * @return this builder
     */
    public Builder waitTimeout(Duration waitTimeout) {
      waitOptions.waitTimeout(waitTimeout);
      return this;
    }

    /**
     * Called after the submission and after every status check.
     *
     * @param onUpdate the listener
     * @return this builder
     */
    public Builder onUpdate(UpdateListener onUpdate) {
      waitOptions.onUpdate(onUpdate);
      return this;
    }

    /**
     * Creates the parameters.
     *
     * @return the parameters
     */
    public GenerateVideoParams build() {
      return new GenerateVideoParams(this);
    }
  }
}
