package com.seadanse;

/** Spendable credits and API eligibility. */
public final class Credits {
  private final long credits;
  private final boolean canDownload;

  Credits(long credits, boolean canDownload) {
    this.credits = credits;
    this.canDownload = canDownload;
  }

  /**
   * Credits the account can spend now.
   *
   * @return the credits
   */
  public long getCredits() {
    return credits;
  }

  /**
   * Whether the account is eligible to generate and download through the API.
   *
   * @return true if eligible
   */
  public boolean canDownload() {
    return canDownload;
  }

  @Override
  public String toString() {
    return "Credits{credits=" + credits + ", canDownload=" + canDownload + "}";
  }
}
