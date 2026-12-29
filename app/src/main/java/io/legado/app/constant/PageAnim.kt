package io.legado.app.constant

import androidx.annotation.IntDef

@Suppress("ConstPropertyName")
object PageAnim {

    const val coverPageAnim = 0

    const val slidePageAnim = 1

    const val simulationPageAnim = 2

    const val scrollPageAnim = 3

    const val noAnim = 4

    /** 特效翻页（24 种 Canvas 特效） */
    const val effectPageAnim = 5

    @Target(AnnotationTarget.VALUE_PARAMETER)
    @Retention(AnnotationRetention.SOURCE)
    @IntDef(
        coverPageAnim, slidePageAnim, simulationPageAnim,
        scrollPageAnim, noAnim, effectPageAnim
    )
    annotation class Anim

}