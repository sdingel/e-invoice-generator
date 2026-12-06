package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Label of the timesheet on the invoice ("Anlagen") and in the XML (BT-123), {@code timesheetLabel} in
 * {@code settings.yaml}, e.g. {@code "Tätigkeitsnachweis {period}"} → "Tätigkeitsnachweis 10/2026".
 *
 * <p>The only placeholder is {@code {period}}, the month in which the billing period starts, in format
 * {@code month} of {@link DisplayFormat}.
 */
public final class TimesheetLabel {

    public static final String DEFAULT = "Tätigkeitsnachweis {period}";

    private final TextTemplate template;

    /**
     * @param template the label, or {@code null} for {@link #DEFAULT}
     * @throws IllegalArgumentException for a blank label, unknown placeholders or unmatched braces
     */
    public TimesheetLabel(String template) {
        this.template = new TextTemplate("timesheet label", template, DEFAULT, Set.of("period"));
    }

    /** The label for a timesheet of the billing period that starts on this day. */
    public String format(LocalDate periodStart, DisplayFormat format) {
        Objects.requireNonNull(periodStart, "periodStart must not be null");
        Objects.requireNonNull(format, "format must not be null");
        return template.format(Map.of("period", format.month(periodStart)));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof TimesheetLabel that && template.equals(that.template);
    }

    @Override
    public int hashCode() {
        return template.hashCode();
    }

    @Override
    public String toString() {
        return template.toString();
    }
}
