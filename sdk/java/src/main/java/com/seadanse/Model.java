package com.seadanse;

import java.util.List;

/** An available video model with its bounds. */
public final class Model {
  private final String id;
  private final List<String> operations;
  private final List<String> resolutions;
  private final int minDurationSeconds;
  private final int maxDurationSeconds;

  Model(
      String id,
      List<String> operations,
      List<String> resolutions,
      int minDurationSeconds,
      int maxDurationSeconds) {
    this.id = id;
    this.operations = operations;
    this.resolutions = resolutions;
    this.minDurationSeconds = minDurationSeconds;
    this.maxDurationSeconds = maxDurationSeconds;
  }

  /**
   * Model ID, as passed to {@code model(...)}.
   *
   * @return the ID
   */
  public String getId() {
    return id;
  }

  /**
   * {@code text-to-video} and/or {@code image-to-video}.
   *
   * @return an unmodifiable list
   */
  public List<String> getOperations() {
    return operations;
  }

  /**
   * Resolutions such as {@code 480p}.
   *
   * @return an unmodifiable list
   */
  public List<String> getResolutions() {
    return resolutions;
  }

  /**
   * Shortest video in seconds.
   *
   * @return whole seconds
   */
  public int getMinDurationSeconds() {
    return minDurationSeconds;
  }

  /**
   * Longest video in seconds.
   *
   * @return whole seconds
   */
  public int getMaxDurationSeconds() {
    return maxDurationSeconds;
  }

  @Override
  public String toString() {
    return "Model{id="
        + id
        + ", operations="
        + operations
        + ", resolutions="
        + resolutions
        + ", durationSeconds="
        + minDurationSeconds
        + "-"
        + maxDurationSeconds
        + "}";
  }
}
