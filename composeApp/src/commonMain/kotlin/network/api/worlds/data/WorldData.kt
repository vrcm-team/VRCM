package io.github.vrcmteam.vrcm.network.api.worlds.data

import io.github.vrcmteam.vrcm.network.api.files.data.PlatformType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class WorldData(
    val authorId: String,
    val authorName: String,
    val capacity: Int,
    @SerialName("created_at")
    val createdAt: String?,
    val description: String?,
    val favorites: Int?,
    val featured: Boolean?,
    val heat: Int,
    val id: String,
    val favoriteId: String? = null,
    val imageUrl: String,
    val labsPublicationDate: String,
    val name: String,
    val namespace: String?,
    val organization: String,
    val popularity: Int,
    val previewYoutubeId: String? = null,
    val privateOccupants: Int? = null,
    val publicOccupants: Int? = null,
    val publicationDate: String,
    val recommendedCapacity: Int,
    val releaseStatus: String,
    val tags: List<String>,
    val thumbnailImageUrl: String?,
    val udonProducts: List<String>,
    val unityPackages: List<UnityPackage>,
    @SerialName(value = "instances")
    @Serializable(with = InstancesSerializer::class)
    val instances: List<List<String>>? = null,
    @SerialName("updated_at")
    val updatedAt: String?,
    val version: Int?,
    val visits: Int?,
    val urlList: List<String>? = emptyList(),
    val disabledPropAbilities: List<String>? = null,
    val aiDisclosure: String? = null,
)

/** 世界实际发布过 Unity 包的平台，不受文件元数据查询结果影响。 */
val WorldData.supportedPlatforms: List<PlatformType>
    get() = unityPackages.map { it.platform }.distinct()
