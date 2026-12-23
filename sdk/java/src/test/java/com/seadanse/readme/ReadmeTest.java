package com.seadanse.readme;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.seadanse.GenerateVideoParams;
import com.seadanse.GeneratedVideo;
import com.seadanse.Generation;
import com.seadanse.GenerationParams;
import com.seadanse.GenerationSubmission;
import com.seadanse.MockApi;
import com.seadanse.QuoteParams;
import com.seadanse.Seadanse;
import com.seadanse.SeadanseException;
import com.seadanse.UploadedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs the README examples against the mock. Lives outside the package, like a user's code. */
class ReadmeTest {
  private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0};

  private MockApi mock;
  private Seadanse seadanse;

  @BeforeEach
  void setUp() throws IOException {
    Files.write(Paths.get("photo.jpg"), JPEG);
    mock = new MockApi().on(MockApi.STATUS, MockApi.succeeded());
    seadanse = Seadanse.builder().apiKey("test-key").baseUrl(mock.baseUrl()).build();
  }

  @AfterEach
  void tearDown() {
    mock.close();
  }

  @Test
  void makeAVideoFromAnImage() throws IOException {
    QuoteParams settings =
        QuoteParams.builder()
            .model("seedance-2.0-mini")
            .durationSeconds(4)
            .resolution("480p")
            .build();

    // A quote is free and reserves nothing.
    long credits = seadanse.quote(settings).getCredits();

    GeneratedVideo result =
        seadanse.generateVideo(
            GenerateVideoParams.builder()
                .settings(settings)
                .prompt("The woman turns to the camera and smiles, slow push-in")
                .image(Paths.get("photo.jpg"))
                .maxCredits(credits)
                .requestId("order-1042-video-1")
                .outputPath(Paths.get("video.mp4"))
                .build());

    System.out.println(result.getRunId() + " " + result.getCredits());

    assertArrayEquals(MockApi.MP4, Files.readAllBytes(Paths.get("video.mp4")));
    String body = mock.to(MockApi.SUBMIT).get(0).text();
    assertTrue(body.contains("\"durationSeconds\":4,\"resolution\":\"480p\""), body);
  }

  @Test
  void runTheStepsYourself() {
    UploadedImage image = seadanse.uploadImage(Paths.get("photo.jpg"));

    GenerationSubmission submission =
        seadanse.createGeneration(
            GenerationParams.builder()
                .model("seedance-2.0-mini")
                .prompt("The woman turns to the camera and smiles")
                .durationSeconds(4)
                .resolution("480p")
                .imageAssetId(image.getAssetId())
                .maxCredits(100)
                .requestId("order-1042-video-1")
                .build());
    String runId = submission.getRunId();
    // Store runId, then continue here or in another process.

    Generation generation = seadanse.waitForGeneration(runId);
    byte[] mp4 = seadanse.downloadFile(runId, generation.getFiles().get(0).getId());

    assertArrayEquals(MockApi.MP4, mp4);
  }

  @Test
  void continueAfterAWaitTimeout() {
    mock.on(MockApi.STATUS, MockApi.hang(), MockApi.succeeded());
    GenerateVideoParams params =
        GenerateVideoParams.builder()
            .model("seedance-2.0-mini")
            .prompt("A sunrise")
            .waitTimeout(Duration.ofMillis(300))
            .build();

    try {
      seadanse.generateVideo(params);
    } catch (SeadanseException error) {
      if (!error.getCode().equals("WAIT_TIMEOUT")) throw error;
      seadanse.waitForGeneration(error.getRunId());
    }

    assertEquals(1, mock.to(MockApi.SUBMIT).size());
    assertEquals(2, mock.to(MockApi.STATUS).size());
  }

  @Test
  void clientOptions() {
    Seadanse seadanse =
        Seadanse.builder()
            .apiKey("sd_live_...") // default: SEADANSE_API_KEY
            .timeout(Duration.ofSeconds(120)) // one API request
            .transferTimeout(Duration.ofSeconds(600)) // one image upload or video download
            .maxRetries(2)
            .build();

    assertEquals("Seadanse{baseUrl=https://seadanse.com/api/v1}", seadanse.toString());
  }

  /** Every Java block of the README must appear in this file, apart from the indentation. */
  @Test
  void theReadmeShowsTheCodeAbove() throws IOException {
    Path folder = Paths.get(System.getProperty("basedir", "."));
    String source =
        code(read(folder.resolve("src/test/java/com/seadanse/readme/ReadmeTest.java")));
    String readme = read(folder.resolve("README.md"));
    List<String> blocks = new ArrayList<>();
    for (String part : readme.split("```java\n")) blocks.add(part.split("```")[0]);
    blocks.remove(0);
    assertEquals(4, blocks.size());
    for (String block : blocks) {
      StringBuilder statements = new StringBuilder();
      for (String line : code(block).split("\n")) {
        if (line.startsWith("import ")) assertTrue(source.contains(line), line);
        else if (!line.startsWith("Seadanse seadanse = new Seadanse();"))
          statements.append(line).append('\n');
      }
      assertTrue(source.contains(statements), statements.toString());
    }
    assertTrue(readme.contains("<version>" + Seadanse.VERSION + "</version>"));
    assertTrue(readme.contains("(\"com.seadanse:seadanse:" + Seadanse.VERSION + "\")"));
    assertTrue(readme.contains(" 'com.seadanse:seadanse:" + Seadanse.VERSION + "'"));
  }

  private static String read(Path path) throws IOException {
    return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
  }

  /** Drops indentation and empty lines. */
  private static String code(String text) {
    StringBuilder result = new StringBuilder();
    for (String line : text.split("\n"))
      if (!line.trim().isEmpty()) result.append(line.trim()).append('\n');
    return result.toString();
  }
}
