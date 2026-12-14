package com.simohypers.limusic.common

/** Never admit a partial range, unknown/truncated size or unplayable container as a download. */
fun canCommitOfflineAudio(status: Int, expected: Long, actual: Long, playable: Boolean): Boolean =
    status == 200 && expected > 0 && expected == actual && playable

fun isSafeOfflineId(id: String): Boolean = id.matches(Regex("[A-Za-z0-9_-]{1,128}"))
