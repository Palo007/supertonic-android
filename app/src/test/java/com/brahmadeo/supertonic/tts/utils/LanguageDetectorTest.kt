package com.brahmadeo.supertonic.tts.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageDetectorTest {
    private fun d(t: String) = LanguageDetector.detect(t)

    @Test fun slovakDiacritics() = assertEquals("sk", d("Dobrý deň, ako sa máš?"))
    @Test fun singleCau() = assertEquals("sk", d("Čau"))
    @Test fun longSlovakDiacritics() = assertEquals("sk", d("Ďakujem pekne, to je veľmi milé z vašej strany."))
    @Test fun mixedCaseDiacritics() = assertEquals("sk", d("DÔBROVOĽNÍK"))

    @Test fun ahojSvet() = assertEquals("sk", d("ahoj svet"))
    @Test fun plainSlovakSentence() = assertEquals("sk", d("ja som student a mam rad slovensko"))

    @Test fun helloHowAreYou() = assertEquals("en", d("Hello, how are you?"))
    @Test fun quickBrownFox() = assertEquals("en", d("the quick brown fox jumps over the lazy dog"))
    @Test fun singleHi() = assertEquals("en", d("Hi"))
    @Test fun programmingText() = assertEquals("en", d("def function(self): return self.value"))

    @Test fun emptyString() = assertEquals("en", d(""))
    @Test fun whitespaceOnly() = assertEquals("en", d("   "))
    @Test fun numbersOnly() = assertEquals("en", d("12345"))
    @Test fun punctuationOnly() = assertEquals("en", d("...???"))

    @Test fun moreEnglishWords() = assertEquals("en", d("the cat is on the mat a very good cat"))
    @Test fun mostlySlovakWords() = assertEquals("sk", d("ja som bol na tom mieste a videl som to"))

    @Test fun atdNaprC() = assertEquals("sk", d("atd. napr. č."))
    @Test fun tzvTj() = assertEquals("sk", d("tzv. a tj. sú bežné"))

    @Test fun uppercaseEnglish() = assertEquals("en", d("THE QUICK BROWN FOX"))
    @Test fun uppercaseSlovak() = assertEquals("sk", d("AHOJ AKO SA MAS"))

    @Test fun slovakWithPunctuation() = assertEquals("sk", d("Ahoj! Ako sa máš? Som v poriadku."))
    @Test fun englishWithPunctuation() = assertEquals("en", d("Hello! How are you? I'm fine."))

    @Test fun skHasPositiveScore() =
        assertTrue(LanguageDetector.detectDetailed("Dobrý deň, ako sa máš?").score > 0)

    @Test fun enHasNonPositiveScore() =
        assertTrue(LanguageDetector.detectDetailed("Hello, how are you?").score <= 0)

    @Test fun detailedReturnsLangAndScore() {
        val r = LanguageDetector.detectDetailed("Dobrý deň")
        assertEquals("sk", r.lang)
    }

    @Test fun dnesIdemDoSkoly() = assertEquals("sk", d("Dnes idem do skoly"))
    @Test fun mamaMaRada() = assertEquals("sk", d("Mama ma rada"))
    @Test fun velmiPekneDakujem() = assertEquals("sk", d("Velmi pekne dakujem"))
    @Test fun totoJeVelmiDobryNapad() = assertEquals("sk", d("Toto je velmi dobry napad"))
    @Test fun pracujemVSkole() = assertEquals("sk", d("pracujem v skole"))

    @Test fun singleLoanwordStaysEnglish() = assertEquals("en", d("The café in Zurich is very good"))

    @Test fun noDuplicateStopwords() {
        assertEquals(LanguageDetector.SK_STOPWORD_LIST.size, LanguageDetector.SK_STOPWORDS.size)
        assertEquals(LanguageDetector.EN_STOPWORD_LIST.size, LanguageDetector.EN_STOPWORDS.size)
    }

    @Test fun stopwordsTrimmedAndAscii() {
        for (w in LanguageDetector.SK_STOPWORDS + LanguageDetector.EN_STOPWORDS) {
            assertEquals("whitespace-padded entry: '$w'", w.trim(), w)
            assertTrue("non-ASCII stopword entry: '$w'", w.all { it.code < 128 })
        }
    }

    @Test fun englishParagraphWithThreeSlovakWords() {
        val text = "The meeting is tomorrow and we discussed the roadmap with the " +
            "team. Peter said prosím and ďakujem before he left the office " +
            "for the day, which everyone found charming and polite."
        assertEquals("en", d(text))
    }

    @Test fun genuinelySlovakParagraphStillSlovak() {
        val text = "Dnes ráno som sa zobudil skoro a pripravil raňajky pre celú " +
            "rodinu. Moja žena povedala, že chce ísť na prechádzku do parku, " +
            "kým deti ešte spia. Počasie bolo krásne, slnko svietilo a vtáky " +
            "spievali svoje ranné piesne."
        assertEquals("sk", d(text))
    }

    @Test fun runsMixedSegmentsSplitByLanguage() {
        val segs = listOf("This is English text about things.", "Toto je slovenská veta o veciach.")
        assertEquals(listOf("en", "sk"), LanguageDetector.runs(segs))
    }

    @Test fun runsShortUnclearSegmentInheritsRunningLanguage() {
        val segs = listOf(
            "This is clearly English text about the weather today.",
            "Ok.",
            "Another clearly English sentence about the same topic.",
        )
        assertEquals(listOf("en", "en", "en"), LanguageDetector.runs(segs))
    }

    @Test fun runsEmptyInEmptyOut() = assertEquals(emptyList<String>(), LanguageDetector.runs(emptyList()))

    @Test fun dominantPicksMostCharacters() =
        assertEquals(
            "sk",
            LanguageDetector.dominant(listOf("hi", "a much longer stretch of text than the other one"), listOf("en", "sk")),
        )

    @Test fun dominantTieGoesToEnglish() =
        assertEquals("en", LanguageDetector.dominant(listOf("aaaa", "bbbb"), listOf("sk", "en")))

    @Test fun splitSpansRoundTrip() {
        val texts = listOf(
            "", "Hello world", "No punctuation here at all", "A. B! C? D\nE", "Trailing whitespace   ",
            "Ends on a sentence.\n", "\n\n\n", "   ", "Atď. takto to je. Druhá veta tu.",
            "Line one\nLine two\n\nParagraph two", "...!!!???", "No trailing dot at all here",
        )
        for (t in texts) assertEquals(t, LanguageDetector.splitSpans(t).joinToString(""))
    }

    @Test fun splitSpansEmptyGivesEmptyList() = assertEquals(emptyList<String>(), LanguageDetector.splitSpans(""))

    @Test fun splitSpansAtSentenceAndLineBoundaries() {
        val spans = LanguageDetector.splitSpans("First sentence. Second sentence.\nThird line.")
        assertEquals(listOf("First sentence. ", "Second sentence.\n", "Third line."), spans)
    }
}
