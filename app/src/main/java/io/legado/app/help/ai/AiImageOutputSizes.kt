package io.legado.app.help.ai

internal data class AiImageOutputSize(
    val ratio: String,
    val size: String,
    val width: Int,
    val height: Int,
) {
    companion object {
        val ModelDefault = AiImageOutputSize("auto", "auto", 0, 0)
    }
}

internal val AiImageOutputSize.selectionKey: String get() = "$ratio/$size"

internal fun List<AiImageOutputSize>.preferredSceneSize(selectedKey: String?): AiImageOutputSize? =
    firstOrNull { it.selectionKey == selectedKey }
        ?: firstOrNull { it.ratio == "3:4" }
        ?: firstOrNull { it.height > it.width }
        ?: firstOrNull()

internal data class AiImageOutputSizeTable(
    val entries: List<AiImageOutputSize>,
    val sizeTiers: List<String> = emptyList(),
    val examplesOnly: Boolean = false,
)

internal val modelDefaultImageSizes = AiImageOutputSizeTable(listOf(AiImageOutputSize.ModelDefault))

internal fun openAiImageSizes(modelId: String, compatible: Boolean): AiImageOutputSizeTable = when {
    gptImage2Family.matches(modelId) -> gptImage2OutputSizes
    !compatible || modelId.startsWith("gpt-image-") -> openAiStandardOutputSizes
    else -> modelDefaultImageSizes
}

internal fun agnesImageSizes(modelId: String): AiImageOutputSizeTable? = when (modelId) {
    "agnes-image-2.0-flash" -> agnesPixelOutputSizes
    "agnes-image-2.1-flash", "agnes-image-2.5-flash" -> agnesTieredOutputSizes
    else -> null
}

private val gptImage2Family = Regex("""gpt-image-2(?:\.\d+(?:-[a-z][a-z0-9-]*)?)?(?:-\d{4}-\d{2}-\d{2})?""")

// https://developers.openai.com/api/docs/guides/image-generation
private val openAiStandardOutputSizes = AiImageOutputSizeTable(
    entries = listOf(
        pixelSize("1:1", 1024, 1024),
        pixelSize("3:2", 1536, 1024),
        pixelSize("2:3", 1024, 1536),
    ),
)

private val gptImage2OutputSizes = AiImageOutputSizeTable(
    entries = openAiStandardOutputSizes.entries + listOf(
        pixelSize("1:1", 2048, 2048),
        pixelSize("16:9", 2048, 1152),
        pixelSize("16:9", 3840, 2160),
        pixelSize("9:16", 2160, 3840),
    ),
    examplesOnly = true,
)

private fun pixelSize(ratio: String, width: Int, height: Int): AiImageOutputSize =
    AiImageOutputSize(ratio, "${width}x${height}", width, height)

// https://wiki.agnes-ai.com/zh-Hans/docs/agnes-image-20-flash
private val agnesPixelOutputSizes = AiImageOutputSizeTable(
    entries = listOf(
        pixelSize("1:1", 1024, 1024),
        pixelSize("4:3", 1024, 768),
        pixelSize("3:4", 768, 1024),
    ),
)

private val agnesSizeTiers = listOf("1K", "2K", "3K", "4K")

// https://wiki.agnes-ai.com/zh-Hans/docs/agnes-image-21-flash
// https://wiki.agnes-ai.com/zh-Hans/docs/agnes-image-25-flash
private val agnesTieredOutputSizes = AiImageOutputSizeTable(
    sizeTiers = agnesSizeTiers,
    entries = listOf(
        "1:1" to listOf(1024 to 1024, 2048 to 2048, 3072 to 3072, 4096 to 4096),
        "3:4" to listOf(864 to 1152, 1728 to 2304, 2592 to 3456, 3456 to 4608),
        "4:3" to listOf(1152 to 864, 2304 to 1728, 3456 to 2592, 4608 to 3456),
        "16:9" to listOf(1312 to 736, 2624 to 1472, 3936 to 2208, 5248 to 2944),
        "9:16" to listOf(736 to 1312, 1472 to 2624, 2208 to 3936, 2944 to 5248),
        "2:3" to listOf(832 to 1248, 1664 to 2496, 2496 to 3744, 3328 to 4992),
        "3:2" to listOf(1248 to 832, 2496 to 1664, 3744 to 2496, 4992 to 3328),
        "21:9" to listOf(1568 to 672, 3136 to 1344, 4704 to 2016, 6272 to 2688),
    ).flatMap { (ratio, dimensions) ->
        agnesSizeTiers.zip(dimensions) { size, (width, height) ->
            AiImageOutputSize(ratio, size, width, height)
        }
    },
)

// Published pixel dimensions for the aspect ratios used by the image APIs.
private fun commonImageRatios(
    square: Int,
    portrait2x3: Pair<Int, Int>,
    portrait3x4: Pair<Int, Int>,
    portrait9x16: Pair<Int, Int>,
): List<AiImageOutputSize> = listOf(
    pixelSize("1:1", square, square),
    pixelSize("2:3", portrait2x3.first, portrait2x3.second),
    pixelSize("3:2", portrait2x3.second, portrait2x3.first),
    pixelSize("3:4", portrait3x4.first, portrait3x4.second),
    pixelSize("4:3", portrait3x4.second, portrait3x4.first),
    pixelSize("9:16", portrait9x16.first, portrait9x16.second),
    pixelSize("16:9", portrait9x16.second, portrait9x16.first),
)

// https://ai.google.dev/gemini-api/docs/image-generation
private val gemini25Sizes = AiImageOutputSizeTable(
    commonImageRatios(1024, 832 to 1248, 864 to 1184, 768 to 1344) + listOf(
        pixelSize("4:5", 896, 1152), pixelSize("5:4", 1152, 896), pixelSize("21:9", 1536, 672),
    ),
)
private val gemini1k = commonImageRatios(1024, 848 to 1264, 896 to 1200, 768 to 1376) + listOf(
    pixelSize("4:5", 928, 1152), pixelSize("5:4", 1152, 928), pixelSize("21:9", 1584, 672),
)
private val geminiWide = listOf(
    pixelSize("1:4", 512, 2048), pixelSize("4:1", 2048, 512),
    pixelSize("1:8", 384, 3072), pixelSize("8:1", 3072, 384),
)

private fun geminiTiers(base: List<AiImageOutputSize>) = AiImageOutputSizeTable(
    entries = base.flatMap { size ->
        listOf(1, 2, 4).map { scale ->
            size.copy(size = "${scale}K", width = size.width * scale, height = size.height * scale)
        }
    },
    sizeTiers = listOf("1K", "2K", "4K"),
    examplesOnly = true,
)

private val geminiProSizes = geminiTiers(gemini1k)
private val geminiWideSizes = geminiTiers(gemini1k + geminiWide)

internal fun geminiImageSizes(modelId: String): AiImageOutputSizeTable {
    val id = modelId.removePrefix("models/")
    return when {
        id.startsWith("gemini-2.5-flash-image") -> gemini25Sizes
        id.startsWith("gemini-3-pro-image") || id == "nano-banana-pro-preview" -> geminiProSizes
        id.startsWith("gemini-3.1-flash-image") || id.startsWith("gemini-nano-banana-2.1") -> geminiWideSizes
        else -> modelDefaultImageSizes
    }
}

// https://docs.byteplus.com/en/docs/modelark/image-generation-tutorial
private val seedream1k = commonImageRatios(1024, 832 to 1248, 864 to 1152, 720 to 1280)
private val seedream2k = commonImageRatios(2048, 1664 to 2496, 1728 to 2304, 1600 to 2848)
private val seedream3k = commonImageRatios(3072, 2496 to 3744, 2592 to 3456, 2304 to 4096)
private val seedream4k = commonImageRatios(4096, 3328 to 4992, 3520 to 4704, 3040 to 5504)
private val seedream4Sizes = AiImageOutputSizeTable(seedream1k + seedream2k + seedream4k, examplesOnly = true)
private val seedream45Sizes = AiImageOutputSizeTable(seedream2k + seedream4k, examplesOnly = true)
private val seedream5LiteSizes = AiImageOutputSizeTable(seedream2k + seedream3k + seedream4k, examplesOnly = true)
private val seedream5Sizes = AiImageOutputSizeTable(
    commonImageRatios(1024, 832 to 1248, 864 to 1152, 800 to 1424) +
        commonImageRatios(1536, 1248 to 1872, 1344 to 1792, 1152 to 2048) +
        commonImageRatios(2048, 1664 to 2496, 1776 to 2368, 1584 to 2816),
    examplesOnly = true,
)

internal fun arkImageSizes(modelId: String): AiImageOutputSizeTable? {
    if (modelId.startsWith("ep-")) return modelDefaultImageSizes
    val version = modelId.removePrefix("doubao-").removePrefix("dola-")
    return when {
        version.startsWith("seedream-4-0") -> seedream4Sizes
        version.startsWith("seedream-4-5") -> seedream45Sizes
        version.startsWith("seedream-5-0-pro") || version.startsWith("seedream-5-0-flash") ||
            version.startsWith("seedream-5-5") -> seedream5Sizes
        version.startsWith("seedream-5-0") -> seedream5LiteSizes
        version.startsWith("seedream-") -> modelDefaultImageSizes
        else -> null
    }
}
