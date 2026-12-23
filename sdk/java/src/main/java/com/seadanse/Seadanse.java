package com.seadanse;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.seadanse.Transport.Response;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Client for the Seadanse API. It can be shared between threads.
 *
 * <p>Every method blocks until it has an answer and reports failures as {@link SeadanseException}.
 * To abort a call, interrupt the thread it runs on: the call throws {@code ABORTED} and the thread
 * stays interrupted. That stops the client, not a run that has been submitted.
 */
public final class Seadanse {
  /** Version of this package. */
  public static final String VERSION = "0.1.2";

  private static final String DEFAULT_BASE_URL = "https://seadanse.com/api/v1";
  private static final long MAX_IMAGE_BYTES = 10 * 1024 * 1024;
  private static final long MAX_RETRY_DELAY_MS = 120_000;
  private static final List<String> IMAGE_TYPES =
      Arrays.asList("image/jpeg", "image/png", "image/webp");
  private static final List<String> LOOPBACK_HOSTS =
      Arrays.asList("localhost", "127.0.0.1", "[::1]");
  private static final Pattern API_KEY = Pattern.compile("[\\x21-\\x7e]+");
  private static final Pattern UUID_FORMAT =
      Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", Pattern.CASE_INSENSITIVE);
  private static final Pattern REQUEST_ID = Pattern.compile("[a-zA-Z0-9._:-]{8,128}");
  private static final Pattern SECONDS = Pattern.compile("[0-9]{1,15}(\\.[0-9]{1,15})?");

  /** Transient keeps the key out of serializers that read fields, such as Gson. */
  private final transient String apiKey;

  private final String baseUrl;
  private final boolean allowHttp;
  private final long timeoutMs;
  private final long transferTimeoutMs;
  private final int maxRetries;
  private final long retryDelayMs;
  private final transient Transport transport;

  /** Creates a client with the key from the {@code SEADANSE_API_KEY} environment variable. */
  public Seadanse() {
    this(builder());
  }

  /**
   * Creates a client with the default options.
   *
   * @param apiKey the API key alone, without "Bearer"
   */
  public Seadanse(String apiKey) {
    this(builder().apiKey(apiKey));
  }

  private Seadanse(Builder builder) {
    this(builder, System.getenv("SEADANSE_API_KEY"));
  }

  /** Tests cannot change the environment, so they pass its value. */
  Seadanse(Builder builder, String environmentKey) {
    String key = builder.apiKey == null ? environmentKey : builder.apiKey;
    if (key == null || key.isEmpty())
      throw SeadanseException.invalidArgument(
          "Missing API key. Pass apiKey or set SEADANSE_API_KEY. Create a key at"
              + " https://seadanse.com/settings/security");
    if (!API_KEY.matcher(key).matches())
      throw SeadanseException.invalidArgument(
          "The API key contains spaces or line breaks. Pass the key alone, without \"Bearer\".");
    URL base = parseUrl(builder.baseUrl);
    // Plain http is only for a mock server on this machine.
    boolean localHttp =
        base != null
            && base.getProtocol().equals("http")
            && LOOPBACK_HOSTS.contains(base.getHost().toLowerCase(Locale.ROOT));
    if (base == null || !(base.getProtocol().equals("https") || localHttp))
      throw SeadanseException.invalidArgument("baseUrl must be an https:// address.");
    if (builder.maxRetries < 0)
      throw SeadanseException.invalidArgument("maxRetries must be 0 or a positive integer.");
    this.apiKey = key;
    this.baseUrl = base.toString().replaceAll("/+$", "");
    this.allowHttp = localHttp;
    this.timeoutMs = positive("timeout", builder.timeout);
    this.transferTimeoutMs = positive("transferTimeout", builder.transferTimeout);
    this.maxRetries = builder.maxRetries;
    this.retryDelayMs = positive("retryDelay", builder.retryDelay);
    this.transport = new Transport(builder.connectionFactory);
  }

  /**
   * Starts a client with other than the default options.
   *
   * @return a builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /** Builds a {@link Seadanse} client. */
  public static final class Builder {
    private String apiKey;
    private String baseUrl = DEFAULT_BASE_URL;
    private Duration timeout = Duration.ofSeconds(120);
    private Duration transferTimeout = Duration.ofSeconds(600);
    private int maxRetries = 2;
    private Duration retryDelay = Duration.ofSeconds(1);
    private ConnectionFactory connectionFactory =
        url -> (HttpURLConnection) url.openConnection();

    Builder() {}

    /**
     * Defaults to the {@code SEADANSE_API_KEY} environment variable.
     *
     * @param apiKey the API key alone, without "Bearer"
     * @return this builder
     */
    public Builder apiKey(String apiKey) {
      this.apiKey = apiKey;
      return this;
    }

    /**
     * Defaults to {@code https://seadanse.com/api/v1}.
     *
     * @param baseUrl an https address, or an http address on this machine
     * @return this builder
     */
    public Builder baseUrl(String baseUrl) {
      this.baseUrl = baseUrl;
      return this;
    }

    /**
     * Limit for one API request. Default 120 seconds.
     *
     * @param timeout the limit
     * @return this builder
     */
    public Builder timeout(Duration timeout) {
      this.timeout = timeout;
      return this;
    }

    /**
     * Limit for one image upload or video download. Default 600 seconds.
     *
     * @param transferTimeout the limit
     * @return this builder
     */
    public Builder transferTimeout(Duration transferTimeout) {
      this.transferTimeout = transferTimeout;
      return this;
    }

    /**
     * Extra attempts after a retryable failure. Default 2.
     *
     * @param maxRetries 0 or more
     * @return this builder
     */
    public Builder maxRetries(int maxRetries) {
      this.maxRetries = maxRetries;
      return this;
    }

    /**
     * First backoff step when the response has no {@code Retry-After}. It doubles on each attempt.
     * Default 1 second.
     *
     * @param retryDelay the first step
     * @return this builder
     */
    public Builder retryDelay(Duration retryDelay) {
      this.retryDelay = retryDelay;
      return this;
    }

    /**
     * Replaces {@code url.openConnection()}, for example to route through a proxy.
     *
     * @param connectionFactory opens a connection for each request
     * @return this builder
     */
    public Builder connectionFactory(ConnectionFactory connectionFactory) {
      this.connectionFactory = connectionFactory;
      return this;
    }

    /**
     * Creates the client.
     *
     * @return the client
     */
    public Seadanse build() {
      return new Seadanse(this);
    }
  }

  /**
   * {@code GET /me}: the account and the scopes of this key.
   *
   * @return the account
   */
  public Account getAccount() {
    return json(
        "GET",
        "/me",
        null,
        data -> new Account(Json.string(data, "id"), Json.strings(data, "scopes")));
  }

  /**
   * {@code GET /models}: available models with their resolutions and durations.
   *
   * @return the models
   */
  public List<Model> listModels() {
    return json(
        "GET", "/models", null, data -> Json.objects(data, "models", Seadanse::toModel));
  }

  /**
   * {@code GET /credits}: spendable credits and API eligibility.
   *
   * @return the credits
   */
  public Credits getCredits() {
    return json(
        "GET",
        "/credits",
        null,
        data -> new Credits(Json.number(data, "credits"), Json.bool(data, "canDownload")));
  }

  /**
   * {@code POST /quotes}: the credit price of a generation. Spends nothing.
   *
   * @param params the settings of the video
   * @return the price
   */
  public Quote quote(QuoteParams params) {
    return json(
        "POST",
        "/quotes",
        quoteBody(params),
        data -> new Quote(Json.number(data, "credits"), Json.string(data, "currency")));
  }

  /**
   * {@code POST /uploads}: reserves an upload. Most callers want {@code uploadImage(...)}, which
   * also sends the bytes.
   *
   * @param contentType {@code image/jpeg}, {@code image/png} or {@code image/webp}
   * @param contentLength exact size of the image in bytes, at most 10 MiB
   * @return the upload address and its token
   */
  public UploadTicket createUpload(String contentType, long contentLength) {
    if (!IMAGE_TYPES.contains(contentType)) throw unsupportedImage();
    checkImageSize(contentLength);
    JsonObject body = new JsonObject();
    body.addProperty("contentType", contentType);
    body.addProperty("contentLength", contentLength);
    return json(
        "POST",
        "/uploads",
        body,
        data ->
            new UploadTicket(
                Json.string(data, "assetId"),
                Json.string(data, "uploadUrl"),
                Json.string(data, "token"),
                Json.string(data, "expiresAt")));
  }

  /**
   * Uploads a JPEG, PNG or WebP image of at most 10 MiB. The type is read from the image bytes, not
   * from the file name.
   *
   * @param image path of the image
   * @return the uploaded image
   */
  public UploadedImage uploadImage(Path image) {
    return uploadImage(readImage(image));
  }

  /**
   * Uploads a JPEG, PNG or WebP image of at most 10 MiB. The type is read from the bytes.
   *
   * @param image bytes of the image
   * @return the uploaded image
   */
  public UploadedImage uploadImage(byte[] image) {
    if (image == null) throw SeadanseException.invalidArgument("The image is missing.");
    checkImageSize(image.length);
    String contentType = detectImageType(image);
    UploadTicket ticket = createUpload(contentType, image.length);
    String url = externalUrl(ticket.getUploadUrl());
    // The upload token is the only credential this address may see.
    Map<String, String> headers = commonHeaders("*/*");
    headers.put("Content-Type", contentType);
    headers.put("X-Upload-Token", ticket.getToken());
    retry(
        () -> {
          Response response = transport.send("POST", url, headers, image, transferTimeoutMs);
          if (!response.isOk()) throw uploadError(response);
          return null;
        });
    return new UploadedImage(ticket.getAssetId(), contentType, image.length);
  }

  /**
   * {@code POST /generations}: starts a video and holds its credits. Lost answers are retried with
   * the same idempotency key and the same body.
   *
   * @param params the video to make
   * @return the accepted run
   */
  public GenerationSubmission createGeneration(GenerationParams params) {
    String requestId =
        params.requestId == null ? UUID.randomUUID().toString() : params.requestId;
    return submit(params, params.imageAssetId, requestId);
  }

  private GenerationSubmission submit(
      GenerationSettings params, String imageAssetId, String requestId) {
    checkRequestId(requestId);
    if (Thread.currentThread().isInterrupted()) throw Transport.aborted(null);
    JsonObject json = quoteBody(params);
    addIfSet(json, "prompt", params.prompt);
    addIfSet(json, "imageAssetId", imageAssetId);
    if (params.maxCredits != null) json.addProperty("maxCredits", params.maxCredits);
    addIfSet(json, "webhookUrl", params.webhookUrl);
    // Serialized once, so every attempt sends identical bytes.
    byte[] body = Json.encode(json);
    boolean[] uncertain = {false};
    try {
      return retry(
          () -> {
            try {
              Response response = api("POST", "/generations", body, requestId, timeoutMs);
              return readData(
                  response,
                  data ->
                      new GenerationSubmission(
                          Json.string(data, "runId"),
                          Json.string(data, "status"),
                          Json.number(data, "credits"),
                          Json.string(data, "statusUrl"),
                          requestId,
                          isReplayed(response)));
            } catch (SeadanseException error) {
              if (leavesSubmissionUncertain(error)) uncertain[0] = true;
              // A stored answer settles what happened to earlier attempts.
              if (error.isReplayed()) uncertain[0] = false;
              throw error;
            }
          });
    } catch (SeadanseException error) {
      if (!uncertain[0]) throw error.withContext(requestId, null, null);
      String image = imageAssetId == null ? "" : ", imageAssetId \"" + imageAssetId + "\"";
      throw error.asUncertainSubmission(
          error.getMessage()
              + " The generation may have been accepted. Repeat the call with requestId \""
              + requestId
              + "\""
              + image
              + " and otherwise the same parameters to get its run without starting a second one.",
          requestId);
    }
  }

  /**
   * {@code GET /generations/{runId}}: current status and finished files.
   *
   * @param runId ID of the run
   * @return the status
   */
  public Generation getGeneration(String runId) {
    checkUuid("runId", runId);
    return json("GET", "/generations/" + runId, null, Seadanse::toGeneration);
  }

  /**
   * Checks a run every 10 seconds for up to 30 minutes until it succeeds. See {@link
   * #waitForGeneration(String, WaitOptions)}.
   *
   * @param runId ID of the run
   * @return the finished generation
   */
  public Generation waitForGeneration(String runId) {
    return waitForGeneration(runId, WaitOptions.builder().build());
  }

  /**
   * Checks a run until it succeeds. Throws {@code GENERATION_FAILED} if it fails and {@code
   * WAIT_TIMEOUT} if it is still running at the deadline; the run itself is not cancelled by a
   * timeout.
   *
   * @param runId ID of the run
   * @param options how to wait
   * @return the finished generation
   */
  public Generation waitForGeneration(String runId, WaitOptions options) {
    checkUuid("runId", runId);
    long intervalMs = positive("interval", options.interval);
    long waitTimeoutMs = positive("waitTimeout", options.waitTimeout);
    long startedAt = System.nanoTime();
    while (true) {
      long pause = intervalMs;
      Generation generation = null;
      SeadanseException lastError = null;
      try {
        long remaining = Math.max(1, waitTimeoutMs - millisSince(startedAt));
        generation =
            readData(
                api(
                    "GET",
                    "/generations/" + runId,
                    null,
                    null,
                    Math.min(timeoutMs, remaining)),
                Seadanse::toGeneration);
      } catch (SeadanseException error) {
        // A failed status check says nothing about the run; keep checking.
        if (!error.isRetryable()) throw error.withContext(null, runId, null);
        lastError = error;
        if (error.getRetryAfterSeconds() != null)
          pause = Math.max(pause, (long) Math.ceil(error.getRetryAfterSeconds() * 1000));
      }
      if (generation != null) {
        if (options.onUpdate != null) options.onUpdate.onUpdate(generation);
        if (generation.getStatus().equals("succeeded")) return generation;
        if (generation.getStatus().equals("failed")) {
          GenerationFailure failure = generation.getError();
          throw new SeadanseException(
                  failure == null ? "GENERATION_FAILED" : failure.getCode(),
                  failure == null ? "Generation failed." : failure.getMessage())
              .withContext(null, runId, null);
        }
      }
      long remaining = waitTimeoutMs - millisSince(startedAt);
      if (remaining <= 0)
        throw new SeadanseException(
                "WAIT_TIMEOUT",
                "Stopped waiting for run "
                    + runId
                    + " after "
                    + waitTimeoutMs
                    + " ms. The run was not cancelled and is still processed by Seadanse. Call"
                    + " waitForGeneration(\""
                    + runId
                    + "\") to continue; do not submit it again.",
                lastError)
            .withContext(null, runId, null);
      sleep(Math.min(pause, remaining));
    }
  }

  /**
   * {@code GET /generations/{runId}/files/{fileId}}: a private media address that works for about
   * two minutes without the API key. Do not store it.
   *
   * @param runId ID of the run
   * @param fileId ID of the file
   * @return the temporary address
   */
  public String getDownloadUrl(String runId, String fileId) {
    checkUuid("runId", runId);
    checkUuid("fileId", fileId);
    Response response =
        retry(
            () ->
                api("GET", "/generations/" + runId + "/files/" + fileId, null, null, timeoutMs));
    String location = response.header("location");
    if (response.status != 307 || location == null) throw invalidResponse(response, null);
    return externalUrl(location);
  }

  /**
   * Downloads one finished MP4. Each attempt asks for a fresh address.
   *
   * @param runId ID of the run
   * @param fileId ID of the file
   * @return the MP4 bytes
   */
  public byte[] downloadFile(String runId, String fileId) {
    return retry(
        () -> {
          String url = getDownloadUrl(runId, fileId);
          Response response;
          try {
            // The address carries its own signature. The API key stays here.
            response = transport.send("GET", url, commonHeaders("*/*"), null, transferTimeoutMs);
          } catch (SeadanseException error) {
            if (!error.isRetryable()) throw error;
            throw new SeadanseException(
                    "DOWNLOAD_FAILED", "Video download failed: " + error.getMessage(), error)
                .withContext(null, runId, null);
          }
          if (response.status != 200 || response.body.length == 0)
            throw new SeadanseException(
                    "DOWNLOAD_FAILED", "Video download failed (HTTP " + response.status + ").")
                .withResponse(response.status, null)
                .withContext(null, runId, null);
          return response.body;
        },
        error -> error.getCode().equals("DOWNLOAD_FAILED"));
  }

  /**
   * Uploads the optional image, starts the generation, waits for it and downloads the MP4. Errors
   * carry {@code requestId}, {@code runId} and {@code imageAssetId} as far as they are known, so an
   * interrupted job can be continued.
   *
   * @param params the video to make
   * @return the finished video
   */
  public GeneratedVideo generateVideo(GenerateVideoParams params) {
    String requestId =
        params.requestId == null ? UUID.randomUUID().toString() : params.requestId;
    String imageAssetId = params.imageAssetId;
    String runId = null;
    try {
      // Everything that can be checked locally is checked before spending.
      checkRequestId(requestId);
      positive("interval", params.waitOptions.interval);
      positive("waitTimeout", params.waitOptions.waitTimeout);
      boolean hasImage = params.imagePath != null || params.imageBytes != null;
      if (hasImage && imageAssetId != null)
        throw SeadanseException.invalidArgument("Pass either image or imageAssetId, not both.");
      if (params.outputPath != null) checkOutputPath(params.outputPath);
      if (hasImage)
        imageAssetId =
            (params.imagePath != null
                    ? uploadImage(params.imagePath)
                    : uploadImage(params.imageBytes))
                .getAssetId();

      GenerationSubmission submission = submit(params, imageAssetId, requestId);
      runId = submission.getRunId();
      if (params.waitOptions.onUpdate != null)
        params.waitOptions.onUpdate.onUpdate(
            new Generation(
                runId,
                submission.getStatus(),
                Collections.<GenerationFile>emptyList(),
                null));
      Generation generation = waitForGeneration(runId, params.waitOptions);
      if (generation.getFiles().isEmpty())
        throw new SeadanseException(
            "NO_OUTPUT_FILE", "Run " + runId + " succeeded without a file.");
      String fileId = generation.getFiles().get(0).getId();
      byte[] video = downloadFile(runId, fileId);
      if (params.outputPath != null) {
        try {
          Files.write(params.outputPath, video);
        } catch (IOException error) {
          throw new SeadanseException(
              "FILE_WRITE_FAILED",
              "The video is ready but could not be written to "
                  + params.outputPath
                  + ". Use downloadFile(\""
                  + runId
                  + "\", \""
                  + fileId
                  + "\") to fetch it again.",
              error);
        }
      }
      return new GeneratedVideo(
          runId, requestId, submission.getCredits(), fileId, video, imageAssetId);
    } catch (SeadanseException error) {
      throw error.withContext(requestId, runId, imageAssetId);
    }
  }

  /** Leaves out the API key. */
  @Override
  public String toString() {
    return "Seadanse{baseUrl=" + baseUrl + "}";
  }

  private interface Attempt<T> {
    T run();
  }

  private interface RetryRule {
    boolean shouldRetry(SeadanseException error);
  }

  private <T> T json(String method, String path, JsonObject json, Json.Converter<T> converter) {
    byte[] body = json == null ? null : Json.encode(json);
    return retry(() -> readData(api(method, path, body, null, timeoutMs), converter));
  }

  /** One authenticated request to the API itself. Throws on 4xx and 5xx. */
  private Response api(
      String method, String path, byte[] body, String idempotencyKey, long limitMs) {
    Map<String, String> headers = commonHeaders("application/json");
    headers.put("Authorization", "Bearer " + apiKey);
    if (idempotencyKey != null) headers.put("Idempotency-Key", idempotencyKey);
    if (body != null) headers.put("Content-Type", "application/json");
    Response response = transport.send(method, baseUrl + path, headers, body, limitMs);
    if (response.status >= 400) throw apiError(response);
    return response;
  }

  private static Map<String, String> commonHeaders(String accept) {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("User-Agent", "seadanse-java/" + VERSION);
    headers.put("Accept", accept);
    return headers;
  }

  private <T> T retry(Attempt<T> attempt) {
    return retry(attempt, SeadanseException::isRetryable);
  }

  private <T> T retry(Attempt<T> attempt, RetryRule rule) {
    double backoff = retryDelayMs;
    for (int retries = 0; ; retries += 1) {
      try {
        return attempt.run();
      } catch (SeadanseException error) {
        if (retries >= maxRetries || !rule.shouldRetry(error)) throw error;
        Double seconds = error.getRetryAfterSeconds();
        double delay = seconds == null ? backoff : seconds * 1000;
        sleep((long) Math.ceil(Math.min(delay, MAX_RETRY_DELAY_MS)));
        backoff *= 2;
      }
    }
  }

  /** Checks an upload or media address handed out by the API. */
  private String externalUrl(String value) {
    URL url = parseUrl(value);
    if (url == null
        || !(url.getProtocol().equals("https")
            || (allowHttp && url.getProtocol().equals("http"))))
      throw new SeadanseException("INVALID_RESPONSE", "The API returned an invalid address.");
    return url.toString();
  }

  /** Returns {@code null} unless the value is an absolute address without credentials. */
  private static URL parseUrl(String value) {
    try {
      URL url = new URL(value);
      return url.getHost().isEmpty() || url.getUserInfo() != null ? null : url;
    } catch (MalformedURLException error) {
      return null;
    }
  }

  private static long positive(String name, Duration value) {
    if (value == null || value.isZero() || value.isNegative())
      throw SeadanseException.invalidArgument(name + " must be greater than 0.");
    try {
      return Math.max(1, value.toMillis());
    } catch (ArithmeticException error) {
      return Long.MAX_VALUE;
    }
  }

  private static long millisSince(long startedAt) {
    return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
  }

  private static void sleep(long milliseconds) {
    try {
      Thread.sleep(milliseconds);
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      throw Transport.aborted(error);
    }
  }

  private static void checkUuid(String name, String value) {
    if (value == null || !UUID_FORMAT.matcher(value).matches())
      throw SeadanseException.invalidArgument(name + " must be a UUID returned by the API.");
  }

  private static void checkRequestId(String value) {
    if (!REQUEST_ID.matcher(value).matches())
      throw SeadanseException.invalidArgument(
          "requestId must be 8 to 128 letters, digits, \".\", \"_\", \":\" or \"-\".");
  }

  private static JsonObject quoteBody(Settings params) {
    JsonObject body = new JsonObject();
    addIfSet(body, "model", params.model);
    if (params.durationSeconds != null)
      body.addProperty("durationSeconds", params.durationSeconds);
    addIfSet(body, "resolution", params.resolution);
    addIfSet(body, "aspectRatio", params.aspectRatio);
    return body;
  }

  private static void addIfSet(JsonObject body, String name, String value) {
    if (value != null) body.addProperty(name, value);
  }

  private static SeadanseException unsupportedImage() {
    return new SeadanseException(
        "UNSUPPORTED_IMAGE_TYPE", "The image must be a JPEG, PNG or WebP file.");
  }

  private static void checkImageSize(long size) {
    if (size > MAX_IMAGE_BYTES)
      throw new SeadanseException("IMAGE_TOO_LARGE", "The image must be at most 10 MiB.");
    if (size <= 0) throw SeadanseException.invalidArgument("The image is empty.");
  }

  private static byte[] readImage(Path image) {
    if (image == null) throw SeadanseException.invalidArgument("The image is missing.");
    try {
      checkImageSize(Files.size(image));
      return Files.readAllBytes(image);
    } catch (ClosedByInterruptException error) {
      throw Transport.aborted(error);
    } catch (IOException error) {
      throw new SeadanseException(
          "INVALID_ARGUMENT", "The image file could not be read: " + image, error);
    }
  }

  private static String detectImageType(byte[] image) {
    if (hasBytes(image, 0, 0xff, 0xd8, 0xff)) return "image/jpeg";
    if (hasBytes(image, 0, 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n')) return "image/png";
    if (hasBytes(image, 0, 'R', 'I', 'F', 'F') && hasBytes(image, 8, 'W', 'E', 'B', 'P'))
      return "image/webp";
    throw unsupportedImage();
  }

  private static boolean hasBytes(byte[] content, int offset, int... signature) {
    if (content.length < offset + signature.length) return false;
    for (int index = 0; index < signature.length; index += 1)
      if ((content[offset + index] & 0xff) != signature[index]) return false;
    return true;
  }

  private static void checkOutputPath(Path outputPath) {
    Path folder = outputPath.toAbsolutePath().getParent();
    if (folder == null || !Files.isDirectory(folder) || !Files.isWritable(folder))
      throw SeadanseException.invalidArgument(
          "The folder of outputPath does not exist or is not writable: " + outputPath);
  }

  private static Model toModel(JsonObject data) {
    JsonObject duration = data.getAsJsonObject("durationSeconds");
    return new Model(
        Json.string(data, "id"),
        Json.strings(data, "operations"),
        Json.strings(data, "resolutions"),
        (int) Json.number(duration, "min"),
        (int) Json.number(duration, "max"));
  }

  private static Generation toGeneration(JsonObject data) {
    JsonObject failure = Json.optionalObject(data, "error");
    return new Generation(
        Json.string(data, "runId"),
        Json.string(data, "status"),
        Json.objects(
            data,
            "files",
            file -> new GenerationFile(Json.string(file, "id"), Json.string(file, "downloadUrl"))),
        failure == null
            ? null
            : new GenerationFailure(Json.string(failure, "code"), Json.string(failure, "message")));
  }

  private static boolean isReplayed(Response response) {
    return "true".equals(response.header("idempotency-replayed"));
  }

  private static SeadanseException invalidResponse(Response response, Throwable cause) {
    return new SeadanseException(
            "INVALID_RESPONSE",
            "The API returned an unexpected answer (HTTP " + response.status + ").",
            cause)
        .withResponse(response.status, response.header("x-request-id"));
  }

  private static <T> T readData(Response response, Json.Converter<T> converter) {
    JsonObject payload = Json.parseObject(response.body);
    JsonElement success = payload.get("success");
    JsonObject data = Json.optionalObject(payload, "data");
    if (!response.isOk()
        || success == null
        || !success.isJsonPrimitive()
        || !success.getAsJsonPrimitive().isBoolean()
        || !success.getAsBoolean()
        || data == null) throw invalidResponse(response, null);
    try {
      return converter.convert(data);
    } catch (RuntimeException error) {
      throw invalidResponse(response, error);
    }
  }

  private static SeadanseException apiError(Response response) {
    JsonObject details = Json.optionalObject(Json.parseObject(response.body), "error");
    String code = details == null ? null : Json.optionalString(details, "code");
    String message = details == null ? null : Json.optionalString(details, "message");
    if (response.body == null) {
      // The JDK discarded the body. The API has one meaning for this status.
      code = "UNAUTHORIZED";
      message = "The API key is invalid, expired or revoked (HTTP " + response.status + ").";
    }
    return new SeadanseException(
            code == null ? "HTTP_ERROR" : code,
            message == null ? "The request failed (HTTP " + response.status + ")." : message)
        .withResponse(response.status, response.header("x-request-id"))
        .withRejection(retryAfterSeconds(response), isReplayed(response));
  }

  private static Double retryAfterSeconds(Response response) {
    String value = response.header("retry-after");
    if (value == null || !SECONDS.matcher(value.trim()).matches()) return null;
    return Double.valueOf(value.trim());
  }

  /** The upload host answers {@code {"error": "some_reason"}}, not the API shape. */
  private static SeadanseException uploadError(Response response) {
    String reason = Json.optionalString(Json.parseObject(response.body), "error");
    return new SeadanseException(
            "UPLOAD_FAILED",
            "Image upload failed (HTTP "
                + response.status
                + ")"
                + (reason == null ? "" : ": " + reason)
                + ".")
        .withResponse(response.status, null);
  }

  /** No answer, or an answer that does not say whether a run was created. */
  private static boolean leavesSubmissionUncertain(SeadanseException error) {
    boolean rateLimited = error.getStatus() != null && error.getStatus() == 429;
    return (error.isRetryable() && !rateLimited) || error.getCode().equals("ABORTED");
  }
}
