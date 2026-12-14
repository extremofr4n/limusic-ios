package com.simohypers.limusic.common

/** Never admit a partial range, unknown/truncated size or unplayable container as a download. */
fun canCommitOfflineAudio(status: Int, expected: Long, actual: Long, playable: Boolean): Boolean =
    status == 200 && expected > 0 && expected == actual && playable

fun isSafeOfflineId(id: String): Boolean = id.matches(Regex("[A-Za-z0-9_-]{1,128}"))

const val OFFLINE_STORE_LIMIT: Long = 4L * 1024 * 1024 * 1024
const val OFFLINE_FILE_LIMIT: Long = 512L * 1024 * 1024
const val OFFLINE_FREE_RESERVE: Long = 512L * 1024 * 1024

fun canReserveOffline(bytes: Long, used: Long, reserved: Long, free: Long): Boolean =
    bytes in 1..OFFLINE_FILE_LIMIT && used >= 0 && reserved >= 0 &&
        used <= OFFLINE_STORE_LIMIT && reserved <= OFFLINE_STORE_LIMIT - used &&
        bytes <= OFFLINE_STORE_LIMIT - used - reserved && free >= bytes + OFFLINE_FREE_RESERVE

/** Restoration must never resume or suspend an already running task. */
fun shouldResumeOfflineTask(userPaused: Boolean, suspended: Boolean): Boolean = !userPaused && suspended

/** Durable task identity rejects callbacks from cancelled/superseded retries. */
fun ownsOfflineTransfer(persistedTask: Long?, callbackTask: Long): Boolean = persistedTask != null && persistedTask >= 0 && persistedTask == callbackTask
