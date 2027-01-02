package br.com.redclaw.jolven.remoteplay

data class SunshineHost(
    val address: String,
    val name: String,
    val httpsPort: Int = 0,
    val serverId: String? = null,
    val paired: Boolean = false,
)

data class SunshineApp(
    val id: Int,
    val name: String,
)
