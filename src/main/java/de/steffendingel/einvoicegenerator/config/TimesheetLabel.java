package de.steffendingel.einvoicegenerator.config;

import de.steffendingel.einvoicegenerator.model.BillingPeriod;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Label of the timesheet on the invoice ("Anlagen") and in the XML (BT-123), e.g. {@code "Tätigkeitsnachweis
 * {period:MM/yyyy}"} → "Tätigkeitsnachweis 10/2026".
 *
 * <p>The only placeholder is {@code {period}}, the month in which the billing period starts. An optional
 * {@link DateTimeFormatter} pattern follows after a colon, e.g. {@code {period:MMMM yyyy}} → "Oktober 2026";
 * without one, {@code {period}} is {@code yyyy-MM} as in the file name template. Month names are German.
 */
public final class TimesheetLabel {

    public static final String DEFAULT = "Tätigkeitsnachweis {period:MM/yyyy}";

    /** Locale of month names; to follow the invoice language with #26. */
    private static final Locale LOCALE = Locale.GERMANY;
    private static final DateTimeFormatter DEFAULT_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM", LOCALE);
    /** A placeholder: name, optionally ":" and a pattern; the pattern may not contain braces. */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}:]*)(?::([^{}]*))?}");
    private static final String PERIOD = "period";
    /** Formatted once when the label is created, so that patterns with e.g. hours fail at start-up. */
    private static final LocalDate SAMPLE = LocalDate.of(2026, 10, 1);

    private final String template;

    /**
     * @param template the label, or {@code null} for {@link #DEFAULT}
     * @throws IllegalArgumentException for a blank label, unknown placeholders, unmatched braces or invalid
     *                                  date patterns
     */
    public TimesheetLabel(String template) {
        if (template == null) {
            template = DEFAULT;
        }
        if (template.isBlank()) {
            throw new IllegalArgumentException("timesheet label must not be blank (leave the key out for the"
                    + " default \"" + DEFAULT + "\")");
        }
        this.template = template.trim();
        Matcher matcher = PLACEHOLDER.matcher(this.template);
        StringBuilder rest = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            if (!name.equals(PERIOD)) {
                throw new IllegalArgumentException("unknown placeholder in timesheet label: " + matcher.group()
                        + " (known: {period}, optionally with a date pattern, e.g. {period:MM/yyyy})");
            }
            formatter(matcher.group(2));
            matcher.appendReplacement(rest, "");
        }
        matcher.appendTail(rest);
        if (rest.indexOf("{") >= 0 || rest.indexOf("}") >= 0) {
            throw new IllegalArgumentException("unmatched brace in timesheet label: " + this.template);
        }
    }

    /** The label for a timesheet of this billing period. */
    public String format(BillingPeriod period) {
        Objects.requireNonNull(period, "period must not be null");
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String value = formatter(matcher.group(2)).format(period.from());
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    /** The formatter for a pattern ({@code null} for the default); checks it on a sample date. */
    private static DateTimeFormatter formatter(String pattern) {
        if (pattern == null) {
            return DEFAULT_FORMAT;
        }
        if (pattern.isBlank()) {
            throw new IllegalArgumentException("empty date pattern in timesheet label: {period:" + pattern + "}"
                    + " (leave out the colon for yyyy-MM)");
        }
        try {
            DateTimeFormatter formatter = DateTimeFormatter.ofPattern(pattern, LOCALE);
            formatter.format(SAMPLE);
            return formatter;
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new IllegalArgumentException("invalid date pattern in timesheet label: {period:" + pattern
                    + "} (" + e.getMessage() + "), e.g. MM/yyyy, yyyy-MM or MMMM yyyy", e);
        }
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
        return template;
    }
}
