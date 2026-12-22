package com.brahmadeo.supertonic.tts.utils.sk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class SlovakTextNormalizerTest {

    companion object {
        @BeforeClass
        @JvmStatic
        fun loadNouns() {
            val f = listOf(
                File("src/main/assets/sk/sk_nouns_a.json"),
                File("app/src/main/assets/sk/sk_nouns_a.json"),
            ).firstOrNull { it.exists() }
            if (f != null) SlovakTextNormalizer.loadNounsA(f.readText(Charsets.UTF_8))
        }
    }

    private fun sk(text: String) = SlovakTextNormalizer.normalize(text)

    private fun check(vararg pairs: Pair<String, String>) {
        for ((input, want) in pairs) assertEquals("input: $input", want, sk(input))
    }

    // --- speller (values produced by num2words lang="sk") ---
    @Test fun speller_matches_num2words() {
        val cases = mapOf(
            "0" to "nula", "1" to "jeden", "12" to "dvanásť", "21" to "dvadsaťjeden",
            "100" to "sto", "101" to "stojeden", "200" to "dvesto", "1000" to "tisíc",
            "2000" to "dvetisíc", "22000" to "dvadsaťdvatisíc", "100000" to "stotisíc",
            "1000000" to "milión", "3000000" to "tri milióny", "21000000" to "dvadsaťjeden miliónov",
            "1234" to "tisícdvestotridsaťštyri",
            "1234567" to "milión dvestotridsaťštyritisícpäťstošesťdesiatsedem",
            "999999999" to "deväťstodeväťdesiatdeväť miliónov deväťstodeväťdesiatdeväťtisícdeväťstodeväťdesiatdeväť",
            "2300000" to "dva milióny tristotisíc",
            "1000001" to "milión jeden",
        )
        for ((d, w) in cases) assertEquals(d, w, SlovakNumberSpeller.spell(d))
    }

    @Test fun speller_genders_and_fallbacks() {
        assertEquals("jedna", SlovakNumberSpeller.spell("1", 'f'))
        assertEquals("jedno", SlovakNumberSpeller.spell("1", 'n'))
        assertEquals("dve", SlovakNumberSpeller.spell("2", 'f'))
        assertEquals("dva", SlovakNumberSpeller.spell("2", 'm'))
        assertEquals("nula päť", SlovakNumberSpeller.spell("05"))
        assertEquals("1234567890", SlovakNumberSpeller.spell("1234567890"))
        assertEquals("abc", SlovakNumberSpeller.spell("abc"))
    }

    // --- a. dates ---
    @Test fun iso_dates() {
        check(
            "Stalo sa to 2026-09-04 vecer." to "Stalo sa to štvrtého septembra dvetisícdvadsaťšesť vecer.",
            "Kod 2026-19-04 je iny." to "Kod 2026-19-04 je iny.",
            "Bolo to [2026.08.25] vecer." to "Bolo to [dvadsiateho piateho augusta dvetisícdvadsaťšesť] vecer.",
            "2026.13.05" to "2026.13.05",
            "v2024.1.5" to "v2024.1.5",
            "Bolo to 4.9.2026." to "Bolo to štvrtého septembra dvetisícdvadsaťšesť.",
            "2026-09-04" to "štvrtého septembra dvetisícdvadsaťšesť",
        )
    }

    @Test fun spoken_dates() {
        check(
            "4. 9. 2026" to "štvrtého septembra dvetisícdvadsaťšesť",
            "4.9.2026" to "štvrtého septembra dvetisícdvadsaťšesť",
            "Stretneme sa 4. 9." to "Stretneme sa štvrtého septembra",
            "21. 12. 1998" to "dvadsiateho prvého decembra tisícdeväťstodeväťdesiatosem",
            "31. 1." to "tridsiateho prvého januára",
        )
        assertTrue(sk("32. 9.").startsWith("32. "))
        assertEquals("verzia 1.2.3", sk("verzia 1.2.3"))
    }

    @Test fun narrow_or_thin_space_date() {
        for (space in listOf(" ", " ", " ")) {
            assertEquals(
                "Bolo to štvrtého septembra dvetisícdvadsaťšesť vecer.",
                sk("Bolo to 4.${space}9.${space}2026 vecer."),
            )
        }
    }

    // --- c. times ---
    @Test fun times() {
        check(
            "Zacina o 14:30 dnes." to "Zacina o štrnásť tridsať dnes.",
            "Cas 01:02:03 presne." to "Cas nula jeden nula dva nula tri presne.",
            "Skore 45:99 padlo." to "Skore 45:99 padlo.",
        )
    }

    // --- d. thousands ---
    @Test fun thousands() {
        check(
            "Je to 1 234 567 kusov." to "Je to milión dvestotridsaťštyritisícpäťstošesťdesiatsedem kusov.",
            "Je to 12 345 kusov." to "Je to dvanásťtisíctristoštyridsaťpäť kusov.",
            "Zaplatil 1.234.567 korun." to "Zaplatil milión dvestotridsaťštyritisícpäťstošesťdesiatsedem korun.",
            "V roku 2020 to bolo tak." to "V roku dvetisícdvadsať to bolo tak.",
        )
    }

    // --- e. currency ---
    @Test fun euro_agreement() {
        for ((a, s) in listOf(
            "1" to "jedno euro", "2" to "dve eurá", "4" to "štyri eurá",
            "5" to "päť eur", "21" to "dvadsaťjeden eur", "0" to "nula eur",
        )) assertEquals(s, "Mal $s.", sk("Mal $a €."))
    }

    @Test fun currency_misc() {
        check(
            "Cena je 12,5 €." to "Cena je dvanásť celých päť eura.",
            "Cena \$1 presne." to "Cena jeden dolár presne.",
            "Stoji 200 Kč." to "Stoji dvesto korún.",
            "Stoji 12,50 €." to "Stoji dvanásť eur päťdesiat.",
            "Stoji 2,50 €." to "Stoji dve eurá päťdesiat.",
            "Stoji 1,50 €." to "Stoji jedno euro päťdesiat.",
            "Suma 1234,50 €." to "Suma tisícdvestotridsaťštyri eur päťdesiat.",
            "Cena 12,5 €." to "Cena dvanásť celých päť eura.",
            "12,50 €" to "dvanásť eur päťdesiat",
            "2 €" to "dve eurá",
            "Platba 5 EUR a EUR 1 navyse." to "Platba päť eur a jedno euro navyse.",
            "Mal 3 GBP." to "Mal tri libry.",
        )
    }

    // --- f. percent ---
    @Test fun percent() {
        check(
            "Rast 1 %." to "Rast jedno percento.",
            "Rast 3 %." to "Rast tri percentá.",
            "Rast 50 %." to "Rast päťdesiat percent.",
            "Rast 12,5 %." to "Rast dvanásť celých päť percenta.",
            "3 %" to "tri percentá",
            "Rast 50% tu." to "Rast päťdesiat percent tu.",
        )
    }

    // --- g. magnitudes ---
    @Test fun magnitudes() {
        check(
            "Ma 1 mil. korun." to "Ma jeden milión korun.",
            "Ma 3 mil. korun." to "Ma tri milióny korun.",
            "Ma 9 mil. korun." to "Ma deväť miliónov korun.",
            "Dlh 2 mld. eur." to "Dlh dve miliardy eur.",
        )
    }

    // --- h. decimals ---
    @Test fun decimals() {
        check(
            "Vaha 12,5 kg." to "Vaha dvanásť celých päť kg.",
            "Vaha 1,5 kg." to "Vaha jedna celá päť kg.",
            "Vaha 3,5 kg." to "Vaha tri celé päť kg.",
            "Pi je 3,14159 pribli." to "Pi je tri celé jedna štyri jedna päť deväť pribli.",
            "Verzia 3.14 vysla." to "Verzia 3.14 vysla.",
            "12,5" to "dvanásť celých päť",
            "1,5" to "jedna celá päť",
        )
    }

    // --- i. abbreviations ---
    @Test fun abbreviations() {
        for ((short, full) in listOf(
            "atď." to "a tak ďalej", "atd." to "a tak ďalej", "apod." to "a podobne",
            "resp." to "respektíve", "t.j." to "to jest", "t. j." to "to jest", "tj." to "to jest",
            "tzn." to "to znamená", "napr." to "napríklad",
        )) assertEquals(short, "Slovo $full dalsie.", sk("Slovo $short dalsie."))
        check(
            "Atď. takto." to "A tak ďalej takto.",
            "Ide o tzv. str. č. 5." to "Ide o tzv. str. č. päť.",
            "napr. Peter" to "napríklad Peter",
            "Napr. Peter" to "Napríklad Peter",
        )
    }

    // --- j. bare numbers ---
    @Test fun bare_numbers() {
        check(
            "Bolo ich 1234." to "Bolo ich tisícdvestotridsaťštyri.",
            "Bolo ich 995566 spolu." to "Bolo ich deväťstodeväťdesiatpäťtisícpäťstošesťdesiatšesť spolu.",
            "1234" to "tisícdvestotridsaťštyri",
            "Verzia COVID19 a format A4 a 3D." to "Verzia COVID19 a format A4 a 3D.",
            "COVID19" to "COVID19",
            "Ucet 1234567890123 zostava." to "Ucet 1234567890123 zostava.",
            "Trva 5-10 rokov." to "Trva 5-10 rokov.",
            "Bolo to 1998. Potom." to "Bolo to tisícdeväťstodeväťdesiatosem. Potom.",
            "1. Prvý bod" to "jeden. Prvý bod",
            "Bolo ich 1234 a 12,5 %." to "Bolo ich tisícdvestotridsaťštyri a dvanásť celých päť percenta.",
        )
    }

    // --- ordinals ---
    @Test fun safe_ordinals() {
        check(
            "3. osoba" to "tretia osoba",
            "3. miesto" to "tretie miesto",
            "3. muž" to "tretí muž",
            "21. ročník" to "dvadsiaty prvý ročník",
            "31. deň" to "tridsiaty prvý deň",
            "3. januára" to "tretieho januára",
            "Dňa 3. septembra" to "Dňa tretieho septembra",
            "3. osoba v poradi" to "tretia osoba v poradi",
            "3. osoba a 1. januara." to "tretia osoba a prvého januára.",
            "3. hrdina" to "tretí hrdina",
            "3. dievča" to "tretie dievča",
            "3. zorbina" to "tretia zorbina",
        )
    }

    @Test fun ordinals_after_a_preposition() {
        check(
            "z 2. nástupišťa" to "z druhého nástupišťa",
            "od 3. miesta" to "od tretieho miesta",
            "počas 2. polčasu" to "počas druhého polčasu",
            "do 3. triedy" to "do tretej triedy",
            "z 21. kapitoly" to "z dvadsiatej prvej kapitoly",
            "z 2. svetovej vojny" to "z druhej svetovej vojny",
            "v 1. polroku" to "v prvom polroku",
            "V 3. ročníku" to "V treťom ročníku",
            "v 19. storočí" to "v devätnástom storočí",
            "na 5. poschodí" to "na piatom poschodí",
            "v 2. svetovej vojne" to "v druhej svetovej vojne",
        )
    }

    // --- degrees and titles ---
    @Test fun degrees() {
        check(
            "vonku je -3 °C." to "vonku je mínus tri stupne Celzia.",
            "Bude 1 °C až 25°C" to "Bude jeden stupeň Celzia až dvadsaťpäť stupňov Celzia",
            "3-5 °C" to "tri až päť stupňov Celzia",
            "3 – 5 °C" to "tri až päť stupňov Celzia",
            "0 °C" to "nula stupňov Celzia",
            "36,6 °C" to "tridsaťšesť celých šesť stupňa Celzia",
            "uhol 90°" to "uhol deväťdesiat stupňov",
            "5°Celzia" to "päť stupňov Celzia",
        )
    }

    @Test fun titles_before_a_name() {
        check(
            "Ing. Kováčová povedala" to "Inžinierka Kováčová povedala",
            "Ing. Novák. Potom prišla Jana Nová" to "Inžinier Novák. Potom prišla Jana Nová",
            "MUDr. Jana Horská" to "Doktorka Jana Horská",
            "doc. Ing. Peter Novotný" to "docent Inžinier Peter Novotný",
            "od Ing. Nováka" to "od Ing. Nováka",
            "s Ing. Novákom" to "s Ing. Novákom",
            "Ing. Kováčovej" to "Ing. Kováčovej",
            "je Ing. a pracuje" to "je Ing. a pracuje",
        )
    }

    @Test fun unsafe_ordinals_keep_digits() {
        for (t in listOf("v 3. rade", "na 5. mieste", "na 2. stranu", "v 2. nedeľu", "z 2. miest", "2. a 3. miesta", "vidím 3. osobu", "3. chlapa")) {
            assertEquals(t, t, sk(t))
        }
    }

    @Test fun missing_nouns_file_falls_back_to_feminine() {
        try {
            SlovakTextNormalizer.setNounsA(emptySet(), emptySet(), emptySet())
            assertEquals("tretia chlapa", sk("3. chlapa"))
            assertEquals("tretia osoba", sk("3. osoba"))
        } finally {
            loadNouns()
        }
    }

    @Test fun malformed_nouns_json_classifies_nothing() {
        try {
            SlovakTextNormalizer.loadNounsA("not json")
            assertEquals("tretia chlapa", sk("3. chlapa"))
        } finally {
            loadNouns()
        }
    }

    // --- misc ---
    @Test fun empty_and_plain() {
        assertEquals("", sk(""))
        val raw = "Toto je uplne obycajna veta bez cisel."
        assertEquals(raw, sk(raw))
    }

    @Test fun space_runs_collapse_but_newlines_stay() {
        assertEquals("a b\nc", sk("a   b\nc"))
    }

    // --- number tokens inside larger tokens ---
    @Test fun ip_and_version_dots_not_joined() {
        assertEquals("IP 192.168.1.1", sk("IP 192.168.1.1"))
        assertEquals("v 1.234.5", sk("v 1.234.5"))
        assertEquals("1.2.3", sk("1.2.3"))
    }

    @Test fun phone_groups_not_joined() {
        val out = sk("tel. 0905 123 456")
        assertTrue(out, !out.contains("tisíc"))
        assertTrue(out, out.startsWith("telefón nula deväť nula päť") || out.contains("nula deväť nula päť"))
    }

    @Test fun underscore_counts_as_glued() {
        assertEquals("x86_64", sk("x86_64"))
        assertEquals("a_5", sk("a_5"))
        assertEquals("5_b", sk("5_b"))
    }

    @Test fun uppercase_M_is_million() {
        assertEquals("Firma získala päť miliónov eur", sk("Firma získala 5M eur"))
        assertEquals("Firma získala dva milióny eur", sk("Firma získala 2 M eur"))
        assertEquals(sk("2,5 mil. eur"), sk("2,5M eur"))
        assertEquals(false, sk("V roku 1985 M. Novák napísal").contains("milión"))
        assertEquals("desať m", sk("10 m"))
        assertEquals("5M2", sk("5M2"))
    }

    @Test fun mil_without_dot_unchanged() {
        val a = "5 mld eur"
        val b = "5 mil eur"
        assertEquals(sk(a), sk(a))
        assertTrue(sk(a), !sk(a).contains("miliard"))
        assertTrue(sk(b), !sk(b).contains("milión"))
    }

    @Test fun real_thousands_and_dates_still_work() {
        assertEquals(sk("1 234 567"), sk("1.234.567"))
        assertTrue(sk("1.234.567"), sk("1.234.567").contains("milión"))
        assertTrue(sk("Stálo 1.234."), sk("Stálo 1.234.").contains("tisíc"))
        assertEquals(sk("4. 9. 2026"), sk("4. 9. 2026"))
        assertTrue(sk("4. 9. 2026"), sk("4. 9. 2026").contains("septembra"))
        assertTrue(sk("4.9.2026"), sk("4.9.2026").contains("septembra"))
    }
}
