/*******************************************************************************
 * The MIT License
 *
 * Copyright (C) 2018-2025, Christian Del Monte.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 ******************************************************************************/

package io.jenkins.plugins.bitbucketpushandpullrequest.action;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gson.Gson;
import io.jenkins.plugins.bitbucketpushandpullrequest.client.BitBucketPPRClientType;
import io.jenkins.plugins.bitbucketpushandpullrequest.config.BitBucketPPRPluginConfig;
import io.jenkins.plugins.bitbucketpushandpullrequest.exception.BitBucketPPRPayloadPropertyNotFoundException;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.BitBucketPPRPayload;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.cloud.BitBucketPPRCloudPayload;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.cloud.BitBucketPPRPush;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class BitBucketPPRRepositoryActionTest {

  @Test
  void constructorThrowsWhenPushMissing() {
    // A malformed push payload with a null 'push' property must be rejected with a clear
    // checked exception instead of a cryptic NullPointerException downstream (issue #384).
    try (MockedStatic<BitBucketPPRPluginConfig> config =
        Mockito.mockStatic(BitBucketPPRPluginConfig.class)) {
      BitBucketPPRPluginConfig c = mock(BitBucketPPRPluginConfig.class);
      config.when(BitBucketPPRPluginConfig::getInstance).thenReturn(c);
      BitBucketPPRPayload payloadMock = mock(BitBucketPPRPayload.class);
      assertThrows(BitBucketPPRPayloadPropertyNotFoundException.class,
          () -> new BitBucketPPRRepositoryAction(payloadMock));
    }
  }

  @Test
  void constructorThrowsWhenPushChangesMissing() {
    // 'push' is present but 'push.changes' is null. The constructor iterates the changes
    // immediately, so this nested property is validated too (issue #384 follow-up).
    try (MockedStatic<BitBucketPPRPluginConfig> config =
        Mockito.mockStatic(BitBucketPPRPluginConfig.class)) {
      BitBucketPPRPluginConfig c = mock(BitBucketPPRPluginConfig.class);
      config.when(BitBucketPPRPluginConfig::getInstance).thenReturn(c);
      BitBucketPPRPayload payloadMock = mock(BitBucketPPRPayload.class);
      when(payloadMock.getPush()).thenReturn(mock(BitBucketPPRPush.class)); // getChanges() == null
      assertThrows(BitBucketPPRPayloadPropertyNotFoundException.class,
          () -> new BitBucketPPRRepositoryAction(payloadMock));
    }
  }

  @Test
  void getChangedFilesLinksBuildsNewDotDotOldDiffstatUrls() throws Exception {
    String payloadJson =
        """
        {
          "repository": {"links": {"html": {"href": "https://bitbucket.org/my-workspace/my-repo"}}},
          "push": {
            "changes": [
              {
                "truncated": true,
                "old": {"type": "branch", "name": "main", "target": {"hash": "1111aaaa"}},
                "new": {"type": "branch", "name": "main", "target": {"hash": "2222bbbb"}}
              }
            ]
          }
        }
        """;
    BitBucketPPRPayload payload = new Gson().fromJson(payloadJson, BitBucketPPRCloudPayload.class);
    BitBucketPPRRepositoryAction action = new BitBucketPPRRepositoryAction(payload);

    action.setPropagationUrl("https://ignored-propagation.example");
    assertEquals(BitBucketPPRClientType.CLOUD, action.getClientType());
    assertEquals(
        List.of("https://api.bitbucket.org/2.0/repositories/my-workspace/my-repo/diffstat/2222bbbb..1111aaaa"),
        action.getChangedFilesLinks(""));
  }

  @Test
  void getChangedFilesLinksReturnsNullOnBranchCreationOrInvalidHash() throws Exception {
    String branchCreationJson =
        """
        {
          "repository": {"links": {"html": {"href": "https://bitbucket.org/my-workspace/my-repo"}}},
          "push": {
            "changes": [
              {
                "created": true,
                "old": null,
                "new": {"type": "branch", "name": "feature", "target": {"hash": "3333cccc"}}
              }
            ]
          }
        }
        """;
    assertNull(
        new BitBucketPPRRepositoryAction(
                new Gson().fromJson(branchCreationJson, BitBucketPPRCloudPayload.class))
            .getChangedFilesLinks(""));

    String invalidHashJson =
        """
        {
          "repository": {"links": {"html": {"href": "https://bitbucket.org/my-workspace/my-repo"}}},
          "push": {
            "changes": [
              {
                "old": {"type": "branch", "name": "main", "target": {"hash": "1111aaaa"}},
                "new": {"type": "branch", "name": "main", "target": {"hash": "../evil"}}
              }
            ]
          }
        }
        """;
    assertNull(
        new BitBucketPPRRepositoryAction(
                new Gson().fromJson(invalidHashJson, BitBucketPPRCloudPayload.class))
            .getChangedFilesLinks(""));
  }
}
