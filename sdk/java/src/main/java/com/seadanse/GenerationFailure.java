package com.seadanse;

/** Why a run failed. */
public final class GenerationFailure {
  private final String code;
  private final String message;

  GenerationFailure(String code, String message) {
    this.code = code;
    this.message = message;
  }

  /**
   * Error code.
   *
   * @return the code
   */
  public String getCode() {
    return code;
  }

  /**
   * Human-readable description.
   *
   * @return the message
   */
  public String getMessage() {
    return message;
  }

  @Override
  public String toString() {
    return "GenerationFailure{code=" + code + ", message=" + message + "}";
  }
}
