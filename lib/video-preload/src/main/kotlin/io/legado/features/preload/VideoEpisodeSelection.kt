package io.legado.features.preload

data class VideoVolume<T>(val index: Int, val marker: T?, val episodes: List<T>)

fun <T> videoVolume(chapters: List<T>, markers: List<T>, index: Int, position: (T) -> Int): VideoVolume<T> {
    if (markers.isEmpty()) return VideoVolume(index, null, chapters)
    val volumeIndex = index.takeIf { it in markers.indices } ?: 0
    val marker = markers[volumeIndex]
    val start = position(marker) + 1
    val end = markers.getOrNull(volumeIndex + 1)?.let(position) ?: chapters.size
    val episodes = if (start in 0..end && end <= chapters.size) chapters.subList(start, end) else emptyList()
    return VideoVolume(volumeIndex, marker, episodes)
}

data class VideoEpisode<T>(val index: Int, val chapter: T)

fun <T> videoEpisode(episodes: List<T>, marker: T?, index: Int, playable: (T) -> Boolean): VideoEpisode<T>? {
    if (episodes.isEmpty()) return marker?.takeIf(playable)?.let { VideoEpisode(index, it) }
    val episodeIndex = index.takeIf { it in episodes.indices } ?: 0
    return VideoEpisode(episodeIndex, episodes[episodeIndex])
}
