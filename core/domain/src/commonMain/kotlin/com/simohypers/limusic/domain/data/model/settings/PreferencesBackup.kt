package com.simohypers.limusic.domain.data.model.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PreferencesBackup(val version: Int = 1, val values: Map<String, String>)

object PortablePreferences {
    private const val MAX_BYTES = 64 * 1024
    private val switches = setOf(
        "normalize_volume", "crossfade_enabled", "crossfade_skip_album", "ios_continuous_playback",
        "equalizer_enabled", "download_wifi_only", "download_liked", "keep_library_downloaded",
        "artwork_colors", "lyrics_romanized", "cover_lyric_romanized", "ios_now_playing_live_activity",
        "ios_player_haptics", "ios_artwork_gestures", "ios_offline_lyrics", "ios_automix", "ios_album_replay_gain",
    )
    val integerRanges = mapOf(
        "ios_loudness_target_offset" to -12..0, "crossfade_duration" to 1000..10_000,
        "maxSongCacheSize" to 0..65_536, "lyrics_offset_ms" to -120_000..120_000,
    )
    val floatRanges = mapOf("playback_speed" to 0.25f..4f, "lyrics_size" to 0.25f..5f)
    private val selectors = setOf(
        "theme_mode", "theme_color_source", "custom_theme_color", "now_playing_style",
        "quality", "ios_cellular_quality", "download_quality", "video_download_quality", "video_quality",
        "romanization_languages", "lyrics_providers", "ios_lyrics_translation_language",
    )
    private val equalizer = setOf("equalizer_bands", "equalizer_preamp")
    val keys = switches + integerRanges.keys + floatRanges.keys + selectors + equalizer

    fun encode(values: Map<String, String>): String =
        Json.encodeToString(PreferencesBackup(values = values.filter { (key, value) -> accepts(key, value) }))

    fun decode(text: String): PreferencesBackup? {
        if (text.encodeToByteArray().size > MAX_BYTES) return null
        val backup = runCatching { Json.decodeFromString<PreferencesBackup>(text) }.getOrNull() ?: return null
        return backup.takeIf { it.version == 1 && it.values.isNotEmpty() && it.values.all { (key, value) -> accepts(key, value) } }
    }

    fun storedValue(key: String, value: String): String {
        if (key !in switches) return value
        val plainBooleans = setOf("ios_player_haptics", "ios_artwork_gestures", "ios_offline_lyrics", "ios_automix", "ios_album_replay_gain")
        return if (key in plainBooleans) value.lowercase() else value.uppercase()
    }

    fun accepts(key: String, value: String): Boolean = when (key) {
        in switches -> value.lowercase() in setOf("true", "false")
        in integerRanges -> value.toIntOrNull()?.let { it in integerRanges.getValue(key) } == true
        in floatRanges -> value.toFloatOrNull()?.let { it.isFinite() && it in floatRanges.getValue(key) } == true
        "equalizer_preamp" -> validGain(value)
        "equalizer_bands" -> value.isBlank() || value.split(',').let { it.size == 10 && it.all(::validGain) }
        in selectors -> value.length <= 160 && value.all { it.isLetterOrDigit() || it in " .,_#-:+" } && "://" !in value
        else -> false
    }

    private fun validGain(value: String) = value.trim().toFloatOrNull()?.let { it.isFinite() && it in -24f..24f } == true
}
