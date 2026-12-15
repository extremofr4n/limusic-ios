package com.simohypers.limusic.ui.component

import com.simohypers.limusic.domain.data.model.download.DownloadFailure
import limusic.composeapp.generated.resources.Res
import limusic.composeapp.generated.resources.offline_download_integrity_failed
import limusic.composeapp.generated.resources.offline_download_network_failed
import limusic.composeapp.generated.resources.offline_download_server_failed
import limusic.composeapp.generated.resources.offline_download_source_failed
import limusic.composeapp.generated.resources.offline_download_storage_failed

internal val DownloadFailure.messageResource
    get() = when (this) {
        DownloadFailure.SOURCE -> Res.string.offline_download_source_failed
        DownloadFailure.NETWORK -> Res.string.offline_download_network_failed
        DownloadFailure.SERVER -> Res.string.offline_download_server_failed
        DownloadFailure.STORAGE -> Res.string.offline_download_storage_failed
        DownloadFailure.INTEGRITY -> Res.string.offline_download_integrity_failed
    }
