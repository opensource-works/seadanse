package com.seadanse;

/**
 * The settings shared by all parameter builders.
 *
 * @param <B> the concrete builder
 */
public abstract class SettingsBuilder<B extends SettingsBuilder<B>> {
  String model;
  Integer durationSeconds;
  String resolution;
  String aspectRatio;

  SettingsBuilder() {}

  abstract B self();

  /**
   * Copies model, duration, resolution and aspect ratio from the settings of a quote.
   *
   * @param settings the settings to copy
   * @return this builder
   */
  public B settings(QuoteParams settings) {
    model = settings.model;
    durationSeconds = settings.durationSeconds;
    resolution = settings.resolution;
    aspectRatio = settings.aspectRatio;
    return self();
  }

  /**
   * Model ID, such as {@code seedance-2.5} or {@code seedance-2.0-mini}. {@link
   * Seadanse#listModels()} returns the live list with the bounds of each one.
   *
   * @param model the model ID
   * @return this builder
   */
  public B model(String model) {
    this.model = model;
    return self();
  }

  /**
   * Length of the video in whole seconds. The API default is 5.
   *
   * @param durationSeconds the length
   * @return this builder
   */
  public B durationSeconds(int durationSeconds) {
    this.durationSeconds = durationSeconds;
    return self();
  }

  /**
   * {@code 480p}, {@code 720p} or {@code 1080p}. The API default is {@code 720p}.
   *
   * @param resolution the resolution
   * @return this builder
   */
  public B resolution(String resolution) {
    this.resolution = resolution;
    return self();
  }

  /**
   * {@code 16:9}, {@code 9:16}, {@code 1:1}, {@code 4:3}, {@code 3:4} or {@code 21:9}. The API
   * default is {@code 16:9}.
   *
   * @param aspectRatio the aspect ratio
   * @return this builder
   */
  public B aspectRatio(String aspectRatio) {
    this.aspectRatio = aspectRatio;
    return self();
  }
}
