/*******************************************************************************
 * The MIT License
 *
 * Copyright (C) 2018-2025, Christian Del Monte.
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

package io.jenkins.plugins.bitbucketpushandpullrequest.action;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gson.Gson;
import io.jenkins.plugins.bitbucketpushandpullrequest.client.BitBucketPPRClientType;
import io.jenkins.plugins.bitbucketpushandpullrequest.config.BitBucketPPRPluginConfig;
import io.jenkins.plugins.bitbucketpushandpullrequest.exception.BitBucketPPRPayloadPropertyNotFoundException;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.BitBucketPPRHookEvent;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.BitBucketPPRPayload;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.server.BitBucketPPRServerClone;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.server.BitBucketPPRServerPayload;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class BitBucketPPRPullRequestServerActionTest {

  @Test
  void testBaseUrlSet() throws Exception {
    try (MockedStatic<BitBucketPPRPluginConfig> config =
        Mockito.mockStatic(BitBucketPPRPluginConfig.class)) {
      BitBucketPPRPluginConfig c = mock(BitBucketPPRPluginConfig.class);
      config.when(BitBucketPPRPluginConfig::getInstance).thenReturn(c);

      BitBucketPPRPayload payloadMock = mock(BitBucketPPRPayload.class, RETURNS_DEEP_STUBS);
      List<BitBucketPPRServerClone> clones = new ArrayList<>();
      BitBucketPPRServerClone mockServerClone = mock(BitBucketPPRServerClone.class);
      when(mockServerClone.getName()).thenReturn("ssh");
      when(mockServerClone.getHref())
          .thenReturn("ssh://git@example.org/some-namespace/some-repo.git");
      clones.add(mockServerClone);
      when(payloadMock.getServerRepository().getLinks().getCloneProperty()).thenReturn(
          clones);

      BitBucketPPRHookEvent bitbucketEvent = mock(BitBucketPPRHookEvent.class);
      when(bitbucketEvent.getAction()).thenReturn("created");
      BitBucketPPRPullRequestServerAction bitBucketPPRPullRequestServerAction =
          new BitBucketPPRPullRequestServerAction(payloadMock, bitbucketEvent);
      // The resolved notification base is set on the action at the sink; simulate that here.
      bitBucketPPRPullRequestServerAction.setPropagationUrl("https://example.org");

      assertDoesNotThrow(bitBucketPPRPullRequestServerAction::getCommitLink);
    }
  }

  @Test
  void constructorThrowsWhenServerPullRequestMissing() {
    // A malformed/truncated webhook body can deserialize to a payload whose server 'pullRequest'
    // property is null. The constructor must reject it with a clear, checked exception instead
    // of throwing a cryptic NullPointerException downstream (issue #384).
    try (MockedStatic<BitBucketPPRPluginConfig> config =
        Mockito.mockStatic(BitBucketPPRPluginConfig.class)) {
      BitBucketPPRPluginConfig c = mock(BitBucketPPRPluginConfig.class);
      config.when(BitBucketPPRPluginConfig::getInstance).thenReturn(c);
      BitBucketPPRPayload payloadMock = mock(BitBucketPPRPayload.class);
      when(payloadMock.getServerPullRequest()).thenReturn(null);
      BitBucketPPRHookEvent event = mock(BitBucketPPRHookEvent.class);
      assertThrows(BitBucketPPRPayloadPropertyNotFoundException.class,
          () -> new BitBucketPPRPullRequestServerAction(payloadMock, event));
    }
  }

  @Test
  void testGetMergeCommit() throws Exception {
    try (MockedStatic<BitBucketPPRPluginConfig> config =
        Mockito.mockStatic(BitBucketPPRPluginConfig.class)) {
      BitBucketPPRPluginConfig c = mock(BitBucketPPRPluginConfig.class);
      config.when(BitBucketPPRPluginConfig::getInstance).thenReturn(c);
      BitBucketPPRPayload payloadMock = mock(BitBucketPPRPayload.class, RETURNS_DEEP_STUBS);
      when(payloadMock.getServerPullRequest().getProperties().getMergeCommit()
          .getId()).thenReturn("123456");
      BitBucketPPRHookEvent event = mock(BitBucketPPRHookEvent.class);
      when(event.getAction()).thenReturn("merged");
      BitBucketPPRPullRequestServerAction action =
          new BitBucketPPRPullRequestServerAction(payloadMock, event);
      assertEquals("123456", action.getLatestCommit());
    }
  }

  @Test
  void getCommitLinkOmitsThePortWhenTheBaseUrlHasNone() throws Exception {
    // A portless base URL must not grow a "host:-1" authority; URL.toString() omits the default
    // port, so the commit link keeps a clean host.
    assertEquals("http://bitbucket.example.org/rest/build-status/1.0/commits/123456",
        commitLinkFor("http://bitbucket.example.org"));
  }

  @Test
  void getCommitLinkKeepsAnExplicitPort() throws Exception {
    assertEquals("http://bitbucket.example.org:7990/rest/build-status/1.0/commits/123456",
        commitLinkFor("http://bitbucket.example.org:7990"));
  }

  @Test
  void getCommitLinkPreservesTheConfiguredContextPath() throws Exception {
    // When the configured Bitbucket base carries a context path (e.g. behind a reverse proxy), the
    // REST path must be appended to that base, not to the bare origin.
    assertEquals("https://bitbucket.example.com/bitbucket/rest/build-status/1.0/commits/123456",
        commitLinkFor("https://bitbucket.example.com/bitbucket"));
  }

  @Test
  void getCommitLinkNormalisesATrailingSlashOnTheConfiguredBase() throws Exception {
    assertEquals("https://bitbucket.example.com/bitbucket/rest/build-status/1.0/commits/123456",
        commitLinkFor("https://bitbucket.example.com/bitbucket/"));
  }

  // Stub the global configuration required while constructing the action; the propagation URL
  // exercised by these tests is then set directly on the action instance.
  private static String commitLinkFor(String propagationUrl) throws Exception {
    try (MockedStatic<BitBucketPPRPluginConfig> config =
        Mockito.mockStatic(BitBucketPPRPluginConfig.class)) {
      BitBucketPPRPluginConfig c = mock(BitBucketPPRPluginConfig.class);
      config.when(BitBucketPPRPluginConfig::getInstance).thenReturn(c);
      BitBucketPPRPayload payloadMock = mock(BitBucketPPRPayload.class, RETURNS_DEEP_STUBS);
      when(payloadMock.getServerPullRequest().getProperties().getMergeCommit()
          .getId()).thenReturn("123456");
      BitBucketPPRHookEvent event = mock(BitBucketPPRHookEvent.class);
      when(event.getAction()).thenReturn("merged");
      BitBucketPPRPullRequestServerAction action =
          new BitBucketPPRPullRequestServerAction(payloadMock, event);
      action.setPropagationUrl(propagationUrl);
      return action.getCommitLink();
    }
  }

  @Test
  void testScmUrlsIncludeFromRefForForkedPR() throws Exception {
    try (MockedStatic<BitBucketPPRPluginConfig> config =
        Mockito.mockStatic(BitBucketPPRPluginConfig.class)) {
      BitBucketPPRPluginConfig c = mock(BitBucketPPRPluginConfig.class);
      config.when(BitBucketPPRPluginConfig::getInstance).thenReturn(c);

      BitBucketPPRPayload payloadMock = mock(BitBucketPPRPayload.class, RETURNS_DEEP_STUBS);

      // toRef clones (target repo)
      List<BitBucketPPRServerClone> toClones = new ArrayList<>();
      BitBucketPPRServerClone toHttpClone = mock(BitBucketPPRServerClone.class);
      when(toHttpClone.getName()).thenReturn("https");
      when(toHttpClone.getHref()).thenReturn("https://bitbucket.example.org/scm/target/repo.git");
      toClones.add(toHttpClone);
      when(payloadMock.getServerPullRequest().getToRef().getRepository().getLinks()
          .getCloneProperty()).thenReturn(toClones);

      // fromRef clones (fork repo - different URL)
      List<BitBucketPPRServerClone> fromClones = new ArrayList<>();
      BitBucketPPRServerClone fromHttpClone = mock(BitBucketPPRServerClone.class);
      when(fromHttpClone.getName()).thenReturn("https");
      when(fromHttpClone.getHref()).thenReturn("https://bitbucket.example.org/scm/fork/repo.git");
      fromClones.add(fromHttpClone);
      BitBucketPPRServerClone fromSshClone = mock(BitBucketPPRServerClone.class);
      when(fromSshClone.getName()).thenReturn("ssh");
      when(fromSshClone.getHref()).thenReturn("ssh://git@bitbucket.example.org/fork/repo.git");
      fromClones.add(fromSshClone);
      when(payloadMock.getServerPullRequest().getFromRef().getRepository().getLinks()
          .getCloneProperty()).thenReturn(fromClones);

      BitBucketPPRHookEvent bitbucketEvent = mock(BitBucketPPRHookEvent.class);
      when(bitbucketEvent.getAction()).thenReturn("created");
      BitBucketPPRPullRequestServerAction action =
          new BitBucketPPRPullRequestServerAction(payloadMock, bitbucketEvent);

      List<String> scmUrls = action.getScmUrls();
      assertTrue(scmUrls.contains("https://bitbucket.example.org/scm/target/repo.git"));
      assertTrue(scmUrls.contains("https://bitbucket.example.org/scm/fork/repo.git"));
      assertTrue(scmUrls.contains("ssh://git@bitbucket.example.org/fork/repo.git"));
      assertEquals(3, scmUrls.size());
    }
  }

  @Test
  void getChangedFilesLinksUsesToRefRepositoryAndPreservesContextPath() throws Exception {
    String payloadJson =
        """
        {
          "pullRequest": {
            "id": 42,
            "fromRef": {
              "repository": {
                "slug": "fork-repo",
                "project": {"key": "FORK"},
                "links": {"clone": [{"name": "https", "href": "https://bb.example/scm/fork/fork-repo.git"}]}
              }
            },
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
    BitBucketPPRPayload payload = new Gson().fromJson(payloadJson, BitBucketPPRServerPayload.class);
    BitBucketPPRPullRequestServerAction action =
        new BitBucketPPRPullRequestServerAction(payload, mock(BitBucketPPRHookEvent.class));

    assertEquals(BitBucketPPRClientType.SERVER, action.getClientType());
    assertEquals(
        List.of(
            "https://bitbucket.example.com/bitbucket/rest/api/1.0/projects/PROJ/repos/my-repo/pull-requests/42/changes?limit=1000"),
        action.getChangedFilesLinks("https://bitbucket.example.com/bitbucket/"));
    assertEquals("", action.getPropagationUrl());
  }

  @Test
  void getChangedFilesLinksRejectsInvalidPathSegments() throws Exception {
    String payloadJson =
        """
        {
          "pullRequest": {
            "id": 42,
            "toRef": {
              "repository": {
                "slug": "my-repo",
                "project": {"key": "../PROJ"},
                "links": {"clone": [{"name": "https", "href": "https://bb.example/scm/proj/my-repo.git"}]}
              }
            }
          }
        }
        """;
    BitBucketPPRPayload payload = new Gson().fromJson(payloadJson, BitBucketPPRServerPayload.class);
    BitBucketPPRPullRequestServerAction action =
        new BitBucketPPRPullRequestServerAction(payload, mock(BitBucketPPRHookEvent.class));

    assertNull(action.getChangedFilesLinks("https://bitbucket.example.com"));
  }
}
