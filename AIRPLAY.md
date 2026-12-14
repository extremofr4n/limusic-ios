# AirPlay preparation — feature/airplay

Status: implementation prepared for Claude Code review. AirPlay is NOT verified working.
Depends on the unmerged baseline fixes in PR #2. This feature PR is stacked against
fix/ios-baseline so its diff excludes baseline work. Neither PR may be merged without owner approval.

## Architecture and changes

The shared MediaServiceHandlerImpl owns queue/events, and the iOS data loader binds its
MediaPlayerInterface to AvPlayerMediaPlayer. That backend owns one AVPlayer, resolves streams,
pre-resolves upcoming tracks, and configures AVAudioSession category Playback. IosPlayback
exposes the same AVPlayer to the video surface. NowPlayingBridge publishes metadata and remote
commands, handles interruptions and pauses on old-device-unavailable route changes. Info.plist
already declares background audio. Those playback/session/metadata paths are unchanged here.

The old PlatformCastButton iOS actual was a no-op, and there were no call sites for it.
All existing player output controls reach ImmersiveOutputSheet (directly or through
AudioOutputSheetHost). That sheet now includes the native button on iOS while this phone is
the local playback device; Android output rows, Cast receivers and linked-device behavior
remain unchanged. A controlling linked phone does not route a remote computer's audio.

CastButton.ios.kt hosts AVRoutePickerView using UIKitView. It prefers audio devices over
video devices, uses the current theme's normal tint and transparent background, retains
Apple's active indication and localized accessible route list, and gives button touches
directly to UIKit. The 48 dp button sits inside the existing output sheet with the existing
localized system-output label. The native picker owns discovery/selection; a receiver need
not be present to show the button. Cancelling leaves the existing output sheet intact.

isPlatformCastAvailable means the native picker can render on iOS, not that a route exists.
rememberCastReceivers still returns no Google Cast receivers on iOS. AirPlay does not set
GenericCastState.isRemote: it is an output of the local AVAudioSession, not a Google Cast
handoff. No AVPlayer is replaced, no queue is copied and no remote command handler is added.
There is deliberately no redundant audio-session reconfiguration, MixWithOthers option,
private route API, programmatic button invocation, manual discovery or network entitlement.
AVRoutePickerView is available before iOS 16; no newer API or deployment-target change is used.

## Crossfade and EQ boundary

This patch adds route selection only. Future backends must continue to use one coherent
AVAudioSession and preserve route/interruption/Now Playing behavior. Do not equate receiver-side
external video playback with app-local audio rendering. Neither dual-AVPlayer overlap nor
AVAudioEngine/EQ processing on AirPlay is demonstrated here. Keep crossfade/EQ capability flags
off until the separate audio architecture gate proves processing on the selected route. Do
not model system AirPlay routes as Android output IDs, or recreate players when opening a picker.

The existing route-loss safety policy pauses playback when an old device becomes unavailable;
that may also pause on AirPlay disconnect. Verify this explicitly rather than weakening the
headphone-unplug safety rule. Active receiver names are shown by the native picker; this change
does not add custom AirPlay names to shared output captions.

## Tests and checks

Added iosTest AudioRoutePickerTest for native audio preference, transparent background and
RGBA theme-color bridging. These require UIKit on an Apple test runner and have NOT executed
on this Linux machine. The feature branch's existing ios-foundation workflow additionally
compiles iosSimulatorArm64 test sources; compilation alone does not run them. On an Apple
Silicon Mac with Xcode and dependencies installed, run:

```sh
./gradlew :composeApp:iosSimulatorArm64Test
```

Verify the test task runs the two new tests (in addition to existing tests) on an available
simulator; record simulator/OS, test counts and failures. Confirm UIKit tests execute on the
main thread if the runner reports threading violations; do not suppress those failures.
The baseline shared suite's prior 10 passing tests does not validate this new native UI.

Required physical iPhone checks (unrun):

- iOS 16 and a current iOS: open each existing player's output sheet, theme/light/dark/custom
  accents, portrait/landscape, tap target and VoiceOver; native picker presents and cancels.
- No receivers/offline: UI remains responsive and local playback continues.
- Real AirPlay receiver: select/deselect, change track, seek, pause/resume, volume, receiver
  loss and Wi-Fi loss; no queue reset, duplicated audio, crash or uncontrolled speaker output.
- Lock the phone/background it, use Control Center/headset commands, interrupt with a call
  and recover according to existing policy. Verify metadata/position updates remain correct.
- Switch AirPlay/speaker/Bluetooth/headphones; unplug headphones and confirm safe pause.
- Existing video surface and local audio sources where already supported remain usable.
- Linked playback: while controlling another Limusic device, do not offer this phone's
  native picker as control over that device. Switching back restores the picker.
- Android: existing output sheet/rows/Cast/linked-device behavior is unchanged; run affected
  Android compile/host checks once JitPack/JogAmp access is available.

No receiver, macOS compiler, iOS simulator or signed iPhone is available in this Cloud
Linux environment. Do not infer native compilation or audible playback from diff checks.
Do not call the feature complete until the native tests, Apple compilation and physical
receiver checks have evidence.

## CI evidence

The baseline ARM64 IPA run 49337820837 is left running; this branch does not cancel or alter it.
Feature-specific run URLs and local check outcomes are recorded in the PR description.
No application behavior has been verified by this document.

### Recorded preparation checks

Source commit ac63c4d5d380c9d23d9b858825593f371705bfb6:

- Diff whitespace check passed. The baseline branch remains at e8e0c5b69aae05dac7108ff80928c286ee2122b6; all AirPlay changes are on feature/airplay.
- :composeApp:compileAndroidMain attempted with full Temurin 21, writable Android state and the system trust store. FAILED before the app compilation completed: existing PipePipe/BravePipe dependency downloads returned HTTP 403 from JitPack/JogAmp. This is the same known Cloud dependency blocker; no Android compatibility pass is claimed.
- Apple foundation plus native test-source compilation dispatched: https://github.com/extremofr4n/limusic-ios/actions/runs/49339603717 (queued at recording).
- Feature Debug IPA dispatched: https://github.com/extremofr4n/limusic-ios/actions/runs/49339612053 (queued at recording).
- Native tests were not run; AirPlay audio/session/device behavior remains unverified. Subsequent documentation-only commits do not change the tested source/build tree.

## Independent review follow-up

CI now boots an available iPhone simulator on the ARM64 macos-15 job and executes the two native tests, with XML artifacts. The Gradle simulator run uses the selected UDID. UIKit assertions explicitly switch to Dispatchers.Main.immediate and assert NSThread.isMainThread. Execution is still pending hosted-runner availability. This replaces the earlier compile-only validation plan.

Source inspection confirmed iOS currently inherits an empty audioOutputs list, so no duplicate generic system row exists today. The shared sheet now also excludes generic local output rows on iOS, preventing future duplication beside the native picker. Android rows are untouched.

AVAudioSession category Playback already supports AirPlay audio output on iOS 16; the AllowAirPlay option is intended for PlayAndRecord and is not needed here. No category/options change was made. NowPlayingBridge's old-device-unavailable safety pause remains unchanged. Native accessibility forwarding, theme RGBA bridging and direct UIKit touch handling were inspected and native configuration tests cover tint/background. Actual picker presentation, VoiceOver focus, theme appearance and audible routing still require simulator/device interaction; no such pass is claimed.

Local follow-up validation: Gradle help/configuration PASSED after correcting the optional simulator UDID assignment (set only when provided). This verifies the build DSL on Temurin 21, not UIKit code or simulator execution. The review does not justify changing AVAudioSession category Playback or old-device-unavailable safety. Actual native accessibility, theme screenshots and route-picker modal presentation remain explicitly unverified.

Theme bridge review also found that wide-gamut Compose colors need explicit sRGB conversion before using UIColor RGB components. Added that conversion and a Display P3 fixture to the existing native test. The native fixture remains unexecuted pending Apple CI.
