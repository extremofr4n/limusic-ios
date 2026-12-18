# CI recovery evidence and separate proposal

Baseline ref fix/ios-baseline remains e8e0c5b69aae05dac7108ff80928c286ee2122b6.
No application or feature changes are included in ci/recover-baseline.

## Confirmed observations (2026-12-14)

- AirPlay 49342432661: workflow failure; compile-apple job cancelled, runner_id 0,
  empty runner name and zero steps. Annotation: “The job was not acquired by Runner
  of type hosted even after multiple attempts”; ARM64 capacity-constraint notice.
- Japanese 49341917074 has the same acquisition/capacity annotations. Neither is
  evidence of an Apple compiler failure or executed test.
- PR gate 49344856511 has startup_failure, zero jobs and zero check runs. No usable
  failure annotation or compiler log is exposed. The API did not expose a cause; the owner later supplied the policy annotation below.
- Repository Actions permissions, default token permissions and runner inventory
  endpoints all return 403 Resource not accessible by integration. Repository API
  reports admin/push permission, but that does not grant these connector API scopes.
  This is NOT proof that Actions itself lacks permission. Owner must inspect Actions
  settings/policies and the startup-failure UI message to resolve this gap.
- Workflows are registered and active, except the scheduled Needs info fork workflow.
  Repository is neither archived nor disabled. PR #5 author_association is OWNER;
  its inherited gate condition should skip it. The gate never checks out PR code.
- GitHub runner-images lists macos-15 as ARM64 and macos-15-intel as x64. Both
  previously failed acquisition; changing CPU alone has not restored capacity.
  Live hosted capacity cannot be inferred from a valid label or self-hosted list.
- Checksum-verified actionlint 1.7.12: all FIVE original workflows pass YAML/schema/
  expression checks; all proposed workflows pass too. Shellcheck/pyflakes were not
  available and were explicitly not run. No YAML root cause is claimed.

## Proposed changes and probe

Only this separate draft proposal changes CI. The baseline branch is unchanged.
Explicit expression delimiters clarify the gate condition; lint had already passed.
The later event-policy fix is described below, independently of YAML validity. Base-branch pull_request_target
logic will not change until the proposal is reviewed and adopted.

Each compile/IPA attempt has a run-ID-specific concurrency group and
cancel-in-progress=false. This avoids replacing pending attempts in the same group.
Do not launch duplicates: inspect queued/pending/running jobs before dispatching.
Existing tests and full compile steps remain intact. No continue-on-error is added.

The existing foundation workflow accepts baseline_probe=true: log the allocated
host, Xcode and Java, then compile :composeApp:compileKotlinIosArm64 once. Normal
mode retains both device/simulator compilation. The probe is compile-only: no test
execution, native linking, IPA or device behavior may be claimed from its success.
Only executed machine/Gradle steps establish allocation/build evidence. It is not
a substitute for the full suites and IPA after infrastructure recovers.

All PRs must remain draft and unmerged. Native feature validation remains blocked.

## Owner-provided root cause and settings

The owner supplied the exact startup_failure annotation: “GitHub restricts
pull_request_target on public repositories by default. To allow the event trigger,
configure an Actions policy.” Settings: allow all actions/reusable workflows; no
full-SHA requirement; default token reads contents/packages; Actions PR creation/
approval disabled. None of these repository settings were changed.

The proposal now replaces pull_request_target with pull_request, using only
pull-requests and issues READ permissions; contents and other permissions are none. The same issue-label, 400-line and two-other-
open-PR checks and owner/member/collaborator/bot exemptions remain. Metadata edits,
synchronize and reopen retrigger validation. Violations fail the check; there are no
write/comment/close/approve operations and no checkout/execution of PR code. A separate
privileged workflow is unnecessary. The old policy-blocked base workflow remains in
force until this proposal is reviewed/adopted; no successful live PR-gate execution is
claimed. Local lint passing was never evidence that event policy permitted execution.

Exactly ONE baseline probe was dispatched after listing active runs and finding none:
https://github.com/extremofr4n/limusic-ios/actions/runs/49362600203 (768c1ce).
It completed as workflow failure after 15 minutes; the job was cancelled by the
hosted allocation failure, runner_id 0, runner name empty and steps []. Check annotation:
“The job was not acquired by Runner of type hosted even after multiple attempts”, plus
an ARM64 capacity-constraint notice. No checkout or compiler step ran. This was not a
manual cancellation or a concurrency replacement. No duplicate probe, rerun,
feature macOS build or manual cancellation was launched.

Executed local gate checks after the policy change: actionlint passes all five workflows;
node scripts/test-pr-gate.mjs passes seven fixtures exercising the actual inline script
(accepted/priority/missing/untriaged issue, size threshold, open-PR limit) with no write
APIs available in the mock. The initial fixture lacked the mocked PR author field and
was corrected; no production validation was disabled.

Final state: all PRs #1 through #6 are draft. The AirPlay/Japanese/offline feature
branches also use independent, non-cancelling attempt groups; their tests remain
intact and no feature macOS jobs were dispatched. Baseline e8e0c5b is unchanged.
PR #5 common policy suite passed 5 tests (no failures/errors/skips); native tests and
Apple/device acceptance remain blocked. No baseline/native/IPA success is claimed.

## Follow-up review: owner exemption and platform boundaries

The checked-in job condition and script now pass 10 local Node fixtures. OWNER with
six draft PRs skips before any API validation; MEMBER and Bot exemptions are also
covered. Contributor drafts still count toward the original limit of two total open
PRs; 400-line/accepted/priority rules remain unchanged. The repository API confirms
PRs #1–#6 are all draft with author_association OWNER. This is local condition testing
plus live metadata, NOT a successfully executed GitHub gate run. The read-only
pull_request event and security settings are unchanged by this follow-up.

No new macOS build was launched. Run 49362600203 remains infrastructure evidence:
runner_id 0, no steps, failed allocation/capacity annotation; it is not a compilation
failure and validates no app source. A valid runner label does not prove availability.
Native execution still requires hosted capacity or a Mac and later a signed iPhone.

## Latest follow-up (no CI dispatch)

Read-only pull_request gate, owner/member/collaborator/bot exemptions, contributor
limits and repository-wide settings are unchanged. Re-ran Node gate fixtures:
10 passed. Re-ran actionlint across all five workflows: passed (shellcheck/pyflakes
still unavailable). No native build or test was launched or claimed as passing.
The six-feature merge/dependency/conflict proposal is INTEGRATION-PLAN.md on the
feature/offline-downloads branch, linked from PR #5. It authorizes no merge or build.
Linux offline controller/policy tests now total 15 passing cases; Apple adapters,
UI and physical lifecycle acceptance are not covered by that local result.
