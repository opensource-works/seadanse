package com.seadanse;

/** Parameters of {@link Seadanse#createGeneration(GenerationParams)}. */
public final class GenerationParams extends GenerationSettings {
  private GenerationParams(Builder builder) {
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

  /** Builds {@link GenerationParams}. */
  public static final class Builder extends GenerationBuilder<Builder> {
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
    public GenerationParams build() {
      return new GenerationParams(this);
    }
  }
}
