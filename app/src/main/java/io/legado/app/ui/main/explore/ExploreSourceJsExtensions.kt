package io.legado.app.ui.main.explore

import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import io.legado.app.data.entities.BaseSource
import io.legado.app.ui.login.SourceLoginJsExtensions
import io.legado.app.utils.InfoMap
import kotlinx.coroutines.launch

@Composable
internal fun rememberExploreSourceJsExtensions(
    source: BaseSource?,
    infoMap: InfoMap,
    onRefresh: () -> Unit,
): SourceLoginJsExtensions {
    val activity = LocalContext.current as? AppCompatActivity
    return key(activity, source?.getKey() ?: infoMap.sourceUrl, infoMap) {
        val scope = rememberCoroutineScope()
        val currentOnRefresh by rememberUpdatedState(onRefresh)
        // 桥接类仅弱持有回调。离开书源后，即使旧脚本第一次调用刷新，也不能再发布。
        val callback = remember(scope) {
            object : SourceLoginJsExtensions.Callback {
                var attached = false

                override fun upUiData(data: Map<String, Any?>?) = Unit

                override fun reUiView(deltaUp: Boolean) {
                    scope.launch { if (attached) currentOnRefresh() }
                }
            }
        }
        DisposableEffect(callback) {
            callback.attached = true
            onDispose { callback.attached = false }
        }
        remember(activity, source, callback) {
            SourceLoginJsExtensions(activity, source, callback = callback)
        }
    }
}
