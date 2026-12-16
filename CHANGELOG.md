# Change Log

## Unreleased

### Features
* **Trigger builds only for changes in selected paths** - A new *Included Regions* option on the trigger takes one regular expression per line, matched against the full path of each changed file, relative to the repository root. The build starts only if at least one changed file matches. It applies to push and pull request events, on Bitbucket Cloud and on Bitbucket Server / Data Center. The plugin reads the list of changed files from the Bitbucket REST API, so a credential has to be configured on the trigger or globally; on Bitbucket Server / Data Center the credential and the *Propagation URL* have to be set together, at the same level. If the changed files cannot be determined, for example when a push creates a new branch, a warning is logged and the restriction is not applied to that event. Jobs that leave the option empty behave as before. Fixes #296.

## 4.1.0 (2026-09-10)

### Breaking Changes
* **Bitbucket Server notifications take their target and credential from the Jenkins configuration** - Build status notifications and pull request approve/decline for Bitbucket Server no longer derive the server URL from the repository links carried by the webhook payload, and the credential no longer falls back to the clone credential of the job's first Git remote. The target (*Propagation URL*) and the credential are resolved together, as a pair, from a single configuration level: the job trigger when it sets both, otherwise the global configuration when it sets both. A job for which neither level sets both does not send notifications, and the reason is reported in the controller log. Upgrade steps for Bitbucket Server setups: set the propagation URL and the credential on the same level, on the job trigger or in the global configuration. A trigger that sets only one of the two falls back to the global pair, and a setup that relied on the credential of the Git remote now needs that credential configured explicitly. Bitbucket Cloud is unchanged: the API endpoint is fixed and the credential is still resolved against the repository host.
* **The propagation URL is used as a base URL, with its context path preserved** - The pull request Server action previously reduced the configured propagation URL to `scheme://host[:port]` and dropped its path, which made it unusable for an instance served under a context path, for example behind a reverse proxy at `https://example.com/bitbucket`. The configured value is now used as the base of the REST API URLs with its path preserved, with only a trailing slash normalised, consistently with the push notification path. Upgrade steps: configure the propagation URL as the base URL of the Bitbucket instance (`https://bitbucket.example.com`, or `https://example.com/bitbucket` behind a proxy), not as a repository clone URL (`https://bitbucket.example.com/scm/PROJ/repo.git`). Setups that configured a clone URL and relied on the old stripping have to update the value.
* **API: `setBaseUrl(String)` removed, credential helpers deprecated** - `BitBucketPPRPullRequestServerAction.setBaseUrl(String)` is removed together with the `baseUrl` field it wrote: the notification base now comes from the configuration, so there is nothing left for the setter to set. `getPullRequestApiUrl()` on `BitBucketPPRAction` and its Server implementation now declare `throws MalformedURLException`. On `BitBucketPPREventContext`, `getStandardCredentials()` (no-arg), `getSecretTextCredentials()` and `getUrl()` are deprecated and kept for binary compatibility, scheduled for removal in the next major release; the Server notification path uses `getStandardCredentials(credentialsId, url)`.

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-4.0.1...bitbucket-push-and-pull-request-4.1.0

## 4.0.1 (2026-07-18)

### Bug Fixes
* **Build Server build-status links correctly for base URLs without an explicit port** - The pull request Server action appended `URL.getPort()` verbatim when building commit, approve and decline links, producing an unroutable `host:-1` address whenever the configured propagation URL (or the payload clone URL) carried no explicit port, so those status notifications failed silently. The port is now omitted when absent.

### Improvements
* **Warn at configuration time when the propagation URL is not https** - The global configuration form now shows a warning when the *Propagation URL* uses plain `http`, since the credentials of build-status notifications would travel unencrypted. The value is still accepted, for setups terminating TLS on a trusted proxy in front of Bitbucket. This complements the runtime warning below, which also covers the payload-derived URLs no form validates.
* **Use the JVM's TLS configuration for Basic-auth Bitbucket API calls** - The Basic-auth API client now follows the JVM's standard JSSE/trust-store configuration (`javax.net.ssl.trustStore` and friends, proxy settings), as the Bearer-token client does since 3.3.9. A Bitbucket instance using a private CA or a self-signed certificate present in the JVM trust store now works on both authentication paths.
* **Warn when build-status notifications are sent over plain HTTP** - The plugin now logs a warning when the Bitbucket URL used for a status notification is not `https://`, since the `Authorization` header (credentials or token) travels unencrypted. The check runs at the dispatch layer, so it covers all three authentication paths (Basic, Bearer and OAuth2), and warns once per origin (`scheme://host[:port]`) rather than per URL, so notification URLs embedding the commit hash do not flood the log. The request is still sent, so setups terminating TLS on a trusted reverse proxy keep working.
* **Warn when a build-status notification does not succeed** - A notification answered with a non-successful HTTP status (rotated token, revoked credential, wrong repository, a misconfigured proxy answering with a redirect) previously left no trace at default log level, since the HTTP call itself succeeded. The plugin now logs a warning with the origin and status code, once per continuous episode: a repeat of the same status stays silent, and a successful response resets the state so the next incident warns again. The episode state is tracked per origin, without job or credential identity: on a Bitbucket host shared by many jobs, any job's success re-arms the warning and simultaneous same-status incidents collapse into one episode. The response body, truncated and stripped of control characters, is available at FINE. Transport failures are also logged with the full exception instead of only its message.
* **Release HTTP resources in the plugin's build-status notification path** - The plugin's notification path now fully owns the lifecycle of its transport: the Apache HTTP clients are closed after each call, responses are consumed through a `ResponseHandler` (which releases the connection), and the OAuth2 service and its response are closed as well. Previously every notification leaked an unclosed client with its connection manager and sockets. Callers receive a plain value (status code and body, capped at 16 KiB on all three authentication paths) instead of a live response object. The new transport lives in an internal sender used by `DefaultBitBucketPPRClient`; the previous public surface (client interface and factory, visitors, client wrappers and the per-credential consumers) remains available with its original method signatures and dispatch semantics, deprecated and scheduled for removal in the next major release.
* **Keep the Bitbucket credentials out of the HTTP client's credentials provider** - Basic auth is sent preemptively via the `Authorization` header only; the credentials are no longer registered in the client (formerly with `AuthScope.ANY`), so they can never be offered to a proxy answering a 407 challenge. Leaving the provider unset also lets the client fall back to the system default credentials provider, so JVM-configured proxy credentials (`java.net.Authenticator`) now work as the system-properties support intends.

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-4.0.0...bitbucket-push-and-pull-request-4.0.1

## 4.0.0 (2026-07-09)

### Breaking Changes
* **Java 21 and Jenkins 2.555.3 are now required** - The plugin now targets the Jenkins 2.555 baseline and is compiled to Java 21 bytecode, so it no longer loads on controllers running Java 17 or on Jenkins releases older than 2.555.3. Upgrade the controller to Jenkins 2.555.3 (or newer) on Java 21 before updating the plugin. Jenkins itself has required Java 21 since LTS 2.555.1.

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.4.0...bitbucket-push-and-pull-request-4.0.0

## 3.4.0 (2026-07-02)

### Features
* **Support Bitbucket webhook secrets** - The plugin can now authenticate incoming webhook deliveries. A new *Webhook secret* option in the global configuration selects a *Secret text* credential holding the secret configured on the Bitbucket webhooks. When set, every request to the webhook endpoint must carry a valid `X-Hub-Signature` header: the hex-encoded HMAC-SHA256 of the request body, prefixed with `sha256=`, as sent by both Bitbucket Cloud and Bitbucket Server / Data Center when a secret is configured on the webhook. Requests with a missing or invalid signature are rejected with **HTTP 403** before any payload processing; an unresolvable secret credential fails closed. The signature is validated on the decompressed body, so gzip-compressed deliveries keep working. When no secret is configured the behaviour is unchanged and unsigned requests are accepted as before. Fixes #360.

### Bug Fixes
* **Trigger multibranch Pull Request jobs on pull request events** - Pull request comment and approval events were not triggering the corresponding multibranch Pull Request job when `cloudbees-bitbucket-branch-source` was in use. The branch-source plugin sets the job's display name to the pull request title rather than the branch name, so the display-name comparison in the job probe never matched and the job was skipped. The plugin now resolves the job's `SCMHead`: for a pull request head it matches on the source branch (`ChangeRequestSCMHead2.getOriginName()`), for a plain branch head on the branch name (`getName()`), and falls back to the previous display-name comparison for jobs without an `SCMHead`. Note that a `PullRequestSCMHead`'s `getName()` is `PR-<id>`, not the branch, so matching on it alone would not fix the pull request case. Fixes #388.

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.3.9...bitbucket-push-and-pull-request-3.4.0

## 3.3.9 (2026-06-16)

### Bug Fixes
* **Use the JVM's TLS configuration for Bearer-token Bitbucket API calls** - The Bearer-token API client now follows the JVM's standard JSSE/trust-store configuration, consistent with the other API consumers. Instances using a private CA or a self-signed certificate must have it present in the JVM trust store (`javax.net.ssl.trustStore`).

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.3.8...bitbucket-push-and-pull-request-3.3.9

## 3.3.8 (2026-06-11)

### Bug Fixes
* **Reject malformed webhook payloads before acknowledging the request** - Webhook payloads that deserialize to `null` or lack required properties were previously dereferenced downstream — e.g. `payload.getPullRequest().getId()` — throwing a `NullPointerException` *after* the HTTP 200 had already been written, so the event was acknowledged and then silently failed without triggering any job. The receiver now builds the event action *before* acknowledging the webhook: a `null` payload is rejected at the parsing boundary, and the action constructors (pull request and push, cloud and server) validate the properties they dereference and throw a descriptive `BitBucketPPRPayloadPropertyNotFoundException` naming the missing one. Such requests now return **HTTP 400** with a clear log instead of a dropped job; any other failure to build the action is also rejected rather than acknowledged. Unsupported events without a processor, such as diagnostics pings, continue to be acknowledged with HTTP 200, and valid payloads are still acknowledged before job matching runs. Fixes #384.

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.3.7...bitbucket-push-and-pull-request-3.3.8

## 3.3.7 (2026-06-01)

### Bug Fixes
* **Handle gzip-compressed webhook payloads from Bitbucket Cloud** - When Bitbucket Cloud sends a webhook with `Content-Encoding: gzip`, the plugin now decompresses the request body before parsing it. Previously, the raw gzip bytes were read as UTF-8, corrupting the payload and causing GSON deserialization to fail silently — `getPullRequest()` returned `null`, the job was never triggered, and Jenkins still returned HTTP 200 to Bitbucket. Fixes #382.

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.3.6...bitbucket-push-and-pull-request-3.3.7

## 3.3.6 (2026-05-28)

### Bug Fixes
* **Fix shared-library false positive for Pipeline libraries checked out under `@libs`** - The plugin now records, at checkout time, the role each `GitSCM` plays in a build (Pipeline shared library vs. explicit checkout) and excludes from webhook matching only repositories that were used *exclusively* as a library. This preserves the multi-remote behaviour from #378, the legacy filter from #281 / #196, and triggers for jobs that use the same repository both as a library and as an explicit checkout. Note: protection starts after a job has run at least once under this version. Fixes #380.

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.3.5...bitbucket-push-and-pull-request-3.3.6

## 3.3.5 (2026-05-12)

### Bug Fixes
* **Fix shared-library false positive for multi-remote `GitSCM`** - The shared-library filter introduced in 3.3.3 classified any `GitSCM` as a library whenever it had at least one `RemoteConfig` with a non-`origin` remote name. That assumption broke down for multi-remote `GitSCM` jobs, because JGit exposes configured remotes as `origin`, `origin1`, `origin2`, ... at runtime, causing the whole SCM to be skipped before URL matching could run. Webhook-triggered builds were silently dropped for any freestyle job with more than one user remote. The non-`origin` remote heuristic is now applied only to single-remote `GitSCM` instances; multi-remote SCMs are left to the existing URL matching logic. Preserves the shared-library filtering behavior from #281 / #196. Fixes #378.

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.3.4...bitbucket-push-and-pull-request-3.3.5

## 3.3.4 (2026-03-05)

### Security Fixes
* **Add `@POST` annotations to Stapler endpoints** - `doCheckPropagationUrl()`, `doFillCredentialsIdItems()` (in both `BitBucketPPRPluginConfig` and `BitBucketPPRTrigger`), and `doIndex()` webhook receiver now require POST requests, preventing CSRF attacks.
* **Add permission checks to admin endpoints** - `doCheckPropagationUrl()` and `doFillCredentialsIdItems()` now enforce `Jenkins.ADMINISTER` permission.

### Bug Fixes
* **Fix UNSTABLE builds reported as FAILED on Bitbucket** - Builds with `UNSTABLE` result are now correctly mapped to `SUCCESSFUL` status on Bitbucket (both Cloud and Server). `ABORTED` builds are mapped to `STOPPED`. Fixes #361

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.3.3...bitbucket-push-and-pull-request-3.3.4

## 3.3.3 (2026-03-05)

### Bug Fixes
* **Fix NPE in `getCommitLinks()` and bounds checking** - Added null guards for `baseCommitLink` and `baseUrl`, and bounds checking for clone URL list access in `BitBucketPPRServerRepositoryAction`. Fixes #352
* **Fix missing `BITBUCKET_PULL_REQUEST_COMMENT_TEXT` for Cloud PR comments** - The environment variable was only set for Server PR comment events but not for Cloud. Now properly populated for Cloud `pullrequest:comment_created`, `pullrequest:comment_updated`, and `pullrequest:comment_deleted` events. Fixes #252
* **Fix clone URL resolution for forked repositories (Server)** - When a PR originates from a forked repository, the source repo clone URLs are now included in SCM URL matching, allowing Jenkins to correctly identify and trigger builds. Fixes #279
* **Fix hardcoded clone URL indices in `triggerMultibranchScan()`** - Replaced `getOPT1CloneUrl()`/`getOPT2CloneUrl()` with dynamic `getScmUrls()` iteration, supporting repositories with any number of clone URL protocols. Fixes #287
* **Filter shared library SCM from build triggers** - Jenkins shared library SCMs (identified by non-standard remote names) are now excluded from webhook-triggered builds, preventing unintended builds when shared libraries share the same repository URL. Fixes #281, #196

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.3.2...bitbucket-push-and-pull-request-3.3.3

## 3.3.2 (2026-03-01)

### What's Changed
* **Optional environment variables** - Add global configuration options to disable `BITBUCKET_PAYLOAD` and `BITBUCKET_PULL_REQUEST_DESCRIPTION` environment variables, which can exceed the Linux `MAX_ARG_STRLEN` limit (128KB) and cause build failures. Both are enabled by default for backward compatibility. Fixes #375

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.3.1...bitbucket-push-and-pull-request-3.3.2

## 3.3.1 (2025-11-30)

### What's Changed
* **Ban JUnit 4 imports** by @strangelookingnerd in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/373
* **Feature/multibranch scan** (#372) by @s78258819-svg in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/374

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.3.0...bitbucket-push-and-pull-request-3.3.1

## 3.3.0 (2025-11-24)

### What's Changed

**New Features:**
* **Draft Pull Request Support** - Add ability to detect if a Pull Request is Draft (Bitbucket Cloud only) by @nazzer23 in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/367
  - New environment variable: `BITBUCKET_PULL_REQUEST_IS_DRAFT`
  - Returns `"true"` or `"false"` (defaults to `false` if not provided by Bitbucket)
  - Allows filtering/skipping builds for draft PRs in pipeline scripts

**Internal Improvements:**
* Migrate tests from JUnit4 to JUnit5 by @strangelookingnerd in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/369
* Fix build issue in pom.xml by @s78258819-svg in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/371
* Upgrade to Jenkins plugin parent POM 5.0 for Java 17 support (requires Jenkins >= 2.479.3)

### Compatibility
* Jenkins version: >= **2.479.3** (upgraded from 2.440.3)
* Java version: **17**

### New Contributors
* @nazzer23 made their first contribution in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/367

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.2.0...bitbucket-push-and-pull-request-3.3.0

## 3.2.0 (2025-02-26)

### What's Changed
* Plugin modernization to reduce hpi size by @mawinter69 in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/355

### New Contributors
* @mawinter69 made their first contribution in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/355

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.1.5...bitbucket-push-and-pull-request-3.2.0

## 3.1.4 (2024-10-29)

### Closed Issues
- #358

## What's Changed
* Use `jenkins.baseline` to reduce bom update mistakes by @strangelookingnerd in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/356
* Changed model for Bitbucket Server Payload by @RMadsenG in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/359

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.1.4...bitbucket-push-and-pull-request-3.1.5

## 3.1.3 (2024-10-29)
* Fix: #350 and #348 

### Closed Issues
- #350
- #348

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.1.2...bitbucket-push-and-pull-request-3.1.3

## 3.1.2 (2024-10-14)
* add git plugin interaction explanation and status propagation feature… by @julioc-p in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/342
* 198 skipping resolution of commit since it originates from another repository by @julioc-p in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/341
* Reformat declarative pipeline by @julioc-p in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/344
* use merge commit for build if event is pull request fulfilled by @julioc-p in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/346
* update help so that it does not recommend the refs/heads branch speci… by @julioc-p in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/345

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.1.1...bitbucket-push-and-pull-request-3.1.2

## 3.1.1 (2024-09-19)

### What's Changed
* Fix: Fix npe for propagation url settings by @solarlodge in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/340

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.1.0...bitbucket-push-and-pull-request-3.1.1

## 3.1.0 (2024-09-12)

### What's Changed
* New field for status propagation of pipeline by @julioc-p in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/338
* add implementation of method getPullRequestUrl() and refactoring. by @cdelmonte-zg  #339

### Closed Issues
- #331
- #332 
- #334 
- #337 

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.0.3...bitbucket-push-and-pull-request-3.1.0
## 3.0.3 (2024-08-16)

### What's Changed
* Use "get" prefix for configuration attribute getters by @laudrup in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/328
* #334 - fix log message pattern to include parameter index by @Gozke in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/335
* Enable Jenkins Security Scan by @strangelookingnerd in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/333

### New Contributors
* @laudrup made their first contribution in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/328
* @strangelookingnerd made their first contribution in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/333

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.0.2...bitbucket-push-and-pull-request-3.0.3

## 3.0.3 (2024-08-16)

### What's Changed
* Use "get" prefix for configuration attribute getters by @laudrup in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/328
* #334 - fix log message pattern to include parameter index by @Gozke in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/335
* Enable Jenkins Security Scan by @strangelookingnerd in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/333

### New Contributors
* @laudrup made their first contribution in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/328
* @strangelookingnerd made their first contribution in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/333

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.0.2...bitbucket-push-and-pull-request-3.0.3

## 3.0.2 (2024-01-31)

### What's Changed
Added Documentation on Bitbucket Cloud integration for build status propagation back to BB-cloud (tnx @ccecvb))

### Closed Issues:
#316 Documentation on Bitbucket Cloud integration for build status propagation back to BB-cloud

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.0.1...bitbucket-push-and-pull-request-3.0.2

## 3.0.1 (2023-12-08)

### What's Changed
- Fix issue #314 
- Fix issue #310 

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-3.0.0...bitbucket-push-and-pull-request-3.0.1

## 3.0.0 (2023-10-14)

### What's Changed
* Porting to Java 11
* Add new feature "Add option for single triggered job", thanks to @solarlodge 
* Fix issue #306

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.8.4...bitbucket-push-and-pull-request-3.0.0

## 2.8.4 (2023-08-30)

### What's Changed
* fix for security issue security-3165

## 2.8.3 (2022-07-29)

### What's Changed
* fix log by @cdelmonte-zg in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/274

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.8.2...bitbucket-push-and-pull-request-2.8.3

## 2.8.2 (2022-07-10)

### What's Changed
* Replace git.io with expanded URLs by @MarkEWaite in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/253
* Bitbuckt PPR Plugin: request failed. #243 , jenkins pipeline job not… by @cdelmonte-zg in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/255
*  Reduce log level to Fine #269 

### Fixed Bugs
- #241 Jenkins pipeline job not triggered on created pull request 
- #243 Bitbuckt PPR Plugin: request failed.
- [JENKINS-67917 ](https://issues.jenkins.io/browse/JENKINS-67917)

### New Contributors
* @MarkEWaite made their first contribution in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/253
* @jsj1027  made their  first contribution in https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/269

**Full Changelog**: https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.8.1...bitbucket-push-and-pull-request-2.8.2

## News
- Bug fix for state notification

## Relevant Pull requests closed 
#238 fix

## 2.8.0 (2021-11-27)
[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.7.4...bitbucket-push-and-pull-request-2.8.0)

## News
- Added dedicated credentials for at global and at job level to use the Bitbucket Rest API
- Added Action for the event "Pull Request Declined"
- Distinction between "unapprove if job fails" and "decline if job fails"

## Relevant Pull requests closed 
- #225 Feature/update readme
- #221 decline on fail 
- #219 Gozke feature/173 trigger on pr decline
- #206 Feature/consumer auth

## Relevant tickets closed
- #220 add a trigger action for denied PR
- #214 Support ssh-keys to propagate build status to Bitbucket
- #199 Don't decline PRs whenever jenkins job is failed
- #195 Failed pipeline should not decline the PR and just report on the PR

## 2.7.4 (2021-11-17)
[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.7.3...bitbucket-push-and-pull-request-2.7.4)

## News
- Fixed following bug: _It happens from time to time that Bitbucket fires different events shortly one after the other for the same repo. In such cases builds have to queue up and the end result is usually that the build status notification gets mixed up for some of the events._

## Pull requests closed 
- #184 Resolving build key mix-up, by Gozke (tnx)

## Relevant tickets closed
- #195 [help] Failed pipeline should not decline the PR and just report on the PR
- #194 One more pipeline starts during PR update/merge
- #186 HTTP ERROR 403 No valid crumb was included in the request investigating
- #183 [Bug] Queued up builds send notifications to Bitbucket with mixed up key stale

## 2.7.3 (2021-11-10)
[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.7.2...bitbucket-push-and-pull-request-2.7.3)

## News
- Refactoring
- Making it possible to use job name a build key 

## Pull requests closed 
- #197 Refactoring
- #181 Making it possible to use job name a build key 

## Relevant tickets closed
- #180 Make it possible to use job's name as build key during back-propagation enhancement
- #169  Bitbucket Trigger for job is not present
- #172 bitbucket-push-and-pull-request-plugin webhook is not triggering based push


## 2.7.2 (2021-03-30)
[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.7.1...bitbucket-push-and-pull-request-2.7.2)

**Implemented enhancements:**

- Added env vars for latest commit hashes from source and destination branches

**Pull requests closed:**

- #171 Add env vars for latest commit hashes from source and destination branches docs views

**Relevant tickets closed:**

- [Investigation] #163 Only builds latest commit on master if no Git filter matches source branch


## 2.7.1 (2021-03-07)
[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.7.0...bitbucket-push-and-pull-request-2.7.1)

**Fixed bugs:**

- Removed deprecation warning on `triggers()` closure for freestyle jobs (it only affects Pipelines).
- Updated unit tests and docs accordingly.

**Pull requests closed:**

- #168 hotfix/proper triggers dsl deprecation (tnx @rhotau) 

**Relevant tickets closed:**

- [Fix] #166 Job DSL configuration failing
- [Fix] #143 [Docs] Missing DSL

## 2.7.0 (2021-02-18)
[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.6.4...bitbucket-push-and-pull-request-2.7.0)

**Implemented enhancements:**

- Added __global configuration__ 
- Added "silence notifications" option in global configuration
- Added "override default webhook endpoint" option in global configuration

**Relevant tickets closed**

- [Enhancement] #154 Add global configuration 
- [Enhancement] #142 Silence notifications enhancement (tnx @SirMrDexter)

## 2.6.4 (2020-12-18)
[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.6.3...bitbucket-push-and-pull-request-2.6.4)

**Implemented enhancements:**

- Handle for deprecation of DSL triggers{}
 Since job-dsl plugin v1.77, triggers{} has been marked deprecated (see details), this pull request is a proposal of how to handle it by relying solely on properties{}.
(tnx @rhotau )

**Fixed bugs:**

- Fixed problem with PR that trigger simultaneously will override one another 
(tnx @hexonxons )   

**Relevant tickets closed**

* [Bug] #146 PR that trigger simultaneously will override one another  


## 2.6.3 (2020-11-27)
[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.6.2...bitbucket-push-and-pull-request-2.6.3)

**Fixed bugs:**

* Fixed bug BITBUCKET_X_EVENT not populated with full eventKey. 

**Relevant tickets closed**

* [Bug] #152 BITBUCKET_X_EVENT not populated with full eventKey. 

## 2.6.2 (2020-11-25)
[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.6.1...bitbucket-push-and-pull-request-2.6.2)

**Implemented enhancements:**

* Improving logging  

## 2.6.1 (2020-11-23)
[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.6.0...bitbucket-push-and-pull-request-2.6.1)

**Implemented enhancements:**

* Added multibranch pipeline jobs support for BB Server  

**Relevant tickets closed:**

* [Bug]  #149 refs/heads/<branchName> spec in Bitbucket Server push action seems not working properly

## 2.6.0 (2020-11-13)
[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.5.2...bitbucket-push-and-pull-request-2.6.0)

**Implemented enhancements:**

* Added back propagation for build status and approve form BB Server  
* Documentation improved

**Relevant tickets closed:**

* [Bug]  #113 Build status "in progress" will be sent when the build is completed  


## 2.5.2 (2020-10-30)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.5.1...bitbucket-push-and-pull-request-2.5.2)

**Implemented enhancements:**

* Added environment variables for multiconfiguration jobs
* Added description of Bitbucket Push and Pull Request environment variables in the Jenkins list of available environment variables.

**Relevant tickets closed:**

* [Enhancement] missing environment variables for multi configuration #132

## 2.5.1 (2020-10-28)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.5.0...bitbucket-push-and-pull-request-2.5.1)

**Implemented enhancements:**

* Bug fix for multi branch push
* New environment variable for bitbucket-x-event header

**Relevant tickets closed:**

* [Bug] Cloud Push doesn't trigger multi branch pipeline job #134 , #78 
* [Enhancement] `BITBUCKET_X_EVENT` added to environment variables #130  


## 2.5.0 (2020-10-14)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.4.0...bitbucket-push-and-pull-request-2.5)

**Implemented enhancements:**

* Add possibility to trigger jobs only on tag pushes (for Bitbucket Cloud and Bitbucket Server)
* Add trigger for PR comment created (for Bitbucket Server)

**Relevant tickets closed:**

* [Feature] Triggering a job only when tags are pushed #119 
* [Feature] Trigger builds on new tag only #106 

## 2.4.0 (2020-06-20)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.3.3...bitbucket-push-and-pull-request-2.4.0)

**Implemented enhancements:**

* Added build state propagation (for Bitbucket Cloud)
* Added Approve push and pull request by Jenkins on successful build (for Bitbucket Cloud)

**Relevant tickets closed:**

* [Feature] Propagate build status to Bitbucket #23 
* [Feature] Approve pull request on successful build #29

## 2.3.3 (2020-04-19)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.3.2...bitbucket-push-and-pull-request-2.3.3)

**Implemented enhancements:**

* Added triggers for Comments on pull requests from BB Cloud 

**Relevant tickets closed:**

* Create a BucketPPRPullRequestCommentCreatedFilter #64 

## 2.3.2 (2020-04-07)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.3.1...bitbucket-push-and-pull-request-2.3.2)

**Implemented enhancements:**

* Verified compatibility with BitBucket Server 7.0
* Added trigger for "Source branch updated" event of BitBucket Server >= 7.0

**Relevant tickets closed:**

* New "Source branch updated" PR Webhook/Event supported in BBS 7.0 #97 

## 2.3.1 (2020-03-30)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.3.0...bitbucket-push-and-pull-request-2.3.1)

**Implemented enhancements:**

* Feature: New Environment Variables
* More tests
* Code style fixes
* Refactoring
* Updated documentation

## Closed tickets

* Doesn't work branch filter for Cloud BitBucket pull requests #86 
* Webhook does not trigger build on pull request creation #98 
* Not Working With the Pipeline, Kindly help me on this! #63

## 2.3.0 (2020-02-10)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.2.0...bitbucket-push-and-pull-request-2.3.0)

**Implemented enhancements:**
- Moved wiki files to Github
- Improved documentation
- Refactoring
- Code Style fixes
- Add filter for branches on pull requests

**Bug fixes**
- Issue #71: Polling is not available

## 2.2.0 (2019-10-14)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-2.0.0...bitbucket-push-and-pull-request-2.2.0)

**Implemented enhancements:**

- Added checkbox to define if changes on the repos have to be confirmed through the git plugin before starting a job triggered by a push
- Added pull request support for Mercurial on Bitbucket Cloud
- Added support for multiple triggers

**Merged pull requests:**

- #60 change pull request 59 and reformatting by cdelmonte-zg
- #59 adding logic to trigger target branch on merge by raghav-a
- #58 an option for repository hasChange() conditional behaviour by cdelmonte-zg
- #55 workflows: implement isPipelineMultibranch check by macghriogair
- #51 Job DSL multiple triggers by rhotau
- #50 Support for multiple triggers from dsl by rhotau

## 2.0.0 (2019-06-25)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-1.6.4...bitbucket-push-and-pull-request-2.0.0)

**Implemented enhancements:**

- Added pull request support for Bitbucket Server
- Added pull request support for Mercurial on Bitbucket Cloud

**Closed issues:**

- Issue #44 Branch expression matching before triggering the build: expecting fix for Bitbucket Server bug
- Issue #37 Jenkins build triggered from push event with Mercurial instead of git enhancement

**Merged pull requests:**

- #49 Add warnings
- #48 Add pull request support for Bitbucket Server and Mercurial on Bitbucket Cloud

## 1.6.4 (2019-06-19)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-1.6.3...bitbucket-push-and-pull-request-1.6.4)

**Implemented enhancements:**

- Added push support for Mercurial on Bitbucket Cloud

**Closed issues:**

- Issue #38 BITBUCKET\*SOURCE_BRANCH has wrong value for repo:push events
  - Issue #36 Branch expression matching before triggering the build

**Merged pull requests:**

- #47 Develop
- #46 Improving tests for allowed branches
- #45 Develop

## 1.6.3 (2019-06-14)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-1.6.2...bitbucket-push-and-pull-request-1.6.3)

**Closed issues:**

- Issue #36 Branch expression matching before triggering the build
- Issue #30 Version 1.6.2 throws exception after receiving PR payload bug
- Issue #27 Builds not triggering with 1.6.1 and Bitbucket Server 7.0.1 bug
- Issue #26 Add environment variable for git repository url

**Merged pull requests:**

- #41 BranchSpec pattern matching directions (by macghriogair)
- #34 Create CODE_OF_CONDUCT.md (by eiriarte-mendez)

## 1.6.2 (2019-05-10)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-1.6.1...bitbucket-push-and-pull-request-1.6.2)

**Closed issues:**

- Issue #27 Builds not triggering with 1.6.1 and Bitbucket Server 7.0.1 bug

**Merged pull requests:**

- Builds not triggering with 1.6.1 and Bitbucket Server 7.0.1 #28

## 1.6.1 (2019-05-08)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-1.6.0...bitbucket-push-and-pull-request-1.6.1)

**Implemented enhancements:**

- added more enviroment variables and improved the documentation about them

**Closed issues:**

- Improvements#24 Add environment variable for pull request id
- Issue#19 Webhook not triggering
- Improvements#11 BITBUCKET_SOURCE_BRANCH is not injected for SCM poll

**Merged pull requests:**

- _develop_ Enhance environment variables #25

## 1.6.0 (2019-04-29)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/bitbucket-push-and-pull-request-1.5.0...bitbucket-push-and-pull-request-1.6.0)

**Implemented enhancements:**

- split methods of io.jenkins.plugins.bitbucketpushandpullrequest.BitBucketPPRJobProbe to allow unit tests

**Closed issues:**

- Improvements#20 Add trigger for pull request merged
- Improvements#14 Pattern for allowed branches
- Improvements#5 Improve support for BitBucket Server push

**Merged pull requests:**

- Remove deprecated username field from payload #17 by macghriogair
- add support for pattern matching on branches #18 by macghriogair
- Add support for merged pull requests #21 by cdelmonte-zg

## 1.5.0 (2019-04-11)

[Full Changelog](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/compare/master@%7B20days%7D...master)

**Implemented enhancements:**

- split methods of io.jenkins.plugins.bitbucketpushandpullrequest.BitBucketPPRJobProbe to allow unit tests

**Closed issues:**

- Improvements#10 add ssh uri matching for git clone
- Improvements#12 No change-logs or description of features
- Improvements#5 Improve support for BitBucket Server push

**Merged pull requests:**

- gitignore more project specific entries [#13](https://github.com/jenkinsci/bitbucket-push-and-pull-request-plugin/pull/13) by macghriogair
