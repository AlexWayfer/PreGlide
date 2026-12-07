package name.alexwayfer.preglide.engine.glide

import name.alexwayfer.preglide.engine.layout.KeyPoint
import name.alexwayfer.preglide.engine.layout.KeyboardLayout
import name.alexwayfer.preglide.engine.layout.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlideRankingTest {
    @Test
    fun theSlightlyCloserReflexiveVerbCanBeatItsMoreFrequentNoun() {
        val shaving = GlidedWord("бритья", 3_024, 2_236.0, 0, 8.16f)
        val shave = GlidedWord("бриться", 1_126, 615.0, 0, 7.84f)
        val washing = GlidedWord("мытья", 7_598, null, 1, 6.40f)
        val wash = GlidedWord("мыться", 2_393, null, 1, 6.20f)

        assertEquals("бриться", listOf(shaving, shave).rankGlideWords().first().word)
        assertEquals("мыться", listOf(washing, wash).rankGlideWords().first().word)
    }

    @Test
    fun contextAndGeometryCanStillFavorTheNoun() {
        val noun = GlidedWord("бритья", 3_024, 20_000.0, 0, 8.16f)
        val verb = GlidedWord("бриться", 1_126, 615.0, 0, 7.84f)
        val nounWithoutContext = GlidedWord("мытья", 7_598, null, 1, 6.14f)
        val verbWithoutContext = GlidedWord("мыться", 2_393, null, 1, 6.20f)

        assertEquals("бритья", listOf(noun, verb).rankGlideWords().first().word)
        assertEquals("мытья", listOf(nounWithoutContext, verbWithoutContext).rankGlideWords().first().word)
    }

    @Test
    fun aLearnedWordCanWinWhenOnlyItsFirstKeyMatchesTheStartingRow() {
        val expected = GlidedWord("бля", 13_617, 2_773.0, 50, 3.98f)
        val neighbor = GlidedWord("для", 3_832_450, 1_309_007.0, 386, 5.84f)
        val sameRow = GlidedWord("Юля", 5_071, 4_879.0, 0, 3.53f)
        val scores = listOf(neighbor, expected, sameRow)
        val russian = KeyboardLayout.of(Language.Russian)

        assertEquals("бля", scores.rankGlideWords(GlideInitial(russian, KeyPoint(8.81f, 2.34f))).first().word)
        assertEquals("для", scores.rankGlideWords(GlideInitial(russian, KeyPoint(8.81f, 1.50f))).first().word)
        assertEquals("для", scores.rankGlideWords(GlideInitial(russian, KeyPoint(8.88f, 2.13f))).first().word)
        val repeated = listOf(neighbor.copy(cost = 8.06f), expected.copy(cost = 5.61f), sameRow.copy(cost = 4.96f))
        assertEquals("бля", repeated.rankGlideWords(GlideInitial(russian, KeyPoint(8.86f, 2.48f))).first().word)
    }

    @Test
    fun anExactFitCanWinOverMuchStrongerContextForPoorerFits() {
        val contextFavorite = GlidedWord("порно", 97_337, 66_755.0, 1, 3.40f)
        val another = GlidedWord("парень", 217_763, 191_582.0, 0, 6.19f)
        val weakerFit = GlidedWord("прокол", 2_273, 2_022.0, 0, 2.24f)
        val intended = GlidedWord("поел", 3_047, 258.0, 0, 0.44f)

        assertEquals("поел", listOf(contextFavorite, another, weakerFit, intended).rankGlideWords().first().word)
        assertEquals("порно", listOf(contextFavorite, intended.copy(cost = 0.75f)).rankGlideWords().first().word)
    }

    @Test
    fun aLearnedFollowerCannotOverruleAMuchCloserFitThatTheModelFavors() {
        val learned = GlidedWord("прочее", 16_206, 5_054_587.0, 9, 11.55f, modelLikelihood = 435.8)
        val intended = GlidedWord("сочнее", 410, 5.1, 0, 5.27f, modelLikelihood = 5.1)

        assertEquals("сочнее", listOf(learned, intended).rankGlideWords().first().word)
    }

    @Test
    fun aLearnedFollowerKeepsItsContextAdvantageWhenTheShapeFits() {
        val learned = GlidedWord("прочее", 16_206, 5_054_587.0, 9, 5.27f, modelLikelihood = 435.8)
        val other = GlidedWord("сочнее", 410, 5.1, 0, learned.cost, modelLikelihood = 5.1)

        assertEquals(learned, listOf(learned, other).rankGlideWords().first())
    }

    @Test
    fun aPoorFitCannotWinByTheAdditiveBoostForAWordOutsideTheDictionary() {
        val learned = GlidedWord("Хитмане", 0, 0.0, 1, 6.40f)
        val intended = GlidedWord("Живее", 7_462, 1_963.0, 0, 4.19f)

        assertEquals("Живее", listOf(learned, intended).rankGlideWords().first().word)
    }

    @Test
    fun aWeakerFitLosesSomeOfItsLearningBoostOnTheRecordedGlide() {
        val learned = GlidedWord("выполнения", frequency = 50_799, context = 4_478.0, uses = 4, cost = 8.839f)
        val closer = GlidedWord("ведения", frequency = 20_052, context = 9_136.0, uses = 0, cost = 7.919f)
        val intended = GlidedWord("введения", frequency = 17_167, context = 1_586.0, uses = 0, cost = closer.cost)

        val ranked = listOf(learned, closer, intended).rankGlideWords()

        assertEquals(listOf("ведения", "выполнения", "введения"), ranked.map { it.word })
        assertTrue(ranked[1].score < learned.score)
        assertTrue(ranked[1].score > learned.copy(uses = 0, boostUses = 0).score)
    }

    @Test
    fun learningKeepsItsFullWeightForEqualFits() {
        val usual = GlidedWord("ведения", frequency = 2_000, context = null, uses = 0, cost = 2f)
        val learned = GlidedWord("введения", frequency = 1_000, context = null, uses = 1, cost = usual.cost)

        assertEquals(learned, listOf(usual, learned).rankGlideWords().first())
    }

    @Test
    fun aBetterFitWithNegligibleLikelihoodDoesNotWeakenALearnedWord() {
        val likely = GlidedWord("текст", frequency = 2_000, context = null, uses = 2, cost = 2f)
        val rare = GlidedWord("тест", frequency = 1, context = null, uses = 0, cost = 1f)

        assertEquals(likely, listOf(rare, likely).rankGlideWords().first())
    }

    @Test
    fun aCloserCompetitorCanDiscountTheBoostEvenWhenAnotherWordLeadsWithoutIt() {
        val likely = GlidedWord("кот", frequency = 100_000, context = null, uses = 0, cost = 4f)
        val closer = GlidedWord("код", frequency = 4_000, context = null, uses = 0, cost = 2f)
        val learned = GlidedWord("крот", frequency = 7_000, context = null, uses = 4, cost = 3f)

        assertTrue(learned.score > likely.score)
        assertEquals(likely, listOf(learned, likely, closer).rankGlideWords().first())
    }

    @Test
    fun aWordKnownOnlyFromLearningKeepsItsScoreWhenThereIsNoCompetitor() {
        val learned = GlidedWord("кексик", frequency = 0, context = null, uses = 1, cost = 2f)

        assertEquals(listOf(learned), listOf(learned).rankGlideWords())
    }
}
