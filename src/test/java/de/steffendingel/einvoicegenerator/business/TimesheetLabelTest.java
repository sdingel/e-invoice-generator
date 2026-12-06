package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class TimesheetLabelTest {

    private static final LocalDate OCTOBER = LocalDate.of(2026, 10, 1);
    private static final DisplayFormat GERMAN = DisplayFormat.defaults();

    @Test
    void defaultIsTaetigkeitsnachweisWithTheMonth() {
        assertThat(new TimesheetLabel(null).format(OCTOBER, GERMAN)).isEqualTo("Tätigkeitsnachweis 10/2026");
        assertThat(new TimesheetLabel(null)).isEqualTo(new TimesheetLabel(TimesheetLabel.DEFAULT));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Nachweis {period}                | Nachweis 10/2026",
            "{period}: Stunden                | 10/2026: Stunden",
            "Nachweis {period} bis {period}   | Nachweis 10/2026 bis 10/2026",
            "Ohne Monat                       | Ohne Monat"})
    void formatsTheMonthInWhichThePeriodStarts(String template, String expected) {
        assertThat(new TimesheetLabel(template).format(OCTOBER, GERMAN)).isEqualTo(expected);
    }

    @Test
    void usesTheMonthFormat() {
        DisplayFormat format = new DisplayFormat(null, null, "yyyy-MM", null, null, null, null, null);

        assertThat(new TimesheetLabel("Timesheet {period}").format(OCTOBER, format)).isEqualTo("Timesheet 2026-10");
    }

    @Test
    void trimsTheLabel() {
        assertThat(new TimesheetLabel("  Nachweis {period}  ").format(OCTOBER, GERMAN)).isEqualTo("Nachweis 10/2026");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void rejectsABlankLabel(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new TimesheetLabel(template))
                .withMessageContaining("timesheet label must not be blank");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nachweis {month}", "Nachweis {Period}", "Nachweis {}", "Nachweis {period:MM/yyyy}"})
    void rejectsUnknownPlaceholdersAndFormats(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new TimesheetLabel(template))
                .withMessageContaining("unknown placeholder in timesheet label")
                .withMessageContaining("known: {period}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nachweis {period", "Nachweis period}", "Nachweis {{period}}"})
    void rejectsUnmatchedBraces(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new TimesheetLabel(template))
                .withMessageContaining("unmatched brace");
    }
}
