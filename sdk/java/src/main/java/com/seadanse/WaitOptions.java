package com.seadanse;

import java.time.Duration;

/** How to wait for a run. */
public final class WaitOptions {
  final Duration interval;
  final Duration waitTimeout;
  final UpdateListener onUpdate;

  private WaitOptions(Builder builder) {
    interval = builder.interval;
    waitTimeout = builder.waitTimeout;
    onUpdate = builder.onUpdate;
  }

  /**
   * Starts from the defaults.
   *
   * @return a builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /** Builds {@link WaitOptions}. */
  public static final class Builder {
    private Duration interval = Duration.ofSeconds(10);
    private Duration waitTimeout = Duration.ofMinutes(30);
    private UpdateListener onUpdate;

    Builder() {}

    /**
     * Pause between status checks. Default 10 seconds.
     *
     * @param interval the pause
     * @return this builder
     */
    public Builder interval(Duration interval) {
      this.interval = interval;
      return this;
    }

    /**
     * Total time to wait. Default 30 minutes.
     *
     * @param waitTimeout the time
     * @return this builder
     */
    public Builder waitTimeout(Duration waitTimeout) {
      this.waitTimeout = waitTimeout;
      return this;
    }

    /**
     * Called after every status check.
     *
     * @param onUpdate the listener
     * @return this builder
     */
    public Builder onUpdate(UpdateListener onUpdate) {
      this.onUpdate = onUpdate;
      return this;
    }

    /**
     * Creates the options.
     *
     * @return the options
     */
    public WaitOptions build() {
      return new WaitOptions(this);
    }
  }
}
