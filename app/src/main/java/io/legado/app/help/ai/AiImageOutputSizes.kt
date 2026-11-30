package io.legado.app.help.ai

internal data class AiImageOutputSize(
    val ratio: String,
    val size: String,
    val width: Int,
    val height: Int,
)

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

internal fun AiProviderSetting.imageOutputSizeTable(modelId: String): AiImageOutputSizeTable? =
    imageGenerationProtocol()?.outputSizeTable(modelId)

internal fun AiImageGenerationProtocol.outputSizeTable(modelId: String): AiImageOutputSizeTable? =
    when (this) {
        AiImageGenerationProtocol.OPENAI ->
            if (gptImage2Family.matches(modelId)) gptImage2OutputSizes else openAiStandardOutputSizes
        AiImageGenerationProtocol.AGNES -> when (modelId) {
            "agnes-image-2.0-flash" -> agnesPixelOutputSizes
            "agnes-image-2.1-flash", "agnes-image-2.5-flash" -> agnesTieredOutputSizes
            else -> null
        }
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
