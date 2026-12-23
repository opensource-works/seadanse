package com.seadanse;

/** Values that decide the price of a video. {@code null} leaves the choice to the API. */
abstract class Settings {
  final String model;
  final Integer durationSeconds;
  final String resolution;
  final String aspectRatio;

  Settings(SettingsBuilder<?> builder) {
    model = builder.model;
    durationSeconds = builder.durationSeconds;
    resolution = builder.resolution;
    aspectRatio = builder.aspectRatio;
  }
}
