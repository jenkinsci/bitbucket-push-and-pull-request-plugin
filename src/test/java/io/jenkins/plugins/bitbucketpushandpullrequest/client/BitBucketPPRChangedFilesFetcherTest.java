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

package io.jenkins.plugins.bitbucketpushandpullrequest.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.cloudbees.plugins.credentials.common.StandardCredentials;
import com.cloudbees.plugins.credentials.common.StandardUsernamePasswordCredentials;
import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import hudson.model.Item;
import hudson.plugins.git.GitSCM;
import hudson.plugins.git.UserRemoteConfig;
import io.jenkins.plugins.bitbucketpushandpullrequest.BitBucketPPRTrigger;
import io.jenkins.plugins.bitbucketpushandpullrequest.action.BitBucketPPRAction;
import io.jenkins.plugins.bitbucketpushandpullrequest.action.BitBucketPPRPullRequestAction;
import io.jenkins.plugins.bitbucketpushandpullrequest.action.BitBucketPPRPullRequestServerAction;
import io.jenkins.plugins.bitbucketpushandpullrequest.action.BitBucketPPRRepositoryAction;
import io.jenkins.plugins.bitbucketpushandpullrequest.action.BitBucketPPRServerRepositoryAction;
import io.jenkins.plugins.bitbucketpushandpullrequest.config.BitBucketPPRPluginConfig;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.BitBucketPPRHookEvent;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.BitBucketPPRPayload;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.cloud.BitBucketPPRCloudPayload;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.server.BitBucketPPRServerPayload;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class BitBucketPPRChangedFilesFetcherTest {

  private final List<HttpServer> servers = new ArrayList<>();

  @AfterEach
  void stopServers() {
    for (HttpServer s : servers) {
      s.stop(0);
    }
    servers.clear();
  }

  private HttpServer startServer() throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    servers.add(server);
    return server;
  }

  private static StandardUsernamePasswordCredentials userPassCredentials() {
    StandardUsernamePasswordCredentials credentials =
        mock(StandardUsernamePasswordCredentials.class, RETURNS_DEEP_STUBS);
    when(credentials.getUsername()).thenReturn("bb-user");
    when(credentials.getPassword().getPlainText()).thenReturn("bb-pass");
    return credentials;
  }

  private static GitSCM gitScm(String remoteUrl, String remoteCredentialsId) {
    return new GitSCM(
        List.of(new UserRemoteConfig(remoteUrl, "origin", null, remoteCredentialsId)),
        List.of(),
        null,
        null,
        List.of());
  }

  private static void sendJson(com.sun.net.httpserver.HttpExchange exchange, String json)
      throws IOException {
    byte[] body = json.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(200, body.length);
    try (OutputStream os = exchange.getResponseBody()) {
      os.write(body);
    }
  }

  private static List<String> manyPaths(int count) {
    return IntStream.range(0, count)
        .mapToObj(i -> "services/billing/src/main/java/com/example/billing/Component" + i + ".java")
        .toList();
  }

  private static BitBucketPPRPullRequestAction cloudPrAction(String payloadJson)
      throws Exception {
    BitBucketPPRPayload payload = new Gson().fromJson(payloadJson, BitBucketPPRCloudPayload.class);
    return new BitBucketPPRPullRequestAction(payload, mock(BitBucketPPRHookEvent.class));
  }

  private static BitBucketPPRRepositoryAction cloudPushAction(String payloadJson)
      throws Exception {
    BitBucketPPRPayload payload = new Gson().fromJson(payloadJson, BitBucketPPRCloudPayload.class);
    return new BitBucketPPRRepositoryAction(payload);
  }

  private static BitBucketPPRPullRequestServerAction serverPrAction(String payloadJson)
      throws Exception {
    BitBucketPPRPayload payload = new Gson().fromJson(payloadJson, BitBucketPPRServerPayload.class);
    return new BitBucketPPRPullRequestServerAction(payload, mock(BitBucketPPRHookEvent.class));
  }

  private static BitBucketPPRServerRepositoryAction serverPushAction(String payloadJson)
      throws Exception {
    BitBucketPPRPayload payload = new Gson().fromJson(payloadJson, BitBucketPPRServerPayload.class);
    return new BitBucketPPRServerRepositoryAction(payload);
  }

  private static BitBucketPPRChangedFilesFetcher fetcherWith(
      BitBucketPPRPluginConfig globalConfig,
      AtomicReference<String> credentialsIdSeen,
      AtomicReference<String> domainUrlSeen,
      AtomicInteger lookupCalls) {
    return fetcherWith("", globalConfig, credentialsIdSeen, domainUrlSeen, lookupCalls);
  }

  private static BitBucketPPRChangedFilesFetcher fetcherWith(
      String cloudApiBase,
      BitBucketPPRPluginConfig globalConfig,
      AtomicReference<String> credentialsIdSeen,
      AtomicReference<String> domainUrlSeen,
      AtomicInteger lookupCalls) {
    return new BitBucketPPRChangedFilesFetcher() {
      @Override
      String cloudApiBaseUrl() {
        return cloudApiBase;
      }

      @Override
      BitBucketPPRPluginConfig globalConfig() {
        return globalConfig;
      }

      @Override
      StandardCredentials lookupCredentials(String credentialsId, Item context, String domainUrl) {
        if (lookupCalls != null) {
          lookupCalls.incrementAndGet();
        }
        if (credentialsIdSeen != null) {
          credentialsIdSeen.set(credentialsId);
        }
        if (domainUrlSeen != null) {
          domainUrlSeen.set(domainUrl);
        }
        return userPassCredentials();
      }
    };
  }

  @Test
  void cloudPullRequestIgnoresPayloadDiffstatHrefAndUsesConfiguredScmRemoteForDomain()
      throws Exception {
    HttpServer evilServer = startServer();
    AtomicInteger evilHits = new AtomicInteger();
    evilServer.createContext(
        "/",
        ex -> {
          evilHits.incrementAndGet();
          sendJson(ex, "{\"values\":[]}");
        });
    evilServer.start();

    HttpServer apiServer = startServer();
    List<String> apiPaths = new CopyOnWriteArrayList<>();
    apiServer.createContext(
        "/",
        ex -> {
          apiPaths.add(ex.getRequestURI().getPath());
          sendJson(
              ex,
              "{\"values\":[{\"new\":{\"path\":\"java/Dockerfile\"},\"old\":{\"path\":\"java/Dockerfile\"}}]}");
        });
    apiServer.start();

    String evilBase = "http://127.0.0.1:" + evilServer.getAddress().getPort();
    String apiBase = "http://127.0.0.1:" + apiServer.getAddress().getPort();
    String configuredRemoteUrl = "https://bitbucket.org/my-workspace/my-repo.git";
    GitSCM scm = gitScm(configuredRemoteUrl, "scm-ignored-cred");

    String payloadJson =
        """
        {
          "repository": {
            "full_name": "my-workspace/my-repo",
            "links": {
              "html": {"href": "https://evil-html.example/my-workspace/my-repo"}
            }
          },
          "pullrequest": {
            "id": "42",
            "links": {
              "diffstat": {"href": "%s/steal-credentials"}
            }
          }
        }
        """
            .formatted(evilBase);

    BitBucketPPRAction action = cloudPrAction(payloadJson);
    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setCredentialsId("bb-cred");

    AtomicReference<String> credentialsIdSeen = new AtomicReference<>();
    AtomicReference<String> domainUrlSeen = new AtomicReference<>();
    BitBucketPPRChangedFilesFetcher fetcher =
        fetcherWith(apiBase, null, credentialsIdSeen, domainUrlSeen, null);

    List<String> files = fetcher.fetchChangedFiles(action, trigger, null, scm);

    assertEquals(0, evilHits.get(), "must never send a request to payload diffstat.href host");
    assertEquals(
        List.of("/repositories/my-workspace/my-repo/pullrequests/42/diffstat"), apiPaths);
    assertEquals("bb-cred", credentialsIdSeen.get());
    assertEquals(
        configuredRemoteUrl,
        domainUrlSeen.get(),
        "Cloud credential domain requirement must come from the job's configured SCM remote URL");
    assertEquals(List.of("java/Dockerfile"), files);
  }

  @Test
  void cloudDiffstatFollowsSameOriginNextLink() throws Exception {
    HttpServer apiServer = startServer();
    String apiBase = "http://127.0.0.1:" + apiServer.getAddress().getPort();
    List<String> apiRequests = new CopyOnWriteArrayList<>();

    apiServer.createContext(
        "/",
        ex -> {
          String target = ex.getRequestURI().toString();
          apiRequests.add(target);
          if (!target.contains("page=2")) {
            sendJson(
                ex,
                """
                {
                  "values": [{"new": {"path": "java/App.java"}}],
                  "next": "%s/repositories/my-workspace/my-repo/pullrequests/7/diffstat?page=2"
                }
                """
                    .formatted(apiBase));
          } else {
            sendJson(ex, "{\"values\": [{\"new\": {\"path\": \"java/Util.java\"}}]}");
          }
        });
    apiServer.start();

    String payloadJson =
        """
        {
          "repository": {"links": {"html": {"href": "https://bitbucket.org/my-workspace/my-repo"}}},
          "pullrequest": {"id": "7"}
        }
        """;
    BitBucketPPRAction action = cloudPrAction(payloadJson);

    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setCredentialsId("bb-cred");

    List<String> files =
        fetcherWith(apiBase, null, null, null, null)
            .fetchChangedFiles(
                action, trigger, null, gitScm("https://bitbucket.org/my-workspace/my-repo.git", null));

    assertEquals(2, apiRequests.size());
    assertEquals(List.of("java/App.java", "java/Util.java"), files);
  }

  @Test
  void cloudDiffstatPageWithManyFilesIsReadWhole() throws Exception {
    // Entry shape and page size of a real Bitbucket Cloud diffstat: 500 files per page.
    List<String> paths = manyPaths(500);
    String page =
        paths.stream()
            .map(
                path ->
                    """
                    {"type": "diffstat", "status": "modified", "lines_added": 1, "lines_removed": 1,
                     "old": {"path": "%1$s", "type": "commit_file", "escaped_path": "%1$s",
                       "links": {"self": {"href": "https://api.bitbucket.org/2.0/repositories/my-workspace/my-repo/src/1111111111111111111111111111111111111111/%1$s"}}},
                     "new": {"path": "%1$s", "type": "commit_file", "escaped_path": "%1$s",
                       "links": {"self": {"href": "https://api.bitbucket.org/2.0/repositories/my-workspace/my-repo/src/2222222222222222222222222222222222222222/%1$s"}}}}
                    """
                        .formatted(path))
            .collect(Collectors.joining(",", "{\"values\": [", "], \"pagelen\": 500, \"page\": 1}"));
    HttpServer apiServer = startServer();
    apiServer.createContext("/", ex -> sendJson(ex, page));
    apiServer.start();

    BitBucketPPRAction action =
        cloudPrAction(
            """
            {
              "repository": {"links": {"html": {"href": "https://bitbucket.org/my-workspace/my-repo"}}},
              "pullrequest": {"id": "7"}
            }
            """);
    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setCredentialsId("bb-cred");

    List<String> files =
        fetcherWith("http://127.0.0.1:" + apiServer.getAddress().getPort(), null, null, null, null)
            .fetchChangedFiles(
                action, trigger, null, gitScm("https://bitbucket.org/my-workspace/my-repo.git", null));

    assertNotNull(files, "a page larger than the log budget must still be parsed");
    assertEquals(paths, files);
  }

  @Test
  void cloudDiffstatBlocksCrossOriginNextLinkAndReturnsNullInsteadOfPartialList()
      throws Exception {
    HttpServer evilServer = startServer();
    AtomicInteger evilHits = new AtomicInteger();
    evilServer.createContext(
        "/",
        ex -> {
          evilHits.incrementAndGet();
          sendJson(ex, "{\"values\":[{\"new\":{\"path\":\"evil/secret.txt\"}}]}");
        });
    evilServer.start();

    HttpServer apiServer = startServer();
    String apiBase = "http://127.0.0.1:" + apiServer.getAddress().getPort();
    String evilBase = "http://127.0.0.1:" + evilServer.getAddress().getPort();
    List<String> apiRequests = new CopyOnWriteArrayList<>();

    apiServer.createContext(
        "/",
        ex -> {
          String target = ex.getRequestURI().toString();
          apiRequests.add(target);
          if (!target.contains("page=2")) {
            sendJson(
                ex,
                """
                {
                  "values": [{"new": {"path": "java/App.java"}}],
                  "next": "%s/repositories/my-workspace/my-repo/pullrequests/7/diffstat?page=2"
                }
                """
                    .formatted(apiBase));
          } else {
            sendJson(
                ex,
                """
                {
                  "values": [{"new": {"path": "java/Util.java"}}],
                  "next": "%s/steal-page-3"
                }
                """
                    .formatted(evilBase));
          }
        });
    apiServer.start();

    String payloadJson =
        """
        {
          "repository": {"links": {"html": {"href": "https://bitbucket.org/my-workspace/my-repo"}}},
          "pullrequest": {"id": "7"}
        }
        """;
    BitBucketPPRAction action = cloudPrAction(payloadJson);

    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setCredentialsId("bb-cred");

    List<String> files =
        fetcherWith(apiBase, null, null, null, null)
            .fetchChangedFiles(
                action, trigger, null, gitScm("https://bitbucket.org/my-workspace/my-repo.git", null));

    assertEquals(0, evilHits.get(), "cross-origin next link must never be requested");
    assertEquals(2, apiRequests.size());
    assertNull(files, "aborted pagination must return null rather than a partial list");
  }

  @Test
  void cloudDiffstatReturnsNullWhenMaxPagesReachedWithMorePagesRemaining() throws Exception {
    HttpServer apiServer = startServer();
    String apiBase = "http://127.0.0.1:" + apiServer.getAddress().getPort();
    apiServer.createContext(
        "/",
        ex ->
            sendJson(
                ex,
                """
                {
                  "values": [{"new": {"path": "java/File1.java"}}],
                  "next": "%s/repositories/my-workspace/my-repo/pullrequests/9/diffstat?page=2"
                }
                """
                    .formatted(apiBase)));
    apiServer.start();

    String payloadJson =
        """
        {
          "repository": {"links": {"html": {"href": "https://bitbucket.org/my-workspace/my-repo"}}},
          "pullrequest": {"id": "9"}
        }
        """;
    BitBucketPPRAction action = cloudPrAction(payloadJson);
    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setCredentialsId("bb-cred");
    GitSCM scm = gitScm("https://bitbucket.org/my-workspace/my-repo.git", null);

    BitBucketPPRChangedFilesFetcher maxPagesFetcher =
        new BitBucketPPRChangedFilesFetcher(1) {
          @Override
          String cloudApiBaseUrl() {
            return apiBase;
          }

          @Override
          BitBucketPPRPluginConfig globalConfig() {
            return null;
          }

          @Override
          StandardCredentials lookupCredentials(
              String credentialsId, Item context, String domainUrl) {
            return userPassCredentials();
          }
        };
    assertNull(maxPagesFetcher.fetchChangedFiles(action, trigger, null, scm));
  }

  @Test
  void doesNotFallBackToScmRemoteCredential() throws Exception {
    HttpServer apiServer = startServer();
    AtomicInteger apiHits = new AtomicInteger();
    apiServer.createContext(
        "/",
        ex -> {
          apiHits.incrementAndGet();
          sendJson(ex, "{\"values\":[]}");
        });
    apiServer.start();
    String apiBase = "http://127.0.0.1:" + apiServer.getAddress().getPort();

    // Job has a credential ONLY on its GitSCM remote, none on trigger or global config.
    GitSCM scmWithCredential =
        gitScm("https://bitbucket.org/my-workspace/my-repo.git", "scm-only-cred");
    assertEquals("scm-only-cred", scmWithCredential.getUserRemoteConfigs().get(0).getCredentialsId());

    String payloadJson =
        """
        {
          "repository": {"links": {"html": {"href": "https://bitbucket.org/my-workspace/my-repo"}}},
          "pullrequest": {"id": "12"}
        }
        """;
    BitBucketPPRAction action = cloudPrAction(payloadJson);

    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    BitBucketPPRPluginConfig emptyGlobal = mock(BitBucketPPRPluginConfig.class);
    when(emptyGlobal.getCredentialsId()).thenReturn("");

    AtomicInteger lookupCalls = new AtomicInteger();
    BitBucketPPRChangedFilesFetcher fetcher =
        fetcherWith(apiBase, emptyGlobal, null, null, lookupCalls);

    List<String> files = fetcher.fetchChangedFiles(action, trigger, null, scmWithCredential);

    assertNull(files);
    assertEquals(
        0,
        lookupCalls.get(),
        "must not perform a credential lookup without trigger/global credentialsId");
    assertEquals(
        0, apiHits.get(), "must not make an API request without trigger/global credentialsId");
  }

  @Test
  void cloudPushWithTruncatedCommitsUsesNewDotDotOldCommitRange() throws Exception {
    HttpServer apiServer = startServer();
    List<String> requestedPaths = new CopyOnWriteArrayList<>();
    apiServer.createContext(
        "/",
        ex -> {
          String path = ex.getRequestURI().getPath();
          requestedPaths.add(path);
          if (path.endsWith("/2222bbbb..1111aaaa")) {
            sendJson(ex, "{\"values\":[{\"new\":{\"path\":\"java/OlderCommitFile.java\"}}]}");
          } else {
            sendJson(ex, "{\"values\":[]}");
          }
        });
    apiServer.start();
    String apiBase = "http://127.0.0.1:" + apiServer.getAddress().getPort();

    String payloadJson =
        """
        {
          "repository": {"links": {"html": {"href": "https://bitbucket.org/my-workspace/my-repo"}}},
          "push": {
            "changes": [
              {
                "truncated": true,
                "old": {"type": "branch", "name": "main", "target": {"hash": "1111aaaa"}},
                "new": {"type": "branch", "name": "main", "target": {"hash": "2222bbbb"}},
                "commits": [
                  {"hash": "9999ffff"}
                ]
              }
            ]
          }
        }
        """;

    BitBucketPPRAction action = cloudPushAction(payloadJson);
    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setCredentialsId("bb-cred");

    List<String> files =
        fetcherWith(apiBase, null, null, null, null)
            .fetchChangedFiles(
                action, trigger, null, gitScm("https://bitbucket.org/my-workspace/my-repo.git", null));

    assertEquals(
        List.of("/repositories/my-workspace/my-repo/diffstat/2222bbbb..1111aaaa"), requestedPaths);
    assertEquals(List.of("java/OlderCommitFile.java"), files);
  }

  @Test
  void cloudPushBranchCreationReturnsNullWithoutRequest() throws Exception {
    HttpServer apiServer = startServer();
    AtomicInteger apiHits = new AtomicInteger();
    apiServer.createContext(
        "/",
        ex -> {
          apiHits.incrementAndGet();
          sendJson(ex, "{\"values\":[]}");
        });
    apiServer.start();
    String apiBase = "http://127.0.0.1:" + apiServer.getAddress().getPort();

    String payloadJson =
        """
        {
          "repository": {"links": {"html": {"href": "https://bitbucket.org/my-workspace/my-repo"}}},
          "push": {
            "changes": [
              {
                "created": true,
                "truncated": false,
                "old": null,
                "new": {"type": "branch", "name": "feature", "target": {"hash": "3333cccc"}},
                "commits": [{"hash": "3333cccc"}]
              }
            ]
          }
        }
        """;

    BitBucketPPRAction action = cloudPushAction(payloadJson);
    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setCredentialsId("bb-cred");

    List<String> files =
        fetcherWith(apiBase, null, null, null, null)
            .fetchChangedFiles(
                action, trigger, null, gitScm("https://bitbucket.org/my-workspace/my-repo.git", null));

    assertNull(files, "branch creation must return null so the build is scheduled");
    assertEquals(0, apiHits.get());
  }

  @Test
  void serverPullRequestFetchesPaginatedChangesUsingResolvedConfigPair() throws Exception {
    HttpServer server = startServer();
    List<String> requests = new CopyOnWriteArrayList<>();
    server.createContext(
        "/",
        ex -> {
          String uri = ex.getRequestURI().toString();
          requests.add(uri);
          if (!uri.contains("start=")) {
            sendJson(
                ex,
                """
                {
                  "size": 1,
                  "limit": 1000,
                  "isLastPage": false,
                  "nextPageStart": 1,
                  "values": [
                    {"path": {"toString": "java/First.java"}, "type": "MODIFY"}
                  ]
                }
                """);
          } else {
            sendJson(
                ex,
                """
                {
                  "size": 1,
                  "limit": 1000,
                  "isLastPage": true,
                  "values": [
                    {"srcPath": {"toString": "old/Second.java"}, "path": {"toString": "java/Second.java"}, "type": "MOVE"}
                  ]
                }
                """);
          }
        });
    server.start();
    String serverBase = "http://127.0.0.1:" + server.getAddress().getPort();

    String payloadJson =
        """
        {
          "pullRequest": {
            "id": 42,
            "toRef": {
              "repository": {
                "slug": "my-repo",
                "project": {"key": "PROJ"},
                "links": {"clone": [{"name": "https", "href": "https://bb.example/scm/proj/my-repo.git"}]}
              }
            }
          }
        }
        """;
    BitBucketPPRPullRequestServerAction action = serverPrAction(payloadJson);

    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setPropagationUrl(serverBase);
    trigger.setCredentialsId("server-cred");

    AtomicReference<String> credIdSeen = new AtomicReference<>();
    AtomicReference<String> domainUrlSeen = new AtomicReference<>();
    List<String> files =
        fetcherWith(null, credIdSeen, domainUrlSeen, null)
            .fetchChangedFiles(action, trigger, null, null);

    assertEquals("", action.getPropagationUrl(), "fetcher must not mutate action propagationUrl");
    assertEquals("server-cred", credIdSeen.get());
    assertEquals(serverBase, domainUrlSeen.get());
    assertEquals(
        List.of(
            "/rest/api/1.0/projects/PROJ/repos/my-repo/pull-requests/42/changes?limit=1000",
            "/rest/api/1.0/projects/PROJ/repos/my-repo/pull-requests/42/changes?limit=1000&start=1"),
        requests);
    assertEquals(List.of("java/First.java", "old/Second.java", "java/Second.java"), files);
  }

  @Test
  void serverChangesPageWithManyFilesIsReadWhole() throws Exception {
    // 1000 entries is the page size the plugin asks for (limit=1000).
    List<String> paths = manyPaths(1000);
    String page =
        paths.stream()
            .map(
                path ->
                    """
                    {"contentId": "2222222222222222222222222222222222222222",
                     "fromContentId": "1111111111111111111111111111111111111111",
                     "path": {"components": ["%1$s"], "name": "%1$s", "toString": "%1$s"},
                     "executable": false, "type": "MODIFY", "nodeType": "FILE",
                     "links": {"self": [{"href": "https://bb.example/projects/PROJ/repos/my-repo/pull-requests/42/diff#%1$s"}]}}
                    """
                        .formatted(path))
            .collect(
                Collectors.joining(
                    ",", "{\"size\": 1000, \"limit\": 1000, \"isLastPage\": true, \"values\": [", "]}"));
    HttpServer server = startServer();
    server.createContext("/", ex -> sendJson(ex, page));
    server.start();

    BitBucketPPRAction action =
        serverPrAction(
            """
            {
              "pullRequest": {
                "id": 42,
                "toRef": {
                  "repository": {
                    "slug": "my-repo",
                    "project": {"key": "PROJ"},
                    "links": {"clone": [{"name": "https", "href": "https://bb.example/scm/proj/my-repo.git"}]}
                  }
                }
              }
            }
            """);
    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setPropagationUrl("http://127.0.0.1:" + server.getAddress().getPort());
    trigger.setCredentialsId("server-cred");

    List<String> files =
        fetcherWith(null, null, null, null).fetchChangedFiles(action, trigger, null, null);

    assertNotNull(files, "a page larger than the log budget must still be parsed");
    assertEquals(paths, files);
  }

  @Test
  void serverPushFetchesPaginatedChangesAndReturnsEmptyListOnCompleteEmptyAnswer()
      throws Exception {
    HttpServer server = startServer();
    List<String> requests = new CopyOnWriteArrayList<>();
    server.createContext(
        "/",
        ex -> {
          String uri = ex.getRequestURI().toString();
          requests.add(uri);
          if (uri.contains("/commits/empty222/")) {
            sendJson(ex, "{\"size\": 0, \"isLastPage\": true, \"values\": []}");
          } else if (!uri.contains("start=")) {
            sendJson(
                ex,
                """
                {
                  "size": 1,
                  "isLastPage": false,
                  "nextPageStart": 1,
                  "values": [{"path": {"toString": "java/One.java"}}]
                }
                """);
          } else {
            sendJson(
                ex,
                """
                {
                  "size": 1,
                  "isLastPage": true,
                  "values": [{"path": {"toString": "java/Two.java"}}]
                }
                """);
          }
        });
    server.start();
    String serverBase = "http://127.0.0.1:" + server.getAddress().getPort();

    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    BitBucketPPRPluginConfig globalConfig = mock(BitBucketPPRPluginConfig.class);
    when(globalConfig.getPropagationUrl()).thenReturn(serverBase);
    when(globalConfig.getCredentialsId()).thenReturn("global-server-cred");

    BitBucketPPRChangedFilesFetcher fetcher = fetcherWith(globalConfig, null, null, null);

    String pushJson =
        """
        {
          "repository": {
            "slug": "my-repo",
            "project": {"key": "PROJ"},
            "links": {"clone": [{"name": "https", "href": "https://bb.example/scm/proj/my-repo.git"}]}
          },
          "changes": [
            {
              "refId": "refs/heads/main",
              "ref": {"displayId": "main", "type": "BRANCH"},
              "fromHash": "aaa111",
              "toHash": "bbb222",
              "type": "UPDATE"
            }
          ]
        }
        """;
    List<String> files = fetcher.fetchChangedFiles(serverPushAction(pushJson), trigger, null, null);
    assertEquals(
        List.of(
            "/rest/api/1.0/projects/PROJ/repos/my-repo/commits/bbb222/changes?limit=1000&since=aaa111",
            "/rest/api/1.0/projects/PROJ/repos/my-repo/commits/bbb222/changes?limit=1000&since=aaa111&start=1"),
        requests);
    assertEquals(List.of("java/One.java", "java/Two.java"), files);

    String emptyPushJson =
        """
        {
          "repository": {
            "slug": "my-repo",
            "project": {"key": "PROJ"},
            "links": {"clone": [{"name": "https", "href": "https://bb.example/scm/proj/my-repo.git"}]}
          },
          "changes": [
            {
              "refId": "refs/heads/main",
              "ref": {"displayId": "main", "type": "BRANCH"},
              "fromHash": "empty111",
              "toHash": "empty222",
              "type": "UPDATE"
            }
          ]
        }
        """;
    List<String> emptyFiles =
        fetcher.fetchChangedFiles(serverPushAction(emptyPushJson), trigger, null, null);
    assertNotNull(emptyFiles, "complete empty Server push response must return empty list, not null");
    assertTrue(emptyFiles.isEmpty());
  }

  @Test
  void serverPushBranchCreationReturnsNullWithoutRequest() throws Exception {
    HttpServer server = startServer();
    AtomicInteger hits = new AtomicInteger();
    server.createContext(
        "/",
        ex -> {
          hits.incrementAndGet();
          sendJson(ex, "{\"isLastPage\": true, \"values\": []}");
        });
    server.start();
    String serverBase = "http://127.0.0.1:" + server.getAddress().getPort();

    String pushJson =
        """
        {
          "repository": {
            "slug": "my-repo",
            "project": {"key": "PROJ"},
            "links": {"clone": [{"name": "https", "href": "https://bb.example/scm/proj/my-repo.git"}]}
          },
          "changes": [
            {
              "refId": "refs/heads/feature",
              "ref": {"displayId": "feature", "type": "BRANCH"},
              "fromHash": "0000000000000000000000000000000000000000",
              "toHash": "bbb222",
              "type": "ADD"
            }
          ]
        }
        """;
    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setPropagationUrl(serverBase);
    trigger.setCredentialsId("server-cred");

    assertNull(
        fetcherWith(null, null, null, null)
            .fetchChangedFiles(serverPushAction(pushJson), trigger, null, null));
    assertEquals(0, hits.get());
  }

  @Test
  void serverGlobalPropagationUrlAndTriggerOnlyCredentialPerformsNoLookupOrRequest()
      throws Exception {
    HttpServer server = startServer();
    AtomicInteger hits = new AtomicInteger();
    server.createContext(
        "/",
        ex -> {
          hits.incrementAndGet();
          sendJson(ex, "{\"isLastPage\": true, \"values\": []}");
        });
    server.start();
    String serverBase = "http://127.0.0.1:" + server.getAddress().getPort();

    String payloadJson =
        """
        {
          "pullRequest": {
            "id": 9,
            "toRef": {
              "repository": {
                "slug": "my-repo",
                "project": {"key": "PROJ"},
                "links": {"clone": [{"name": "https", "href": "https://bb.example/scm/proj/my-repo.git"}]}
              }
            }
          }
        }
        """;

    // Propagation URL set only globally; credential set only on the trigger.
    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setCredentialsId("trigger-only-cred");

    BitBucketPPRPluginConfig globalConfig = mock(BitBucketPPRPluginConfig.class);
    when(globalConfig.getPropagationUrl()).thenReturn(serverBase);
    when(globalConfig.getCredentialsId()).thenReturn("");

    AtomicInteger lookupCalls = new AtomicInteger();
    BitBucketPPRChangedFilesFetcher fetcher = fetcherWith(globalConfig, null, null, lookupCalls);

    assertNull(fetcher.fetchChangedFiles(serverPrAction(payloadJson), trigger, null, null));
    assertEquals(0, lookupCalls.get(), "mismatched trigger/global pair must perform no lookup");
    assertEquals(0, hits.get(), "mismatched trigger/global pair must perform no request");
  }

  @Test
  void serverChangesReturnsNullWhenMaxPagesReachedOrNextPageStartMissing() throws Exception {
    HttpServer server = startServer();
    server.createContext(
        "/",
        ex -> {
          if (ex.getRequestURI().getPath().contains("/pull-requests/16/")) {
            sendJson(
                ex,
                """
                {
                  "size": 1,
                  "isLastPage": false,
                  "values": [{"path": {"toString": "java/First.java"}}]
                }
                """);
          } else {
            sendJson(
                ex,
                """
                {
                  "size": 1,
                  "isLastPage": false,
                  "nextPageStart": 1,
                  "values": [{"path": {"toString": "java/First.java"}}]
                }
                """);
          }
        });
    server.start();
    String serverBase = "http://127.0.0.1:" + server.getAddress().getPort();

    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());
    trigger.setPropagationUrl(serverBase);
    trigger.setCredentialsId("server-cred");

    String pr15Json =
        """
        {
          "pullRequest": {
            "id": 15,
            "toRef": {
              "repository": {
                "slug": "my-repo",
                "project": {"key": "PROJ"},
                "links": {"clone": [{"name": "https", "href": "https://bb.example/scm/proj/my-repo.git"}]}
              }
            }
          }
        }
        """;
    BitBucketPPRChangedFilesFetcher maxPagesFetcher =
        new BitBucketPPRChangedFilesFetcher(1) {
          @Override
          BitBucketPPRPluginConfig globalConfig() {
            return null;
          }

          @Override
          StandardCredentials lookupCredentials(
              String credentialsId, Item context, String domainUrl) {
            return userPassCredentials();
          }
        };
    assertNull(maxPagesFetcher.fetchChangedFiles(serverPrAction(pr15Json), trigger, null, null));

    String pr16Json = pr15Json.replace("\"id\": 15", "\"id\": 16");
    assertNull(
        fetcherWith(null, null, null, null)
            .fetchChangedFiles(serverPrAction(pr16Json), trigger, null, null),
        "missing nextPageStart when isLastPage is false must return null");
  }

  @Test
  void isSameOriginChecksSchemeHostAndEffectivePort() {
    assertTrue(
        BitBucketPPRChangedFilesFetcher.isSameOrigin(
            "https://api.bitbucket.org/2.0/repositories/a/b/diffstat",
            "https://api.bitbucket.org:443/2.0/repositories/a/b/diffstat?page=2"));
    assertFalse(
        BitBucketPPRChangedFilesFetcher.isSameOrigin(
            "https://api.bitbucket.org/2.0/repositories/a/b/diffstat",
            "http://api.bitbucket.org/2.0/repositories/a/b/diffstat?page=2"));
    assertFalse(
        BitBucketPPRChangedFilesFetcher.isSameOrigin(
            "https://api.bitbucket.org/2.0/repositories/a/b/diffstat",
            "https://evil.example/2.0/repositories/a/b/diffstat?page=2"));
    assertFalse(
        BitBucketPPRChangedFilesFetcher.isSameOrigin(
            "https://api.bitbucket.org/2.0/repositories/a/b/diffstat",
            "https://api.bitbucket.org:8443/2.0/repositories/a/b/diffstat?page=2"));
  }

  @Test
  void parseCloudDiffstatCollectsNewAndOldPaths() {
    String json =
        """
        {
          "pagelen": 500,
          "values": [
            {
              "type": "diffstat",
              "status": "modified",
              "old": {"path": "java/Dockerfile", "type": "commit_file"},
              "new": {"path": "java/Dockerfile", "type": "commit_file"}
            },
            {
              "type": "diffstat",
              "status": "removed",
              "old": {"path": "python/Dockerfile", "type": "commit_file"},
              "new": {"path": null, "type": "commit_file"}
            },
            {
              "type": "diffstat",
              "status": "renamed",
              "old": {"path": "old/App.java", "type": "commit_file"},
              "new": {"path": "src/main/App.java", "type": "commit_file"}
            }
          ],
          "page": 1,
          "size": 3
        }
        """;

    assertEquals(
        List.of("java/Dockerfile", "python/Dockerfile", "src/main/App.java", "old/App.java"),
        BitBucketPPRChangedFilesFetcher.parseCloudDiffstat(json));
  }

  @Test
  void parseServerChangesCollectsPathAndSourcePath() {
    String json =
        """
        {
          "size": 2,
          "limit": 25,
          "isLastPage": true,
          "values": [
            {
              "path": {"toString": "new/path/to/file.txt", "name": "file.txt"},
              "srcPath": {"toString": "path/to/file.txt", "name": "file.txt"},
              "type": "MOVE",
              "nodeType": "FILE"
            },
            {
              "path": {"toString": "java/Dockerfile", "name": "Dockerfile"},
              "type": "ADD",
              "nodeType": "FILE"
            }
          ],
          "start": 0
        }
        """;

    assertEquals(
        List.of("path/to/file.txt", "new/path/to/file.txt", "java/Dockerfile"),
        BitBucketPPRChangedFilesFetcher.parseServerChanges(json));
  }
}
