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

package io.jenkins.plugins.bitbucketpushandpullrequest.action;

import edu.umd.cs.findbugs.annotations.NonNull;
import io.jenkins.plugins.bitbucketpushandpullrequest.client.BitBucketPPRClientType;
import io.jenkins.plugins.bitbucketpushandpullrequest.exception.BitBucketPPRPayloadPropertyNotFoundException;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.BitBucketPPRHookEvent;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.BitBucketPPRPayload;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.server.BitBucketPPRServerClone;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import org.apache.commons.lang3.StringUtils;

import static io.jenkins.plugins.bitbucketpushandpullrequest.common.BitBucketPPRConst.PULL_REQUEST_SERVER_MERGED;
import static java.util.Objects.isNull;

public class BitBucketPPRPullRequestServerAction extends BitBucketPPRActionAbstract
    implements BitBucketPPRAction {

  private static final Logger logger =
      Logger.getLogger(BitBucketPPRPullRequestServerAction.class.getName());

  private final @NonNull BitBucketPPRPayload payload;
  private List<String> scmUrls = new ArrayList<>(2);
  private String repositoryUuid;
  private final BitBucketPPRHookEvent bitbucketEvent;

  public BitBucketPPRPullRequestServerAction(
      @NonNull BitBucketPPRPayload payload, BitBucketPPRHookEvent bitbucketEvent)
      throws BitBucketPPRPayloadPropertyNotFoundException {
    requirePayloadProperty(payload.getServerPullRequest(), "pullRequest");
    this.payload = payload;
    this.bitbucketEvent = bitbucketEvent;

    if (isNull(payload.getServerPullRequest().getToRef())
        || isNull(payload.getServerPullRequest().getToRef().getRepository())
        || isNull(payload.getServerPullRequest().getToRef().getRepository().getLinks())
        || isNull(
            payload
                .getServerPullRequest()
                .getToRef()
                .getRepository()
                .getLinks()
                .getCloneProperty())) {
      throw new BitBucketPPRPayloadPropertyNotFoundException(
          "A property (toRef -> repository -> links -> clone ) was not found in the JSON payload.");
    }

    List<BitBucketPPRServerClone> clones =
        payload.getServerPullRequest().getToRef().getRepository().getLinks().getCloneProperty();

    if (clones.isEmpty())
      throw new BitBucketPPRPayloadPropertyNotFoundException(
          "Number of clone urls in JSON payload is zero.");

    for (BitBucketPPRServerClone clone : clones) {
      requirePayloadProperty(clone, "pullRequest.toRef.repository.links.clone[]");
      String cloneName =
          requirePayloadProperty(clone.getName(), "pullRequest.toRef.repository.links.clone[].name");
      // href is required only where it is parsed into a URL (http/https); the ssh branch merely
      // collects it, so a null href is tolerated there (consistent with the fromRef handling).
      if ("http".equalsIgnoreCase(cloneName) || "https".equalsIgnoreCase(cloneName)) {
        String cloneHref = requirePayloadProperty(
            clone.getHref(), "pullRequest.toRef.repository.links.clone[].href");
        
        this.scmUrls.add(cloneHref);
        
      } else if ("ssh".equalsIgnoreCase(cloneName)) {
        this.scmUrls.add(clone.getHref());
      }
    }

    // Include fromRef clone URLs for forked PRs
    if (!isNull(payload.getServerPullRequest().getFromRef())
        && !isNull(payload.getServerPullRequest().getFromRef().getRepository())
        && !isNull(payload.getServerPullRequest().getFromRef().getRepository().getLinks())
        && !isNull(payload.getServerPullRequest().getFromRef().getRepository().getLinks()
            .getCloneProperty())) {
      List<BitBucketPPRServerClone> fromClones =
          payload.getServerPullRequest().getFromRef().getRepository().getLinks().getCloneProperty();
      for (BitBucketPPRServerClone clone : fromClones) {
        String href = clone.getHref();
        if (!this.scmUrls.contains(href)) {
          this.scmUrls.add(href);
        }
      }
    }

    logger.fine("BitBucketPPRPullRequestServerAction was called.");
  }

  @Override
  public String getSourceBranch() {
    return payload.getServerPullRequest().getFromRef().getDisplayId();
  }

  @Override
  public String getLatestCommitFromRef() {
    return payload.getServerPullRequest().getFromRef().getLatestCommit();
  }

  @Override
  public String getLatestCommitToRef() {
    return payload.getServerPullRequest().getToRef().getLatestCommit();
  }

  @Override
  public String getTargetBranch() {
    return payload.getServerPullRequest().getToRef().getDisplayId();
  }

  @Override
  public String getTargetBranchRefId() {
    return payload.getServerPullRequest().getToRef().getId();
  }

  @Override
  public String getPullRequestApiUrl() throws MalformedURLException {
    return getBaseUrl().toString();
  }

  @Override
  public String getScm() {
    return payload.getServerPullRequest().getFromRef().getRepository().getScmId();
  }

  @Override
  public String getUser() {
    return payload.getServerActor().getName();
  }

  @Override
  public String getTitle() {
    return payload.getServerPullRequest().getTitle();
  }

  @NonNull
  @Override
  public BitBucketPPRPayload getPayload() {
    return payload;
  }

  @Override
  public String getRepositoryName() {
    return payload.getServerRepository().getName();
  }

  @Override
  public String getServerComment() {
    if (payload.getServerComment() == null) {
      return "";
    }
    return payload.getServerComment().getText();
  }

  @Override
  public List<String> getScmUrls() {
    return scmUrls;
  }

  @Override
  public String getPullRequestId() {
    return Long.toString(payload.getServerPullRequest().getId());
  }

  @Override
  public String getRepositoryId() {
    return repositoryUuid;
  }

  @Override
  public String getLinkApprove() throws MalformedURLException {
    String projectKey =
        payload.getServerPullRequest().getFromRef().getRepository().getProject().getKey();
    String repoSlug = payload.getServerPullRequest().getFromRef().getRepository().getSlug();
    Long pullrequestId = payload.getServerPullRequest().getId();

    return getBaseUrl()
        + "/rest/api/1.0/projects/"
        + projectKey.trim()
        + "/repos/"
        + repoSlug.trim()
        + "/pull-requests/"
        + Long.toString(pullrequestId).trim()
        + "/approve";
  }

  @Override
  public String getLinkDecline() throws MalformedURLException {
    // returns:
    // {baseUrl}/rest/api/1.0/projects/{projectKey}/repos/{repositorySlug}/pull-requests/{pullRequestId}/approve

    String projectKey =
        payload.getServerPullRequest().getFromRef().getRepository().getProject().getKey();
    String repoSlug = payload.getServerPullRequest().getFromRef().getRepository().getSlug();
    Long pullrequestId = payload.getServerPullRequest().getId();

    return getBaseUrl()
        + "/rest/api/1.0/projects/"
        + projectKey.trim()
        + "/repos/"
        + repoSlug.trim()
        + "/pull-requests/"
        + Long.toString(pullrequestId).trim()
        + "/decline";
  }

  @Override
  public String getLatestCommit() {
    if (PULL_REQUEST_SERVER_MERGED.equalsIgnoreCase(this.bitbucketEvent.getAction())) {
      return payload.getServerPullRequest().getProperties().getMergeCommit().getId();
    }
    return payload.getServerPullRequest().getFromRef().getLatestCommit();
  }

  @Override
  public String getCommitLink() throws MalformedURLException {
    // returns:
    // /rest/build-status/1.0/commits/{commitId}
    String commitId = this.getLatestCommit();

    return getBaseUrl() + "/rest/build-status/1.0/commits/" + commitId;
  }

  @Override
  public BitBucketPPRClientType getClientType() {
    return BitBucketPPRClientType.SERVER;
  }

  @Override
  public List<String> getChangedFilesLinks(String baseUrl) throws MalformedURLException {
    var pullRequest = payload.getServerPullRequest();
    var repository = pullRequest.getToRef().getRepository();
    String projectKey = repository.getProject() != null ? repository.getProject().getKey() : null;
    String repoSlug = repository.getSlug();
    Long pullRequestId = pullRequest.getId();
    if (!isSafePathSegment(projectKey) || !isSafePathSegment(repoSlug) || pullRequestId == null) {
      logger.warning(
          "Refusing to query Bitbucket Server pull request with invalid path segments");
      return null;
    }
    if (StringUtils.isBlank(baseUrl)) {
      throw new MalformedURLException("Bitbucket Server base URL is blank");
    }
    String normalizedBase = stripTrailingSlashes(new URL(baseUrl).toString());
    return List.of(
        normalizedBase
            + "/rest/api/1.0/projects/"
            + projectKey
            + "/repos/"
            + repoSlug
            + "/pull-requests/"
            + pullRequestId
            + "/changes?limit=1000");
  }

  private String getBaseUrl() throws MalformedURLException {
    if (StringUtils.isBlank(this.getPropagationUrl())) {
      throw new RuntimeException("Propagation url not set");
    }
    String baseCommitLink = new URL(this.getPropagationUrl()).toString();
    return baseCommitLink.endsWith("/")
        ? baseCommitLink.substring(0, baseCommitLink.length() - 1)
        : baseCommitLink;
  }

  @Override
  public String toString() {
    return "BitBucketPPRPullRequestServerAction";
  }

}
