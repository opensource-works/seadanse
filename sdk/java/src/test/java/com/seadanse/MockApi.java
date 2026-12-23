package com.seadanse;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Two local HTTP servers: one stands in for the API, the other for the upload and media hosts.
 * Every request is recorded so tests can inspect headers.
 */
public final class MockApi implements AutoCloseable {
  public static final String RUN_ID = "589c6998-b288-467f-bcb5-4abf8a5ab7e1";
  public static final String FILE_ID = "5aff93de-6204-4fea-91dc-910c7cb8a783";
  public static final String ASSET_ID = "f8ecfbeb-98bb-45ad-ab96-0bc791b8b542";
  public static final byte[] MP4 =
      "\0\0\0\u0018ftypmp42 test video".getBytes(StandardCharsets.ISO_8859_1);

  public static final String SUBMIT = "POST /api/v1/generations";
  public static final String STATUS = "GET /api/v1/generations/" + RUN_ID;
  public static final String FILE = STATUS + "/files/" + FILE_ID;

  /** One scripted answer. */
  public interface Answer {
    void send(HttpExchange exchange) throws IOException;
  }

  /** One recorded request. */
  public static final class Seen {
    public final String method;
    public final String path;
    public final Headers headers;
    public final byte[] body;

    Seen(String method, String path, Headers headers, byte[] body) {
      this.method = method;
      this.path = path;
      this.headers = headers;
      this.body = body;
    }

    public String header(String name) {
      return headers.getFirst(name);
    }

    public String text() {
      return new String(body, StandardCharsets.UTF_8);
    }

    String route() {
      return method + " " + path.split("\\?")[0];
    }
  }

  /** One of the two servers. */
  public static final class Host {
    public final List<Seen> requests = Collections.synchronizedList(new ArrayList<>());
    public final String url;
    private final HttpServer server;
    private final ExecutorService threads = Executors.newCachedThreadPool();

    Host(MockApi mock) throws IOException {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
      server.setExecutor(threads);
      server.createContext(
          "/",
          exchange -> {
            Seen seen =
                new Seen(
                    exchange.getRequestMethod(),
                    exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders(),
                    readFully(exchange.getRequestBody()));
            requests.add(seen);
            mock.next(seen).send(exchange);
          });
      server.start();
      url = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void close() {
      server.stop(0);
      threads.shutdownNow();
    }
  }

  public final Host api;
  public final Host external;
  private final Map<String, Answer[]> script = new HashMap<>();
  private final Map<String, Integer> counters = new HashMap<>();

  /** Starts both servers with successful answers for every route. */
  public MockApi() throws IOException {
    api = new Host(this);
    external = new Host(this);
    on("GET /api/v1/me", ok("{\"id\":\"user-1\",\"scopes\":[\"account:read\"]}"));
    on(
        "GET /api/v1/models",
        ok(
            "{\"models\":[{\"id\":\"seedance-2.0-mini\","
                + "\"operations\":[\"text-to-video\",\"image-to-video\"],"
                + "\"resolutions\":[\"480p\",\"720p\"],"
                + "\"durationSeconds\":{\"min\":4,\"max\":15}}]}"));
    on("GET /api/v1/credits", ok("{\"credits\":500,\"canDownload\":true}"));
    on("POST /api/v1/quotes", ok("{\"credits\":24,\"currency\":\"credits\"}"));
    on(
        "POST /api/v1/uploads",
        ok(
            "{\"assetId\":\""
                + ASSET_ID
                + "\",\"uploadUrl\":\""
                + external.url
                + "/upload\",\"token\":\"upload-token\","
                + "\"expiresAt\":\"2030-01-01T00:00:00.000Z\"}"));
    on("POST /upload", ok("{\"url\":\"https://media.example/x\",\"key\":\"x\"}"));
    on(SUBMIT, accepted());
    on(STATUS, queued(), processing(), succeeded());
    on(FILE, redirect(307, external.url + "/media/video.mp4?grant=signed"));
    on("GET /media/video.mp4", raw(200, MP4));
  }

  /** Sets the answers of a "METHOD /path". The last one repeats. */
  public synchronized MockApi on(String route, Answer... answers) {
    script.put(route, answers);
    return this;
  }

  public String baseUrl() {
    return api.url + "/api/v1";
  }

  /** The recorded requests of one route. */
  public List<Seen> to(String route) {
    List<Seen> all = new ArrayList<>(api.requests);
    all.addAll(external.requests);
    List<Seen> matching = new ArrayList<>();
    for (Seen seen : all) if (seen.route().equals(route)) matching.add(seen);
    return matching;
  }

  @Override
  public void close() {
    api.close();
    external.close();
  }

  private synchronized Answer next(Seen seen) {
    Answer[] answers = script.get(seen.route());
    if (answers == null) return fail(404, "NOT_FOUND");
    int index = counters.getOrDefault(seen.route(), 0);
    counters.put(seen.route(), index + 1);
    return answers[Math.min(index, answers.length - 1)];
  }

  /** Headers are given as alternating names and values. */
  public static Answer raw(int status, byte[] body, String... headers) {
    return exchange -> {
      for (int index = 0; index < headers.length; index += 2)
        exchange.getResponseHeaders().set(headers[index], headers[index + 1]);
      exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
      if (body.length > 0) exchange.getResponseBody().write(body);
      exchange.close();
    };
  }

  public static Answer json(int status, String body, String... headers) {
    List<String> all = new ArrayList<>();
    Collections.addAll(all, "Content-Type", "application/json", "X-Request-Id", "trace-1");
    Collections.addAll(all, headers);
    return raw(status, body.getBytes(StandardCharsets.UTF_8), all.toArray(new String[0]));
  }

  public static Answer ok(String data) {
    return json(200, "{\"success\":true,\"data\":" + data + "}");
  }

  public static Answer fail(int status, String code, String... headers) {
    return json(
        status,
        "{\"success\":false,\"error\":{\"code\":\""
            + code
            + "\",\"message\":\"Reason: "
            + code
            + "\"}}",
        headers);
  }

  public static Answer redirect(int status, String location) {
    return raw(status, new byte[0], "Location", location);
  }

  /** Accepts the request, then drops the connection without an answer. */
  public static Answer drop() {
    return HttpExchange::close;
  }

  /** Accepts the request and never answers. */
  public static Answer hang() {
    return exchange -> {};
  }

  /** Announces more bytes than it sends, then drops the connection. */
  public static Answer cutOff(int status, byte[] body) {
    return exchange -> {
      exchange.sendResponseHeaders(status, body.length + 100);
      exchange.getResponseBody().write(body);
      exchange.getResponseBody().flush();
      exchange.close();
    };
  }

  /** Keeps sending one byte at a time, so that no single read ever times out. */
  public static Answer trickle() {
    return exchange -> {
      exchange.sendResponseHeaders(200, 0);
      try {
        while (true) {
          exchange.getResponseBody().write(' ');
          exchange.getResponseBody().flush();
          Thread.sleep(20);
        }
      } catch (InterruptedException | IOException error) {
        exchange.close();
      }
    };
  }

  public static Answer accepted(String... headers) {
    return json(
        202,
        "{\"success\":true,\"data\":{\"runId\":\""
            + RUN_ID
            + "\",\"status\":\"queued\",\"credits\":24,\"statusUrl\":\"/api/v1/generations/"
            + RUN_ID
            + "\"}}",
        headers);
  }

  public static Answer queued() {
    return generation("queued", "");
  }

  public static Answer processing() {
    return generation("processing", "");
  }

  public static Answer succeeded() {
    return generation(
        "succeeded",
        "{\"id\":\""
            + FILE_ID
            + "\",\"downloadUrl\":\"/api/v1/generations/"
            + RUN_ID
            + "/files/"
            + FILE_ID
            + "\"}");
  }

  static Answer generation(String status, String files) {
    return ok(
        "{\"runId\":\"" + RUN_ID + "\",\"status\":\"" + status + "\",\"files\":[" + files + "]}");
  }

  private static byte[] readFully(InputStream input) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    int count;
    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
    return output.toByteArray();
  }
}
