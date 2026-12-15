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

package io.jenkins.plugins.bitbucketpushandpullrequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.scm.PollingResult;
import hudson.scm.SCM;
import hudson.util.FormValidation;
import io.jenkins.plugins.bitbucketpushandpullrequest.action.BitBucketPPRAction;
import io.jenkins.plugins.bitbucketpushandpullrequest.cause.BitBucketPPRTriggerCause;
import io.jenkins.plugins.bitbucketpushandpullrequest.client.BitBucketPPRChangedFilesFetcher;
import io.jenkins.plugins.bitbucketpushandpullrequest.filter.BitBucketPPRTriggerFilter;
import io.jenkins.plugins.bitbucketpushandpullrequest.model.BitBucketPPRHookEvent;
import io.jenkins.plugins.bitbucketpushandpullrequest.observer.BitBucketPPRObservable;
import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class BitBucketPPRTriggerRegionsTest {

  @Test
  void triggerIncludedRegionsDefaultsToBlankAndCanBeSet(JenkinsRule j) {
    BitBucketPPRTrigger trigger = new BitBucketPPRTrigger(List.of());

    assertEquals("", trigger.getIncludedRegions());
    assertFalse(trigger.hasIncludedRegions());

    trigger.setIncludedRegions("java/.*\n.*\\.gradle");

    assertEquals("java/.*\n.*\\.gradle", trigger.getIncludedRegions());
    assertTrue(trigger.hasIncludedRegions());
  }

  @Test
  void regexMatchingUsesFullPathPatternPerLine(JenkinsRule j) {
    BitBucketPPRIncludedRegions regions =
        BitBucketPPRIncludedRegions.of("java/.*\n\n  .*\\.gradle  \n");
    BitBucketPPRIncludedRegions javaOnly = BitBucketPPRIncludedRegions.of("java/.*");

    assertTrue(regions.matches(List.of("java/Dockerfile")));
    assertTrue(regions.matches(List.of("README.md", "sub/build.gradle")));
    assertFalse(regions.matches(List.of("python/Dockerfile")));
    // Pattern.matcher(path).matches() requires full-path match, not substring match.
    assertFalse(javaOnly.matches(List.of("prefix/java/Dockerfile")));
    // Empty changed files cannot match any included region.
    assertFalse(javaOnly.matches(List.of()));
    // Unknown changed files (null) fail open.
    assertTrue(javaOnly.matches(null));
    // Blank includedRegions imposes no restriction.
    assertTrue(BitBucketPPRIncludedRegions.of("  \n ").matches(List.of()));
  }

  @Test
  void doCheckIncludedRegionsValidatesEachRegexLine(JenkinsRule j) {
    BitBucketPPRTrigger.DescriptorImpl descriptor =
        j.jenkins.getDescriptorByType(BitBucketPPRTrigger.DescriptorImpl.class);

    assertEquals(FormValidation.Kind.OK, descriptor.doCheckIncludedRegions(null, "").kind);
    assertEquals(
        FormValidation.Kind.OK,
        descriptor.doCheckIncludedRegions(null, "java/.*\n.*\\.gradle").kind);

    FormValidation invalid = descriptor.doCheckIncludedRegions(null, "java/.*\n[unclosed");
    assertEquals(FormValidation.Kind.ERROR, invalid.kind);
    assertTrue(invalid.getMessage().contains("[unclosed"));
  }

  @Test
  void invalidRegexAtRuntimeIsLoggedAndDoesNotThrow(JenkinsRule j) {
    // One invalid pattern plus one valid pattern: valid pattern still matches without throwing.
    BitBucketPPRIncludedRegions mixed = BitBucketPPRIncludedRegions.of("[unclosed\njava/.*");
    assertTrue(mixed.matches(List.of("java/Dockerfile")));
    assertFalse(mixed.matches(List.of("python/Dockerfile")));
    // Only invalid patterns: logs warning and fails open without throwing.
    assertTrue(BitBucketPPRIncludedRegions.of("[unclosed").matches(List.of("python/Dockerfile")));
  }

  @Test
  void triggerSkipsSchedulingOnNonMatchingFilesAndSchedulesWhenFilesAreUnknown(JenkinsRule j)
      throws Exception {
    FreeStyleProject project = j.createFreeStyleProject("regions-trigger-test");

    BitBucketPPRTriggerFilter filter = mock(BitBucketPPRTriggerFilter.class);
    when(filter.shouldScheduleJob(any())).thenReturn(true);
    when(filter.shouldTriggerAlsoIfNothingChanged()).thenReturn(true);
    BitBucketPPRTriggerCause cause = mock(BitBucketPPRTriggerCause.class);
    when(cause.getShortDescription()).thenReturn("Bitbucket webhook");
    when(filter.getCause(any(File.class), any(), any())).thenReturn(cause);

    BitBucketPPRAction action = mock(BitBucketPPRAction.class);
    when(action.getLatestCommit()).thenReturn("1234567890abcdef1234567890abcdef12345678");
    when(action.getScmUrls()).thenReturn(List.of("https://bitbucket.org/my-workspace/my-repo.git"));

    BitBucketPPRHookEvent event = mock(BitBucketPPRHookEvent.class);
    BitBucketPPRObservable observable = mock(BitBucketPPRObservable.class);
    SCM scm = mock(SCM.class);

    AtomicReference<List<String>> fetchedFiles = new AtomicReference<>();
    AtomicInteger fetchCalls = new AtomicInteger();

    BitBucketPPRTrigger trigger =
        new BitBucketPPRTrigger(List.of(filter)) {
          @Override
          BitBucketPPRChangedFilesFetcher createChangedFilesFetcher() {
            return new BitBucketPPRChangedFilesFetcher() {
              @Override
              public List<String> fetchChangedFiles(
                  BitBucketPPRAction a, BitBucketPPRTrigger t, Item c, SCM s) {
                fetchCalls.incrementAndGet();
                return fetchedFiles.get();
              }
            };
          }
        };
    trigger.setIncludedRegions("java/.*");
    trigger.start(project, false);

    // 1. Non-matching changed files prevent scheduling.
    fetchedFiles.set(List.of("python/Dockerfile"));
    trigger.handlePollSuccess(
        List.of(filter), PollingResult.BUILD_NOW, event, action, scm, observable);
    j.waitUntilNoActivity();
    assertEquals(1, fetchCalls.get());
    assertEquals(
        0,
        project.getBuilds().size(),
        "non-matching changed files must prevent the job from being scheduled");

    // 2. Unknown changed files (null) fail open and schedule the job.
    fetchedFiles.set(null);
    trigger.handlePollSuccess(
        List.of(filter), PollingResult.BUILD_NOW, event, action, scm, observable);
    j.waitUntilNoActivity();
    assertEquals(2, fetchCalls.get());
    assertEquals(
        1,
        project.getBuilds().size(),
        "unknown changed files (null) must not prevent scheduling the job");
  }

  @Test
  void triggerSkipsFetchingChangedFilesWhenNoMatchingFilterWouldSchedule(JenkinsRule j)
      throws Exception {
    FreeStyleProject project = j.createFreeStyleProject("regions-skip-fetch-test");

    BitBucketPPRTriggerFilter filter = mock(BitBucketPPRTriggerFilter.class);
    when(filter.shouldScheduleJob(any())).thenReturn(true);
    when(filter.shouldTriggerAlsoIfNothingChanged()).thenReturn(false);

    BitBucketPPRAction action = mock(BitBucketPPRAction.class);
    BitBucketPPRHookEvent event = mock(BitBucketPPRHookEvent.class);
    BitBucketPPRObservable observable = mock(BitBucketPPRObservable.class);
    SCM scm = mock(SCM.class);

    AtomicInteger fetchCalls = new AtomicInteger();
    BitBucketPPRTrigger trigger =
        new BitBucketPPRTrigger(List.of(filter)) {
          @Override
          BitBucketPPRChangedFilesFetcher createChangedFilesFetcher() {
            return new BitBucketPPRChangedFilesFetcher() {
              @Override
              public List<String> fetchChangedFiles(
                  BitBucketPPRAction a, BitBucketPPRTrigger t, Item c, SCM s) {
                fetchCalls.incrementAndGet();
                return List.of("java/Dockerfile");
              }
            };
          }
        };
    trigger.setIncludedRegions("java/.*");
    trigger.start(project, false);

    // Polling found no changes and filter does not trigger without changes: skip API fetch.
    trigger.handlePollSuccess(
        List.of(filter), PollingResult.NO_CHANGES, event, action, scm, observable);
    assertEquals(0, fetchCalls.get(), "must skip fetching changed files when poll has no changes");

    // Filter itself declines scheduling: skip API fetch even when poll has changes.
    when(filter.shouldScheduleJob(any())).thenReturn(false);
    trigger.handlePollSuccess(
        List.of(filter), PollingResult.BUILD_NOW, event, action, scm, observable);
    assertEquals(
        0, fetchCalls.get(), "must skip fetching changed files when no filter would schedule");
    assertEquals(0, project.getBuilds().size());
  }
}
