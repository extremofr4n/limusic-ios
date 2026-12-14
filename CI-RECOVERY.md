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
  failure annotation or compiler log is exposed. Root cause remains undiagnosed.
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
Explicit expression delimiters clarify the gate condition; this is hardening, not
an asserted fix for the unknown startup failure. Base-branch pull_request_target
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
