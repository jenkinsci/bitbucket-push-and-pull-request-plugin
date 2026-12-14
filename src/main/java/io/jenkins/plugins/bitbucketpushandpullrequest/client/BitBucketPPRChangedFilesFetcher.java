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

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.apache.commons.lang3.StringUtils;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.common.StandardCredentials;
import com.cloudbees.plugins.credentials.domains.DomainRequirement;
import com.cloudbees.plugins.credentials.domains.URIRequirementBuilder;
import com.github.scribejava.core.model.Verb;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import hudson.model.Item;
import hudson.plugins.git.UserRemoteConfig;
import hudson.scm.SCM;
import io.jenkins.plugins.bitbucketpushandpullrequest.BitBucketPPRTrigger;
import io.jenkins.plugins.bitbucketpushandpullrequest.action.BitBucketPPRAction;
import io.jenkins.plugins.bitbucketpushandpullrequest.action.BitBucketPPRServerNotificationConfig;
import io.jenkins.plugins.bitbucketpushandpullrequest.client.api.BitBucketPPRApiResponse;
import io.jenkins.plugins.bitbucketpushandpullrequest.client.api.BitBucketPPRNotificationSender;
import io.jenkins.plugins.bitbucketpushandpullrequest.common.BitBucketPPRUtils;
import io.jenkins.plugins.bitbucketpushandpullrequest.config.BitBucketPPRPluginConfig;
import io.jenkins.plugins.bitbucketpushandpullrequest.event.BitBucketPPREventContext;

/**
 * Fetches changed file paths for a webhook action so trigger-level {@code includedRegions}
 * restrictions can be applied before scheduling a build. Returns {@code null} whenever changed
 * files cannot be determined; callers treat {@code null} as unknown and fail open.
 */
@Restricted(NoExternalUse.class)
public class BitBucketPPRChangedFilesFetcher {

  private static final Logger logger =
      Logger.getLogger(BitBucketPPRChangedFilesFetcher.class.getName());
  private static final int MAX_PAGES = 20;

  private final int maxPages;

  public BitBucketPPRChangedFilesFetcher() {
    this(MAX_PAGES);
  }

  BitBucketPPRChangedFilesFetcher(int maxPages) {
    this.maxPages = maxPages;
  }

  public List<String> fetchChangedFiles(
      BitBucketPPRAction action, BitBucketPPRTrigger trigger, Item context, SCM scm) {
    try {
      BitBucketPPRClientType clientType = action.getClientType();
      if (clientType == null) {
        logger.fine("The event action has no Bitbucket platform to list changed files for");
        return null;
      }

      BitBucketPPRServerNotificationConfig serverConfig = null;
      if (clientType == BitBucketPPRClientType.SERVER) {
        serverConfig = resolveServerConfig(trigger);
        if (serverConfig == null) {
          return null;
        }
      }

      String baseUrl = serverConfig != null ? serverConfig.baseUrl() : cloudApiBaseUrl();
      List<String> links = action.getChangedFilesLinks(baseUrl);
      if (links == null || links.isEmpty()) {
        return null;
      }

      StandardCredentials credentials =
          serverConfig != null
              ? resolveCredentialsById(serverConfig.credentialsId(), context, serverConfig.baseUrl())
              : resolveCloudCredentials(trigger, context, scm);
      if (credentials == null) {
        return null;
      }

      Set<String> files = new LinkedHashSet<>();
      for (String firstUrl : links) {
        if (!fetchPages(firstUrl, clientType, credentials, files)) {
          return null;
        }
      }
      return new ArrayList<>(files);
    } catch (Exception e) {
      logger.log(
          Level.WARNING,
          "Could not determine the changed files of this event; includedRegions cannot be applied",
          e);
      return null;
    }
  }

  private boolean fetchPages(
      String firstUrl,
      BitBucketPPRClientType clientType,
      StandardCredentials credentials,
      Set<String> files)
      throws Exception {
    String url = firstUrl;
    int serverStart = 0;
    for (int page = 0; page < maxPages; page++) {
      JsonObject body = getJsonObject(url, credentials, clientType);
      if (clientType == BitBucketPPRClientType.CLOUD) {
        parseCloudDiffstat(body, files);
        String nextUrl = cloudNextPageUrl(body);
        if (StringUtils.isBlank(nextUrl)) {
          return true;
        }
        if (!isSameOrigin(firstUrl, nextUrl)) {
          logger.warning(
              "Refusing to follow Bitbucket diffstat pagination link to a different origin; "
                  + "includedRegions cannot be applied.");
          return false;
        }
        url = nextUrl;
      } else {
        parseServerChanges(body, files);
        if (isLastServerPage(body)) {
          return true;
        }
        Integer nextStart = nextServerPageStart(body);
        if (nextStart == null || nextStart <= serverStart) {
          logger.warning(
              "Bitbucket Server changes pagination did not advance; includedRegions cannot be applied.");
          return false;
        }
        serverStart = nextStart;
        url = withServerStart(firstUrl, serverStart);
      }
    }
    logger.warning(
        "Bitbucket changed files exceeded the maximum page limit with more pages remaining; "
            + "includedRegions cannot be applied.");
    return false;
  }

  private JsonObject getJsonObject(
      String url, StandardCredentials credentials, BitBucketPPRClientType clientType)
      throws Exception {
    BitBucketPPRUtils.warnIfNotHttps(url);
    BitBucketPPRApiResponse response =
        BitBucketPPRNotificationSender.send(credentials, clientType, Verb.GET, url, null);
    BitBucketPPRUtils.warnOnHttpError(url, response.statusCode(), response.body());
    if (response.statusCode() < 200 || response.statusCode() >= 300) {
      throw new IllegalStateException(
          "Listing the changed files was answered with HTTP " + response.statusCode());
    }
    JsonElement parsed = JsonParser.parseString(response.body());
    if (!parsed.isJsonObject()) {
      throw new IllegalStateException("Listing the changed files did not return a JSON object");
    }
    return parsed.getAsJsonObject();
  }

  private StandardCredentials resolveCloudCredentials(
      BitBucketPPRTrigger trigger, Item context, SCM scm) {
    String credentialsId = BitBucketPPREventContext.resolveCredentialsId(trigger, globalConfig());
    if (credentialsId == null) {
      logger.warning(
          "includedRegions is configured but no credential is available to list changed files: "
              + "configure a credential on the trigger or globally.");
      return null;
    }
    UserRemoteConfig remote = BitBucketPPREventContext.firstRemoteConfig(scm);
    String domainUrl =
        remote != null && StringUtils.isNotBlank(remote.getUrl()) ? remote.getUrl() : null;
    return resolveCredentialsById(credentialsId, context, domainUrl);
  }

  private StandardCredentials resolveCredentialsById(
      String credentialsId, Item context, String domainUrl) {
    try {
      StandardCredentials credentials = lookupCredentials(credentialsId, context, domainUrl);
      if (credentials == null) {
        logger.warning(
            "No credential with id " + credentialsId + " matches the Bitbucket URL");
      }
      return credentials;
    } catch (Exception e) {
      logger.log(Level.WARNING, "Could not resolve the credential to list the changed files", e);
      return null;
    }
  }

  private BitBucketPPRServerNotificationConfig resolveServerConfig(BitBucketPPRTrigger trigger) {
    try {
      return BitBucketPPRServerNotificationConfig.resolve(trigger, globalConfig());
    } catch (RuntimeException e) {
      logger.warning("includedRegions cannot be applied: " + e.getMessage());
      return null;
    }
  }

  StandardCredentials lookupCredentials(String credentialsId, Item context, String domainUrl) {
    List<DomainRequirement> domainRequirements =
        StringUtils.isBlank(domainUrl)
            ? Collections.emptyList()
            : URIRequirementBuilder.fromUri(domainUrl).build();
    return CredentialsProvider.findCredentialByIdInItem(
        credentialsId,
        StandardCredentials.class,
        context,
        hudson.security.ACL.SYSTEM2,
        domainRequirements);
  }

  BitBucketPPRPluginConfig globalConfig() {
    try {
      return BitBucketPPRPluginConfig.getInstance();
    } catch (Exception e) {
      return null;
    }
  }

  String cloudApiBaseUrl() {
    return "";
  }

  static boolean isSameOrigin(String baseUrl, String candidateUrl) {
    if (StringUtils.isBlank(baseUrl) || StringUtils.isBlank(candidateUrl)) {
      return false;
    }
    try {
      URI base = URI.create(baseUrl.trim());
      URI candidate = URI.create(candidateUrl.trim());
      if (base.getScheme() == null
          || base.getHost() == null
          || candidate.getScheme() == null
          || candidate.getHost() == null
          || candidate.getRawUserInfo() != null) {
        return false;
      }
      return base.getScheme().equalsIgnoreCase(candidate.getScheme())
          && base.getHost().equalsIgnoreCase(candidate.getHost())
          && effectivePort(base) == effectivePort(candidate);
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static int effectivePort(URI uri) {
    if (uri.getPort() >= 0) {
      return uri.getPort();
    }
    if ("https".equalsIgnoreCase(uri.getScheme())) {
      return 443;
    }
    if ("http".equalsIgnoreCase(uri.getScheme())) {
      return 80;
    }
    return -1;
  }

  private static String withServerStart(String firstUrl, int start) {
    return firstUrl + (firstUrl.contains("?") ? "&" : "?") + "start=" + start;
  }

  static List<String> parseCloudDiffstat(String json) {
    Set<String> files = new LinkedHashSet<>();
    parseCloudDiffstat(JsonParser.parseString(json).getAsJsonObject(), files);
    return new ArrayList<>(files);
  }

  static void parseCloudDiffstat(JsonObject body, Set<String> files) {
    JsonArray values =
        body.has("values") && body.get("values").isJsonArray()
            ? body.getAsJsonArray("values")
            : new JsonArray();
    for (JsonElement value : values) {
      JsonObject entry = value.getAsJsonObject();
      String newPath = stringMember(memberObject(entry, "new"), "path");
      if (StringUtils.isNotBlank(newPath)) {
        files.add(newPath);
      }
      String oldPath = stringMember(memberObject(entry, "old"), "path");
      if (StringUtils.isNotBlank(oldPath)) {
        files.add(oldPath);
      }
    }
  }

  static String cloudNextPageUrl(JsonObject body) {
    return stringMember(body, "next");
  }

  static List<String> parseServerChanges(String json) {
    Set<String> files = new LinkedHashSet<>();
    parseServerChanges(JsonParser.parseString(json).getAsJsonObject(), files);
    return new ArrayList<>(files);
  }

  static void parseServerChanges(JsonObject body, Set<String> files) {
    JsonArray values =
        body.has("values") && body.get("values").isJsonArray()
            ? body.getAsJsonArray("values")
            : new JsonArray();
    for (JsonElement value : values) {
      JsonObject change = value.getAsJsonObject();
      String sourcePath = stringMember(memberObject(change, "srcPath"), "toString");
      if (StringUtils.isNotBlank(sourcePath)) {
        files.add(sourcePath);
      }
      String destinationPath = stringMember(memberObject(change, "path"), "toString");
      if (destinationPath == null) {
        destinationPath = stringMember(memberObject(change, "dstPath"), "toString");
      }
      if (StringUtils.isNotBlank(destinationPath)) {
        files.add(destinationPath);
      }
    }
  }

  static boolean isLastServerPage(JsonObject body) {
    return !body.has("isLastPage")
        || !body.get("isLastPage").isJsonPrimitive()
        || body.get("isLastPage").getAsBoolean();
  }

  static Integer nextServerPageStart(JsonObject body) {
    if (body.has("nextPageStart") && body.get("nextPageStart").isJsonPrimitive()) {
      try {
        return body.get("nextPageStart").getAsInt();
      } catch (NumberFormatException e) {
        return null;
      }
    }
    return null;
  }

  private static JsonObject memberObject(JsonObject body, String member) {
    return body.has(member) && body.get(member).isJsonObject()
        ? body.getAsJsonObject(member)
        : null;
  }

  private static String stringMember(JsonObject object, String member) {
    return object != null && object.has(member) && object.get(member).isJsonPrimitive()
        ? object.get(member).getAsString()
        : null;
  }
}
