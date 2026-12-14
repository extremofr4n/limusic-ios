# First native build and test artifact

**Baseline now succeeded:** see [native validation status](NATIVE-VALIDATION-STATUS.md).
The owner confirms independent review of Codemagic build #3 artifacts: source e8e0c5b,
pipeline 39ecff6, seven Kotlin and two hosted Swift tests passed with no failures/skips,
ARM64 iPhone build and 42.48 MB unsigned IPA. The owner also passed signed/sideloaded baseline checks on iPhone17 Pro Max/iOS27;
no iOS16-device or feature acceptance is implied. The prepared feature stages/caches require separate approval and native
execution. Earlier failed/unrun observations below are historical records.

**Latest SDK fix:** [SDK availability and iOS-only validation](ci/apple/SDK-AVAILABILITY.md).
The owner reports the second Codemagic attempt passed authentication/licenses but
could not find platforms;android-37. Google's stable catalog uses android-37.0.
The iOS task graph does not request Android tasks; preparation no longer installs
Android packages and CI disables automatic SDK downloads. Production Android SDK
settings and pinned application source remain unchanged. No CI build was launched.

**Token setup:** [Codemagic rate-limit recovery](ci/apple/CODEMAGIC-RETRY.md).
Earlier queue/activation observations below are historical snapshots.

## Verified infrastructure evidence — 14 December 2026

The existing [run 49398773857](https://github.com/extremofr4n/limusic-ios/actions/runs/49398773857)
finished **failure** at 21:50:54 UTC. It ran the CI recovery proposal commit
`5d844ece716b85a61ac20f99d6a44560f6ff41c1`, with `baseline_probe=true`.
Its `compile-apple` job `152042496199` ended **cancelled**, with `runner_id=0`,
empty runner name, requested label `macos-15`, and **zero executed steps**.
No cancellation was requested by this session.

The job's check-run annotations say exactly:

> The job was not acquired by Runner of type hosted even after multiple attempts

> Due to capacity constraints, jobs targeting macOS arm64 runners may experience longer queue times.

These are GitHub's infrastructure diagnostics. There is no checkout, compiler error,
test result, or IPA in that run. It confirms failure to acquire a hosted runner;
it does not reveal the underlying fleet incident, queue placement or account-level
eligibility decision. Do not describe it as a source compilation failure.

| Possible cause | Actual evidence and limits |
| --- | --- |
| Hosted capacity | GitHub explicitly annotates ARM64 capacity constraints and failed acquisition. Earlier ARM64 runs 49362600203 and 49337820837 have the same messages and no steps. |
| Incorrect label | Official actions/runner-images lists `macos-15` as ARM64 and `macos-15-intel` as x64. Both exist; changing compiler code cannot allocate a machine. Earlier Intel run 49335219346 also failed acquisition (job 151815083197, runner 0, no steps), without the ARM64-specific notice. No evidence that Intel would solve this. |
| Workflow disabled/invalid | iOS foundation (ID 453846749) and iOS IPA (453846750) are registered and active. This dispatch created a job with the requested label. That differs from a workflow startup rejection. |
| Account/repository restriction | Repository API says public, not disabled/archived. Actions permissions, default workflow permissions and runner inventory endpoints return 403 Resource not accessible by integration. This is connector scope, not proof of an account Actions restriction. Billing/identity verification/eligibility and support-side scheduling remain unverified. Previously owner-reported allow-all actions/read-only defaults are historical information, not a fresh settings audit. |
| PR event policy | Public run 49399592043 renders: “GitHub restricts `pull_request_target` on public repositories by default. To allow the event trigger, configure an Actions policy.” It has startup_failure and no jobs. This is separate from the manual macOS job's capacity failure. Preserve PR #6's read-only `pull_request` proposal and contributor exemptions; do not weaken repository policy. |
| Concurrency | Recovery run's workflow uses run-ID-specific concurrency and cancel-in-progress false; no competing active Apple attempt was found by API after it ended. There is no evidence this run was cancelled by concurrency. Inherited feature workflows still have older cancellation settings; do not dispatch those concurrently. |

Evidence commands (public/read-only):

```sh
gh run view 49398773857 --repo extremofr4n/limusic-ios
gh api repos/extremofr4n/limusic-ios/actions/jobs/152042496199
gh api repos/extremofr4n/limusic-ios/check-runs/152042496199/annotations
gh api repos/extremofr4n/limusic-ios/actions/workflows
```

GitHub's public status endpoint and provider pricing websites could not be fetched
from this Cloud environment (proxy CONNECT 403). No global outage conclusion is
inferred. Official provider documentation was instead read from their public GitHub
repositories; account eligibility and live provider capacity have not been checked.

## One serial pipeline attempt after the probe ended

Only after 49398773857 completed and the live guard found no active Apple attempt,
this session dispatched **one** replacement attempt:
[run 49402516233](https://github.com/extremofr4n/limusic-ios/actions/runs/49402516233)
on `ci/native-validation`, pipeline commit
`63f6af272b88df488c97dd2c02089c2099fdac3b`, stage=baseline, package_ipa=true.
The application source remains the immutable baseline SHA below.

At the last recorded check:
- Ubuntu preflight job `152055891890` **succeeded**, 21:55:08–21:55:14 UTC, with
  assigned runner ID `1000000063`. Checkout, duplicate-attempt guard and source
  selection steps actually executed and passed. This rules out blanket disabled
  Actions/hosted-runner access for this repository; it does not prove macOS-specific
  eligibility or third-party action availability.
- Native job `152055978535` requested `macos-15`, was **queued** with no assigned
  runner and an empty steps list. No native build/test result exists yet.
- No parallel Apple attempt, provider signup or cancellation was initiated. Inspect
  this run before any later dispatch, including on an alternative provider.

This documentation checkpoint is newer than the running pipeline commit; it changes
no executable CI code. Resolve the current run's API state rather than treating
this timestamped queue observation as its final outcome.

## Smallest validation route

This **separate proposal branch**, based on CI recovery PR #6, extends the existing
manual `ios-foundation.yml`. It does not modify main, fix/ios-baseline, PR #5, PR #7
or the isolated crossfade experiment. PR #6's gate/security/contributor policy is
unchanged. No automatic push/PR build triggers are added.

One run executes sequentially on one Apple Silicon machine:

1. Linux preflight refuses another queued/running/waiting Apple attempt across the
   repository; only its own run is excluded. It fails closed if the API is unavailable.
2. Checkout the CI scripts and a **second immutable application checkout**:
   baseline `e8e0c5b69aae05dac7108ff80928c286ee2122b6` by default. Verify the SHA.
3. Prepare JDK 21 and XcodeGen, without installing Android SDK packages.
   CI disables Android SDK auto-download; production compileSdk stays 37. Select the documented Xcode 26.0.1
   image path on macos-15; Codemagic's 26.0 image selects 26.0.1 too. Print the actual
   toolchain versions. Native compatibility remains to be demonstrated by the run.
4. Compile composeApp and dependencies for device ARM64 and simulator ARM64;
   execute `:common:iosSimulatorArm64Test`. Require XML with executed passing tests.
5. Generate an XcodeGen **test overlay** next to the source spec, leaving the
   original spec unchanged. Build the real Swift host and generated ComposeApp
   framework; execute two main-actor hosted XCTest smoke checks on an available
   iPhone simulator (iOS >=16): app-root presentation and retained audio/deep-link/
   deployment metadata. Do not create a second Compose controller/player or link
   a second static Kotlin runtime into the test bundle.
6. Require a real `.xcresult` summary with passing tests and zero failures. Retain
   that bundle, XML, logs, source/pipeline SHAs and toolchain manifest as the first
   **test artifact**. Missing/zero tests cannot pass. No continue-on-error is used.
7. Only if `package_ipa=true`, build the same pinned source for device in Debug,
   package the app as an **unsigned** IPA and record SHA-256. No provisioning,
   signing credentials, distribution or release publishing is needed for this gate.
   Signed-device installation and acceptance are separate, still required steps.

Use Debug initially; the inherited Release link memory workaround is not the first
validation target. Modern SDK compilation with deployment target 16 does not prove
behavior on an iOS 16 runtime. These are launch/integration smoke tests, not media,
AirPlay, downloads, EQ or crossfade acceptance tests.

After confirming no active GitHub or external-provider attempt, a manual run can be
requested on this proposal branch using the existing registered workflow:

```sh
gh workflow run ios-foundation.yml --repo extremofr4n/limusic-ios \
  --ref ci/native-validation -f stage=baseline -f package_ipa=true
```

This produces a test artifact before permitting the IPA in the same attempt, avoiding
a second macOS allocation. Never run it in parallel with another provider. Repeated
acquisition failures are a reason to use the fallback or escalate the captured run
IDs to GitHub support, not to repeatedly dispatch or weaken policy.

## Later widget validation, without merging main

Only after baseline native validation passes, manually select `stage=widgets`. It
checks out widget PR #7 at `9f995bfb949f57ae62687b894c5ec7801842ba0c` into the separate
source directory. It does not merge or cherry-pick features into baseline/main.

The same Kotlin/Native and hosted-app gates execute, followed by the branch's
Foundation snapshot/reload/mailbox fixtures and UIKit artwork XCTest. The Xcode app
build embeds the WidgetKit extension; optional IPA packaging verifies its executable
and extension point. Three native tests must pass rather than only the baseline two.
The App Group entitlement/signing, stale/offline states, light/dark/VoiceOver,
background behavior and iOS 16/current iPhone widget acceptance still need signed
physical-device tests. See PR #7 WIDGETS.md. Update the pinned SHA only after review
if that feature branch changes; no floating or user-supplied arbitrary ref is built.

Crossfade PR #8 remains entirely isolated. Its native tests/audio measurements have
not run; no production EQ/crossfade architecture decision or integration is made.
iOS downloads/storageStats remain disabled on all selected source commits.

## Alternative providers

| Provider | Documented option and suitability | Limits / activation |
| --- | --- | --- |
| **Codemagic, recommended fallback** | Official docs list **500 free monthly M2 macOS minutes for personal accounts**, reset monthly. M2 has 12 GB RAM. Xcode 26.0 selects 26.0.1 and supplies iOS simulators/Android tools; official KMM guide supports Gradle plus Xcode. Suitable for this public personal GPL repository without app-signing secrets. | Free minutes are **not available for Teams**. Choose personal M2, keep billing disabled; do not choose paid M4/extra concurrency or enable overage. Availability/eligibility and successful execution are unverified. |
| **CircleCI, secondary option** | Official Free-plan overview explicitly includes a selection of macOS resource classes, and its macOS guide documents Apple Silicon Xcode/simulators. The same provider-independent scripts can be used after choosing a free-plan-supported image/class. | Exact free credit allowance and currently eligible resource classes require checking the account/pricing UI; no numeric allowance or successful build is claimed here. Do not select paid capacity or enable billing. No CircleCI configuration or signup was performed. |

The proposed `codemagic.yaml` has a manual-only `baseline-native` workflow on
`mac_mini_m2`, Xcode 26.0, Java 21 and a 90-minute cap. It clones the pinned public
baseline, uses the **same** scripts/overlays, executes tests before IPA packaging,
and collects artifacts. No webhooks/triggers or signing identities,
App Store publishing or paid resource settings are configured. An application-scoped
limusic_ci_readonly group now supplies the optional API token (see retry guide). The GitHub
API guard rejects an existing GitHub Apple attempt; the operator must also check
for a live Codemagic/CircleCI attempt. Cross-provider locking cannot be guaranteed
by a GitHub-only guard.

**Original proposal checkpoint:** no account signup, repository app installation, credentials,
charges or provider run were performed by Codex. The owner has since run Codemagic;
see the latest retry instructions above. Before activating, the owner must verify
personal free-plan eligibility and disabled billing, select only this repository
with minimum permissions, and manually choose this proposal branch/workflow.
Do not change repository-wide security permissions. Vendor-side YAML validation
has not run. If no free capacity is offered, stop rather than accept billing.

Official documentation snapshots inspected:

- [GitHub runner labels](https://github.com/actions/runner-images/blob/106c7fdcaabe811e1d729457a761ca9ffe17d01e/README.md)
  and [macos-15 ARM64 tools](https://github.com/actions/runner-images/blob/106c7fdcaabe811e1d729457a761ca9ffe17d01e/images/macos/macos-15-arm64-Readme.md).
- [Codemagic pricing](https://github.com/codemagic-ci-cd/codemagic-docs/blob/bd22d4a4d822de49181278a8ac799f2b3bedd6ee/content/billing/pricing.md),
  [Xcode 26.0 image](https://github.com/codemagic-ci-cd/codemagic-docs/blob/bd22d4a4d822de49181278a8ac799f2b3bedd6ee/content/specs-macos/xcode-26-0.md),
  [machine types](https://github.com/codemagic-ci-cd/codemagic-docs/blob/bd22d4a4d822de49181278a8ac799f2b3bedd6ee/content/knowledge-codemagic/machine-type.md),
  [KMM guide](https://github.com/codemagic-ci-cd/codemagic-docs/blob/bd22d4a4d822de49181278a8ac799f2b3bedd6ee/content/yaml-quick-start/building-a-kmm-app.md).
- [CircleCI Free plan](https://github.com/circleci/circleci-docs/blob/af710cb3687be4aac6ccc199d3679835da02cf76/docs/guides/modules/plans-pricing/pages/plan-overview.adoc)
  and [macOS guide](https://github.com/circleci/circleci-docs/blob/af710cb3687be4aac6ccc199d3679835da02cf76/docs/guides/modules/execute/pages/using-macos.adoc).

## Executed locally for this proposal

- `python3 -m unittest discover -s ci/apple -p 'test_*.py' -v`: **11 passing Linux
  fixture tests** for active-run barriers, simulator selection and rejection of
  missing/zero/failed Kotlin/XCTest evidence. These are CI-helper tests, **not native tests**.
- `bash -n ci/apple/validate.sh` and Python compilation: passed.
- `actionlint -shellcheck= -pyflakes= .github/workflows/*.yml`: passed.
- Live read-only `validation.py no-active extremofr4n/limusic-ios`: passed after
  49398773857 ended; this is a point-in-time allocation guard, not a build result.
- YAML/plist static inspection and whitespace checks are recorded in the PR as run.

Swift compilation, XcodeGen generation, Kotlin/Native compilation/tests, hosted
XCTest, WidgetKit fixtures, IPA and signed-device acceptance have **not** executed
on this machine. All existing PRs remain draft, with no merge/flag/security change.
