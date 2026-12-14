# Crossfade and EQ: next isolated acceptance gates

The owner independently reviewed the successful baseline native build (source e8e0c5b,
pipeline 39ecff6): seven Kotlin tests, two hosted Swift tests, ARM64 iPhone build and
unsigned IPA. This establishes toolchain/app integration, not this experiment or
EQ/tap compatibility. No native experiment test has executed. No production audio
backend, queue/session owner, source resolver, feature flag or Android setting changes.

## Next experiment run, only after owner approval

After the AirPlay/offline source foundations are separately validated, use the same
M2/Xcode26.0.1 environment to generate this standalone project and run the
CrossfadeProbe scheme on an available iPhone simulator. Run Checks/LinearCrossfadeChecks
with swiftc too. Keep test results/xcresult and exact experiment SHA. Do not build this
framework into the production app or infer DSP support from the baseline pass.

The expanded XCTest envelope fixtures cover monotonicity, linear gain conservation,
clamps, invalid values and multiplicative master/sleep/duck gain. They still do not
measure overlapping playback, background timers, AirPlay or event ownership. The
probe's two existing AVPlayers belong to the caller; there is no second queue,
remote-command registration, output/session policy or stream resolver.

Before production consideration, instrument a test-only host that supplies prepared
local AAC/network AAC players and records timer/gain/ownership events. Do not let a
fixture create production transfer/queue state. Cancel on seek/queue edits, interruptions,
output changes and teardown. Each offline deck must retain/release its own lease.

## Measured crossfade gate

Use the README matrix: 0.5/2/5-second ramps; gains within 0.02 of Android's linear
(1-t,t), locally captured overlap duration within 100 ms. Record actual AirPlay delay,
not an assumed local tolerance. Run at least 20 transitions per network/network,
local/local and mixed scenario, and cancel at 10/50/90%. Require zero duplicate
promotions/scrobbles/remote owners, retained players or leaked leases. Verify video
surface ownership at the same authoritative handoff. Repeat on iOS16 and current
physical devices, speaker/headphones/Bluetooth/AirPlay, background/lock/calls and
headphone removal. Compare CPU/memory/battery against the single-player baseline.
A simulator math test cannot fill any rendered-audio/device row.

## EQ feasibility work, before choosing a backend

Android reference: core/media/media3/.../audio/EqualizerAudioProcessor.kt uses the
centres **31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000 Hz**, peaking biquads
with **Q=1.41**, a preamp and a shared immutable curve supplied to both crossfade
players. Existing presets/custom DataStore settings remain authoritative. Do not
introduce a new incompatible preset/band format or implement an iOS production EQ yet.

Candidate A is existing AVPlayer sources plus a supported audio-processing tap.
Candidate B is an explicitly decoded/buffered PCM graph for two sources/mix/EQ.
Neither has proven the required progressive/network/local/video/AirPlay combinations.
AVPlayer is not an AVAudioEngine player node; a route picker or two volume controls
does not establish PCM access. Receiver-side rendering may bypass local processing.
Do not change AVAudioSession to MixWithOthers to paper over graph limitations.

Prepare a separate test-only measurement harness proposal after native probe results:

| Measurement | Proposed acceptance / evidence |
| --- | --- |
| PCM access | Record actual input format, frames/callback, rate/channels and continuity for local AAC, progressive AAC and HLS separately; mark unavailable instead of treating zero callbacks as success. |
| Flat bypass | Digital fixture output equals input where bypass promises unchanged samples; no buffer overruns, NaN/Inf or unexplained discontinuities. |
| Response | At each band centre, test isolated +6/-6 dB curves with low-level tones and calibrated flat reference; target within 0.5 dB in controlled digital measurements. Record the actual result, not the configured gain. |
| Headroom | Test positive curves with adequate negative preamp and overlap; count clipped/non-finite samples. Never claim unclipped output based only on settings values. |
| State/smoothing | Change presets/custom bands/preamp during transitions, seeks and rate/route changes; measure discontinuities and ensure both decks use one coherent settings snapshot. |
| Routes | Compare rendered flat/EQ difference on speaker, wired/Bluetooth and real AirPlay. A local tap callback is insufficient if the receiver renders unprocessed content. |
| Ownership/lifecycle | Retain one Now Playing/remote/session owner and video surface, release each deck/lease exactly once, preserve interruption/headphone safety and background behavior. |
| Performance | Report callback worst-case time, underruns, memory/battery and latency relative to unmodified AVPlayer; revise architecture before production if budget is not viable. |

Only a separate reviewed proposal may add this instrumentation; this document adds no
DSP code. Capture source/pipeline/device/OS/route/asset format and sanitized local
fixture IDs with each measurement. Do not include stream URLs, credentials or cookies.
Use original lyrics/timestamps and existing widget snapshots from the authoritative
player; effects must not introduce parallel app state.

All route/PCM/audio measurements remain **unrun**. If either candidate fails required
routes or formats, record the limitation and obtain a product/architecture decision;
do not silently bypass enabled effects or replace the production backend.
