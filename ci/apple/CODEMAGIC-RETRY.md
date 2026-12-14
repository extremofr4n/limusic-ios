# Codemagic retry after GitHub API rate limiting

**Baseline build #3 subsequently passed** at pipeline 39ecff6, per the owner's
independent artifact review. See [status and prepared stages](../../NATIVE-VALIDATION-STATUS.md).
Keep the same secure token configuration; no additional build may be launched
without owner approval. Earlier rate/SDK failures below remain historical evidence.

**Latest SDK preparation update:** see [SDK-AVAILABILITY.md](SDK-AVAILABILITY.md).
The authenticated guard passed in the owner's next attempt. That run failed on
an incorrectly named Android package; iOS preparation now installs no Android
packages and disables automatic SDK downloads. Keep the token setup below.

The owner reports build `6b20677d6ec480f3788ed555` acquired a Mac mini M2 and
checked out the repository, then failed in the duplicate-build guard with HTTP 403
rate limit exceeded. This is not a Kotlin/Swift compiler result. No Codemagic
account, build log or secret was accessed by this Codex session.

GitHub API independently confirms run `49402516233` is completed/cancelled (updated
14 December 2026 22:00:23 UTC). The cancellation is not a bypass: every new attempt
still checks the current API state. No builds were launched for this fix.

## Configure before starting a new manual attempt

1. In GitHub **Settings → Developer settings → Personal access tokens → Fine-grained
   tokens**, create a short-lived token with resource owner `extremofr4n`. Select
   **Only select repositories → limusic-ios**. Grant repository **Actions: Read-only**;
   **Metadata: Read-only** is automatic. No write, Administration, Workflows or
   Contents permission is required for this guard/public source checkout. Do not
   change repository-wide Actions permissions or enable billing.
2. In the **Limusic Codemagic application's environment variables**, create the
   application-scoped group **`limusic_ci_readonly`**. Add
   **`LIMUSIC_GITHUB_READ_TOKEN`**, paste the token as its value, and mark it
   **Secure**. The committed YAML imports that exact group. Do not put the value
   in YAML, Git, chat, shell commands or logs. Do not use a paid Team to obtain
   environment groups; use application variables on the personal account.
3. Start a **new manual build** of **`ci/native-validation`**, workflow
   **`baseline-native`**, at the latest pushed commit. Do not simply rebuild the
   old failed commit. Confirm the new configuration includes the secure group.
   YAML already selects **Mac mini M2, Xcode 26.0, Java 21**, and a 90-minute cap.
   Keep billing/overage disabled and enough free minutes available. No signing
   certificate, provisioning profile or App Store Connect key is needed.
4. Confirm no GitHub Apple or other Codemagic/CircleCI attempt is still active.
   Run only this one attempt. The guard checks GitHub, not other providers, and
   is an admission check, not an atomic lock spanning providers.

The token is optional to the Python guard. Without it, anonymous requests still
work when quota permits and fail closed otherwise. The supplied Codemagic YAML
imports the group, so create it for the recommended authenticated path above. If
intentionally using anonymous access, omit the group import; do not add a dummy
credential or disable the guard. On shared hosted IPs this is likely to hit the
same anonymous limit again. An invalid configured token is never retried anonymously.

GitHub Actions needs no new secret: the proposal workflow supplies its ephemeral
`github.token` only to guard steps with workflow permissions `contents: read` and
`actions: read`. Repository settings and the PR gate remain unchanged.

## Rate-limit and duplicate protection behavior

- One unfiltered listing of 100 runs normally replaces five per-status requests.
  All returned runs are inspected, including queued/running/waiting/pending/requested
  Apple workflows on other branches. The current GitHub run alone is exempt.
- Follow pagination until complete, up to 10 pages. An older queued run on a later
  page still blocks. Truncation, changing/incomplete counts, unexpected schema or
  reaching the page budget fails closed rather than treating missing data as idle.
- No automatic retries, backoff sleeps, quota-probe requests or successful-result
  cache. HTTP 403 rate-limit responses and HTTP 429 identify the limit, auth mode,
  reset time/Retry-After when supplied, and explain how to retry manually. Secondary
  limits can apply even with a token; honor the reported delay before retrying.
- 401, non-rate-limit 403/404, network/TLS errors and malformed responses also stop
  the build. Fix credentials/permission or service health; they do not prove an
  empty build queue. Response bodies, headers containing auth, and token values
  are never printed in diagnostics.
- The early admission check and the check immediately before compilation are
  intentionally retained: tools/source preparation can take time and another
  attempt could start during that interval. Both normally cost one request, not
  five. They are separate current-state observations; caching the first would
  weaken duplicate protection. No cross-provider atomic lock is claimed.

## Remaining configuration audit

The following changes were made by source inspection, not tested on a Mac:

| Area | Fix / remaining requirement |
| --- | --- |
| SDK paths | Superseded: iOS preparation no longer requires SDK Manager/ANDROID_HOME or rewrites SDK environment files. No Android package is requested. |
| SDK packages/licenses | Superseded: no Android package/license installation for iOS-only validation. Stable Android SDK package ID is android-37.0 if a separate Android build needs it. See SDK-AVAILABILITY.md for metadata and configuration-only evidence. |
| Java and Xcode | Check JDK 21, ARM64 macOS and Xcode/swiftc early; use preinstalled XcodeGen or install it without Homebrew auto-update. Actual Kotlin 2.4.20/SDK/Xcode compatibility still requires the native run. |
| Source download | Fetch only the immutable baseline commit into the second checkout instead of cloning all branch history. Validation still checks its SHA; no source merges or capability changes. |
| Test/linking | Hosted tests use the real app and test overlay; no extra static Kotlin runtime is linked. Framework/header visibility, generated project and hosted app launch remain uncompiled. Failure is preserved, not skipped. |
| Simulator/artifacts | Select an available iPhone runtime >=16; missing runtime fails with instructions. Require real Kotlin XML and xcresult tests. Device Debug build/unsigned IPA occurs only after tests pass. Simulator availability, report paths/schema, extension embedding and native behavior remain to be verified on Apple tooling. |
| Secrets/signing | Token is used only as a Bearer header for the read-only API guard; no URL/CLI token argument or credential-bearing checkout URL. No signing or publishing is added. Only source/toolchain/test diagnostics and the unsigned IPA are collected. |

## Checks actually run for this revision

- **28 deterministic Linux tests passed**: original 11 evidence fixtures plus 17
  API/authentication/rate-limit/pagination fixtures. No network calls, sleeps or
  real credentials are used by these tests.
- Bash syntax for both Apple scripts, Python compilation, actionlint (without
  shellcheck/pyflakes), YAML/policy assertions and `git diff --check` passed.
- Read-only GitHub query verified the previous run's cancellation.
- **No new GitHub/Codemagic build, authenticated live-token probe, macOS tool setup,
  Swift/Kotlin native test, XcodeGen generation or IPA build was executed.**

PR #9 remains draft. Baseline/main and other feature branches are unchanged;
iOS downloads/storageStats remain disabled, crossfade isolated, production EQ
and crossfade integration deferred.
