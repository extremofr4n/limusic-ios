# iPhone playback latency

Compare integration commit `c694b4191227a7062d3292ad4f96d2f8ad792a60` with
this independently reviewable playback change. Before and after values require
physical iPhone measurements. This Linux workspace has no Apple runtime or
connected iPhone. The targets below remain unverified.

| Scenario | Timing | Target | Baseline | Updated |
| --- | --- | ---: | --- | --- |
| Uncached song | Playlist Play to first audible sample | < 2,000 ms | Unmeasured | Unmeasured |
| Preloaded next song | Next to first audible sample of the new song | < 500 ms | Unmeasured | Unmeasured |
| Downloaded song | Play to first audible sample in Airplane Mode | < 300 ms | Unmeasured | Unmeasured |
| Visual feedback | Play or Next to the existing loading state or updated track display | First display frame after handling the tap | Unmeasured | Unmeasured |

Use the same iPhone, iOS version, network, speaker route, signed build
configuration, and audio-quality settings for both revisions. Use tracks with a
distinct beginning and known silence duration. Record the screen, finger and
audible output together with a high-frame-rate camera that also records audio,
or synchronized capture with a tap marker. Measure tap to first changed frame
and tap to audible onset, with the same onset definition for each build.
Interleave revisions across at least 20 attempts per scenario and report median,
95th percentile, timeouts, failures, and the number of attempts meeting each target.

- Use tracks without saved format rows or downloads for uncached trials. Keep
  track selection and network conditions comparable across revisions.
- For Next, allow the preceding track to play long enough for preparation. The
  updated logs identify completed preroll with `source=preloaded`. Record failed
  or incomplete preparation as well. Repeat rapid skips separately to check
  cancellation and ensure a superseded track never plays or updates the UI.
- For downloaded playback, disable network access after downloading and use a
  fresh launch for the cold-file case. Repeat pause, background/lock-screen,
  route switching, and deletion of a track with an active lease.
- Exercise EQ and crossfade with local and streamed audio. Recheck AirPlay,
  downloads, Japanese romaji, widgets and background playback. Compare stalls
  and cellular data with the same playlist, including pausing or skipping away
  from the preloaded track.

The `PlaybackLatency` log reports elapsed time from the player load request
to source resolution and to an advancing AVPlayer clock. Use these markers to
attribute latency to extraction or AVPlayer startup. Tap handling before the
player receives a request and acoustic output after the clock starts are
measured by the recording.

Playlist pages already on screen can start without waiting for song database
writes. The now-playing display uses the selected row while the cancellable
metadata job reads the database. A locally sorted playlist still needs all its
pages to establish the correct order. Extraction still uses the existing
client order, format selection and last-byte validation. The app prepares one
next audio item once current playback starts, shares pending extraction on a
matching skip, and reuses valid signed URLs. Downloaded files still use the
existing integrity checks and leases. Cold network playback retains AVPlayer's
stall-minimizing behavior.

The active player and standby each own their item, EQ tap and offline lease.
A manual Next can adopt a ready standby only for the same queue slot and source.
Starting a new track checks the current selection even if a queue edit moves
its index while extraction runs. A download replacement or deletion invalidates
an unused standby. The hard link for a deck already rendering survives until
that deck stops, including during an overlap. Rate changes and manual skips
respect the EQ attachment before output starts.

Preloading holds at most one standby and one upstream in-flight next-track resolution. A
non-overlapping preroll has an eight-second preparation window after item
creation. The one-second forward buffer is an AVPlayer preference. The upstream persisted format cache remains the only reusable URL cache. Measure
peak memory and real buffer residency on device during rapid skipping,
foreground and background transitions, and high-bitrate playback.
