package com.codetrio.spatialflow.util

import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.Signal

/** Native libraries are loaded only when an actual conversion is requested. */
internal object FfmpegRuntime {
    private var prepared = false

    @Synchronized
    fun prepare() {
        if (prepared) return
        FFmpegKitConfig.ignoreSignal(Signal.SIGXCPU)
        prepared = true
    }
}
