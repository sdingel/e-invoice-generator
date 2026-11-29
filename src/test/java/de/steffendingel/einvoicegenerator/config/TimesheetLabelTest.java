package de.steffendingel.einvoicegenerator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.steffendingel.einvoicegenerator.model.BillingPeriod;

import java.time.YearMonth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class TimesheetLabelTest {

    private static final BillingPeriod OCTOBER = BillingPeriod.of(YearMonth.of(2026, 10));

    @Test
    void defaultIsTaetigkeitsnachweisWithMonthAndYear() {
        assertThat(new TimesheetLabel(null).format(OCTOBER)).isEqualTo("Tätigkeitsnachweis 10/2026");
        assertThat(new TimesheetLabel(null)).isEqualTo(new TimesheetLabel(TimesheetLabel.DEFAULT));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Nachweis {period}                  | Nachweis 2026-10",
            "Nachweis {period:MM/yyyy}          | Nachweis 10/2026",
            "Nachweis {period:yyyy-MM}          | Nachweis 2026-10",
            "Nachweis {period:MMMM yyyy}        | Nachweis Oktober 2026",
            "{period:MMM yy}: Stunden           | Okt. 26: Stunden",
            "Nachweis {period:'Monat' M}        | Nachweis Monat 10",
            "Nachweis {period} bis {period:MM}  | Nachweis 2026-10 bis 10",
            "Ohne Monat                         | Ohne Monat"})
    void formatsTheMonthInWhichThePeriodStarts(String template, String expected) {
        assertThat(new TimesheetLabel(template).format(OCTOBER)).isEqualTo(expected);
    }

    @Test
    void trimsTheLabel() {
        assertThat(new TimesheetLabel("  Nachweis {period}  ").format(OCTOBER)).isEqualTo("Nachweis 2026-10");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void rejectsABlankLabel(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new TimesheetLabel(template))
                .withMessageContaining("must not be blank");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nachweis {month}", "Nachweis {Period}", "Nachweis {}", "Nachweis {month:MM}"})
    void rejectsUnknownPlaceholders(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new TimesheetLabel(template))
                .withMessageContaining("unknown placeholder")
                .withMessageContaining("known: {period}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nachweis {period", "Nachweis period}", "Nachweis {{period}}", "Nachweis {period:MM/yyyy"})
    void rejectsUnmatchedBraces(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new TimesheetLabel(template))
                .withMessageContaining("unmatched brace");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nachweis {period:MM/yyyyb}", "Nachweis {period:HH:mm}", "Nachweis {period:'yyyy}",
            "Nachweis {period:}", "Nachweis {period: }"})
    void rejectsInvalidDatePatterns(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new TimesheetLabel(template))
                .withMessageContaining("date pattern");
    }
}
