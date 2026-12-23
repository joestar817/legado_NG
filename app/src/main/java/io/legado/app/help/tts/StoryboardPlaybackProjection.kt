package io.legado.app.help.tts

import io.legado.app.ui.book.character.ChapterStoryboard

/** Adapt only playback coordinates. Never feed this projected storyboard back to generation,
 * character/voice-stage resolution, cache persistence, or the chapter storyboard screen.
 */
internal fun projectStoryboardForPlayback(
    storyboard: ChapterStoryboard,
    chapterText: String,
    playbackParagraphs: List<String>,
): ChapterStoryboard {
    val projection = ReadAloudParagraphProjection(chapterText, playbackParagraphs)
    if (projection.sourceParagraphs == playbackParagraphs) return storyboard
    val bySource = projection.slices.groupBy { it.sourceParagraphIndex }
    return storyboard.copy(scenes = storyboard.scenes.map { scene ->
        scene.copy(segments = scene.segments.flatMap { segment ->
            val text = projection.sourceParagraphs.getOrNull(segment.paragraphIndex)
            check(text != null && segment.start in 0..segment.end &&
                segment.end <= text.length &&
                text.substring(segment.start, segment.end) == segment.text) {
                "分镜内容与整章正文不一致"
            }
            bySource.getValue(segment.paragraphIndex).mapNotNull { slice ->
                val left = maxOf(segment.start, slice.sourceStart)
                val right = minOf(segment.end, slice.sourceEnd)
                if (left >= right) null else segment.copy(
                    paragraphIndex = slice.playbackIndex,
                    text = text.substring(left, right),
                    start = left - slice.sourceStart,
                    end = right - slice.sourceStart,
                )
            }
        })
    })
}
