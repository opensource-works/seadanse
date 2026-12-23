package com.seadanse;

/** Receives the status of a run while the client waits for it. */
public interface UpdateListener {
  /**
   * Called on the waiting thread after every status check.
   *
   * @param generation the current status
   */
  void onUpdate(Generation generation);
}
