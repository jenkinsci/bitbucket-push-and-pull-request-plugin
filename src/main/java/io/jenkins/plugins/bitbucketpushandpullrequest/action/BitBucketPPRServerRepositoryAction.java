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

import edu.umd.cs.findbugs.annotations.NonNull;
import io.jenkins.plugins.bitbucketpushandpullrequest.client.BitBucketPPRClientType;
import io.jenkins.plugins.bitbucketpushandpullrequest.common.BitBucketPPRConst;
import io.jenkins.plugins.bitbucketpushandpullrequest.exception.BitBucketPPRPayloadPropertyNotFoundException;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.BitBucketPPRPayload;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.server.BitBucketPPRServerChange;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.server.BitBucketPPRServerClone;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.server.BitBucketPPRServerLinks;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.server.BitBucketPPRServerRef;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.server.BitBucketPPRServerRepository;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.apache.commons.lang3.StringUtils;

public class BitBucketPPRServerRepositoryAction extends BitBucketPPRActionAbstract
    implements BitBucketPPRAction {
  private static final Logger logger = Logger.getLogger(BitBucketPPRAction.class.getName());

  private final @NonNull BitBucketPPRPayload payload;
  private List<String> scmUrls = new ArrayList<>(2);
  private String targetBranchName = null;
  private String targetBranchRefId = null;
  private String type;

  public BitBucketPPRServerRepositoryAction(@NonNull BitBucketPPRPayload payload)
      throws BitBucketPPRPayloadPropertyNotFoundException {
    BitBucketPPRServerRepository serverRepository =
        requirePayloadProperty(payload.getServerRepository(), "repository");
    List<BitBucketPPRServerChange> serverChanges =
        requirePayloadProperty(payload.getServerChanges(), "changes");
    BitBucketPPRServerLinks serverLinks =
        requirePayloadProperty(serverRepository.getLinks(), "repository.links");
    this.payload = payload;

    // TODO: do we need link clones or link self is enough??
    List<BitBucketPPRServerClone> clones =
        requirePayloadProperty(serverLinks.getCloneProperty(), "repository.links.clone");

    for (BitBucketPPRServerClone clone : clones) {
      requirePayloadProperty(clone, "repository.links.clone[]");
      String cloneName = requirePayloadProperty(clone.getName(), "repository.links.clone[].name");
      // href is required only where it is parsed into a URL (http/https); the ssh branch merely
      // collects it, so a null href is tolerated there (consistent with the fromRef handling).
      if ("http".equalsIgnoreCase(cloneName) || "https".equalsIgnoreCase(cloneName)) {
        String cloneHref =
            requirePayloadProperty(clone.getHref(), "repository.links.clone[].href");
          this.scmUrls.add(cloneHref);
      } else if ("ssh".equalsIgnoreCase(cloneName)) {
        this.scmUrls.add(clone.getHref());
      }
    }

    for (BitBucketPPRServerChange change : serverChanges) {
      requirePayloadProperty(change, "changes[]");
      if (change.getRefId() != null) {
        BitBucketPPRServerRef ref = requirePayloadProperty(change.getRef(), "changes[].ref");
        this.targetBranchName = ref.getDisplayId();
        this.targetBranchRefId = change.getRefId();
        this.type = ref.getType();
        break;
      }
    }

    logger.log(
        Level.INFO,
        () ->
            "Received commit hook notification from server for destination branch: "
                + this.targetBranchName);
    logger.log(Level.INFO, () -> "Received commit hook type from server: " + this.type);
  }

  @Override
  public String getTargetBranch() {
    return targetBranchName;
  }

  @Override
  public String getTargetBranchRefId() {
    return targetBranchRefId;
  }

  @NonNull
  @Override
  public BitBucketPPRPayload getPayload() {
    return payload;
  }

  @Override
  public String getScm() {
    return payload.getServerRepository().getScmId();
  }

  @Override
  public String getUser() {
    return payload.getServerActor().getName();
  }

  @Override
  public String getType() {
    return type;
  }

  @Override
  public String getRepositoryName() {
    return payload.getServerRepository().getName();
  }

  @Override
  public List<String> getScmUrls() {
    return scmUrls;
  }

  @Override
  public String getPullRequestId() {
    return null;
  }

  @Override
  public String getRepositoryId() {
    return payload.getServerRepository().getId();
  }

  @Override
  public String getRepositoryUrl() {
    return payload.getServerRepository().getLinks().getSelfProperty().get(0).getHref();
  }

  @Override
  public String getProjectUrl() {
    return payload.getServerRepository().getProject().getLinks().getSelfProperty().get(0).getHref();
  }

  @Override
  public String toString() {
    return "BitBucketPPRServerRepositoryAction";
  }

  @Override
  public String getLatestCommit() {
    // According to constructor `targetBranchName`, `type` and `targetBranchRefId` will be set to
    // first non-null change
    // So lets hope it is not very destructive move to set latestCommit from first change.
    for (BitBucketPPRServerChange change : payload.getServerChanges()) {
      if (change.getRefId() != null) {
        return change.getToHash();
      }
    }
    return null;
  }

  @Override
  public List<String> getCommitLinks() throws MalformedURLException {
    // returns:
    // /rest/build-status/1.0/commits/{commitId}

    if (StringUtils.isBlank(this.getPropagationUrl())) {
      throw new RuntimeException("Propagation url not set");
    }

    String baseCommitLink = new URL(this.getPropagationUrl()).toString();
    baseCommitLink =
        baseCommitLink.endsWith("/")
            ? baseCommitLink.substring(0, baseCommitLink.length() - 1)
            : baseCommitLink;

    List<BitBucketPPRServerChange> changes = payload.getServerChanges();
    List<String> links = new ArrayList<>();
    for (BitBucketPPRServerChange change : changes) {
      links.add(baseCommitLink + "/rest/build-status/1.0/commits/" + change.getToHash());
    }

    return links;
  }

  @Override
  public BitBucketPPRClientType getClientType() {
    return BitBucketPPRClientType.SERVER;
  }

  @Override
  public List<String> getChangedFilesLinks(String baseUrl) throws MalformedURLException {
    List<BitBucketPPRServerChange> changes = payload.getServerChanges();
    if (changes == null || changes.isEmpty()) {
      return null;
    }
    BitBucketPPRServerRepository repository = payload.getServerRepository();
    String projectKey = repository.getProject() != null ? repository.getProject().getKey() : null;
    String repoSlug = repository.getSlug();
    if (!isSafePathSegment(projectKey) || !isSafePathSegment(repoSlug)) {
      logger.warning("Refusing to query Bitbucket Server repository with invalid path segments");
      return null;
    }
    List<String[]> ranges = new ArrayList<>();
    for (BitBucketPPRServerChange change : changes) {
      String toHash = change.getToHash();
      if (StringUtils.isBlank(toHash) || BitBucketPPRConst.EMPTY_HASH.equals(toHash)) {
        continue;
      }
      if (!isSafePathSegment(toHash)) {
        logger.warning("Refusing Bitbucket Server push change with invalid target commit hash");
        return null;
      }
      String fromHash = change.getFromHash();
      if (StringUtils.isBlank(fromHash) || BitBucketPPRConst.EMPTY_HASH.equals(fromHash)) {
        logger.fine(
            "Bitbucket Server push creates a new ref without a previous commit; includedRegions cannot be applied");
        return null;
      }
      if (!isSafePathSegment(fromHash)) {
        logger.warning("Refusing Bitbucket Server push change with invalid previous commit hash");
        return null;
      }
      ranges.add(new String[] {toHash, fromHash});
    }
    if (ranges.isEmpty()) {
      return null;
    }
    if (StringUtils.isBlank(baseUrl)) {
      throw new MalformedURLException("Bitbucket Server base URL is blank");
    }
    String normalizedBase = stripTrailingSlashes(new URL(baseUrl).toString());
    List<String> links = new ArrayList<>();
    for (String[] range : ranges) {
      links.add(
          normalizedBase
              + "/rest/api/1.0/projects/"
              + projectKey
              + "/repos/"
              + repoSlug
              + "/commits/"
              + range[0]
              + "/changes?limit=1000&since="
              + range[1]);
    }
    return links;
  }

  @Override
  public String getLatestFromCommit() {
      for (BitBucketPPRServerChange change : payload.getServerChanges()) {
          if(change.getRefId() != null) {
              return change.getFromHash();
          }
      }
      return null;
  }

  @Override
  public String getPayloadChangeType() {
      for (BitBucketPPRServerChange change : payload.getServerChanges()) {
          if(change.getRefId() != null) {
              return change.getType();
          }
      }
      return null;
  }

  @Override
  public String getOPT1CloneUrl() {
    List<BitBucketPPRServerClone> clones =
        payload.getServerRepository().getLinks().getCloneProperty();
    return clones.isEmpty() ? null : clones.get(0).getHref();
  }

  @Override
  public String getOPT2CloneUrl() {
    List<BitBucketPPRServerClone> clones =
        payload.getServerRepository().getLinks().getCloneProperty();
    return clones.size() < 2 ? null : clones.get(1).getHref();
  }
}
