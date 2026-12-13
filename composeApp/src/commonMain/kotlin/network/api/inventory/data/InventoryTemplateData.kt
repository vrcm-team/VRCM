package io.github.vrcmteam.vrcm.network.api.inventory.data

import kotlinx.serialization.Serializable

/** An inventory template and the metadata needed to render it. */
@Serializable
data class InventoryTemplateData(
    val id: String = "",
    val metadata: InventoryTemplateMetadata = InventoryTemplateMetadata(),
    val name: String? = null,
    val imageUrl: String? = null,
)

/** Visual assets and optional gradient configuration for an inventory template. */
@Serializable
data class InventoryTemplateMetadata(
    val assets: List<InventoryTemplateAsset> = emptyList(),
    val gradientStart: String? = null,
    val gradientEnd: String? = null,
    val imageUrl: String? = null,
    val fileId: String? = null,
    val animated: Boolean? = null,
    val frames: Int? = null,
    val framesOverTime: Int? = null,
    val loopStyle: String? = null,
    val animationStyle: String? = null,
)

/** A typed asset reference used by an inventory template. */
@Serializable
data class InventoryTemplateAsset(
    val type: String = "",
    val url: String = "",
    val fileId: String? = null,
)
