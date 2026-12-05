package studio.camlink.direct

data class DirectModeState(
    val running: Boolean = false,
    val url: String? = null,
    val viewers: Int = 0,
    val frames: Long = 0,
    val startedAt: Long = 0,
    val resolution: String = "—",
    val fps: Int = 30,
    val transport: String = "WebRTC/H.264",
    val audio: Boolean = false,
    val error: String? = null,
)
