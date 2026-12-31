package app.worktime

import org.junit.Assert.*
import org.junit.Test

class ChangelogTest {
    private val text = "## 1.10\n- в\n\n## 1.9\n- а\n- б\n\n## 1.8\n- старое\n"

    @Test fun numbersNotLetters() {
        assertTrue(Changelog.compare("1.10", "1.9") > 0); assertEquals(0, Changelog.compare("1.9", "1.9.0"))
    }
    @Test fun skippedVersionsAreShown() =
        assertEquals("Версия 1.10\n•  в\n\nВерсия 1.9\n•  а\n•  б", Changelog.format(text, "1.8"))
    @Test fun oneVersionNeedsNoHeading() = assertEquals("•  в", Changelog.format(text, "1.9"))
    @Test fun nothingNew() = assertEquals("", Changelog.format(text, "1.10"))
}
