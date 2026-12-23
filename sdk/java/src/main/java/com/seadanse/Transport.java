package com.seadanse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Sends single HTTP requests. Knows nothing about retries or the API. */
final class Transport {
  private final ConnectionFactory connections;

  Transport(ConnectionFactory connections) {
    this.connections = connections;
  }

  static final class Response {
    final int status;
    final Map<String, String> headers;

    /** {@code null} when the platform discarded it. See {@link Call#call()}. */
    final byte[] body;

    Response(int status, Map<String, String> headers, byte[] body) {
      this.status = status;
      this.headers = headers;
      this.body = body;
    }

    boolean isOk() {
      return status >= 200 && status < 300;
    }

    /** Takes the name in lower case. */
    String header(String name) {
      return headers.get(name);
    }
  }

  /**
   * One HTTP exchange, body included, under one time limit. Returns every status, redirects
   * included.
   *
   * <p>HttpURLConnection only limits single reads and ignores interrupts, so the exchange runs on
   * its own thread while the caller waits for it.
   */
  Response send(
      String method, String url, Map<String, String> headers, byte[] body, long timeoutMs) {
    if (Thread.currentThread().isInterrupted()) throw aborted(null);
    Call call = new Call(connections, method, url, headers, body, timeoutMs);
    FutureTask<Response> task = new FutureTask<>(call);
    startThread(task);
    try {
      return task.get(timeoutMs, TimeUnit.MILLISECONDS);
    } catch (InterruptedException error) {
      call.cancel();
      Thread.currentThread().interrupt();
      throw aborted(error);
    } catch (TimeoutException error) {
      call.cancel();
      throw timedOut(timeoutMs);
    } catch (ExecutionException error) {
      Throwable cause = error.getCause();
      if (cause instanceof Error) throw (Error) cause;
      if (cause instanceof SocketTimeoutException) throw timedOut(timeoutMs);
      throw new SeadanseException("NETWORK_ERROR", "The connection failed.", cause);
    }
  }

  static SeadanseException aborted(Throwable cause) {
    return new SeadanseException("ABORTED", "The call was aborted.", cause);
  }

  private static SeadanseException timedOut(long timeoutMs) {
    return new SeadanseException(
        "REQUEST_TIMEOUT", "No complete answer within " + timeoutMs + " ms.");
  }

  private static void startThread(Runnable work) {
    Thread thread = new Thread(work, "seadanse-http");
    thread.setDaemon(true);
    thread.start();
  }

  private static final class Call implements Callable<Response> {
    private final ConnectionFactory connections;
    private final String method;
    private final String url;
    private final Map<String, String> headers;
    private final byte[] requestBody;
    private final int timeoutMs;
    private volatile boolean cancelled;
    private volatile HttpURLConnection connection;

    Call(
        ConnectionFactory connections,
        String method,
        String url,
        Map<String, String> headers,
        byte[] requestBody,
        long timeoutMs) {
      this.connections = connections;
      this.method = method;
      this.url = url;
      this.headers = headers;
      this.requestBody = requestBody;
      this.timeoutMs = (int) Math.min(timeoutMs, Integer.MAX_VALUE);
    }

    void cancel() {
      cancelled = true;
      final HttpURLConnection open = connection;
      // disconnect() can block while another thread is reading.
      if (open != null) startThread(open::disconnect);
    }

    @Override
    public Response call() throws IOException {
      HttpURLConnection connection = connections.open(new URL(url));
      this.connection = connection;
      // Never let the platform carry a credential on to another address.
      connection.setInstanceFollowRedirects(false);
      connection.setUseCaches(false);
      connection.setConnectTimeout(timeoutMs);
      connection.setReadTimeout(timeoutMs);
      connection.setRequestMethod(method);
      for (Map.Entry<String, String> header : headers.entrySet())
        connection.setRequestProperty(header.getKey(), header.getValue());
      stopIfCancelled();
      if (requestBody != null) {
        connection.setDoOutput(true);
        // Without a streaming mode, HttpURLConnection silently sends a POST a second time when the
        // connection drops. The price: the JDK discards the body of a 401 in this mode.
        connection.setFixedLengthStreamingMode(requestBody.length);
        try (OutputStream output = connection.getOutputStream()) {
          stopIfCancelled();
          output.write(requestBody);
        }
      }

      int status = connection.getResponseCode();
      if (status < 0) throw new IOException("The answer is not HTTP.");
      Map<String, String> responseHeaders = new HashMap<>();
      for (Map.Entry<String, List<String>> header : connection.getHeaderFields().entrySet())
        if (header.getKey() != null && !header.getValue().isEmpty())
          responseHeaders.put(
              header.getKey().toLowerCase(Locale.ROOT), header.getValue().get(0));

      InputStream stream =
          status >= 400 ? connection.getErrorStream() : connection.getInputStream();
      if (stream == null) {
        boolean discarded = status == 401 && requestBody != null;
        return new Response(status, responseHeaders, discarded ? null : new byte[0]);
      }
      byte[] body;
      try (InputStream input = stream) {
        body = readFully(input);
      }
      checkComplete(status, responseHeaders.get("content-length"), body.length);
      return new Response(status, responseHeaders, body);
    }

    private byte[] readFully(InputStream input) throws IOException {
      ByteArrayOutputStream output = new ByteArrayOutputStream();
      byte[] buffer = new byte[16 * 1024];
      int count;
      while ((count = input.read(buffer)) != -1) {
        stopIfCancelled();
        output.write(buffer, 0, count);
      }
      return output.toByteArray();
    }

    private void stopIfCancelled() throws IOException {
      if (cancelled) throw new IOException("The request was cancelled.");
    }

    /** HttpURLConnection reports a body that was cut off as if it were complete. */
    private static void checkComplete(int status, String contentLength, int received)
        throws IOException {
      if (contentLength == null || status == 204 || status == 304) return;
      long expected;
      try {
        expected = Long.parseLong(contentLength.trim());
      } catch (NumberFormatException error) {
        return;
      }
      if (received < expected)
        throw new IOException("Received " + received + " of " + expected + " bytes.");
    }
  }
}
