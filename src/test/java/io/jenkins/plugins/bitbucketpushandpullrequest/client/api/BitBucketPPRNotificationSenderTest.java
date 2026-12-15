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
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;

import com.cloudbees.plugins.credentials.common.StandardUsernamePasswordCredentials;
import com.github.scribejava.core.builder.api.DefaultApi20;
import com.github.scribejava.core.model.Verb;
import io.jenkins.plugins.bitbucketpushandpullrequest.client.BitBucketPPRClientType;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.cert.CertPathBuilderException;
import java.security.cert.CertPathValidatorException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Verifies the production notification path ({@link BitBucketPPRNotificationSender}): TLS
 * behavior (certificate-chain validation, hostname verification, JVM trust-store configuration),
 * the auth headers on the less-exercised DELETE verb (used to revoke an approval when a build
 * fails), and the unsupported-verb contract. The deprecated consumer classes keep their own tests
 * for the legacy contract.
 */
@ExtendWith(MockitoExtension.class)
class BitBucketPPRNotificationSenderTest {

  private HttpsServer server;
  private final List<HttpServer> httpServers = new ArrayList<>();

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop(0);
    }
    for (HttpServer httpServer : httpServers) {
      httpServer.stop(0);
    }
    httpServers.clear();
  }

  private HttpServer startHttpServer() throws Exception {
    HttpServer httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    httpServers.add(httpServer);
    return httpServer;
  }

  private static StandardUsernamePasswordCredentials userPassCredentials() {
    StandardUsernamePasswordCredentials credentials =
        Mockito.mock(StandardUsernamePasswordCredentials.class, RETURNS_DEEP_STUBS);
    Mockito.when(credentials.getUsername()).thenReturn("a-user");
    Mockito.when(credentials.getPassword().getPlainText()).thenReturn("a-password");
    return credentials;
  }

  private static StringCredentials tokenCredentials() {
    StringCredentials credentials = Mockito.mock(StringCredentials.class, RETURNS_DEEP_STUBS);
    Mockito.when(credentials.getSecret().getPlainText()).thenReturn("a-secret-bearer-token");
    return credentials;
  }

  @Test
  void sendBearerRejectsUntrustedCertificate() throws Exception {
    Path keystore = TlsTestSupport.localhostKeystore();
    server = TlsTestSupport.startHttpsServer(keystore);

    String url = "https://localhost:" + server.getAddress().getPort() + "/rest/build-status";

    SSLException exception = assertThrows(SSLException.class, () -> BitBucketPPRNotificationSender
        .sendBearer(tokenCredentials(), Verb.POST, url, "{}"));
    // The certificate carries localhost in its SAN, so the failure must come from the untrusted
    // chain, not from a hostname mismatch or an unrelated TLS problem.
    assertTrue(indicatesCertPathFailure(exception),
        () -> "expected a certificate path validation failure, got: " + exception);
  }

  @Test
  void sendBearerRejectsTrustedCertificateWithMismatchedHostname()
      throws Exception {
    Path keystore = TlsTestSupport.mismatchedHostKeystore();
    server = TlsTestSupport.startHttpsServer(keystore);

    String url = "https://localhost:" + server.getAddress().getPort() + "/rest/build-status";

    SSLContext original = SSLContext.getDefault();
    SSLContext.setDefault(TlsTestSupport.contextTrusting(keystore));
    try {
      assertThrows(SSLPeerUnverifiedException.class, () -> BitBucketPPRNotificationSender
          .sendBearer(tokenCredentials(), Verb.POST, url, "{}"));
    } finally {
      SSLContext.setDefault(original);
    }
  }

  @Test
  void sendBasicAuthHonoursJvmDefaultTlsConfiguration() throws Exception {
    Path keystore = TlsTestSupport.localhostKeystore();
    server = TlsTestSupport.startHttpsServer(keystore);

    String url = "https://localhost:" + server.getAddress().getPort() + "/rest/build-status";

    SSLContext original = SSLContext.getDefault();
    SSLContext.setDefault(TlsTestSupport.contextTrusting(keystore));
    try {
      BitBucketPPRApiResponse response = BitBucketPPRNotificationSender
          .sendBasicAuth(userPassCredentials(), Verb.POST, url, "{}");
      assertEquals(200, response.statusCode());
      assertEquals("{}", response.body());
    } finally {
      SSLContext.setDefault(original);
    }
  }

  @Test
  void sendBasicAuthDeleteCarriesTheAuthHeaders() throws Exception {
    Headers headers = deleteRequestHeaders(url -> BitBucketPPRNotificationSender.sendBasicAuth(userPassCredentials(), Verb.DELETE,
            url, ""));
    assertTrue(headers.getFirst("Authorization").startsWith("Basic "),
        () -> "expected a preemptive Basic Authorization header, got: "
            + headers.getFirst("Authorization"));
    assertEquals("nocheck", headers.getFirst("X-Atlassian-Token"));
  }

  @Test
  void sendBearerDeleteCarriesTheAuthHeaders() throws Exception {
    Headers headers = deleteRequestHeaders(url -> BitBucketPPRNotificationSender.sendBearer(tokenCredentials(), Verb.DELETE, url,
            ""));
    assertTrue(headers.getFirst("Authorization").startsWith("Bearer "),
        () -> "expected a Bearer Authorization header, got: "
            + headers.getFirst("Authorization"));
    assertEquals("nocheck", headers.getFirst("X-Atlassian-Token"));
  }

  @Test
  void sendBasicAuthGetCarriesTheAuthHeaders() throws Exception {
    Headers headers = deleteRequestHeaders(url -> BitBucketPPRNotificationSender
        .sendBasicAuth(userPassCredentials(), Verb.GET, url, ""));
    assertTrue(headers.getFirst("Authorization").startsWith("Basic "),
        () -> "expected a preemptive Basic Authorization header, got: "
            + headers.getFirst("Authorization"));
    assertEquals("nocheck", headers.getFirst("X-Atlassian-Token"));
  }

  @Test
  void sendBasicAuthGetDoesNotFollowRedirects() throws Exception {
    assertGetDoesNotFollowRedirect(
        (baseUrl, path) ->
            BitBucketPPRNotificationSender.sendBasicAuth(
                userPassCredentials(), Verb.GET, baseUrl + path, null));
  }

  @Test
  void sendBearerGetDoesNotFollowRedirects() throws Exception {
    assertGetDoesNotFollowRedirect(
        (baseUrl, path) ->
            BitBucketPPRNotificationSender.sendBearer(
                tokenCredentials(), Verb.GET, baseUrl + path, null));
  }

  @Test
  void sendOAuth2GetDoesNotFollowRedirects() throws Exception {
    StringCredentials oauthCredentials = Mockito.mock(StringCredentials.class, RETURNS_DEEP_STUBS);
    Mockito.when(oauthCredentials.getId()).thenReturn("oauth-client-id");
    Mockito.when(oauthCredentials.getSecret().getPlainText()).thenReturn("oauth-client-secret");

    assertGetDoesNotFollowRedirect(
        (baseUrl, path) -> {
          DefaultApi20 localApi = new DefaultApi20() {
            @Override
            public String getAccessTokenEndpoint() {
              return baseUrl + "/oauth/token";
            }

            @Override
            protected String getAuthorizationBaseUrl() {
              return baseUrl + "/oauth/authorize";
            }
          };
          return BitBucketPPRNotificationSender.sendOAuth2(
              oauthCredentials, Verb.GET, baseUrl + path, null, localApi);
        });
  }

  private void assertGetDoesNotFollowRedirect(RedirectCall call) throws Exception {
    HttpServer secondServer = startHttpServer();
    AtomicInteger secondHits = new AtomicInteger();
    secondServer.createContext("/", exchange -> {
      secondHits.incrementAndGet();
      exchange.sendResponseHeaders(200, -1);
      exchange.close();
    });
    secondServer.start();

    String redirectTarget = "http://127.0.0.1:" + secondServer.getAddress().getPort() + "/target";
    HttpServer firstServer = startHttpServer();
    firstServer.createContext("/oauth/token", exchange -> {
      byte[] body = "{\"access_token\":\"oauth-test-token\",\"token_type\":\"bearer\"}"
          .getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, body.length);
      try (OutputStream os = exchange.getResponseBody()) {
        os.write(body);
      }
    });
    firstServer.createContext("/diffstat", exchange -> {
      exchange.getResponseHeaders().add("Location", redirectTarget);
      exchange.sendResponseHeaders(302, -1);
      exchange.close();
    });
    firstServer.start();

    String firstBase = "http://127.0.0.1:" + firstServer.getAddress().getPort();
    BitBucketPPRApiResponse response = call.send(firstBase, "/diffstat");

    assertEquals(302, response.statusCode());
    assertEquals(0, secondHits.get(), "redirect target must not receive any request");
  }

  @FunctionalInterface
  private interface RedirectCall {
    BitBucketPPRApiResponse send(String baseUrl, String path) throws Exception;
  }

  @Test
  void sendDispatchesAuthSchemeByCredentialAndClientType() throws Exception {
    HttpServer httpServer = startHttpServer();
    AtomicReference<String> authSeen = new AtomicReference<>();
    AtomicInteger tokenHits = new AtomicInteger();
    httpServer.createContext("/oauth/token", exchange -> {
      tokenHits.incrementAndGet();
      byte[] body = "{\"access_token\":\"oauth-dispatch-token\",\"token_type\":\"bearer\"}"
          .getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, body.length);
      try (OutputStream os = exchange.getResponseBody()) {
        os.write(body);
      }
    });
    httpServer.createContext("/api", exchange -> {
      authSeen.set(exchange.getRequestHeaders().getFirst("Authorization"));
      byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, body.length);
      try (OutputStream os = exchange.getResponseBody()) {
        os.write(body);
      }
    });
    httpServer.start();

    String baseUrl = "http://127.0.0.1:" + httpServer.getAddress().getPort();
    DefaultApi20 localApi = new DefaultApi20() {
      @Override
      public String getAccessTokenEndpoint() {
        return baseUrl + "/oauth/token";
      }

      @Override
      protected String getAuthorizationBaseUrl() {
        return baseUrl + "/oauth/authorize";
      }
    };

    BitBucketPPRApiResponse basicCloud = BitBucketPPRNotificationSender.send(
        userPassCredentials(), BitBucketPPRClientType.CLOUD, Verb.GET, baseUrl + "/api", null,
        localApi);
    assertEquals(200, basicCloud.statusCode());
    assertTrue(authSeen.get().startsWith("Basic "),
        () -> "expected Basic auth for username/password on Cloud, got: " + authSeen.get());

    BitBucketPPRApiResponse basicServer = BitBucketPPRNotificationSender.send(
        userPassCredentials(), BitBucketPPRClientType.SERVER, Verb.GET, baseUrl + "/api", null,
        localApi);
    assertEquals(200, basicServer.statusCode());
    assertTrue(authSeen.get().startsWith("Basic "),
        () -> "expected Basic auth for username/password on Server, got: " + authSeen.get());

    BitBucketPPRApiResponse bearerServer = BitBucketPPRNotificationSender.send(
        tokenCredentials(), BitBucketPPRClientType.SERVER, Verb.GET, baseUrl + "/api", null,
        localApi);
    assertEquals(200, bearerServer.statusCode());
    assertEquals("Bearer a-secret-bearer-token", authSeen.get());
    assertEquals(0, tokenHits.get(), "Server secret text must use Bearer directly, not OAuth2");

    StringCredentials oauthCredentials = Mockito.mock(StringCredentials.class, RETURNS_DEEP_STUBS);
    Mockito.when(oauthCredentials.getId()).thenReturn("oauth-client-id");
    Mockito.when(oauthCredentials.getSecret().getPlainText()).thenReturn("oauth-client-secret");
    BitBucketPPRApiResponse oauthCloud = BitBucketPPRNotificationSender.send(
        oauthCredentials, BitBucketPPRClientType.CLOUD, Verb.GET, baseUrl + "/api", null,
        localApi);
    assertEquals(200, oauthCloud.statusCode());
    assertEquals(1, tokenHits.get(), "Cloud secret text must exchange via OAuth2");
    assertEquals("Bearer oauth-dispatch-token", authSeen.get());
  }

  @Test
  void sendRejectsUnsupportedVerbs() {
    assertThrows(NoSuchMethodException.class, () -> BitBucketPPRNotificationSender
        .sendBasicAuth(userPassCredentials(), Verb.PUT, "https://bitbucket-unused.test", ""));
  }

  // DELETE is production-reachable (approve revocation on failed builds) and shares the request
  // building with POST: these tests pin that the Authorization and X-Atlassian-Token headers do
  // not drift off the less-exercised verb.
  private Headers deleteRequestHeaders(DeleteCall call) throws Exception {
    Path keystore = TlsTestSupport.localhostKeystore();
    AtomicReference<Headers> requestHeaders = new AtomicReference<>();
    server = TlsTestSupport.startHttpsServer(keystore, requestHeaders);

    String url = "https://localhost:" + server.getAddress().getPort() + "/rest/build-status";

    SSLContext original = SSLContext.getDefault();
    SSLContext.setDefault(TlsTestSupport.contextTrusting(keystore));
    try {
      BitBucketPPRApiResponse response = call.send(url);
      assertEquals(200, response.statusCode());
    } finally {
      SSLContext.setDefault(original);
    }
    return requestHeaders.get();
  }

  @FunctionalInterface
  private interface DeleteCall {
    BitBucketPPRApiResponse send(String url) throws Exception;
  }

  private static boolean indicatesCertPathFailure(Throwable throwable) {
    for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
      if (cause instanceof CertPathValidatorException
          || cause instanceof CertPathBuilderException) {
        return true;
      }
      String message = cause.getMessage();
      if (message != null && message.contains("PKIX")) {
        return true;
      }
    }
    return false;
  }
}
