package io.legado.app.help.tasks

/** 厂商自启动状态没有统一公开 API，只用于提示，不把品牌或标准白名单推断为授权。 */
internal enum class BackgroundVendor { ZTE, CUSTOM_ANDROID, OTHER }

internal data class ScheduledTaskBackgroundState(
    val batteryExempt: Boolean?,
    val backgroundRestricted: Boolean?,
    val vendor: BackgroundVendor,
) {
    val shouldShowFirstGuide: Boolean
        get() = backgroundRestricted == true || vendor != BackgroundVendor.OTHER

    val primaryIsBatteryRequest: Boolean
        get() = vendor == BackgroundVendor.OTHER && backgroundRestricted != true && batteryExempt == false
}

internal fun classifyBackgroundVendor(manufacturer: String, brand: String): BackgroundVendor {
    val names = listOf(manufacturer, brand).map { it.trim().lowercase(java.util.Locale.ROOT) }
    if (names.any { it in setOf("zte", "nubia", "redmagic", "red magic") }) return BackgroundVendor.ZTE
    if (names.any { it in setOf("xiaomi", "redmi", "poco", "oppo", "realme", "oneplus", "vivo", "iqoo", "huawei", "honor", "samsung") }) {
        return BackgroundVendor.CUSTOM_ANDROID
    }
    return BackgroundVendor.OTHER
}
