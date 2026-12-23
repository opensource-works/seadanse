package com.seadanse;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Opens the connection for one request, for example through a proxy. The client itself sets the
 * method, headers, time limits and redirect handling afterwards.
 */
public interface ConnectionFactory {
  /**
   * Returns a new connection that has not been connected yet.
   *
   * @param url address of the API, the upload or the video
   * @return a new connection
   * @throws IOException if the connection cannot be created
   */
  HttpURLConnection open(URL url) throws IOException;
}
