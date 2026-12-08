package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A text of the timesheet selection with the placeholders {@code {from:<pattern>}} and {@code {to:<pattern>}}: the
 * first and the last day of the billing period, formatted with a date pattern of {@code java.time} (e.g.
 * {@code {from:MMMM yyyy}} → "Oktober 2026") in the language of a locale. Unlike {@link TextTemplate}, the
 * placeholders take a pattern, because the texts must match what other programs write into the timesheet.
 *
 * <p>Checked when it is created: unknown placeholders, unmatched braces and patterns that cannot format a date are
 * errors.
 */
final class PeriodPattern {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]*)}");
    private static final Pattern DATE_PLACEHOLDER = Pattern.compile("(from|to):(.+)", Pattern.DOTALL);
    /** Formatted when the pattern is created, so that a pattern with time fields (e.g. "HH") fails at start-up. */
    private static final LocalDate SAMPLE_DATE = LocalDate.of(2026, 10, 31);

    /** A fixed text, or a date of the billing period with its format. */
    private record Part(String text, boolean periodEnd, DateTimeFormatter formatter) {

        String format(BillingPeriod period) {
            return formatter == null ? text : formatter.format(periodEnd ? period.to() : period.from());
        }
    }

    private final String pattern;
    private final List<Part> parts;

    /**
     * @param what    what the text is, for error messages, e.g. "fileName"
     * @param pattern the text with placeholders
     * @param locale  the language of month and day names
     * @throws IllegalArgumentException for unknown placeholders, unmatched braces or an invalid date pattern
     */
    PeriodPattern(String what, String pattern, Locale locale) {
        this.pattern = pattern;
        this.parts = parse(what, pattern, locale);
    }

    /**
     * Checks the text without keeping it, e.g. when the configuration is loaded.
     *
     * @throws IllegalArgumentException for unknown placeholders, unmatched braces or an invalid date pattern
     */
    static void check(String what, String pattern, Locale locale) {
        parse(what, pattern, locale);
    }

    private static List<Part> parse(String what, String pattern, Locale locale) {
        Objects.requireNonNull(what, "what must not be null");
        Objects.requireNonNull(pattern, "pattern must not be null");
        Objects.requireNonNull(locale, "locale must not be null");
        List<Part> result = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(pattern);
        int end = 0;
        while (matcher.find()) {
            result.add(literal(what, pattern, pattern.substring(end, matcher.start())));
            Matcher date = DATE_PLACEHOLDER.matcher(matcher.group(1));
            if (!date.matches()) {
                throw new IllegalArgumentException("unknown placeholder in " + what + ": " + matcher.group()
                        + " (known: {from:<pattern>}, {to:<pattern>}, e.g. {from:yyyy-MM})");
            }
            result.add(new Part(null, date.group(1).equals("to"), formatter(what, matcher.group(), date.group(2), locale)));
            end = matcher.end();
        }
        result.add(literal(what, pattern, pattern.substring(end)));
        return List.copyOf(result);
    }

    private static Part literal(String what, String pattern, String text) {
        if (text.indexOf('{') >= 0 || text.indexOf('}') >= 0) {
            throw new IllegalArgumentException("unmatched brace in " + what + ": " + pattern);
        }
        return new Part(text, false, null);
    }

    private static DateTimeFormatter formatter(String what, String placeholder, String datePattern, Locale locale) {
        DateTimeFormatter formatter;
        try {
            formatter = DateTimeFormatter.ofPattern(datePattern, locale);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("invalid date pattern in " + what + ": " + placeholder + ": "
                    + e.getMessage(), e);
        }
        try {
            formatter.format(SAMPLE_DATE);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("the date pattern in " + what + " cannot format a date: " + placeholder
                    + " (only fields of a date, e.g. d, M, y; no time)", e);
        }
        return formatter;
    }

    /** The text for this billing period, e.g. "Oktober 2026". */
    String format(BillingPeriod period) {
        return format(period, Function.identity());
    }

    /**
     * The text for this billing period, with the fixed text mapped separately from the formatted dates, e.g. to a
     * regular expression in which only the fixed text may contain wildcards.
     *
     * @param literal maps a fixed text
     * @param date    maps a formatted date
     */
    String format(BillingPeriod period, Function<String, String> literal, Function<String, String> date) {
        Objects.requireNonNull(period, "period must not be null");
        StringBuilder result = new StringBuilder();
        for (Part part : parts) {
            result.append(part.formatter() == null ? literal.apply(part.text()) : date.apply(part.format(period)));
        }
        return result.toString();
    }

    private String format(BillingPeriod period, Function<String, String> mapping) {
        return format(period, mapping, mapping);
    }

    @Override
    public String toString() {
        return pattern;
    }
}
