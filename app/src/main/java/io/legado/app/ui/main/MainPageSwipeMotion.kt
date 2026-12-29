package io.legado.app.ui.main

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** Positive means the next page. Stay undecided on a short or predominantly vertical drag. */
internal fun pageSwipeDirection(
    dx: Float,
    dy: Float,
    velocityX: Float,
    density: Float,
): Int {
    val distance = abs(dx)
    if (distance <= abs(dy) * 1.8f) return 0
    // ViewPager also accepts short flings. A flick back toward the origin should not be
    // overridden by the longer outward drag which preceded it.
    val fling = distance > 25f * density && abs(velocityX) > 400f * density
    if (fling && velocityX * dx < 0f) return 0
    if (!fling && distance < 48f * density) return 0
    return if (dx < 0f) 1 else -1
}

internal fun shouldRegrabBookshelfSwipe(
    newDirection: Int?,
    pairDirection: Int,
    settlingToTarget: Boolean,
): Boolean {
    val directionIntoPair = if (settlingToTarget) -pairDirection else pairDirection
    return newDirection == directionIntoPair
}

/** Keep short returns brief and give longer moves time to decelerate. */
internal fun pageSwipeSettleDuration(remainingFraction: Float, requestedMillis: Int): Int {
    if (remainingFraction == 0f) return 0
    val fraction = remainingFraction.coerceAtMost(1f)
    val minimum = (70f + 130f * fraction).roundToInt()
    val maximum = (90f + 230f * fraction).roundToInt()
    return requestedMillis.coerceIn(minimum, maximum)
}

/** Start with ViewPager's distance and velocity calculation before applying the shared limits. */
internal fun pageSwipeReleaseDuration(
    pageWidth: Int,
    remainingDistance: Float,
    velocityX: Float,
): Int {
    if (pageWidth <= 0 || remainingDistance == 0f) return 0
    val remainingFraction = (abs(remainingDistance) / pageWidth).coerceAtMost(1f)
    val velocity = abs(velocityX).toInt()
    val requestedMillis = if (velocity == 0) {
        ((1f + remainingFraction) * 100f).toInt()
    } else {
        val halfWidth = pageWidth / 2
        val distanceInfluence = sin((remainingFraction - 0.5f) * 0.47123894f)
        val adjustedDistance = halfWidth * (1f + distanceInfluence)
        4 * (1000f * adjustedDistance / velocity).roundToInt().coerceAtMost(150)
    }
    return pageSwipeSettleDuration(remainingFraction, requestedMillis)
}
