package com.seadanse;

import static com.seadanse.MockApi.ASSET_ID;
import static com.seadanse.MockApi.FILE;
import static com.seadanse.MockApi.FILE_ID;
import static com.seadanse.MockApi.MP4;
import static com.seadanse.MockApi.RUN_ID;
import static com.seadanse.MockApi.STATUS;
import static com.seadanse.MockApi.SUBMIT;
import static com.seadanse.MockApi.accepted;
import static com.seadanse.MockApi.cutOff;
import static com.seadanse.MockApi.drop;
import static com.seadanse.MockApi.fail;
import static com.seadanse.MockApi.hang;
import static com.seadanse.MockApi.json;
import static com.seadanse.MockApi.ok;
import static com.seadanse.MockApi.processing;
import static com.seadanse.MockApi.raw;
import static com.seadanse.MockApi.redirect;
import static com.seadanse.MockApi.trickle;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.seadanse.MockApi.Seen;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Timeout(60)
class ClientTest {
  private static final String API_KEY =
      "sd_live_" + String.join("", Collections.nCopies(43, "k"));
  private static final byte[] PNG = png(32);
  private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0, 0, 0, 0, 0, 0};
  private static final byte[] WEBP =
      "RIFF\u0010\0\0\0WEBPVP8 ".getBytes(StandardCharsets.ISO_8859_1);
  private static final Duration SHORT = Duration.ofMillis(1);

  private MockApi mock;

  @BeforeEach
  void startMock() throws IOException {
    mock = new MockApi();
  }

  @AfterEach
  void closeMock() {
    Thread.interrupted();
    mock.close();
  }

  private Seadanse.Builder options() {
    return Seadanse.builder().apiKey(API_KEY).baseUrl(mock.baseUrl()).retryDelay(SHORT);
  }

  private Seadanse client() {
    return options().build();
  }

  private static GenerationParams.Builder job() {
    return GenerationParams.builder()
        .model("seedance-2.0-mini")
        .prompt("A sunrise")
        .maxCredits(24);
  }

  private static GenerateVideoParams.Builder video() {
    return GenerateVideoParams.builder()
        .model("seedance-2.0-mini")
        .prompt("A sunrise")
        .maxCredits(24);
  }

  private static byte[] png(int size) {
    byte[] bytes = new byte[size];
    byte[] signature = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
    System.arraycopy(signature, 0, bytes, 0, signature.length);
    return bytes;
  }

  private static JsonElement parse(String json) {
    return JsonParser.parseString(json);
  }

  /** Runs {@code action}, expects a SeadanseException and returns it for inspection. */
  private static SeadanseException rejected(String code, Executable action) {
    SeadanseException error = assertThrows(SeadanseException.class, action);
    assertEquals(code, error.getCode(), error.toString());
    StringWriter printed = new StringWriter();
    error.printStackTrace(new PrintWriter(printed, true));
    assertFalse(printed.toString().contains(API_KEY), "error exposes the API key");
    return error;
  }

  @Test
  void versionMatchesThePom() throws IOException {
    Path pom = Paths.get(System.getProperty("basedir", "."), "pom.xml");
    String text = new String(Files.readAllBytes(pom), StandardCharsets.UTF_8);
    assertTrue(
        text.contains(
            "<artifactId>seadanse</artifactId>\n"
                + "  <!-- Seadanse.VERSION must be the same. A test compares them. -->\n"
                + "  <version>"
                + Seadanse.VERSION
                + "</version>"));
  }

  @Test
  void accountModelsCreditsAndQuote() {
    Seadanse client = client();
    assertEquals("user-1", client.getAccount().getId());
    assertEquals(Collections.singletonList("account:read"), client.getAccount().getScopes());
    Model model = client.listModels().get(0);
    assertEquals("seedance-2.0-mini", model.getId());
    assertEquals(Arrays.asList("text-to-video", "image-to-video"), model.getOperations());
    assertEquals(Arrays.asList("480p", "720p"), model.getResolutions());
    assertEquals(4, model.getMinDurationSeconds());
    assertEquals(15, model.getMaxDurationSeconds());
    assertEquals(500, client.getCredits().getCredits());
    assertTrue(client.getCredits().canDownload());
    Quote quote =
        client.quote(
            QuoteParams.builder()
                .model("seedance-2.0-mini")
                .durationSeconds(4)
                .resolution("480p")
                .build());
    assertEquals(24, quote.getCredits());
    assertEquals("credits", quote.getCurrency());
    assertEquals(
        parse("{\"model\":\"seedance-2.0-mini\",\"durationSeconds\":4,\"resolution\":\"480p\"}"),
        parse(mock.to("POST /api/v1/quotes").get(0).text()));
    for (Seen seen : mock.api.requests) {
      assertEquals("Bearer " + API_KEY, seen.header("Authorization"));
      assertEquals("seadanse-java/" + Seadanse.VERSION, seen.header("User-Agent"));
      assertEquals("application/json", seen.header("Accept"));
    }
  }

  @Test
  void imageToMp4WithTheApiKeySentToTheApiOnly(@TempDir Path folder) throws IOException {
    Path image = Files.write(folder.resolve("photo.png"), PNG);
    Path outputPath = folder.resolve("video.mp4");
    List<String> statuses = new ArrayList<>();
    GeneratedVideo result =
        client()
            .generateVideo(
                video()
                    .durationSeconds(4)
                    .resolution("480p")
                    .aspectRatio("9:16")
                    .image(image)
                    .outputPath(outputPath)
                    .requestId("order-0001")
                    .interval(SHORT)
                    .onUpdate(generation -> statuses.add(generation.getStatus()))
                    .build());

    assertEquals(RUN_ID, result.getRunId());
    assertEquals("order-0001", result.getRequestId());
    assertEquals(24, result.getCredits());
    assertEquals(FILE_ID, result.getFileId());
    assertEquals(ASSET_ID, result.getImageAssetId());
    assertArrayEquals(MP4, result.getVideo());
    assertArrayEquals(MP4, Files.readAllBytes(outputPath));
    assertEquals(Arrays.asList("queued", "queued", "processing", "succeeded"), statuses);

    assertEquals(
        parse("{\"contentType\":\"image/png\",\"contentLength\":" + PNG.length + "}"),
        parse(mock.to("POST /api/v1/uploads").get(0).text()));
    Seen submit = mock.to(SUBMIT).get(0);
    assertEquals("order-0001", submit.header("Idempotency-Key"));
    assertEquals(
        parse(
            "{\"model\":\"seedance-2.0-mini\",\"prompt\":\"A sunrise\",\"maxCredits\":24,"
                + "\"durationSeconds\":4,\"resolution\":\"480p\",\"aspectRatio\":\"9:16\","
                + "\"imageAssetId\":\""
                + ASSET_ID
                + "\"}"),
        parse(submit.text()));

    assertEquals(2, mock.external.requests.size());
    Seen upload = mock.external.requests.get(0);
    Seen media = mock.external.requests.get(1);
    assertEquals("/upload", upload.path);
    assertEquals("upload-token", upload.header("X-Upload-Token"));
    assertEquals("image/png", upload.header("Content-Type"));
    assertEquals(String.valueOf(PNG.length), upload.header("Content-Length"));
    assertArrayEquals(PNG, upload.body);
    assertEquals("/media/video.mp4?grant=signed", media.path);
    for (Seen seen : Arrays.asList(upload, media)) {
      assertNull(seen.header("Authorization"));
      assertFalse(seen.headers.values().toString().contains(API_KEY));
    }
    for (Seen seen : mock.api.requests)
      assertEquals("Bearer " + API_KEY, seen.header("Authorization"));
  }

  @Test
  void noRedirectIsFollowed() {
    String steal = mock.external.url + "/steal";
    mock.on("GET /api/v1/me", redirect(302, steal))
        .on(SUBMIT, redirect(307, steal))
        .on("POST /upload", redirect(307, steal))
        .on("GET /media/video.mp4", redirect(302, steal));
    Seadanse client = options().maxRetries(0).build();
    rejected("INVALID_RESPONSE", client::getAccount);
    rejected("INVALID_RESPONSE", () -> client.createGeneration(job().build()));
    assertEquals(0, mock.external.requests.size());
    rejected("UPLOAD_FAILED", () -> client.uploadImage(PNG));
    rejected("DOWNLOAD_FAILED", () -> client.downloadFile(RUN_ID, FILE_ID));
    assertEquals(0, mock.to("GET /steal").size() + mock.to("POST /steal").size());
  }

  @Test
  void aLostAnswerIsRetriedWithTheSameRequestIdAndBody() {
    mock.on(
        SUBMIT, drop(), fail(500, "SERVER_ERROR"), accepted("Idempotency-Replayed", "true"));
    GenerationSubmission submission = client().createGeneration(job().build());
    List<Seen> attempts = mock.to(SUBMIT);
    assertEquals(3, attempts.size());
    assertTrue(submission.isReplayed());
    assertTrue(submission.getRequestId().matches("[0-9a-f-]{36}"));
    for (Seen attempt : attempts) {
      assertEquals(submission.getRequestId(), attempt.header("Idempotency-Key"));
      assertArrayEquals(attempts.get(0).body, attempt.body);
    }
  }

  /** HttpURLConnection repeats a POST on its own unless it is told not to. */
  @Test
  void aPostIsNeverSentAgainBehindTheScenes() {
    mock.on(SUBMIT, drop()).on("POST /upload", drop());
    Seadanse client = options().maxRetries(0).build();
    client.getAccount(); // Leaves a connection open for reuse.
    SeadanseException error =
        rejected("NETWORK_ERROR", () -> client.createGeneration(job().build()));
    assertTrue(error.isSubmissionUncertain());
    assertEquals(1, mock.to(SUBMIT).size());
    rejected("NETWORK_ERROR", () -> client.uploadImage(PNG));
    assertEquals(1, mock.to("POST /upload").size());
  }

  @Test
  void submissionPendingHonorsRetryAfterAndKeepsTheRequestId() {
    mock.on(SUBMIT, fail(409, "SUBMISSION_PENDING", "Retry-After", "1"), accepted());
    long startedAt = System.nanoTime();
    client().createGeneration(job().requestId("order-0002").build());
    assertTrue(System.nanoTime() - startedAt >= 950_000_000L);
    assertEquals(2, mock.to(SUBMIT).size());
    for (Seen seen : mock.to(SUBMIT))
      assertEquals("order-0002", seen.header("Idempotency-Key"));
  }

  @Test
  void anUnresolvedSubmissionReportsHowToResumeIt() {
    mock.on(SUBMIT, drop());
    Seadanse client = options().maxRetries(1).build();
    SeadanseException error =
        rejected(
            "NETWORK_ERROR",
            () -> client.generateVideo(video().image(PNG).requestId("order-0003").build()));
    assertEquals(2, mock.to(SUBMIT).size());
    assertTrue(error.isSubmissionUncertain());
    assertEquals("order-0003", error.getRequestId());
    assertEquals(ASSET_ID, error.getImageAssetId());
    assertNull(error.getRunId());
    assertTrue(error.getMessage().contains("order-0003"));
    assertTrue(error.getMessage().contains(ASSET_ID));
    assertNotNull(error.getCause());
  }

  @Test
  void aStoredRejectionIsFinal() {
    mock.on(SUBMIT, fail(503, "SUBMISSION_INTERRUPTED", "Idempotency-Replayed", "true"));
    SeadanseException error =
        rejected("SUBMISSION_INTERRUPTED", () -> client().createGeneration(job().build()));
    assertEquals(1, mock.to(SUBMIT).size());
    assertTrue(error.isReplayed());
    assertFalse(error.isSubmissionUncertain());
  }

  /** The stored answer says what became of the attempt whose answer was lost. */
  @Test
  void aStoredRejectionSettlesALostAnswer() {
    mock.on(SUBMIT, drop(), fail(409, "BUDGET_EXCEEDED", "Idempotency-Replayed", "true"));
    SeadanseException error =
        rejected("BUDGET_EXCEEDED", () -> client().createGeneration(job().build()));
    assertEquals(2, mock.to(SUBMIT).size());
    assertFalse(error.isSubmissionUncertain());
  }

  @ParameterizedTest
  @CsvSource({
    "400, INVALID_JSON",
    "401, UNAUTHORIZED",
    "402, PAYMENT_REQUIRED",
    "402, INSUFFICIENT_CREDITS",
    "403, FORBIDDEN",
    "403, CONTENT_BLOCKED",
    "404, NOT_FOUND",
    "409, BUDGET_EXCEEDED",
    "409, IDEMPOTENCY_CONFLICT",
    "409, ASSET_NOT_READY",
    "413, PAYLOAD_TOO_LARGE",
    "422, VALIDATION_ERROR",
    "429, CONCURRENCY_LIMIT",
  })
  void aRejectionIsReportedOnceWithoutARetry(int status, String code) {
    mock.on(SUBMIT, fail(status, code));
    SeadanseException error =
        rejected(code, () -> client().createGeneration(job().requestId("order-0004").build()));
    assertEquals(status, error.getStatus());
    // The JDK discards the body of a 401 that answers a POST.
    if (status == 401) assertTrue(error.getMessage().contains("API key"), error.getMessage());
    else assertEquals("Reason: " + code, error.getMessage());
    assertEquals("trace-1", error.getTraceId());
    assertEquals("order-0004", error.getRequestId());
    assertFalse(error.isSubmissionUncertain());
    assertEquals(1, mock.to(SUBMIT).size());
  }

  @Test
  void anUnauthorizedGetKeepsTheMessageOfTheApi() {
    mock.on("GET /api/v1/me", fail(401, "UNAUTHORIZED", "WWW-Authenticate", "Bearer"));
    SeadanseException error = rejected("UNAUTHORIZED", () -> client().getAccount());
    assertEquals("Reason: UNAUTHORIZED", error.getMessage());
    assertEquals(1, mock.to("GET /api/v1/me").size());
  }

  @Test
  void rateLimitedIsRetriedThenReportedWithRetryAfter() {
    MockApi.Answer limited = fail(429, "RATE_LIMITED", "Retry-After", "0");
    mock.on("GET /api/v1/me", limited, ok("{\"id\":\"user-1\",\"scopes\":[]}"))
        .on("GET /api/v1/credits", limited);
    Seadanse client = client();
    assertEquals("user-1", client.getAccount().getId());
    SeadanseException error = rejected("RATE_LIMITED", client::getCredits);
    assertEquals(429, error.getStatus());
    assertEquals(0.0, error.getRetryAfterSeconds());
    assertEquals(3, mock.to("GET /api/v1/credits").size());
  }

  @Test
  void aNonJsonErrorPageBecomesHttpError() {
    mock.on("GET /api/v1/me", raw(502, "<html>bad gateway</html>".getBytes()));
    Seadanse client = options().maxRetries(0).build();
    assertEquals(502, rejected("HTTP_ERROR", client::getAccount).getStatus());
  }

  @Test
  void anIncompleteAnswerIsInvalid() {
    mock.on("GET /api/v1/me", ok("{\"id\":\"user-1\"}"));
    Seadanse client = options().maxRetries(0).build();
    SeadanseException error = rejected("INVALID_RESPONSE", client::getAccount);
    assertEquals(200, error.getStatus());
    assertEquals("trace-1", error.getTraceId());
  }

  @Test
  void aSilentApiEndsInRequestTimeout() {
    mock.on("GET /api/v1/me", hang());
    Seadanse client = options().timeout(Duration.ofMillis(300)).maxRetries(1).build();
    rejected("REQUEST_TIMEOUT", client::getAccount);
    assertEquals(2, mock.to("GET /api/v1/me").size());
  }

  @Test
  void theTimeLimitCoversTheWholeAnswer() {
    mock.on("GET /api/v1/me", trickle());
    Seadanse client = options().timeout(Duration.ofMillis(300)).maxRetries(0).build();
    long startedAt = System.nanoTime();
    rejected("REQUEST_TIMEOUT", client::getAccount);
    assertTrue(System.nanoTime() - startedAt < 5_000_000_000L);
  }

  @Test
  void waitingStopsAtTheDeadlineAndNamesTheUncancelledRun() {
    mock.on(STATUS, processing());
    SeadanseException error =
        rejected(
            "WAIT_TIMEOUT",
            () ->
                client()
                    .generateVideo(
                        video()
                            .interval(Duration.ofMillis(100))
                            .waitTimeout(Duration.ofMillis(1500))
                            .build()));
    assertEquals(RUN_ID, error.getRunId());
    assertTrue(error.getMessage().contains(RUN_ID));
    assertTrue(error.getMessage().contains("not cancelled"));
    assertEquals(1, mock.to(SUBMIT).size());
    int polls = mock.to(STATUS).size();
    assertTrue(polls >= 2 && polls <= 16, polls + " polls");
  }

  @Test
  void aFailedStatusCheckDoesNotAbandonTheRun() {
    mock.on(
        STATUS,
        drop(),
        fail(503, "SERVICE_UNAVAILABLE"),
        fail(429, "RATE_LIMITED", "Retry-After", "0"),
        MockApi.generation("succeeded", ""));
    Seadanse client = options().maxRetries(0).build();
    Generation generation =
        client.waitForGeneration(RUN_ID, WaitOptions.builder().interval(SHORT).build());
    assertEquals("succeeded", generation.getStatus());
  }

  @Test
  void aFailedRunThrowsWithItsRunId() {
    mock.on(
        STATUS,
        ok(
            "{\"runId\":\""
                + RUN_ID
                + "\",\"status\":\"failed\",\"files\":[],\"error\":"
                + "{\"code\":\"GENERATION_FAILED\",\"message\":\"Generation failed.\"}}"));
    SeadanseException error =
        rejected("GENERATION_FAILED", () -> client().generateVideo(video().build()));
    assertEquals(RUN_ID, error.getRunId());
    assertEquals("Generation failed.", error.getMessage());
    assertNull(error.getStatus());
  }

  @Test
  void aRunWithoutAFileIsReported() {
    mock.on(STATUS, MockApi.generation("succeeded", ""));
    SeadanseException error =
        rejected("NO_OUTPUT_FILE", () -> client().generateVideo(video().build()));
    assertEquals(RUN_ID, error.getRunId());
  }

  @Test
  void anExpiredMediaAddressIsReplacedByAFreshOne() {
    mock.on("GET /media/video.mp4", raw(403, new byte[0]), raw(200, MP4));
    assertArrayEquals(MP4, client().downloadFile(RUN_ID, FILE_ID));
    assertEquals(2, mock.to(FILE).size());
  }

  /** HttpURLConnection returns the bytes it got as if the file were complete. */
  @Test
  void aVideoThatWasCutOffIsDownloadedAgain() {
    mock.on("GET /media/video.mp4", cutOff(200, MP4), raw(200, MP4));
    assertArrayEquals(MP4, client().downloadFile(RUN_ID, FILE_ID));
    assertEquals(2, mock.to(FILE).size());

    mock.on("GET /media/video.mp4", cutOff(200, MP4));
    SeadanseException error =
        rejected("DOWNLOAD_FAILED", () -> client().downloadFile(RUN_ID, FILE_ID));
    assertEquals(RUN_ID, error.getRunId());
  }

  @Test
  void aRefusedDownloadKeepsTheRunId() {
    mock.on(FILE, fail(402, "PAYMENT_REQUIRED"));
    SeadanseException error =
        rejected(
            "PAYMENT_REQUIRED",
            () -> client().generateVideo(video().interval(SHORT).build()));
    assertEquals(RUN_ID, error.getRunId());
  }

  @Test
  void anUnsafeAddressFromTheApiIsRefused() {
    for (String address :
        Arrays.asList("ftp://media.example/x", "https://user:pass@media.example/x", "/relative")) {
      mock.on(FILE, redirect(307, address));
      rejected("INVALID_RESPONSE", () -> client().getDownloadUrl(RUN_ID, FILE_ID));
    }
  }

  @Test
  void jpegPngAndWebpAreRecognizedFromTheirBytes(@TempDir Path folder) throws IOException {
    Seadanse client = client();
    assertEquals("image/jpeg", client.uploadImage(JPEG).getContentType());
    assertEquals("image/webp", client.uploadImage(WEBP).getContentType());
    Path misnamed = Files.write(folder.resolve("photo.jpg"), PNG);
    assertEquals("image/png", client.uploadImage(misnamed).getContentType());
  }

  @Test
  void imagesAreCheckedBeforeAnythingIsSent() {
    Seadanse client = client();
    int limit = 10 * 1024 * 1024;
    byte[] gif = "GIF89a..........".getBytes(StandardCharsets.US_ASCII);
    rejected(
        "UNSUPPORTED_IMAGE_TYPE", () -> client.generateVideo(video().image(gif).build()));
    rejected("IMAGE_TOO_LARGE", () -> client.uploadImage(png(limit + 1)));
    rejected("INVALID_ARGUMENT", () -> client.uploadImage(new byte[0]));
    rejected("INVALID_ARGUMENT", () -> client.uploadImage(Paths.get("/no/such.png")));
    rejected("UNSUPPORTED_IMAGE_TYPE", () -> client.createUpload("image/gif", 9));
    assertEquals(0, mock.api.requests.size());
    assertEquals(limit, client.uploadImage(png(limit)).getContentLength());
  }

  @Test
  void aRejectedUploadStopsBeforeTheGeneration() {
    String reason = "{\"error\":\"content_length_mismatch\"}";
    mock.on("POST /upload", json(400, reason), json(401, reason));
    Seadanse client = client();
    SeadanseException error =
        rejected("UPLOAD_FAILED", () -> client.generateVideo(video().image(PNG).build()));
    assertEquals(400, error.getStatus());
    assertTrue(error.getMessage().contains("content_length_mismatch"));
    // The JDK discards the reason of a 401.
    error = rejected("UPLOAD_FAILED", () -> client.generateVideo(video().image(PNG).build()));
    assertEquals(401, error.getStatus());
    assertEquals(0, mock.to(SUBMIT).size());
  }

  @Test
  void badArgumentsAreCaughtBeforeSpending() {
    Seadanse client = client();
    for (GenerateVideoParams.Builder params :
        Arrays.asList(
            video().requestId("short"),
            video().image(PNG).imageAssetId(ASSET_ID),
            video().outputPath(Paths.get("/no/such/folder/video.mp4")),
            video().interval(Duration.ZERO),
            video().waitTimeout(Duration.ofSeconds(-1))))
      rejected("INVALID_ARGUMENT", () -> client.generateVideo(params.build()));
    rejected("INVALID_ARGUMENT", () -> client.getGeneration("../me"));
    assertEquals(0, mock.api.requests.size());
  }

  @Test
  void anInterruptStopsTheWaitAndKeepsTheRunId() {
    mock.on(STATUS, processing());
    SeadanseException error =
        rejected(
            "ABORTED",
            () ->
                client()
                    .generateVideo(
                        video()
                            .interval(Duration.ofMinutes(1))
                            .onUpdate(
                                generation -> {
                                  if (generation.getStatus().equals("processing"))
                                    Thread.currentThread().interrupt();
                                })
                            .build()));
    assertEquals(RUN_ID, error.getRunId());
    assertTrue(Thread.interrupted(), "the thread must stay interrupted");
  }

  @Test
  void anInterruptDuringASubmissionLeavesItUncertain() {
    Thread caller = Thread.currentThread();
    mock.on(SUBMIT, exchange -> caller.interrupt());
    SeadanseException error =
        rejected("ABORTED", () -> client().createGeneration(job().requestId("order-0005").build()));
    assertTrue(error.isSubmissionUncertain());
    assertEquals("order-0005", error.getRequestId());
    assertEquals(1, mock.to(SUBMIT).size());

    // Still interrupted, so nothing more is sent.
    rejected("ABORTED", () -> client().createGeneration(job().build()));
    assertEquals(1, mock.to(SUBMIT).size());
  }

  @Test
  void clientOptionsAreValidatedAndTheKeyStaysPrivate() {
    rejected("INVALID_ARGUMENT", () -> new Seadanse(Seadanse.builder(), ""));
    rejected("INVALID_ARGUMENT", () -> new Seadanse(Seadanse.builder(), null));
    rejected("INVALID_ARGUMENT", () -> new Seadanse(Seadanse.builder().apiKey(""), API_KEY));
    rejected("INVALID_ARGUMENT", () -> new Seadanse("Bearer " + API_KEY));
    rejected("INVALID_ARGUMENT", () -> new Seadanse(API_KEY + "\n"));
    rejected("INVALID_ARGUMENT", () -> options().maxRetries(-1).build());
    rejected("INVALID_ARGUMENT", () -> options().timeout(Duration.ZERO).build());
    for (String address :
        Arrays.asList(
            "http://example.com/api/v1",
            "http://localhost.example.com/api/v1",
            "http://localhost@example.com/api/v1",
            "ftp://localhost/api/v1",
            "seadanse.com"))
      rejected("INVALID_ARGUMENT", () -> options().baseUrl(address).build());

    Seadanse client = new Seadanse(Seadanse.builder(), API_KEY);
    assertFalse(client.toString().contains(API_KEY));
    assertFalse(new GsonBuilder().create().toJson(client).contains(API_KEY));
    assertFalse(client().createUpload("image/png", 9).toString().contains("upload-token"));
  }

  @Test
  void connectionsCanBeReplacedButNotTheirSafetySettings() {
    AtomicInteger opened = new AtomicInteger();
    mock.on("GET /api/v1/me", redirect(302, mock.external.url + "/steal"));
    Seadanse client =
        options()
            .maxRetries(0)
            .connectionFactory(
                url -> {
                  opened.incrementAndGet();
                  java.net.HttpURLConnection connection =
                      (java.net.HttpURLConnection) url.openConnection();
                  connection.setInstanceFollowRedirects(true);
                  return connection;
                })
            .build();
    rejected("INVALID_RESPONSE", client::getAccount);
    assertEquals(1, opened.get());
    assertEquals(0, mock.external.requests.size());
  }
}
