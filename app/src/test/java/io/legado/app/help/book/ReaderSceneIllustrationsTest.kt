package io.legado.app.help.book

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.injectAsAppCtx
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderSceneIllustrationsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val paragraphs = listOf("前文", "他转过轮椅。", "后文")

    @Before
    fun injectContext() {
        app.injectAsAppCtx()
    }

    @Test
    fun draftOnlyChangesItsDimensionsWhenTheAspectRatioChanges() {
        val draft = ReaderSceneDraft(chapter("draft-size"), 1, paragraphs[1], 1024, 1536)

        assertFalse(draft.resize(2048, 3072))
        assertEquals(1024 to 1536, draft.dimensions)
        assertTrue(draft.resize(1536, 1024))
        assertEquals(1536 to 1024, draft.dimensions)
        assertTrue(draft.resize(1024, 1536))
        assertEquals(1024 to 1536, draft.dimensions)
    }

    @Test
    fun deletingAnIllustrationLeavesOtherParagraphsAlone() {
        val chapter = chapter("new-insert")
        val keep = ReaderSceneIllustrations.insert(chapter, 0, paragraphs, picture(Color.RED), expected = null)
        val removed = ReaderSceneIllustrations.insert(chapter, 1, paragraphs, picture(Color.BLUE), expected = null)
        assertTrue(ReaderSceneIllustrations.remove(removed))
        assertEquals(mapOf(0 to keep), ReaderSceneIllustrations.load(chapter, paragraphs))
    }

    @Test
    fun onlyTheCurrentlyConfirmedImageCanBeReplaced() {
        val chapter = chapter("replacement")
        val first = picture(Color.RED)
        val second = picture(Color.BLUE)
        val original = ReaderSceneIllustrations.insert(chapter, 1, paragraphs, first, expected = null)
        assertTrue(runCatching { ReaderSceneIllustrations.insert(chapter, 1, paragraphs, second, expected = null) }.isFailure)
        val revised = ReaderSceneIllustrations.insert(chapter, 1, paragraphs, second, expected = original)
        assertNotEquals(revised.image.id, original.image.id)
        assertTrue(runCatching { ReaderSceneIllustrations.insert(chapter, 1, paragraphs, first, expected = original) }.isFailure)
        assertFalse(ReaderSceneIllustrations.remove(original))
        val saved = requireNotNull(ReaderSceneIllustrations.load(chapter, paragraphs)[1])
        assertEquals(revised.image.id, saved.image.id)
        assertTrue(saved.image.file.readBytes().contentEquals(second.readBytes()))
    }

    @Test
    fun sourceSwitchRetainsImagesAndReanchorsOnlyUniqueParagraphMatches() {
        val original = chapter("old-source")
        val unmatched = original.copy(url = "missing-chapter", title = "另一章", index = 1)
        val target = chapter("new-source", "第 1 章").copy(index = 4)
        val image = picture(Color.RED)
        val first = ReaderSceneIllustrations.insert(original, 1, paragraphs, image, expected = null)
        val second = ReaderSceneIllustrations.insert(unmatched, 1, paragraphs, image, expected = null)

        ReaderSceneIllustrations.inherit(original.bookUrl, target.bookUrl, listOf(target)) { listOf(original, unmatched) }
        val shifted = listOf("增加的段落") + paragraphs
        val attached = requireNotNull(ReaderSceneIllustrations.load(target, shifted)[2])
        assertEquals(first.image.file, attached.image.file)
        assertTrue(attached.fromPreviousSource)
        assertTrue(ReaderSceneIllustrations.load(target, paragraphs + paragraphs[1]).isEmpty())
        val library = ReaderSceneIllustrations.saved(target.bookUrl, listOf(target)).associateBy { it.image.file }
        assertEquals(setOf(first.image.file, second.image.file), library.keys)
        val findChapter = { bookUrl: String, url: String -> target.takeIf { it.bookUrl == bookUrl && it.url == url } }
        val linked = library.getValue(first.image.file)
        assertEquals(target, ReaderSceneIllustrations.resolveChapter(linked, findChapter))
        assertEquals(linked.image.id, attached.image.id)
        assertNull(ReaderSceneIllustrations.resolveChapter(library.getValue(second.image.file), findChapter))

        val third = chapter("third-source")
        ReaderSceneIllustrations.inherit(target.bookUrl, third.bookUrl, listOf(third)) { listOf(target) }
        assertEquals(first.image.file, ReaderSceneIllustrations.load(third, paragraphs)[1]?.image?.file)
        assertEquals(2, ReaderSceneIllustrations.saved(third.bookUrl, listOf(third)).size)
        assertTrue(ReaderSceneIllustrations.saved("unlinked", listOf(chapter("unlinked"))).isEmpty())
    }

    @Test
    fun libraryNavigationLooksUpTheCurrentChapterIndexByUrl() {
        val chapter = chapter("reordered-toc")
        val illustration = ReaderSceneIllustrations.insert(chapter, 1, paragraphs, picture(Color.RED), expected = null)
        val moved = chapter.copy(index = 3)
        val findChapter = { bookUrl: String, url: String -> moved.takeIf { it.bookUrl == bookUrl && it.url == url } }

        assertEquals(moved, ReaderSceneIllustrations.resolveChapter(illustration, findChapter))
        assertNull(ReaderSceneIllustrations.resolveChapter(illustration) { _, _ -> null })
    }

    @Test
    fun aPreviousSourceImageWithoutALocationCanBeOpenedAndRemovedFromTheLibrary() {
        val old = chapter("archive-source")
        val target = chapter("current-source", "第 3 章")
        val archived = ReaderSceneIllustrations.insert(old, 1, paragraphs, picture(Color.BLUE), expected = null)
        val current = ReaderSceneIllustrations.insert(target, 1, paragraphs, picture(Color.RED), expected = null)
        ReaderSceneIllustrations.inherit(old.bookUrl, target.bookUrl, listOf(target)) { listOf(old) }

        val library = ReaderSceneIllustrations.saved(target.bookUrl, listOf(target))
        val missing = library.single { it.fromPreviousSource }
        assertNull(ReaderSceneIllustrations.resolveChapter(missing) { _, _ -> target })
        assertEquals(archived.image, ReaderSceneIllustrations.readImage(missing.image.file))
        assertTrue(ReaderSceneIllustrations.remove(missing))
        assertEquals(listOf(current), ReaderSceneIllustrations.saved(target.bookUrl, listOf(target)))
    }

    @Test
    fun duplicateChapterTitlesRemainInTheGalleryWithoutInsertingIntoEitherChapter() {
        val original = chapter("unique-source")
        ReaderSceneIllustrations.insert(original, 1, paragraphs, picture(Color.RED), expected = null)
        val first = chapter("duplicate-title")
        val second = first.copy(url = "next", index = 1)
        ReaderSceneIllustrations.inherit(original.bookUrl, first.bookUrl, listOf(first, second)) { listOf(original) }
        assertTrue(ReaderSceneIllustrations.load(first, paragraphs).isEmpty())
        assertTrue(ReaderSceneIllustrations.load(second, paragraphs).isEmpty())
        assertEquals(1, ReaderSceneIllustrations.saved(first.bookUrl, listOf(first, second)).size)
    }

    private fun chapter(book: String, title: String = "第1章") =
        BookChapter(bookUrl = book, url = "$book/chapter-1", title = title)

    private fun picture(color: Int): File {
        val file = File.createTempFile("scene-test-", ".image", app.cacheDir)
        val bitmap = Bitmap.createBitmap(16, 24, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        return file
    }
}
