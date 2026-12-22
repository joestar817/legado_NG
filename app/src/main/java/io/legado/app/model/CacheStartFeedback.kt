package io.legado.app.model

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import io.legado.app.R
import io.legado.app.utils.toastOnUi
import splitties.init.appCtx

internal enum class CacheStartResult {
    SUBMITTED, SOURCE_MISSING, BOOK_MISSING, UNSUPPORTED, CANCELLED
}

/** 同一次手动操作的各个服务请求共用一个回执。只统计启动结果，不等待章节下载。 */
internal class CacheStartFeedback(
    private val total: Int,
    private val show: (String) -> Unit = { appCtx.toastOnUi(it) },
) : ResultReceiver(Handler(Looper.getMainLooper())) {
    private val counts = IntArray(CacheStartResult.entries.size)
    private var remaining = total

    override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
        if (remaining == 0 || resultCode !in counts.indices) return
        counts[resultCode]++
        if (--remaining != 0) return

        val submitted = counts[CacheStartResult.SUBMITTED.ordinal]
        val missing = counts[CacheStartResult.SOURCE_MISSING.ordinal]
        val gone = counts[CacheStartResult.BOOK_MISSING.ordinal]
        val unsupported = counts[CacheStartResult.UNSUPPORTED.ordinal]
        val skipped = missing + gone + unsupported
        val message = when {
            skipped == 0 -> return
            missing == total && total == 1 -> appCtx.getString(R.string.cache_source_missing)
            missing == total -> appCtx.getString(R.string.cache_all_sources_missing)
            gone == total -> appCtx.getString(R.string.cache_book_missing)
            unsupported == total -> appCtx.getString(R.string.cache_book_unsupported)
            unsupported == skipped -> appCtx.getString(R.string.book_action_eligible_selection, submitted, skipped)
            missing == skipped -> appCtx.getString(R.string.cache_sources_skipped, submitted, missing)
            else -> {
                val reasons = buildList {
                    if (missing > 0) add(appCtx.getString(R.string.cache_missing_source_count, missing))
                    if (gone > 0) add(appCtx.getString(R.string.cache_missing_book_count, gone))
                    if (unsupported > 0) add(appCtx.getString(R.string.cache_unsupported_count, unsupported))
                }
                appCtx.getString(R.string.cache_batch_skipped, submitted, reasons.joinToString(" · "))
            }
        }
        show(message)
    }
}
