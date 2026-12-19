package com.brahmadeo.supertonic.tts.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EnglishNumberReaderTest {

    private fun n(s: String) = EnglishNumberReader.normalize(s)
    private fun eq(expected: String, input: String) = assertEquals(expected, n(input))

    @Test fun magnitudes() {
        eq("raised five million dollars", "raised 5M dollars")
        eq("ten million users", "10 M users")
        eq("In nineteen eighty five M. Smith wrote it.", "In 1985 M. Smith wrote it.")
        eq("It hit ten million. Then it fell.", "It hit 10 M. Then it fell.".replace("10 M.", "10M."))
        eq("Plan five B", "Plan 5 B")
        eq("ten million", "10 mn")
        eq("five million dollars", "5 million dollars")
        eq("two point five million", "2.5M")
        eq("ten thousand", "10k")
        eq("four K", "4K")
        eq("ten thousand users", "10K users")
        eq("three billion", "3bn")
    }

    @Test fun identifiers() {
        eq("five G network", "5G network")
        eq("x eighty six sixty four", "x86_64")
        eq("COVID nineteen", "COVID19")
        eq("COVID-nineteen", "COVID-19")
        eq("mp three", "mp3")
        eq("utf eight", "utf8")
        eq("A four", "A4")
        eq("sha two hundred fifty six", "sha256")
        eq("H two O", "H2O")
        eq("iPhone fifteen", "iPhone15")
        eq("iPhone five s", "iPhone 5s")
        eq("five s", "5s")
    }

    @Test fun versionsAndIps() {
        eq("one point two point three", "1.2.3")
        eq("one hundred ninety two dot one hundred sixty eight dot one dot one", "192.168.1.1")
        eq("version two point zero point one", "v2.0.1")
        eq("version two", "v2")
        eq("version one point two.", "version 1.2.")
        eq("one point two point three point four point five", "1.2.3.4.5")
    }

    @Test fun datesAndTimes() {
        eq("September fourth, twenty twenty six", "2026-09-04")
        eq("fourteen thirty", "14:30")
        eq("nine oh five", "9:05")
        eq("nine o'clock", "9:00")
        eq("fourteen hundred", "14:00")
        eq("nine thirty P M", "9:30pm")
        eq("nine thirty A M", "9:30 am")
        eq("five P M", "5pm")
        eq("three to one", "3:1")
        eq("sixteen to nine", "16:9")
        eq("at fourteen thirty and fifteen seconds", "at 14:30:15")
    }

    @Test fun phonesAndRanges() {
        eq("five five five, one two three four", "555-1234")
        eq("pages ten to fifteen", "pages 10-15")
        eq("ten to fifteen", "10–15")
        eq("nineteen ninety to two thousand", "1990-2000")
        eq("nineteen ninety to ninety five", "1990-95")
        eq("five five five, one two three, four five six seven", "555-123-4567")
        eq("zero eight zero zero", "0800")
        eq("zero zero seven", "007")
        eq("one billion two hundred thirty four million five hundred sixty seven thousand eight hundred ninety", "1234567890")
        eq("one two three four five six seven eight nine zero one two three", "1234567890123")
        eq("three quarters", "3/4")
        eq("five year old", "5-year-old")
    }

    @Test fun unitsAndPercent() {
        eq("Run five kilometers, then four hundred meters.", "Run 5 km, then 400 m.")
        eq("It is twenty five degrees Celsius.", "It is 25°C.")
        eq("one meter", "1 m")
        eq("three kilograms", "3 kg")
        eq("fifty percent", "50%")
        eq("fifty percent.", "50%.")
        eq("one hundred gigahertz", "100 GHz")
        eq("sixteen gigabytes", "16GB")
        eq("two hundred milliseconds", "200ms")
        eq("one point five hours", "1.5 h")
        eq("five kilometers", "5 km")
        eq("two times", "2x")
        eq("two point five times", "2.5x")
        eq("sixty kilometers per hour", "60 km/h")
        eq("ten meters per second", "10m/s")
        eq("five grams", "5g")
        eq("one gram", "1g")
        eq("twelve volts", "12V")
        eq("five microseconds", "5µs")
        eq("three kilowatt hours", "3 kWh")
        eq("one thousand nine hundred twenty by one thousand eighty", "1920x1080")
        eq("seventy two D P I", "72 dpi")
        eq("sixty frames per second", "60fps")
    }

    @Test fun decadesAndOrdinals() {
        eq("nineteen nineties", "1990s")
        eq("two thousands", "2000s")
        eq("eighteen hundreds", "1800s")
        eq("twenty tens", "2010s")
        eq("eighties", "80s")
        eq("the eighties", "the '80s")
        eq("first second third fourth twenty first one hundred twelfth", "1st 2nd 3rd 4th 21st 112th")
        eq("twentieth thirtieth", "20th 30th")
    }

    @Test fun hexEmergencyYears() {
        eq("hex one F", "0x1F")
        eq("nine one one", "911")
        eq("one one two", "112")
        eq("nine nine nine", "999")
        eq("nineteen eighty four", "1984")
        eq("twenty twenty six", "2026")
        eq("nineteen oh five", "1905")
        eq("nineteen hundred", "1900")
        eq("two thousand five", "2005")
        eq("two thousand", "2000")
    }

    @Test fun numbers() {
        eq("three point one four", "3.14")
        eq("zero point zero five", "0.05")
        eq("one million two hundred thirty four thousand five hundred sixty seven", "1,234,567")
        eq("one thousand two hundred thirty four point five six", "1,234.56")
        eq("two hundred fifty five", "255")
        eq("zero", "0")
        eq("one, two, three", "1,2,3")
        eq("I have five apples.", "I have 5 apples.")
        eq("one hundred", "100")
    }

    @Test fun preservesTextAndNewlines() {
        val s = "Hello\nworld  — no numbers here!\r\n\t(ok)"
        assertEquals(s, n(s))
        eq("a five\nb six\n", "a 5\nb 6\n")
        eq("(five)", "(5)")
        eq("\"five\"", "\"5\"")
    }

    @Test fun reviewFixes() {
        eq("I have two M&Ms", "I have 2 M&Ms")
        eq("two M's", "2 M's")
        eq("two M&Ms", "2M&Ms")
        eq("nineteen nineties", "1990's")
        eq("nineteen nineties", "1990s")
        eq("nineties", "'90s")
        eq("nineties", "\u201990s")
        eq("nineties", "90's")
        eq("five's", "5's")
        eq("five thousand to ten thousand people", "5,000-10,000 people")
        eq("five thousand to ten thousand people", "5000-10000 people")
        eq("twenty four seven", "24/7")
        eq("nine eleven", "9/11")
        eq("one half", "1/2")
        eq("one third", "1/3")
        eq("two thirds", "2/3")
        eq("one quarter", "1/4")
        eq("three quarters", "3/4")
        eq("five seven", "5/7")
        eq("four nine twenty twenty four", "04/09/2024")
        eq("four nine twenty four", "04/09/24")
        eq("ten kilometers per hour", "10km/h")
        eq("four K", "4K")
        eq("eight K", "8K")
        eq("five K", "5 K")
        eq("one billion four hundred million", "1400000000")
        eq("nine hundred ninety nine billion", "999000000000")
        eq("one zero zero zero zero zero zero zero zero zero zero zero zero", "1000000000000".padEnd(13, '0').substring(0, 13))
        eq("zero zero seven", "007")
    }

    @Test fun noDigitsRemain() {
        val s = "On 2026-09-04 at 14:30 v1.2.3 on 192.168.1.1 raised 5M, 16GB, 200ms, 1990s, 0x1F, " +
            "x86_64, 555-1234, 1,234,567 units, 3.14, 50%, 21st, COVID19, 5G, 10 M users, 1/2, 04/09/2024, 5,000-10,000, 1990's, 2M&Ms, 10K, 1400000000, 5's, 12:99, 007, 1.5 h, 25°C."
        val out = n(s)
        assertFalse(out, out.any { it in '0'..'9' })
    }
}
