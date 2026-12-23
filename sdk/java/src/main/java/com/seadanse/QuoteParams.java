package com.seadanse;

/** Settings that decide the price of a video. */
public final class QuoteParams extends Settings {
  private QuoteParams(Builder builder) {
    super(builder);
  }

  /**
   * Starts a new set of parameters.
   *
   * @return a builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /** Builds {@link QuoteParams}. */
  public static final class Builder extends SettingsBuilder<Builder> {
    Builder() {}

    @Override
    Builder self() {
      return this;
    }

    /**
     * Creates the parameters.
     *
     * @return the parameters
     */
    public QuoteParams build() {
      return new QuoteParams(this);
    }
  }
}
