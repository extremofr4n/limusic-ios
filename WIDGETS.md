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
swiftc iosApp/SharedWidget/WidgetSnapshot.swift iosApp/SharedWidget/WidgetReloadGate.swift \
  iosApp/WidgetTests/WidgetSnapshotChecks.swift \
  -o /tmp/limusic-widget-checks
/tmp/limusic-widget-checks
```

On iOS 16 and current iOS, add both widget sizes and verify app opening, update and
expiry behavior, VoiceOver, light and dark appearance, missing artwork and the
offline snapshot. Verify that app audio and lock-screen commands still work. When
integrating the offline branch, retain its existing app delegate and verify widgets
with local artwork after a cold launch.

## Follow-up preparation

Publisher coalesces rapid updates to one latest pending image/metadata pair, bounds JPEG
encoding to nine attempts (216/144/96px and three qualities), and omits images above 96KiB.
A Foundation-only reload gate requests one immediate and one trailing reload per five-minute
window. Fake-clock rapid-update/expiry checks are in WidgetSnapshotChecks. Run it with
WidgetReloadGate.swift added to the swiftc input list. Swift/SwiftUI/UIKit are unavailable
on this Linux machine: these fixtures are NOT executed here. Rendering/compression,
actual WidgetKit scheduling and rapid track-change artwork correctness require Apple tests.

Observer registration now has an ownership token; dismantling an older Compose host cannot
unregister a newer host. It does not stop the playback bridge or lock-screen handlers.
This branch keeps the baseline SwiftUI app; when integrating offline PR #5, retain
DownloadAppDelegate/its completion protocol and combine these Coordinator methods rather
than replacing either app root. App Group identities/entitlements remain matched; XcodeGen
and Swift generated bridge signatures have not been compiled. iOS 16 uses only app-opening
links; no iOS 17 interactive controls were added. Entitlements require signed-device validation.

The rapid-update fixture now exercises the same latest-value mailbox as the publisher, rather than a second coalescing implementation. API/type review uses explicit CGFloat sizes/quality. Foundation fixtures remain unexecuted without Swift.

Native LimusicWidgetTests adds a real UIKit image resize/byte-limit fixture and invalid-image
case. XcodeGen's Limusic scheme lists it under test, not the production source membership.
It has not executed here. Foundation checks require WidgetReloadGate.swift as well as
WidgetSnapshot.swift; current CI command includes both. Linux plist inspection verified the
matching App Groups and WidgetKit extension point; that is not provisioning or XcodeGen proof.

To execute the UIKit fixture on an available simulator (after installing XcodeGen,
JDK 21, the Android SDK and Kotlin dependencies), generate the project and run:

```sh
(cd iosApp && xcodegen generate)
xcodebuild -project iosApp/Limusic.xcodeproj -scheme Limusic \
  -configuration Debug -destination 'platform=iOS Simulator,id=<available-UDID>' \
  CODE_SIGNING_ALLOWED=NO test
```

Select a real available UDID using `xcrun simctl list devices available`. This command
has NOT been run here; it builds the Kotlin simulator framework and hosted app as
well as executing the UIKit test. The dispatch-only IPA workflow runs the Foundation
fixture, not this simulator test. Do not equate packaging with test execution.
