package com.leandro.canalesrd

/** Una fuente de vídeo: tipo + dirección. */
data class Source(val type: String, val url: String) {
    /** hls / dash / progressive se reproducen con ExoPlayer; el resto, en la WebView. */
    val isNative: Boolean
        get() = type == "hls" || type == "dash" || type == "progressive"
}

data class Channel(
    val number: Int,
    val name: String,
    val logo: String,
    val primary: Source,
    val enabled: Boolean,
    val fallback: Source?
)
