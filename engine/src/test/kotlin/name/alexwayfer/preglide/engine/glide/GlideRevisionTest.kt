package name.alexwayfer.preglide.engine.glide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlideRevisionTest {
    private val tryWord = GlidedWord("попробую", 21_825, 111.0, 7, 9.33f)
    private val second = GlidedWord("вторую", 28_356, 1_131_703.0, 5, 15.89f)

    @Test
    fun aSmallShapeGainDoesNotReopenTheWordEvenWhenTheScoresAreClose() {
        val maybe = GlidedWord("может", 1_911_128, 3_536_777.0, 261, 6.78f)
        val goes = GlidedWord("идёт", 230_493, 137_193.0, 7, 4.87f)

        assertFalse(canReviseGlideWord(maybe, goes))
    }

    @Test
    fun aLargeShapeGainStillNeedsEnoughSupportFromTheNextWord() {
        assertTrue(canReviseGlideWord(second, tryWord))
        assertFalse(glideContinuationSupportsRevision(second, tryWord, 10.0, 100.0))
        assertTrue(glideContinuationSupportsRevision(second, tryWord, 10.0, 150.0))
    }

    @Test
    fun anAlmostTiedWordWithABetterPathGoesFirst() {
        val seems = GlidedWord("вроде", 156_205, 9_072_711.0, 186, 5.98f)
        val already = GlidedWord("уже", 1_592_331, 4_589_636.0, 218, 5.31f)

        assertEquals(listOf(already, seems), listOf(seems, already).preferGlideShapeOnTie())
        val wellAhead = seems.copy(likelihood = seems.likelihood * 1.1)
        assertEquals(listOf(wellAhead, already), listOf(wellAhead, already).preferGlideShapeOnTie())
    }

    @Test
    fun aMuchBetterPathCanBreakACloseScore() {
        val leading = GlidedWord("нашей", 252_744, 20_128.0, 5, 8.17f)
        val intended = GlidedWord("нахуй", 11_411, 4_599.0, 86, 6.92f)
        val rare = GlidedWord("казней", 503, 681.0, 0, 6.93f)

        assertEquals(listOf(intended, leading, rare), listOf(leading, intended, rare).preferGlideShapeOnTie())

        val wellAhead = leading.copy(likelihood = leading.likelihood * 1.1)
        assertEquals(listOf(wellAhead, intended), listOf(wellAhead, intended).preferGlideShapeOnTie())
    }

    @Test
    fun aBetterPathCanBreakNearlyEqualScoresWithoutContext() {
        val frequent = GlidedWord("мл", 46_835, null, 2, 2.19f)
        val intended = GlidedWord("мол", 17_414, null, 2, 1.30f)

        assertEquals(listOf(intended, frequent), listOf(frequent, intended).preferGlideShapeOnTie())
    }

    @Test
    fun theFirstWordCanTryTheFourthCandidateWhenItsPathStandsOut() {
        val full = GlidedWord("полную", 36_221, 14_541.0, 4, 8.25f)
        val willTry = GlidedWord("попробую", 21_825, 18_746.0, 8, 9.69f)
        val which = GlidedWord("которую", 223_362, 46_089.0, 6, 11f)
        val trying = GlidedWord("пробую", 1_550, 506.0, 54, 6.53f)
        val words = listOf(full, willTry, which, trying)

        assertEquals(listOf(trying), glideRevisionOptions(words, firstWord = true))
        assertEquals(emptyList<GlidedWord>(), glideRevisionOptions(words, firstWord = false))
        assertFalse(glideContinuationSupportsRevision(full, trying, 10.0, 40.0))
        assertTrue(glideContinuationSupportsRevision(full, trying, 10.0, 60.0))
    }

    @Test
    fun aCrowdedGroupOfPathsDoesNotReopenMaybeAtTheStart() {
        val maybe = GlidedWord("может", 1_911_128, 3_536_777.0, 261, 6.78f)
        val goes = GlidedWord("идёт", 230_493, 137_193.0, 7, 4.87f)
        val writes = GlidedWord("пишет", 49_050, 57_485.0, 4, 6f)
        val sit = GlidedWord("сидеть", 59_045, 48_321.0, 2, 5.46f)

        assertEquals(emptyList<GlidedWord>(), glideRevisionOptions(listOf(maybe, goes, writes, sit), firstWord = true))
    }
}
