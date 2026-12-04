package studio.camlink.direct

data class DirectModeState(
    val running: Boolean = false,
    val url: String? = null,
    val viewers: Int = 0,
    val frames: Long = 0,
    val startedAt: Long = 0,
    val resolution: String = "1280×720",
    val fps: Int = 15,
    val error: String? = null,
)
