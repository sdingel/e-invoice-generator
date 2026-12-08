package de.steffendingel.einvoicegenerator.business;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class HoursPatternTest {

    private static List<HoursPattern.Match> find(String pattern, String text) {
        return new HoursPattern(pattern).find(text);
    }

    private static HoursPattern.Match match(String value) {
        return new HoursPattern.Match(value, "Summe " + value);
    }

    @Nested
    class Configuration {

        @ParameterizedTest
        @ValueSource(strings = {"Summe", "Summe hours", "{hours} von {hours}"})
        void needsExactlyOnePlaceholder(String pattern) {
            assertThatIllegalArgumentException().isThrownBy(() -> new HoursPattern(pattern))
                    .withMessage("hoursPattern must contain {hours} exactly once: " + pattern);
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {"{from:MMMM} {hours}|{from:MMMM}", "Summe {Hours}|{Hours}"})
        void knowsNoOtherPlaceholder(String pattern, String placeholder) {
            assertThatIllegalArgumentException().isThrownBy(() -> new HoursPattern(pattern))
                    .withMessage("unknown placeholder in hoursPattern: " + placeholder + " (known: {hours})");
        }

        @ParameterizedTest
        @ValueSource(strings = {"Summe { {hours}", "{hours} }", "{{hours}}"})
        void reportsUnmatchedBraces(String pattern) {
            assertThatIllegalArgumentException().isThrownBy(() -> new HoursPattern(pattern))
                    .withMessage("unmatched brace in hoursPattern: " + pattern);
        }

        @ParameterizedTest
        @ValueSource(strings = {"{hours}", " {hours}\t"})
        void needsTextBesidesThePlaceholder(String pattern) {
            assertThatIllegalArgumentException().isThrownBy(() -> HoursPattern.check(pattern))
                    .withMessageStartingWith("hoursPattern needs text besides {hours}, e.g. \"Summe {hours}\"");
        }

        @Test
        void textAfterThePlaceholderIsEnough() {
            assertThat(find("{hours} Stunden", "Gesamt: 37,5 Stunden"))
                    .containsExactly(new HoursPattern.Match("37,5", "37,5 Stunden"));
        }
    }

    @Nested
    class Matching {

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "Insgesamt Gebucht: 37.5|37.5",
                "Insgesamt Gebucht: 37,25|37,25",
                "Insgesamt Gebucht: 37|37",
                "Insgesamt Gebucht: 37:30|37:30",
                "Insgesamt Gebucht: 137.5.|137.5"})
        void readsTheFormsOfTheHours(String text, String value) {
            assertThat(find("Insgesamt Gebucht: {hours}", "Seite 1\n" + text + "\nProjekt (KEY) 14.25"))
                    .extracting(HoursPattern.Match::value).containsExactly(value);
        }

        @Test
        void whitespaceCaseAndNormalizationAreIgnoredAndTheTextIsShownWithSingleSpaces() {
            String text = Normalizer.normalize("GESAMTSTUNDEN FÜR\nOktober:\n  37:30 h", Normalizer.Form.NFD);

            assertThat(find("Gesamtstunden für Oktober: {hours} h", text))
                    .containsExactly(new HoursPattern.Match("37:30", "GESAMTSTUNDEN FÜR Oktober: 37:30 h"));
        }

        @Test
        void aTotalOnTheNextLineIsFound() {
            assertThat(find("Summe {hours}", "Summe\n37:30")).containsExactly(new HoursPattern.Match("37:30",
                    "Summe 37:30"));
        }

        @Test
        void theTextAroundTheHoursMustMatch() {
            assertThat(find("Summe {hours}", "Seitensummen 3, Summe: 37:30, Summe37")).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"Summe 37:5", "Summe 37:305", "Summe 37.5.1", "Summe -", "Summe 1.234,5"})
        void takesNoPartOfANumber(String text) {
            assertThat(find("Summe {hours}", text)).isEmpty();
        }

        @Test
        void takesNoPartOfANumberBeforeTheText() {
            assertThat(find("{hours} h", "Projekt 1.37 h, 2:15 h")).extracting(HoursPattern.Match::value)
                    .containsExactly("1.37", "2:15");
        }

        @Test
        void findsEveryMatchInTheOrderOfTheText() {
            assertThat(find("Insgesamt Gebucht: {hours}", "Insgesamt Gebucht: 37.5\nSeite 2\nInsgesamt Gebucht: 37.5"))
                    .extracting(HoursPattern.Match::value).containsExactly("37.5", "37.5");
        }

        @Test
        void specialCharactersOfTheTextAreTakenLiterally() {
            assertThat(find("Summe (h) [*]: {hours}", "Summe (h) [*]: 4.5")).hasSize(1);
            assertThat(find("Summe (h) [*]: {hours}", "Summe h *: 4.5")).isEmpty();
        }
    }

    @Nested
    class Hours {

        @ParameterizedTest
        @CsvSource({"37,37", "37.5,37.5", "'37,25',37.25", "37:30,37.5", "37:00,37", "37:45,37.75", "37:06,37.1",
                "0:00,0"})
        void areDecimalHours(String value, BigDecimal hours) {
            assertThat(match(value).hours()).hasValueSatisfying(
                    actual -> assertThat(actual).isEqualByComparingTo(hours));
            assertThat(match(value).hasValidMinutes()).isTrue();
        }

        @Test
        void minutesWithoutAFiniteDecimalAreNotRounded() {
            assertThat(match("37:10").hours()).isEmpty();
            assertThat(match("37:10").hasValidMinutes()).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {"37:60", "37:75"})
        void minutesOf60OrMoreAreInvalid(String value) {
            assertThat(match(value).hasValidMinutes()).isFalse();
            assertThat(match(value).hours()).isEqualTo(Optional.empty());
        }

        @Test
        void matchesWithTheSameHoursAreOne() {
            assertThat(HoursPattern.distinct(List.of(match("37.5"), match("37:30"), match("37,50"))))
                    .containsExactly(match("37.5"));
            assertThat(HoursPattern.distinct(List.of(match("37:10"), match("37:10"))))
                    .containsExactly(match("37:10"));
        }

        @Test
        void matchesWithDifferentHoursAreKept() {
            assertThat(HoursPattern.distinct(List.of(match("37.5"), match("40"), match("37:30"), match("37:10"))))
                    .containsExactly(match("37.5"), match("40"), match("37:10"));
        }
    }
}
