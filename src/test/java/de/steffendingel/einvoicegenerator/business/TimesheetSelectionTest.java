package de.steffendingel.einvoicegenerator.business;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;

import java.text.Normalizer;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class TimesheetSelectionTest {

    private static final BillingPeriod OCTOBER = BillingPeriod.of(YearMonth.of(2026, 10));

    private static TimesheetSelection fileNamePattern(String pattern) {
        return new TimesheetSelection(null, pattern, null, null, null, null);
    }

    private static TimesheetSelection mustContain(String locale, String... texts) {
        return new TimesheetSelection(null, null, Arrays.asList(texts), null, locale, null);
    }

    @Test
    void nothingConfiguredAcceptsEveryFileAndChecksNothing() {
        assertThat(TimesheetSelection.NONE.directory()).isNull();
        assertThat(TimesheetSelection.NONE.hasFileNamePattern()).isFalse();
        assertThat(TimesheetSelection.NONE.fileNamePatternFor(OCTOBER)).isEmpty();
        assertThat(TimesheetSelection.NONE.matchesFileName("irgendwas.pdf", OCTOBER)).isTrue();
        assertThat(TimesheetSelection.NONE.mustContain()).isEmpty();
        assertThat(TimesheetSelection.NONE.missingTexts("", OCTOBER)).isEmpty();
        assertThat(TimesheetSelection.NONE.locale()).isEqualTo(TimesheetSelection.DEFAULT_LOCALE).isEqualTo("de");
        assertThat(new TimesheetSelection(" ", " ", null, null, " ", null)).isEqualTo(TimesheetSelection.NONE);
    }

    @Nested
    class FileName {

        @ParameterizedTest(name = "\"{0}\" matches")
        @ValueSource(strings = {"Tätigkeitsbericht 2026-10.pdf", "Tätigkeitsbericht 2026-10 (1).pdf",
                "Tätigkeitsbericht_Beispiel_2026-10.pdf", "tätigkeitsBERICHT 2026-10.PDF", "Tätigkeitsbericht2026-10.pdf"})
        void matchesWithWildcardsAndIgnoresCase(String name) {
            assertThat(fileNamePattern("Tätigkeitsbericht*{from:yyyy-MM}*.pdf").matchesFileName(name, OCTOBER)).isTrue();
        }

        @ParameterizedTest(name = "\"{0}\" does not match")
        @ValueSource(strings = {"Tätigkeitsbericht 2026-09.pdf", "Taetigkeitsbericht 2026-10.pdf",
                "Tätigkeitsbericht 2026-10.pdf.txt", "Kopie Tätigkeitsbericht 2026-10.pdf", "Tätigkeitsbericht 2026x10.pdf"})
        void doesNotMatchOtherNames(String name) {
            assertThat(fileNamePattern("Tätigkeitsbericht*{from:yyyy-MM}*.pdf").matchesFileName(name, OCTOBER)).isFalse();
        }

        @Test
        void aQuestionMarkIsExactlyOneCharacter() {
            TimesheetSelection selection = fileNamePattern("Bericht-?.pdf");

            assertThat(selection.matchesFileName("Bericht-1.pdf", OCTOBER)).isTrue();
            assertThat(selection.matchesFileName("Bericht-ä.pdf", OCTOBER)).isTrue();
            assertThat(selection.matchesFileName("Bericht-.pdf", OCTOBER)).isFalse();
            assertThat(selection.matchesFileName("Bericht-12.pdf", OCTOBER)).isFalse();
        }

        @Test
        void otherCharactersOfRegularExpressionsAreLiteral() {
            TimesheetSelection selection = fileNamePattern("Bericht (1) [a].pdf");

            assertThat(selection.matchesFileName("Bericht (1) [a].pdf", OCTOBER)).isTrue();
            assertThat(selection.matchesFileName("Bericht 1 a.pdf", OCTOBER)).isFalse();
            assertThat(selection.matchesFileName("Bericht (1) [a]xpdf", OCTOBER)).isFalse();
        }

        @Test
        void comparesUnicodeNormalizedNamesAsMacOsStoresUmlautsDecomposed() {
            String decomposed = Normalizer.normalize("Tätigkeitsbericht 2026-10.pdf", Normalizer.Form.NFD);
            assertThat(decomposed).hasSize("Tätigkeitsbericht 2026-10.pdf".length() + 1);

            assertThat(fileNamePattern("Tätigkeitsbericht {from:yyyy-MM}.pdf").matchesFileName(decomposed, OCTOBER)).isTrue();
            assertThat(fileNamePattern(Normalizer.normalize("Tätigkeitsbericht {from:yyyy-MM}.pdf", Normalizer.Form.NFD))
                    .matchesFileName("Tätigkeitsbericht 2026-10.pdf", OCTOBER)).isTrue();
        }

        @Test
        void wildcardsInTheFormattedDateAreLiteral() {
            TimesheetSelection selection = new TimesheetSelection(null, "Bericht {from:MMM}.pdf", null, null, "de", null);

            assertThat(selection.fileNamePatternFor(OCTOBER)).isEqualTo("Bericht Okt..pdf");
            assertThat(selection.matchesFileName("Bericht Okt..pdf", OCTOBER)).isTrue();
            assertThat(selection.matchesFileName("Bericht Okt-x.pdf", OCTOBER)).isFalse();
        }

        @Test
        void showsThePatternWithTheDatesOfThePeriod() {
            assertThat(fileNamePattern("Tätigkeitsbericht*{from:yyyy-MM}*.pdf").fileNamePatternFor(OCTOBER))
                    .isEqualTo("Tätigkeitsbericht*2026-10*.pdf");
            assertThat(fileNamePattern("{from:dd.MM.}-{to:dd.MM.yyyy}.pdf").fileNamePatternFor(OCTOBER))
                    .isEqualTo("01.10.-31.10.2026.pdf");
        }

        @ParameterizedTest
        @ValueSource(strings = {"Berichte/{from:yyyy-MM}.pdf", "Berichte\\{from:yyyy-MM}.pdf"})
        void rejectsDirectories(String pattern) {
            assertThatIllegalArgumentException().isThrownBy(() -> fileNamePattern(pattern))
                    .withMessageStartingWith("fileNamePattern is matched against the file name only and must not contain");
        }
    }

    @Nested
    class Placeholders {

        @ParameterizedTest(name = "{0} with locale {1} → \"{2}\"")
        @CsvSource(delimiter = '|', textBlock = """
                {from:MMMM yyyy}                             | de    | Oktober 2026
                {from:MMMM yyyy}                             | en    | October 2026
                {from:MMM yyyy}                              | de    | Okt. 2026
                Zeitraum: {from:dd/MMM/yy} - {to:dd/MMM/yy}  | de    | Zeitraum: 01/Okt./26 - 31/Okt./26
                {from:d. MMMM} bis {to:d. MMMM yyyy}         | de-AT | 1. Oktober bis 31. Oktober 2026
                {from:EEEE}                                  | de    | Donnerstag
                {to:yyyy-MM-dd}                              | en    | 2026-10-31
                """)
        void formatsTheDatesOfThePeriodInTheLanguageOfTheLocale(String pattern, String locale, String expected) {
            assertThat(mustContain(locale, pattern).expectedTexts(OCTOBER)).containsExactly(expected);
        }

        @Test
        void theGermanAbbreviationsOfJavaAreUsed() {
            TimesheetSelection selection = mustContain("de", "{from:MMM}");

            assertThat(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12))
                    .map(month -> selection.expectedTexts(BillingPeriod.of(YearMonth.of(2026, month))).get(0))
                    .containsExactly("Jan.", "Feb.", "März", "Apr.", "Mai", "Juni", "Juli", "Aug.", "Sept.", "Okt.",
                            "Nov.", "Dez.");
        }

        @Test
        void quotedTextInAPatternIsKept() {
            assertThat(mustContain("de", "{from:'KW' w}").expectedTexts(OCTOBER)).singleElement().asString()
                    .startsWith("KW ");
        }

        @ParameterizedTest(name = "\"{0}\": {1}")
        @CsvSource(delimiter = '|', textBlock = """
                {period}               | unknown placeholder in mustContain: {period} (known: {from:<pattern>}, {to:<pattern>}
                {from}                 | unknown placeholder in mustContain: {from}
                {from:}                | unknown placeholder in mustContain: {from:}
                {From:yyyy}            | unknown placeholder in mustContain: {From:yyyy}
                Bericht {from:yyyy     | unmatched brace in mustContain: Bericht {from:yyyy
                Bericht }              | unmatched brace in mustContain: Bericht }
                {from:HH:mm}           | the date pattern in mustContain cannot format a date: {from:HH:mm} (only fields of a date
                {from:yyyy-MM-dd'}     | invalid date pattern in mustContain: {from:yyyy-MM-dd'}
                {to:bb}                | invalid date pattern in mustContain: {to:bb}
                """)
        void rejectsInvalidPlaceholders(String text, String message) {
            assertThatIllegalArgumentException().isThrownBy(() -> mustContain(null, text))
                    .withMessageStartingWith(message);
        }

        @Test
        void checksThePlaceholdersOfTheFileNameToo() {
            assertThatIllegalArgumentException().isThrownBy(() -> fileNamePattern("{month}.pdf"))
                    .withMessageStartingWith("unknown placeholder in fileNamePattern: {month}");
        }
    }

    @Nested
    class Locales {

        @ParameterizedTest
        @ValueSource(strings = {"de", "en", "de-AT", "en-GB", "DE"})
        void acceptsKnownLanguageTags(String tag) {
            assertThat(mustContain(tag, "{from:MMMM}").locale()).isEqualTo(tag);
        }

        @ParameterizedTest
        @ValueSource(strings = {"xx", "deutsch", "zz-ZZ"})
        void rejectsUnknownLocales(String tag) {
            assertThatIllegalArgumentException().isThrownBy(() -> mustContain(tag))
                    .withMessage("unknown locale: " + tag + " (a language tag such as de or en)");
        }

        @ParameterizedTest
        @ValueSource(strings = {"de_DE", "de DE", "-de"})
        void rejectsMalformedTags(String tag) {
            assertThatIllegalArgumentException().isThrownBy(() -> mustContain(tag))
                    .withMessage("locale must be a language tag such as de or en: " + tag);
        }
    }

    /** {@code monthAbbreviations}: other programs abbreviate months differently than Java (#129). */
    @Nested
    class MonthAbbreviations {

        private static final List<String> OLD_CLDR = List.of("Jan.", "Feb.", "März", "Apr.", "Mai", "Juni", "Juli",
                "Aug.", "Sep.", "Okt.", "Nov.", "Dez.");
        private static final BillingPeriod SEPTEMBER = BillingPeriod.of(YearMonth.of(2026, 9));

        private TimesheetSelection months(List<String> months, String... texts) {
            return new TimesheetSelection(null, null, Arrays.asList(texts), null, "de", months);
        }

        @Test
        void replaceTheAbbreviationsOfTheLocale() {
            TimesheetSelection selection = months(OLD_CLDR, "Zeitraum: {from:dd/MMM/yy} - {to:dd/MMM/yy}");

            assertThat(selection.expectedTexts(SEPTEMBER)).containsExactly("Zeitraum: 01/Sep./26 - 30/Sep./26");
            assertThat(selection.missingTexts("Zeitraum: 01/Sep./26 - 30/Sep./26", SEPTEMBER)).isEmpty();
        }

        @Test
        void areUsedForEveryMonth() {
            TimesheetSelection selection = months(OLD_CLDR, "{from:MMM}");

            assertThat(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12))
                    .map(month -> selection.expectedTexts(BillingPeriod.of(YearMonth.of(2026, month))).get(0))
                    .isEqualTo(OLD_CLDR);
        }

        @Test
        void replaceTheStandaloneFormToo() {
            assertThat(months(OLD_CLDR, "{from:LLL yyyy}").expectedTexts(SEPTEMBER)).containsExactly("Sep. 2026");
        }

        @Test
        void fullMonthNamesAndDayNamesStillFollowTheLocale() {
            TimesheetSelection selection = months(OLD_CLDR, "{from:MMMM}", "{from:LLLL}", "{from:EEE}",
                    "{from:EEEE}", "{from:MM}", "{from:M}");

            assertThat(selection.expectedTexts(SEPTEMBER))
                    .containsExactly("September", "September", "Di.", "Dienstag", "09", "9");
        }

        @Test
        void quotedTextIsNotReplaced() {
            assertThat(months(OLD_CLDR, "{from:'MMM' MMM 'it''s MMM'}").expectedTexts(SEPTEMBER))
                    .containsExactly("MMM Sep. it's MMM");
            assertThat(months(OLD_CLDR, "{from:''MMM''}").expectedTexts(SEPTEMBER)).containsExactly("'Sep.'");
        }

        @Test
        void optionalSectionsAroundTheMonthStillWork() {
            assertThat(months(OLD_CLDR, "{from:[MMM ]yyyy}").expectedTexts(SEPTEMBER)).containsExactly("Sep. 2026");
        }

        @Test
        void areUsedInTheFileNameToo() {
            TimesheetSelection selection = new TimesheetSelection(null, "Bericht {from:MMM yyyy}.pdf", null, null, "de",
                    OLD_CLDR);

            assertThat(selection.fileNamePatternFor(SEPTEMBER)).isEqualTo("Bericht Sep. 2026.pdf");
            assertThat(selection.matchesFileName("Bericht Sep. 2026.pdf", SEPTEMBER)).isTrue();
            assertThat(selection.matchesFileName("Bericht Sept. 2026.pdf", SEPTEMBER)).isFalse();
        }

        @Test
        void workWithAnotherLocale() {
            List<String> months = List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12");

            assertThat(new TimesheetSelection(null, null, List.of("{from:MMM, EEEE}"), null, "en", months)
                    .expectedTexts(SEPTEMBER)).containsExactly("9, Tuesday");
        }

        @Test
        void invalidPatternsAreStillRejected() {
            assertThatIllegalArgumentException().isThrownBy(() -> months(OLD_CLDR, "{from:MMM yyyy-MM-dd'}"))
                    .withMessageStartingWith("invalid date pattern in mustContain: {from:MMM yyyy-MM-dd'}");
            assertThatIllegalArgumentException().isThrownBy(() -> months(OLD_CLDR, "{from:MMM HH}"))
                    .withMessageStartingWith("the date pattern in mustContain cannot format a date");
        }

        @ParameterizedTest
        @ValueSource(ints = {0, 11, 13})
        void needExactlyTwelveEntries(int count) {
            List<String> months = java.util.Collections.nCopies(count, "Mon");

            assertThatIllegalArgumentException().isThrownBy(() -> months(months))
                    .withMessage("monthAbbreviations must have 12 entries, January to December, but has " + count);
        }

        @Test
        void rejectEmptyEntries() {
            List<String> blank = new java.util.ArrayList<>(OLD_CLDR);
            blank.set(8, " ");
            List<String> missing = new java.util.ArrayList<>(OLD_CLDR);
            missing.set(0, null);

            assertThatIllegalArgumentException().isThrownBy(() -> months(blank))
                    .withMessage("monthAbbreviations: the entry for September must not be empty");
            assertThatIllegalArgumentException().isThrownBy(() -> months(missing))
                    .withMessage("monthAbbreviations: the entry for January must not be empty");
        }

        @Test
        void areOptionalAndTheListIsCopied() {
            assertThat(mustContain("de", "{from:MMM}").monthAbbreviations()).isNull();
            List<String> months = new java.util.ArrayList<>(OLD_CLDR);
            TimesheetSelection selection = months(months);
            months.set(8, "Sept.");

            assertThat(selection.monthAbbreviations()).isEqualTo(OLD_CLDR);
        }
    }

    @Nested
    class Content {

        @Test
        void findsTheTextsIgnoringWhitespaceAndCase() {
            TimesheetSelection selection = mustContain(null, "Beispiel GmbH", "{from:MMMM yyyy}");

            assertThat(selection.missingTexts("Tätigkeitsbericht\nBEISPIEL\r\n  gmbh\nZeitraum: oktober 2026",
                    OCTOBER)).isEmpty();
        }

        @Test
        void namesTheMissingTextsWithTheDatesFilledIn() {
            TimesheetSelection selection = mustContain(null, "Beispiel GmbH", "{from:MMMM yyyy}", "Projekt X");

            assertThat(selection.missingTexts("Beispiel GmbH, September 2026", OCTOBER))
                    .containsExactly("Oktober 2026", "Projekt X");
        }

        @Test
        void aTextMustNotBeSplitByOtherText() {
            assertThat(mustContain(null, "Beispiel GmbH").missingTexts("Beispiel AG GmbH", OCTOBER))
                    .containsExactly("Beispiel GmbH");
        }

        @Test
        void ignoresTheUnicodeNormalization() {
            String decomposed = Normalizer.normalize("Tätigkeitsbericht", Normalizer.Form.NFD);

            assertThat(mustContain(null, "Tätigkeitsbericht").missingTexts(decomposed, OCTOBER)).isEmpty();
        }

        @Test
        void rejectsBlankTexts() {
            assertThatIllegalArgumentException().isThrownBy(() -> mustContain(null, "Beispiel", " "))
                    .withMessage("mustContain must not be blank");
            assertThatNullPointerException().isThrownBy(() -> mustContain(null, "Beispiel", null));
        }

        @Test
        void theListIsCopied() {
            List<String> texts = new java.util.ArrayList<>(List.of("Beispiel"));
            TimesheetSelection selection = new TimesheetSelection(null, null, texts, null, null, null);
            texts.add("Projekt X");

            assertThat(selection.mustContain()).containsExactly("Beispiel");
        }
    }

    @Nested
    class Hours {

        private static TimesheetSelection hoursPattern(String pattern) {
            return new TimesheetSelection(null, null, null, pattern, null, null);
        }

        @Test
        void findsTheHoursWithThePattern() {
            TimesheetSelection selection = hoursPattern("Summe {hours}");

            assertThat(selection.hasHoursPattern()).isTrue();
            assertThat(selection.findHours("Stundennachweis 10/2026\nSumme 37:30"))
                    .containsExactly(new HoursPattern.Match("37:30", "Summe 37:30"));
        }

        @Test
        void withoutAPatternNothingIsFound() {
            assertThat(TimesheetSelection.NONE.hasHoursPattern()).isFalse();
            assertThat(hoursPattern(" ").hoursPattern()).isNull();
            assertThat(TimesheetSelection.NONE.findHours("Summe 37:30")).isEmpty();
        }

        @Test
        void anInvalidPatternIsRejected() {
            assertThatIllegalArgumentException().isThrownBy(() -> hoursPattern("Summe"))
                    .withMessage("hoursPattern must contain {hours} exactly once: Summe");
        }
    }

    @Test
    void withDirectoryKeepsTheOtherValues() {
        List<String> months = List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12");
        TimesheetSelection selection = new TimesheetSelection("~/x", "*.pdf", List.of("Beispiel"), "Summe {hours}",
                "en", months);

        assertThat(selection.withDirectory("/home/x")).isEqualTo(new TimesheetSelection("/home/x", "*.pdf",
                List.of("Beispiel"), "Summe {hours}", "en", months));
    }
}
