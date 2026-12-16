/*******************************************************************************
 * The MIT License
 *
 * Copyright (C) 2018-2026, Christian Del Monte.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
 * associated documentation files (the "Software"), to deal in the Software without restriction,
 * including without limitation the rights to use, copy, modify, merge, publish, distribute,
 * sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or
 * substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
 * NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
 * DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 ******************************************************************************/

package io.jenkins.plugins.bitbucketpushandpullrequest.client.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.scribejava.core.model.Response;
import com.github.scribejava.core.model.Verb;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;
import org.apache.http.HttpVersion;
import org.apache.http.entity.ByteArrayEntity;
import org.apache.http.message.BasicHttpResponse;
import org.apache.http.message.BasicStatusLine;
import org.junit.jupiter.api.Test;

/**
 * Both materialization paths (Apache entity and scribejava response) read the body up to a cap, so
 * an oversized reply is never buffered whole. The cap is small for notifications, whose reply only
 * feeds logs, and large for GET, whose reply is parsed.
 */
class BitBucketPPRApiResponseTest {

  private static final int CAP = 16 * 1024;
  private static final int GET_CAP = 8 * 1024 * 1024;

  @Test
  void fromApacheResponseCapsTheBody() throws Exception {
    byte[] oversized = new byte[CAP + 4096];
    java.util.Arrays.fill(oversized, (byte) 'a');
    BasicHttpResponse response =
        new BasicHttpResponse(new BasicStatusLine(HttpVersion.HTTP_1_1, 200, "OK"));
    response.setEntity(new ByteArrayEntity(oversized));

    BitBucketPPRApiResponse materialized = BitBucketPPRApiResponse.from(response, Verb.POST);

    assertEquals(200, materialized.statusCode());
    assertEquals(CAP, materialized.body().length());
  }

  @Test
  void fromScribejavaResponseCapsTheBody() throws Exception {
    byte[] oversized = new byte[CAP + 4096];
    java.util.Arrays.fill(oversized, (byte) 'b');
    Response response =
        new Response(503, "Service Unavailable", Map.of(), new ByteArrayInputStream(oversized));

    BitBucketPPRApiResponse materialized = BitBucketPPRApiResponse.from(response, Verb.POST);

    assertEquals(503, materialized.statusCode());
    assertEquals(CAP, materialized.body().length());
  }

  @Test
  void fromScribejavaResponseCapsAMaterializedStringBody() throws Exception {
    // A scribejava Response can also be built directly from a String body (getStream() is null):
    // the cap must hold there too.
    Response response = new Response(502, "Bad Gateway", Map.of(), "c".repeat(CAP + 4096));

    BitBucketPPRApiResponse materialized = BitBucketPPRApiResponse.from(response, Verb.POST);

    assertEquals(502, materialized.statusCode());
    assertEquals(CAP, materialized.body().getBytes(StandardCharsets.UTF_8).length);
  }

  @Test
  void getBodyIsReadWholeUpToItsCap() throws Exception {
    for (int size : new int[] {CAP + 4096, GET_CAP}) {
      byte[] body = bodyOf(size);

      assertEquals(size,
          BitBucketPPRApiResponse.from(apacheResponse(body), Verb.GET).body().length());
      assertEquals(size,
          BitBucketPPRApiResponse.from(scribejavaResponse(body), Verb.GET).body().length());
    }
  }

  @Test
  void getBodyOverItsCapIsAnErrorAndNotAPartialBody() {
    byte[] body = bodyOf(GET_CAP + 1);

    IOException apache = assertThrows(IOException.class,
        () -> BitBucketPPRApiResponse.from(apacheResponse(body), Verb.GET));
    IOException scribejava = assertThrows(IOException.class,
        () -> BitBucketPPRApiResponse.from(scribejavaResponse(body), Verb.GET));

    assertTrue(apache.getMessage().contains("longer than"), apache::getMessage);
    assertTrue(scribejava.getMessage().contains("longer than"), scribejava::getMessage);
  }

  private static byte[] bodyOf(int size) {
    byte[] body = new byte[size];
    java.util.Arrays.fill(body, (byte) 'd');
    return body;
  }

  private static BasicHttpResponse apacheResponse(byte[] body) {
    BasicHttpResponse response =
        new BasicHttpResponse(new BasicStatusLine(HttpVersion.HTTP_1_1, 200, "OK"));
    response.setEntity(new ByteArrayEntity(body));
    return response;
  }

  private static Response scribejavaResponse(byte[] body) {
    return new Response(200, "OK", Map.of(), new ByteArrayInputStream(body));
  }

  @Test
  void fromScribejavaResponseClosesTheStreamWhenGzipConstructionFails() {
    // The GZIPInputStream constructor reads the gzip header eagerly and throws on a malformed
    // body: the raw stream must be closed anyway, since scribejava's Response.close() would not
    // close it.
    AtomicBoolean closed = new AtomicBoolean();
    InputStream broken =
        new ByteArrayInputStream("not gzip at all".getBytes(StandardCharsets.UTF_8)) {
          @Override
          public void close() throws IOException {
            closed.set(true);
            super.close();
          }
        };
    Response response =
        new Response(500, "Internal Server Error", Map.of("Content-Encoding", "gzip"), broken);

    assertThrows(IOException.class, () -> BitBucketPPRApiResponse.from(response, Verb.POST));
    assertTrue(closed.get(),
        "the raw stream must be closed when the gzip wrapper fails to build");
  }

  @Test
  void fromScribejavaResponseDecompressesGzip() throws Exception {
    ByteArrayOutputStream compressed = new ByteArrayOutputStream();
    try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
      gzip.write("{\"error\": \"unauthorized\"}".getBytes(StandardCharsets.UTF_8));
    }
    Response response = new Response(401, "Unauthorized", Map.of("Content-Encoding", "gzip"),
        new ByteArrayInputStream(compressed.toByteArray()));

    BitBucketPPRApiResponse materialized = BitBucketPPRApiResponse.from(response, Verb.POST);

    assertEquals(401, materialized.statusCode());
    assertTrue(materialized.body().contains("unauthorized"),
        () -> "expected the gzip body to be decompressed, got: " + materialized.body());
  }
}
