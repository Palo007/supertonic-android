package com.brahmadeo.supertonic.tts.utils.sk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Expected values come from the Python reference (slovak.py helpers + the
 * Supertonic rules) run without espeak. Cases that assert soft letters written
 * by espeak (deti -> dyeti, nikto, otec, ...) and hard_suffixes cases are not
 * portable and are skipped, except where the final spelling is the same.
 */
class SlovakPronunciationTest {

    private fun asset(name: String): File {
        val a = File("src/main/assets/$name")
        return if (a.exists()) a else File("app/src/main/assets/$name")
    }

    private fun loadAll() = SlovakPronunciation.load { n ->
        val f = asset(n)
        if (f.exists()) f.inputStream() else null
    }

    @Before
    fun setUp() = loadAll()

    private fun check(table: List<Pair<String, String>>) {
        for ((src, want) in table) assertEquals("input: $src", want, SlovakPronunciation.apply(src))
    }

    @Test
    fun loaded() = assertTrue(SlovakPronunciation.isLoaded)

    @Test
    fun hardWordsAndForms() = check(listOf(
        "tim" to "tym", "tím" to "tyým", "Tím" to "Tyým", "TÍM" to "TYýM",
        "tímu" to "tyýmu", "tíme" to "tyýme", "tímom" to "tyýmom", "tímy" to "tyýmy",
        "tímov" to "tyýmov", "tímami" to "tyýmami", "tímoch" to "tyýmoch",
        "tímový" to "tyýmovyý", "tímovej" to "tyýmovej",
        "kondícia" to "kondyýcia", "kondíciou" to "kondyýciou", "kondíciami" to "kondyýciami",
        "meditácia" to "medytácia", "meditovať" to "medytovať",
        "list" to "list", "ulica" to "ulica", "hotel" to "hotel", "technika" to "technika",
        "telefón" to "telefóón", "onej" to "onej", "deti" to "deti",
    ))

    @Test
    fun hardStemsRewriteIToY() = check(listOf(
        "kognitívnych" to "kognytyývnych", "kognitívny" to "kognytyývny",
        "kognitívnemu" to "kognytyývnèmu", // stem covers an unseeded form
        "demokratický" to "demokratyckyý", "nikotín" to "nykotyýn", "kandidát" to "kandydát",
        "satelitoch" to "satelytoch",
        // ie/ia/iu is a diphthong: untouched
        "inžinier" to "inžinier", "tendencia" to "tendencia", "meteor" to "meteor",
        "delta" to "delta", "jedenásť" to "jedènásť", "pozitívny" to "pozitiívny",
    ))

    @Test
    fun latinIumViaSayAs() = check(listOf(
        "lítium" to "lyýtyum", "Lítium" to "Lyýtyum", "nyhónium" to "nyhóónium",
    ))

    @Test
    fun capitalIsKept() = check(listOf("Martin" to "Martyn", "martin" to "martyn"))

    @Test
    fun numeralBlocks() = check(listOf(
        // letters before the hard block stay untouched (tisic is only lengthened)
        "tisícjeden" to "tisiícjeden",
        "stojedenásty" to "stojedenásty",
    ))

    @Test
    fun adjectivePlurals() = check(listOf(
        "arogantní ľudia" to "arogantnyý ľudia",
        "zlatí" to "zlatyý", "krásni" to "krásny", "nezvyčajní" to "nezvyčajnyý",
        "pripravení sú" to "pripravenyý suú",
        "sú pripravení" to "suú pripravenyý",
        "sú trénovaní" to "suú tréénovanyý",
        "rozhodnutí sme" to "rozhodnutyý sme",
        // a preposition makes it a noun: left alone (only lengthening)
        "pri trénovaní" to "pri tréénovanií",
        "Pri trénovaní umelej" to "Pri tréénovanií umelej",
        "z oddelení" to "z oddelenií",
        // a twin after a verb subject: noun/verb reading, not hardened
        "on tvrdí" to "on tvrdií",
        "tvrdí ľudia" to "tvrdií ľudia",
    ))

    @Test
    fun fixRows() = check(listOf(
        "odísť" to "odýsť", "predísť" to "predýsť",
        "neodide" to "ňeodyďe",
    ))

    @Test
    fun prefixDBeforeIst() = check(listOf(
        "podíde" to "podýde", "Podíde" to "Podýde", "PODÍDE" to "PODÝDE",
        "podišla" to "podyšla", "odídu" to "odýdu", "odíďte" to "odýďte",
        "Ráno podíde k nám a odíde; neodišiel." to "Ráno podýde k nám a odýďe; ňeodyšiel.",
    ))

    @Test
    fun prefixDNonMatchesAreNotTouched() = check(listOf(
        "podiel" to "podiel", "podiv" to "podiv", "odiaľ" to "odiaľ",
        "nadiktovať" to "nadiktovať", "predikcia" to "predikcia", "podisť" to "podisť",
    ))

    @Test
    fun adjectiveHardE() = check(listOf(
        "šestnásteho" to "šestnástèho", // a stays as-is in _LENGTHEN
        "piateho" to "piatèho", "mladej" to "mladèj", "vodnej" to "vodnèj",
        "krásnemu" to "krásnèmu", "ŠESTNÁSTEHO" to "ŠESTNÁSTÈHO",
        "danej" to "danèj", "dennej" to "dennèj",
    ))

    @Test
    fun adjectiveHardELeftAlone() = check(listOf(
        "nádej" to "nádej", "zlodej" to "zlodej", "menej" to "menej", "tej" to "tej",
        "nej" to "nej", "neho" to "neho", "nemu" to "nemu", "šesťeho" to "šesťeho",
        "umelej" to "umelej", "deti" to "deti", "daňej" to "daňej",
    ))

    @Test
    fun lengthen() = check(listOf(
        "káva" to "káva", "dom" to "dom", "mám" to "mám", "pól" to "póól",
        "míľ" to "miíľ", "rýľ" to "ryýľ", "múka" to "muúka", "vlék" to "vléék",
        "Ďakujem" to "Ďakujem", "Áno" to "Áno", "ô" to "ô", "ä" to "ä", "ia" to "ia",
        "ÚŽASNÝ" to "UúŽASNYý",
    ))

    @Test
    fun punctuationAndDigitsSurvive() {
        assertEquals("Deti, 4. 9. 2026 — tyým!", SlovakPronunciation.apply("Deti, 4. 9. 2026 — tím!"))
    }

    @Test
    fun emptyText() = assertEquals("", SlovakPronunciation.apply(""))

    @Test
    fun missingFilesDegradeQuietly() {
        SlovakPronunciation.load { null }
        assertFalse(SlovakPronunciation.isLoaded)
        // the regex rules still run
        assertEquals("podýde", SlovakPronunciation.apply("podíde"))
        assertEquals("tím".replace("í", "ií"), SlovakPronunciation.apply("tím"))
    }

    @Test
    fun badJsonDegradesQuietly() {
        SlovakPronunciation.load { ByteArrayInputStream("not json {{{".toByteArray()) }
        assertFalse(SlovakPronunciation.isLoaded)
        assertEquals("kognitívny".replace("í", "ií"), SlovakPronunciation.apply("kognitívny"))
    }

    @Test
    fun oneBadFileKeepsTheOthers() {
        SlovakPronunciation.load { n ->
            if (n == SlovakPronunciation.HARD_WORDS_FILE) ByteArrayInputStream("{".toByteArray())
            else asset(n).takeIf { it.exists() }?.inputStream()
        }
        assertTrue(SlovakPronunciation.isLoaded)
        assertEquals("odýsť", SlovakPronunciation.apply("odísť"))
    }
}
