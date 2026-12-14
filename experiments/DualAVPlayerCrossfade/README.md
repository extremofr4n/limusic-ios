# Isolated dual-AVPlayer feasibility probe

Not referenced by iosApp/project.yml or Gradle; no production backend/feature flag changes.
Based on unchanged baseline e8e0c5b. Android's CURRENT source at lines 2582–2583 in
CrossfadeExoPlayerAdapter is LINEAR (1-t,t), despite older planning comments describing
equal-power behavior. This probe uses that formula. It is not an EQ implementation.

Caller supplies two already-resolved/prepared players and owns every offline lease,
queue transition, streaming resolver, route/audio session, remote command and video layer.
The probe never registers MPRemoteCommandCenter targets or changes AVAudioSession. A
completed callback permits a test host to promote the incoming video/metadata owner ONCE;
cancel/stall leaves outgoing ownership. No production integration has been attempted.
Timer scheduling is a feasibility instrument, not a sample-accurate or proven background
mixer. Owner MUST cancel on seek/queue changes, interruptions, output changes or teardown,
and release the matching per-deck lease after it stops. Playback rate follows the owner.

On an Apple Silicon Mac with XcodeGen: generate this standalone project, build/test the
CrossfadeProbe scheme on an available iPhone simulator. Foundation checks:
`swiftc Sources/LinearCrossfade.swift Checks/LinearCrossfadeChecks.swift -o /tmp/fade-checks`
then run it. Neither Swift checks nor XCTest ran here: this Linux host has no Swift.
No macOS workflow was dispatched for this experiment.

Required evidence before any production-backend decision:
- Duration 0.5/2/5 seconds, gain samples within 0.02 of (1-t,t), monotonic gain; measure
  captured audio overlap duration within 100ms locally, report jitter/latency on AirPlay.
- 20 transitions each: AAC network/network, local/local, mixed; record stalls and errors.
  Zero queue resets, duplicate owner transitions, double scrobbles or leaked audio leases.
- Cancel at 10/50/90%, seek, shuffle/repeat, short next track, failed/slow incoming stream:
  zero unexpected incoming promotion; outgoing remains controllable.
- iOS 16/current iPhone: speaker/headphones/Bluetooth/AirPlay, background/lock, calls,
  route loss and headset/Control Center commands. No loss of headphone safety or stale
  metadata. Verify video-layer owner/picture at transition, not just sound.
- Measure CPU, memory, battery and timer jitter versus unchanged single-player baseline;
  repeat rapid transitions and require no increasing retained-player/lease count.
- Future EQ: AVPlayer is not an AVAudioEngine player node. Prototype supported audio taps
  separately, measure response/clipping and verify both decks and AirPlay rendered audio.
  Receiver-side decoding may bypass local DSP. No EQ capability may be enabled from this
  experiment. Keep streaming/video fallbacks and existing Android behavior intact.

All native/audio acceptance is UNVERIFIED. Failure of this probe is a result to record,
not a reason to replace the production backend or weaken the criteria. Owner approval
and independent review remain necessary before any production integration or merge.

The baseline toolchain/app integration has now passed per owner-reviewed artifacts.
That does not validate this experiment. See AUDIO-FEASIBILITY.md for the next isolated
native/physical gates and EQ measurement proposal. XCTest now has five probe/envelope
fixtures; none has executed in this Linux session. No CI run is requested or approved.
