package io.github.vrcmteam.vrcm.presentation.screens.avatar

internal object AvatarCoverLimits {
    const val MAX_FILE_BYTES: Long = 10L * 1024L * 1024L
    val ALLOWED_EXTENSIONS = listOf("jpg", "jpeg", "png", "heic", "heif")
}

internal data class AvatarCoverFile(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String,
)
