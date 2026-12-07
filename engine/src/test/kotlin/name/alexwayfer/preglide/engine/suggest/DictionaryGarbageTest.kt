package name.alexwayfer.preglide.engine.suggest

import java.nio.charset.Charset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictionaryGarbageTest {
    private val evidence = checkNotNull(javaClass.getResource("/dictionary-garbage.tsv")).readText()
        .lineSequence().filter(String::isNotEmpty).map { it.split('\t') }.toList()

    @Test
    fun everyRejectedSpellingHasReversibleEncodingEvidence() {
        val windows = Charset.forName("windows-1251")
        val koi = Charset.forName("KOI8-R")
        for ((corrupted, original) in evidence) {
            val recovered = listOf(
                String(corrupted.toByteArray(windows), koi),
                String(corrupted.toByteArray(koi), windows),
            )
            assertTrue(corrupted, recovered.any { it.equals(original, ignoreCase = true) })
            assertTrue(corrupted, isDictionaryGarbage(corrupted.lowercase(Locale.ROOT)))
            assertFalse(original, isDictionaryGarbage(original))
        }
        assertEquals(evidence.size, evidence.map { it.first().lowercase(Locale.ROOT) }.toSet().size)
    }

    @Test
    fun ordinaryWordsAndAbbreviationsAreNotRejected() {
        val valid = listOf(
            "", "hello", "пьёт", "объект", "Ын", "кое-что", "по-моему", "ха-ха", "Би-би-си",
            "бдсм", "ВГТРК", "МБОУ", "ЛПНП", "ООО", "СССР", "ЗППП", "длинношеее", "змееед",
            "кВт", "КоАП", "мАч", "АвтоВАЗ", "МегаФона", "МакГонагалл", "мРНК", "рН", "дБ",
            "ещё", "вышел", "объём", "подъём", "съесть",
        )
        for (word in valid) {
            assertFalse(word, isDictionaryGarbage(word))
        }
    }

    @Test
    fun rejectsMixedCaseMojibakeAndGluedWords() {
        val corrupted = listOf(
            "яНМ", "хЯЙЮРЕКХ", "рЬщ", "еЯнбй", "бллЬ", "рсЭрей", "кЬфй", "пЁп",
            "отзывВаше", "вЕсли", "ИнформацияКомментировать",
        )
        for (word in corrupted) {
            assertTrue(word, isDictionaryGarbage(word))
        }
    }

    @Test
    fun rejectsSingleLetterStuttersAndStretchedWords() {
        val stuttersAndStretched = listOf(
            "В-вы", "н-нет", "ч-что", "э-э", "Я-Я", "я-я-я", "П-почему",
            "нееет", "дааа", "ооочень", "ммм", "ААА",
        )
        for (word in stuttersAndStretched) {
            assertTrue(word, isDictionaryGarbage(word))
        }
    }

    @Test
    fun rejectsConfirmedTyposAndBogusYoSpellings() {
        val typos = listOf(
            "ёщё", "еше", "ешё", "вышёл", "обьем", "обьяснить", "подьем", "сьесть",
            "вообщем", "вобщем", "вобще", "придти", "всетаки", "жё", "ёго", "ищёт", "Ён", "Ёто",
        )
        for (word in typos) {
            assertTrue(word, isDictionaryGarbage(word))
        }
    }
}
