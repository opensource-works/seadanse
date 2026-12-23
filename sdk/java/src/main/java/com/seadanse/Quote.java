package com.seadanse;

/** The price of a generation. */
public final class Quote {
  private final long credits;
  private final String currency;

  Quote(long credits, String currency) {
    this.credits = credits;
    this.currency = currency;
  }

  /**
   * Price in credits.
   *
   * @return the credits
   */
  public long getCredits() {
    return credits;
  }

  /**
   * Always {@code credits}.
   *
   * @return the currency
   */
  public String getCurrency() {
    return currency;
  }

  @Override
  public String toString() {
    return "Quote{credits=" + credits + ", currency=" + currency + "}";
  }
}
