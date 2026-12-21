package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import com.google.gson.annotations.SerializedName

/** 书源与目录位置决定时间顺序。只有成功解码的时间表才有这一行，空表也可有承接短记。 */
@Entity(
    tableName = "bookTtsVoiceChapters",
    primaryKeys = ["bookUrl", "chapterIndex"],
    indices = [Index(value = ["workKey"])],
    foreignKeys = [ForeignKey(
        entity = BookCharacterProfile::class,
        parentColumns = ["workKey"], childColumns = ["workKey"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class BookTtsVoiceChapter(
    @SerializedName("workKey") val workKey: String,
    @SerializedName("bookUrl") val bookUrl: String,
    @SerializedName("chapterIndex") val chapterIndex: Int,
    @SerializedName("chapterUrl") val chapterUrl: String,
    @SerializedName("sourceHash") val sourceHash: String,
    @SerializedName("revision") val revision: Long,
    @SerializedName("memo") val memo: String,
)

/** 零基坐标。临时演出到 endParagraph 前为止，长期变化不设终点。 */
@Entity(
    tableName = "bookTtsVoiceEvents",
    primaryKeys = ["bookUrl", "chapterIndex", "roleId", "paragraph", "startOffset"],
    indices = [Index(value = ["roleId"]), Index(value = ["bookUrl", "roleId", "endParagraph", "chapterIndex"])],
    foreignKeys = [
        ForeignKey(
            entity = BookTtsVoiceChapter::class,
            parentColumns = ["bookUrl", "chapterIndex"], childColumns = ["bookUrl", "chapterIndex"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = BookTtsCastRole::class,
            parentColumns = ["id"], childColumns = ["roleId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class BookTtsVoiceEvent(
    @SerializedName("bookUrl") val bookUrl: String,
    @SerializedName("chapterIndex") val chapterIndex: Int,
    @SerializedName("roleId") val roleId: Long,
    @SerializedName("paragraph") val paragraph: Int,
    @SerializedName("startOffset") val startOffset: Int,
    @SerializedName("endParagraph") val endParagraph: Int?,
    @SerializedName("endOffset") val endOffset: Int?,
    @SerializedName("band") val band: String,
)
