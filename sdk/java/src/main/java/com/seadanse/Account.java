package com.seadanse;

import java.util.List;

/** The account behind an API key. */
public final class Account {
  private final String id;
  private final List<String> scopes;

  Account(String id, List<String> scopes) {
    this.id = id;
    this.scopes = scopes;
  }

  /**
   * Account ID.
   *
   * @return the ID
   */
  public String getId() {
    return id;
  }

  /**
   * Scopes granted to this API key.
   *
   * @return an unmodifiable list
   */
  public List<String> getScopes() {
    return scopes;
  }

  @Override
  public String toString() {
    return "Account{id=" + id + ", scopes=" + scopes + "}";
  }
}
