# LiMusic iOS 0.3.1 hotfix candidate

The rollback is the published `v0.3.0` commit `abb5a30fd087b1db05e2e55060f717d3b7ffecd2`. This candidate remains on iOS 16. It needs Apple SDK and physical-device validation.

## Foreground restoration

Offline recovery used the same lock for a full inventory and integrity scan, a song’s local-candidate check, and artwork lookup. Artwork had to wait for the offline lookup before consulting Coil. Streaming had to wait to find out whether the selected song had a local version. Cold or recreated UI paths also read preferences synchronously, and Home showed a loading overlay over an existing feed on refresh.

The candidate checks the 48 MiB memory and 512 MiB disk cache before offline artwork or the network. The artwork index uses a separate lock. Streaming only probes for a local file, and the per-deck lease still verifies the actual downloaded file. Offline inventory verification releases the audio lock between tracks. A stale cached image is available offline and remains visible while an online refresh runs. Failed refreshes preserve the old entry. The persistent cache keeps the existing location, subject to normal iOS cache eviction. Public YouTube thumbnail cache identity ignores only known signature parameters. The in-app UI, system Now Playing and widgets share the same image loader.

Test warm reopen, reopen after overnight suspension, and a cold launch with a large download library. Repeat while offline and on slow Wi-Fi. Tap a visible track and switch to Library while thumbnails are still loading. Check cached artwork, then reconnect and check asynchronous refresh. Look for `Foreground` events `will_enter_foreground`, `did_become_active`, `first_interactive_frame`, `library_ready` and `artwork_ready`. The frame marker is the first Compose frame callback after activation. Confirm touch response separately on the device. Compare the `PlaybackLatency` selection, readiness and advancing timestamps. Do not attach raw account or signed URL data to reports.

## Duration and natural completion

Upstream documented progressive AAC streams whose AVFoundation container duration was longer than the audio. Phase 2 already used the catalog length to advance past the silent tail. Phase 3 added rendition selection and local signal analysis while keeping the duration workaround dependent on a later format-row lookup. The hotfix transports the timing from the same extractor response as its progressive AAC URL. It uses rendition precision when it agrees with the catalog and retains upstream’s catalog correction when they disagree materially. For downloaded audio it asynchronously checks the audio track’s presentation range. It applies a native playback endpoint only when the container substantially exceeds the independent media end. Playback speed changes wall-clock time only. Adaptive streams, video and direct URLs with unknown timing retain their native end. Intentional silence in the audio samples is preserved. The last item pauses at completion and native and watchdog end events share one transition.

Compare the reported 2:00 and 4:50 examples with their actual audible ends. Record displayed duration, position at the last audio sample and time until advancement. Test each track streamed from a cold and warm URL cache and after verified download in airplane mode, as a single item and with a following track. For diagnosis, `AvPlayer` records `corrected_end` with container, rendition and local track times.

| Toggle | Check with the feature off and on |
| --- | --- |
| Crossfade | Exactly one promotion at the expected point. Check repeat-one and the final queue item. |
| Continuous playback | Compatible items can use one native queue. A corrected item still ends at its audio boundary. |
| AutoMix | Downloaded analysis may change overlap timing. It must preserve the media duration. Check a continuous album. |
| EQ | Check both decks and a single offline track with an audible preset. |
| Normalization | Attenuation and ReplayGain must not change media duration or delay the next item. |

Repeat at 1× and 1.5× and with a seek near the end. Include AirPlay or Bluetooth. The Apple regression suite uses a synthetic AAC fixture whose movie header declares 4 s for a 2 s audio track. The fixture is a 1 kHz FFmpeg sine wave with the version 0 `mvhd` duration doubled. It contains no recording or user data.
