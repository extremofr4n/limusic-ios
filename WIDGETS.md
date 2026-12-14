# iOS Now Playing widget

The small and medium home screen widgets display the current track's title, artist and
artwork from the existing Now Playing bridge. Tapping the widget opens Limusic without
starting playback or changing the queue. The widget uses system appearance and the
iOS privacy-sensitive view modifier for track details and artwork. On iOS 16 it uses
the same open-app action and has no interactive playback controls.

The app and extension share a versioned, bounded JSON snapshot in the App Group.
It contains only the display fields, a timestamp and embedded thumbnail bytes. The
app writes it atomically, excludes its directory from backups, and does not share
the library database, account information, stream or artwork URLs. The extension
falls back to the Limusic placeholder for unreadable, invalid or hour-old snapshots.
Missing or corrupt artwork gets a music-note placeholder. A written snapshot can be
read offline. WidgetKit controls timeline refresh scheduling.

## Signing and validation

Register `group.com.simohypers.limusic` in the signing team's App Groups. Enable
it for both bundle IDs `com.simohypers.limusic` and
`com.simohypers.limusic.widget`, and use matching provisioning profiles. If the
signing setup uses different identifiers, update both entitlement files and the
group constant in `WidgetSnapshot.swift` together. The unsigned IPA workflow can
check that the extension is embedded. Only a signed install can verify access
to the shared container.

From the repository root, the Foundation-only fixture can be run with Swift:

```sh
swiftc iosApp/SharedWidget/WidgetSnapshot.swift iosApp/WidgetTests/WidgetSnapshotChecks.swift \
  -o /tmp/limusic-widget-checks
/tmp/limusic-widget-checks
```

On iOS 16 and current iOS, add both widget sizes and verify app opening, update and
expiry behavior, VoiceOver, light and dark appearance, missing artwork and the
offline snapshot. Verify that app audio and lock-screen commands still work. When
integrating the offline branch, retain its existing app delegate and verify widgets
with local artwork after a cold launch.
