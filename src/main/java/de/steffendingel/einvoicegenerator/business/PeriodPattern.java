package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
 * <p>Optionally, the abbreviated month names ({@code MMM} and {@code LLL}) come from a list instead of the locale,
 * because other programs may abbreviate differently (e.g. "Sep." instead of Java's "Sept."). Everything else, such as
 * full month names and day names, still follows the locale.
 *
 * <p>Checked when it is created: unknown placeholders, unmatched braces and patterns that cannot format a date are
 * errors.
 */
final class PeriodPattern {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]*)}");
    private static final Pattern DATE_PLACEHOLDER = Pattern.compile("(from|to):(.+)", Pattern.DOTALL);
    /** Formatted when the pattern is created, so that a pattern with time fields (e.g. "HH") fails at start-up. */
    private static final LocalDate SAMPLE_DATE = LocalDate.of(2026, 10, 31);
    /** The number of month names in a list of abbreviations, January to December. */
    static final int MONTHS = 12;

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
     * @param monthAbbreviations the abbreviated month names ({@code MMM}, {@code LLL}), January to December;
     *                           {@code null} for those of the locale
     * @throws IllegalArgumentException for unknown placeholders, unmatched braces or an invalid date pattern
     */
    PeriodPattern(String what, String pattern, Locale locale, List<String> monthAbbreviations) {
        this.pattern = pattern;
        this.parts = parse(what, pattern, locale, monthAbbreviations);
    }

    /**
     * Checks the text without keeping it, e.g. when the configuration is loaded.
     *
     * @throws IllegalArgumentException for unknown placeholders, unmatched braces or an invalid date pattern
     */
    static void check(String what, String pattern, Locale locale, List<String> monthAbbreviations) {
        parse(what, pattern, locale, monthAbbreviations);
    }

    private static List<Part> parse(String what, String pattern, Locale locale, List<String> monthAbbreviations) {
        Objects.requireNonNull(what, "what must not be null");
        Objects.requireNonNull(pattern, "pattern must not be null");
        Objects.requireNonNull(locale, "locale must not be null");
        Map<Long, String> months = monthAbbreviations == null ? null : monthMap(monthAbbreviations);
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
            result.add(new Part(null, date.group(1).equals("to"), formatter(what, matcher.group(), date.group(2), locale,
                    months)));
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

    private static Map<Long, String> monthMap(List<String> monthAbbreviations) {
        if (monthAbbreviations.size() != MONTHS) {
            throw new IllegalArgumentException("monthAbbreviations must have " + MONTHS
                    + " entries, January to December, but has " + monthAbbreviations.size());
        }
        Map<Long, String> months = new HashMap<>();
        for (int i = 0; i < MONTHS; i++) {
            months.put((long) i + 1, Objects.requireNonNull(monthAbbreviations.get(i), "month name must not be null"));
        }
        return Map.copyOf(months);
    }

    private static DateTimeFormatter formatter(String what, String placeholder, String datePattern, Locale locale,
                                               Map<Long, String> months) {
        DateTimeFormatter formatter;
        try {
            formatter = months == null ? DateTimeFormatter.ofPattern(datePattern, locale)
                    : withMonthAbbreviations(datePattern, months).toFormatter(locale);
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

    /**
     * A builder for the date pattern in which every {@code MMM} and {@code LLL} (exactly three letters, outside of
     * quoted text) is replaced by the given month names; the rest of the pattern is appended as it is.
     *
     * @throws IllegalArgumentException for an invalid date pattern
     */
    private static DateTimeFormatterBuilder withMonthAbbreviations(String datePattern, Map<Long, String> months) {
        DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder();
        StringBuilder rest = new StringBuilder();
        int i = 0;
        while (i < datePattern.length()) {
            char c = datePattern.charAt(i);
            int end = i + 1;
            if (c == '\'') {
                end = endOfQuote(datePattern, i);
            } else if (c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z') {
                while (end < datePattern.length() && datePattern.charAt(end) == c) {
                    end++;
                }
                if ((c == 'M' || c == 'L') && end - i == 3) {
                    // the builder keeps the state of optional sections ([...]) between the calls
                    builder.appendPattern(rest.toString()).appendText(ChronoField.MONTH_OF_YEAR, months);
                    rest.setLength(0);
                    i = end;
                    continue;
                }
            }
            rest.append(datePattern, i, end);
            i = end;
        }
        return builder.appendPattern(rest.toString());
    }

    /** The index after the quoted text that starts at {@code start}; {@code ''} is a quote in it. */
    private static int endOfQuote(String datePattern, int start) {
        int i = start + 1;
        while (i < datePattern.length()) {
            if (datePattern.charAt(i) == '\'') {
                if (i + 1 < datePattern.length() && datePattern.charAt(i + 1) == '\'') {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return i; // not closed: appendPattern reports it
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
