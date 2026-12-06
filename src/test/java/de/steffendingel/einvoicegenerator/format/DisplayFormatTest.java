package de.steffendingel.einvoicegenerator.format;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class DisplayFormatTest {

    private static final DisplayFormat GERMAN = DisplayFormat.defaults();
    private static final LocalDate DATE = LocalDate.of(2026, 11, 2);

    private static DisplayFormat english() {
        return new DisplayFormat("MM/dd/yyyy", "M/d/yy", "MM/yyyy", "€#,##0.00", "#,##0.0#", "0.# %", ".", ",");
    }

    private static DisplayFormat withNumbers(String money, String hours, String vatRate) {
        return new DisplayFormat(null, null, null, money, hours, vatRate, null, null);
    }

    private static DisplayFormat withDates(String date, String shortDate, String month) {
        return new DisplayFormat(date, shortDate, month, null, null, null, null, null);
    }

    private static DisplayFormat withSeparators(String decimal, String grouping) {
        return new DisplayFormat(null, null, null, null, null, null, decimal, grouping);
    }

    @Nested
    class Defaults {

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "3562.50    | 3.562,50 €",
                "0.00       | 0,00 €",
                "1234567.89 | 1.234.567,89 €",
                "95         | 95,00 €"})
        void formatsMoneyWithTwoDecimalsAndTheEuroSign(String amount, String expected) {
            assertThat(GERMAN.money(new BigDecimal(amount))).isEqualTo(expected);
        }

        @Test
        void formatsHoursWithTwoDecimals() {
            assertThat(GERMAN.hours(new BigDecimal("37.5"))).isEqualTo("37,50");
            assertThat(GERMAN.hours(new BigDecimal("1234.25"))).isEqualTo("1.234,25");
        }

        @Test
        void formatsTheVatRateInPercent() {
            assertThat(GERMAN.vatRate(new BigDecimal("19"))).isEqualTo("19 %");
            assertThat(GERMAN.vatRate(new BigDecimal("19.00"))).isEqualTo("19 %");
            assertThat(GERMAN.vatRate(new BigDecimal("7.5"))).isEqualTo("7,5 %");
        }

        @Test
        void formatsDates() {
            assertThat(GERMAN.date(DATE)).isEqualTo("02.11.2026");
            assertThat(GERMAN.shortDate(DATE)).isEqualTo("02.11.26");
            assertThat(GERMAN.month(DATE)).isEqualTo("11/2026");
        }

        @Test
        void formatsTheIbanInGroupsOfFour() {
            assertThat(GERMAN.iban("DE89370400440532013000")).isEqualTo("DE89 3704 0044 0532 0130 00");
            assertThat(GERMAN.iban("DE89 3704 0044 0532 0130 00")).isEqualTo("DE89 3704 0044 0532 0130 00");
            assertThat(GERMAN.iban("AT611904300234573201")).isEqualTo("AT61 1904 3002 3457 3201");
        }

        @Test
        void areTheSameAsAllNull() {
            assertThat(new DisplayFormat(null, null, null, null, null, null, null, null))
                    .hasToString(GERMAN.toString());
            assertThat(GERMAN.decimalSeparator()).isEqualTo(',');
            assertThat(GERMAN.hoursDecimals()).isEqualTo(2);
        }
    }

    @Nested
    class Configured {

        @Test
        void usesTheConfiguredPatternsAndSeparators() {
            DisplayFormat english = english();

            assertThat(english.money(new BigDecimal("3562.50"))).isEqualTo("€3,562.50");
            assertThat(english.hours(new BigDecimal("37.5"))).isEqualTo("37.5");
            assertThat(english.hours(new BigDecimal("37.25"))).isEqualTo("37.25");
            assertThat(english.vatRate(new BigDecimal("19"))).isEqualTo("19 %");
            assertThat(english.date(DATE)).isEqualTo("11/02/2026");
            assertThat(english.shortDate(DATE)).isEqualTo("11/2/26");
            assertThat(english.decimalSeparator()).isEqualTo('.');
        }

        @Test
        void withoutGroupingSeparator() {
            DisplayFormat format = withSeparators(",", "");

            assertThat(format.money(new BigDecimal("1234567.89"))).isEqualTo("1234567,89 €");
        }

        @Test
        void withASpaceAsGroupingSeparator() {
            assertThat(withSeparators(",", " ").money(new BigDecimal("3562.50"))).isEqualTo("3 562,50 €");
        }

        @Test
        void withQuotedTextInTheDatePattern() {
            DisplayFormat format = withDates("d'.' 'of' M yyyy", null, "'Monat' M/yyyy");

            assertThat(format.date(DATE)).isEqualTo("2. of 11 2026");
            assertThat(format.month(DATE)).isEqualTo("Monat 11/2026");
        }

        @Test
        void withoutSeparatorsBetweenTheDateFields() {
            DisplayFormat format = withDates("yyyyMMdd", null, null);

            assertThat(format.date(DATE)).isEqualTo("20261102");
            assertThat(format.parseDate("20261102")).isEqualTo(DATE);
        }
    }

    @Nested
    class NoRounding {

        @Test
        void rejectsHoursWithMoreDecimalsThanThePatternShows() {
            DisplayFormat format = withNumbers(null, "#,##0.0", null);

            assertThat(format.hours(new BigDecimal("37.50"))).isEqualTo("37,5");
            assertThatIllegalArgumentException().isThrownBy(() -> format.hours(new BigDecimal("37.25")))
                    .withMessageContaining("hours 37.25 has more decimals than the pattern \"#,##0.0\" shows");
            assertThat(format.hoursDecimals()).isEqualTo(1);
        }

        @Test
        void rejectsAVatRateWithMoreDecimalsThanThePatternShows() {
            DisplayFormat format = withNumbers(null, null, "0 %");

            assertThat(format.vatRate(new BigDecimal("19"))).isEqualTo("19 %");
            assertThatIllegalArgumentException().isThrownBy(() -> format.vatRate(new BigDecimal("7.5")))
                    .withMessageContaining("VAT rate 7.5 has more decimals");
        }

        @Test
        void rejectsAnAmountWithMoreThanTwoDecimals() {
            assertThatIllegalArgumentException().isThrownBy(() -> GERMAN.money(new BigDecimal("1.005")))
                    .withMessageContaining("amount 1.005 has more decimals");
        }
    }

    @Nested
    class Input {

        @ParameterizedTest
        @ValueSource(strings = {"02.11.2026", "2.11.2026", "2.11.2026", "02.1.2026"})
        void readsDatesWithOptionalLeadingZeros(String text) {
            assertThat(GERMAN.parseDate(text).getYear()).isEqualTo(2026);
        }

        @ParameterizedTest
        @ValueSource(strings = {"2026-11-02", "31.11.2026", "2.11.26", "02.11.2026 ", "1.2.3.2026", "02/11/2026", ""})
        void rejectsOtherDates(String text) {
            assertThatThrownBy(() -> GERMAN.parseDate(text)).isInstanceOf(DateTimeParseException.class);
        }

        @Test
        void readsDatesInTheConfiguredFormat() {
            assertThat(english().parseDate("11/2/2026")).isEqualTo(DATE);
            assertThat(withDates("yyyy-MM-dd", null, null).parseDate("2026-11-2")).isEqualTo(DATE);
        }

        @Test
        void readsMonths() {
            assertThat(GERMAN.parseMonth("10/2026")).isEqualTo(YearMonth.of(2026, 10));
            assertThat(GERMAN.parseMonth("1/2027")).isEqualTo(YearMonth.of(2027, 1));
            assertThatThrownBy(() -> GERMAN.parseMonth("13/2026")).isInstanceOf(DateTimeParseException.class);
            assertThatThrownBy(() -> GERMAN.parseMonth("2026-10")).isInstanceOf(DateTimeParseException.class);
        }
    }

    @Nested
    class InvalidPatterns {

        @ParameterizedTest
        @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
                "dd.MM.          | needs day (d), month (M) and year (y)",
                "MM.yyyy         | needs day (d), month (M) and year (y)",
                "dd.MMM.yyyy     | no names",
                "EEE dd.MM.yyyy  | only the fields d, M and y are allowed",
                "dd.MM.yyyy HH   | only the fields d, M and y are allowed",
                "dd.MM.y         | the year must be yy or yyyy",
                "dd.MM.yyyyy     | the year must be yy or yyyy",
                "dd.MM.yyyy.dd   | appears more than once",
                "dMyyyy          | needs a separator",
                "'dd.MM.yyyy     | unmatched single quote",
                "dd.MM.yyyy[ ]   | reserved"})
        void rejectsInvalidDatePatterns(String pattern, String message) {
            assertThatIllegalArgumentException().isThrownBy(() -> withDates(pattern, null, null))
                    .withMessageStartingWith("date: ")
                    .withMessageContaining(message);
        }

        @Test
        void rejectsAMonthPatternWithADay() {
            assertThatIllegalArgumentException().isThrownBy(() -> withDates(null, null, "dd.MM.yyyy"))
                    .withMessage("month: the pattern needs month (M) and year (y) and no day, e.g. MM/yyyy: dd.MM.yyyy");
            assertThatIllegalArgumentException().isThrownBy(() -> withDates(null, "dd.MM", null))
                    .withMessageStartingWith("shortDate: ");
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "#,##0 €         | money: the pattern must have exactly two decimals",
                "#,##0.0# €      | money: the pattern must have exactly two decimals",
                "#.##0,00 €      | money: invalid number pattern",
                "0,00            | money: the grouping in \"0,00\" is not every three digits",
                "#,##0.00 ¤      | money: ¤ (the currency sign of the locale) is not allowed",
                "#,##0.00 %      | money: % and ‰ are not allowed",
                "0.00E0          | money: scientific notation is not allowed",
                "' '             | money must not be blank"})
        void rejectsInvalidMoneyPatterns(String pattern, String message) {
            assertThatIllegalArgumentException().isThrownBy(() -> withNumbers(pattern, null, null))
                    .withMessageContaining(message);
        }

        @Test
        void requiresThePercentSignForTheVatRate() {
            assertThatIllegalArgumentException().isThrownBy(() -> withNumbers(null, null, "0.##"))
                    .withMessageContaining("vatRate: the pattern must contain %");
            assertThatIllegalArgumentException().isThrownBy(() -> withNumbers(null, null, "0.## ‰"))
                    .withMessageContaining("vatRate: the pattern must contain %");
        }

        @Test
        void rejectsAVatRatePatternThatCannotShowTheVatRate() {
            // sample value 19 %: two digits are needed, but "0.0 %" is fine
            assertThat(withNumbers(null, null, "0.0 %").vatRate(new BigDecimal("19"))).isEqualTo("19,0 %");
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "''  | .  | decimalSeparator must be a single character",
                "',,' | .  | decimalSeparator must be a single character",
                "1   | .  | decimalSeparator must be a single character that is not a digit",
                ",   | ,  | groupingSeparator must differ from decimalSeparator",
                ",   | .. | groupingSeparator must be a single character"})
        void rejectsInvalidSeparators(String decimal, String grouping, String message) {
            assertThatIllegalArgumentException().isThrownBy(() -> withSeparators(decimal, grouping))
                    .withMessageContaining(message);
        }
    }
}
