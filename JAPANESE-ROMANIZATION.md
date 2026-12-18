# Japanese romanization draft

Branch feature/japanese-romanization is based on the unchanged fix/ios-baseline branch,
independently of AirPlay PR #3. No PR is merged. This is a draft with native accuracy gates;
Japanese readings on iOS are NOT verified by Linux tests.

## Design

The existing LyricsRomanizer -> PlatformRomanizer contract and shared KanaRomanizer are reused.
Android retains Kuromoji/IPADIC, dictionary download/verification and its existing settings.
iOS uses Core Foundation CFStringTokenizer with an explicit ja_JP locale and word segmentation,
requesting each Japanese token's LatinTranscription attribute. This is a contextual system
lexicon, not a per-character kanji table, Chinese transliteration, or translation API. The
system lexicon is local; no new downloadable data or third-party dependency is introduced.
The APIs predate iOS 16. Core Foundation objects with Create/Copy ownership are released.
Tokenizer instances are local to each call; there is no shared mutable native tokenizer.

Token ranges use UTF-16 offsets, matching Kotlin substring. Original punctuation, Latin text,
spaces, emoji and digits are preserved; Japanese tokens use system readings where available,
with the shared kana converter as fallback. Unknown kanji retain their original text. The iOS
renderer converts both precomposed and decomposed macrons to explicit long vowels
(raamen/toukyou), uses the everyday reading for standalone 私, and joins the productive
nama prefix to a contiguous katakana word. The native fixtures compare the exact display
readings, including word spaces.

Shared kana corrections implement Hepburn's t before chi in sokuon (matcha), and apostrophe
separation after syllabic n before a vowel/y (shin'ya). Existing long vowels, settings, UI and
Android processing are retained. The change improves these cases on both platforms.

An all-kanji line cannot be distinguished from Chinese by Unicode. With Japanese enabled and
Chinese disabled, all-Han lines now use Japanese. When both are enabled on iOS, Japanese is selected because Chinese is unsupported there.
Android retains Chinese priority because its implementation is available. No new language picker or metadata guessing is introduced. Songs with
all-kanji lyrics still require language preferences because Unicode alone cannot disambiguate them.

The API transforms one String only; it neither parses nor rebuilds timed lyric models. The
existing repository/UI still owns original lines, word/line timestamps and synchronization.
No database schema, timeline, player, lyric preferences or rendering code is changed.

## Tests and acceptance gates

Common JapaneseRomanizationTest covers hiragana/katakana, small kana, gemination, syllabic n,
long vowels, Latin/digit/emoji preservation, disabled settings, and all-Han language selection.
These tests do not require the Android dictionary or network at runtime.

Native JapaneseNativeReadingTest covers different readings of 生 (学生, 生まれる, 生ビール),
kana and mixed-language preservation. The existing iOS foundation workflow on this branch
boots an available ARM64 iPhone simulator and EXECUTES Japanese tests, uploading XML results.
The selected simulator UDID is passed to the lyricsService test run. This branch does not
include or depend on AirPlay code. Native lexicon outputs vary by OS; failing accuracy gates
must be investigated, not replaced with the observed wrong output.

Remaining unverified: Apple compilation/bindings, actual native fixture results, dictionary
quality for uncommon names, lyric-specific/creative kanji readings, particle readings,
performance on long lyric sheets, iOS 16 versus current iOS parity and UI synchronization on
a signed phone. No tokenizer can infer every songwriter's intended pronunciation without
furigana; original text must remain available. No claim of universally accurate kanji reading
or feature completion is made. Confirm Hepburn outputs with a Japanese-speaking reviewer.

Device acceptance: enable Japanese in existing lyrics settings; compare original/romaji while
seeking through line- and word-synced tracks; verify timestamp alignment unchanged, toggles,
font/theme layouts, offline cold launch, mixed English/Japanese songs, unknown kanji fallback,
no duplicate original line, and no UI stalls. Check Android Kuromoji behavior is unchanged
except the two shared Hepburn fixes. Keep Chinese and other language behavior covered.

CI/test evidence is recorded in the PR description. macOS simulator execution and physical
phone acceptance remain required before merging. Existing GPL-3.0 licensing/attribution is
preserved; Apple system APIs require no redistributed lexicon or new library license.

## Recorded local evidence

At dae7514, :lyricsService:testAndroidHostTest --tests '*JapaneseRomanizationTest*' passed on Temurin 21: 3 tests, zero failures/errors/skips; 23 Gradle tasks (15 executed). This validates common logic and compilation of the Android lyrics module, not native kanji readings. The initial local configuration attempt found nullable simulator device-ID assignment; it was corrected before the passing run. Native accuracy tests remain unrun.

## Spacing and language review follow-up

Native token boundaries now insert word spaces where Japanese/Latin letter sequences would otherwise run together; original whitespace, punctuation and emoji gaps remain exact. Tests no longer strip spaces. Native fixtures assert whole phrases (watashi wa toukyou e iku / hon o yomu) plus lexical はし and へや, so contextual particle handling cannot be confused with rewriting letters inside words. Standalone は/へ tokens following Japanese text use wa/e; this conservative tokenizer-boundary rule is not a full part-of-speech parser and still requires native accuracy review. No timestamps or lyric model fields are changed.

All-Han routing now considers actual platform support. On iOS, Chinese remains unsupported, so selecting both Japanese and Chinese uses Japanese for all-Han lines instead of silently returning no reading. Android retains Chinese priority when both are selected because its Chinese implementation exists. Japanese-off/Chinese-only settings remain unchanged.

The common spacing/Hepburn/language tests passed locally after this change (4 tests, no failures or skips). Native spacing, particle pronunciation and accuracy have NOT been verified on Apple. Existing CI jobs were not cancelled or redispatched, to avoid the branch concurrency policy cancelling earlier work.
