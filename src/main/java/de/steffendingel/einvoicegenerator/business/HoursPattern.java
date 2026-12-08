package de.steffendingel.einvoicegenerator.business;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where the number of hours is in the text of the timesheet, {@code timesheet.hoursPattern} of a customer (#127),
 * e.g. {@code "Insgesamt Gebucht: {hours}"} or {@code "Summe {hours}"}.
 *
 * <p>The text around {@code {hours}} is compared like {@code mustContain}: whitespace (including line breaks and
 * non-breaking spaces) counts as a single space, case is ignored, Unicode-normalized (NFC). {@code {hours}} accepts
 * decimal hours with a point or a comma ({@code 37}, {@code 37.5}, {@code 37,5}) and hours with minutes
 * ({@code 37:30}, minutes always two digits); there is no thousands separator, so {@code .} and {@code ,} are
 * unambiguous.
 *
 * <p>Checked when it is created: exactly one {@code {hours}}, no other placeholder, no unmatched brace, and text
 * besides {@code {hours}} (a bare {@code {hours}} would match every number of the timesheet).
 */
public final class HoursPattern {

    /** The only placeholder. */
    public static final String PLACEHOLDER = "{hours}";

    private static final String WHAT = "hoursPattern";
    private static final Pattern ANY_PLACEHOLDER = Pattern.compile("\\{[^{}]*}");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final int MINUTES_PER_HOUR = 60;
    /**
     * The value: decimal hours or hours with minutes; not preceded or followed by more of a number, so that e.g.
     * "137" or "37.5.1" is not partly taken.
     */
    private static final String VALUE = "(?<![0-9]|[0-9][.,:])([0-9]+(?::[0-9]{2}|[.,][0-9]+)?)(?![0-9]|[.,:][0-9])";

    /** A value found in the timesheet. */
    public record Match(String value, String text) {

        /**
         * @param value the value as it is written in the timesheet, e.g. "37.5", "37,5" or "37:30"
         * @param text  the text in which it was found, with whitespace as a single space, e.g. "Summe 37:30"
         */
        public Match {
            Objects.requireNonNull(value, "value must not be null");
            Objects.requireNonNull(text, "text must not be null");
        }

        /** Whether the minutes are less than 60; always true for decimal hours. */
        public boolean hasValidMinutes() {
            int colon = value.indexOf(':');
            return colon < 0 || Integer.parseInt(value.substring(colon + 1)) < MINUTES_PER_HOUR;
        }

        /**
         * The value as decimal hours, e.g. 37.5 for "37:30", "37.5" and "37,5"; never rounded. Empty if the minutes
         * are 60 or more, or if the value has no finite decimal representation (e.g. "37:10", 37.1666…).
         */
        public Optional<BigDecimal> hours() {
            int colon = value.indexOf(':');
            if (colon < 0) {
                return Optional.of(new BigDecimal(value.replace(',', '.')));
            }
            if (!hasValidMinutes()) {
                return Optional.empty();
            }
            BigInteger hours = new BigInteger(value.substring(0, colon));
            int minutes = Integer.parseInt(value.substring(colon + 1));
            try {
                // exact or ArithmeticException; 60 = 2² · 3 · 5, so it is finite if the minutes are a multiple of 3
                BigDecimal fraction = BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(MINUTES_PER_HOUR));
                return Optional.of(new BigDecimal(hours).add(fraction));
            } catch (ArithmeticException e) {
                return Optional.empty();
            }
        }

        /** Whether two matches stand for the same number of hours, e.g. "37.5" and "37:30". */
        boolean sameHours(Match other) {
            Optional<BigDecimal> hours = hours();
            Optional<BigDecimal> otherHours = other.hours();
            if (hours.isPresent() && otherHours.isPresent()) {
                return hours.get().compareTo(otherHours.get()) == 0;
            }
            return hours.isEmpty() && otherHours.isEmpty() && value.equals(other.value);
        }
    }

    private final String pattern;
    private final Pattern regex;

    /**
     * @param pattern the text with exactly one {@code {hours}}
     * @throws IllegalArgumentException if {@code {hours}} is missing or occurs more than once, for any other
     *                                  placeholder or unmatched brace, and without text besides {@code {hours}}
     */
    public HoursPattern(String pattern) {
        this.pattern = pattern;
        this.regex = compile(pattern);
    }

    /**
     * Checks the pattern without keeping it, e.g. when the configuration is loaded.
     *
     * @throws IllegalArgumentException as {@link #HoursPattern(String)}
     */
    public static void check(String pattern) {
        compile(pattern);
    }

    private static Pattern compile(String pattern) {
        Objects.requireNonNull(pattern, "pattern must not be null");
        Matcher placeholders = ANY_PLACEHOLDER.matcher(pattern);
        int count = 0;
        while (placeholders.find()) {
            if (!placeholders.group().equals(PLACEHOLDER)) {
                throw new IllegalArgumentException("unknown placeholder in " + WHAT + ": " + placeholders.group()
                        + " (known: " + PLACEHOLDER + ")");
            }
            count++;
        }
        if (count != 1) {
            throw new IllegalArgumentException(WHAT + " must contain " + PLACEHOLDER + " exactly once: " + pattern);
        }
        int start = pattern.indexOf(PLACEHOLDER);
        String before = pattern.substring(0, start);
        String after = pattern.substring(start + PLACEHOLDER.length());
        for (String literal : List.of(before, after)) {
            if (literal.indexOf('{') >= 0 || literal.indexOf('}') >= 0) {
                throw new IllegalArgumentException("unmatched brace in " + WHAT + ": " + pattern);
            }
        }
        if (before.isBlank() && after.isBlank()) {
            throw new IllegalArgumentException(WHAT + " needs text besides " + PLACEHOLDER + ", e.g. \"Summe "
                    + PLACEHOLDER + "\" (a bare " + PLACEHOLDER + " would match every number): " + pattern);
        }
        return Pattern.compile(literal(before.stripLeading()) + VALUE + literal(after.stripTrailing()),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    }

    /** The pattern as configured, e.g. "Summe {hours}". */
    public String pattern() {
        return pattern;
    }

    /**
     * Every value in the text of the timesheet, in the order of the text.
     *
     * @param text the text of the timesheet
     */
    public List<Match> find(String text) {
        Objects.requireNonNull(text, "text must not be null");
        Matcher matcher = regex.matcher(nfc(text));
        List<Match> matches = new ArrayList<>();
        while (matcher.find()) {
            matches.add(new Match(matcher.group(1), WHITESPACE.matcher(matcher.group()).replaceAll(" ").trim()));
        }
        return List.copyOf(matches);
    }

    /**
     * The matches with different hours, the first match of each; several matches with the same hours (also in
     * different forms, e.g. "37.5" and "37:30") are one.
     */
    public static List<Match> distinct(List<Match> matches) {
        List<Match> distinct = new ArrayList<>();
        for (Match match : matches) {
            if (distinct.stream().noneMatch(match::sameHours)) {
                distinct.add(match);
            }
        }
        return List.copyOf(distinct);
    }

    /** The regular expression of a fixed text: any whitespace counts as one space, the rest is taken literally. */
    private static String literal(String text) {
        String normalized = nfc(text);
        StringBuilder regex = new StringBuilder();
        Matcher whitespace = WHITESPACE.matcher(normalized);
        int end = 0;
        while (whitespace.find()) {
            if (whitespace.start() > end) {
                regex.append(Pattern.quote(normalized.substring(end, whitespace.start())));
            }
            regex.append("\\s+");
            end = whitespace.end();
        }
        if (end < normalized.length()) {
            regex.append(Pattern.quote(normalized.substring(end)));
        }
        return regex.toString();
    }

    private static String nfc(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }
}
