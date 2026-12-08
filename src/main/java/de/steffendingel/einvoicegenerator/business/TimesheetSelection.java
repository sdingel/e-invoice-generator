package de.steffendingel.einvoicegenerator.business;

import static de.steffendingel.einvoicegenerator.api.Checks.optionalText;
import static de.steffendingel.einvoicegenerator.api.Checks.requireText;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;

import java.text.Normalizer;
import java.time.Month;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.IllformedLocaleException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * How the timesheet of a customer is selected and checked, {@code timesheet} of a customer in
 * {@code customers.yaml}; every value is optional.
 *
 * <p>{@code fileNamePattern} and {@code mustContain} may contain the placeholders {@code {from:<pattern>}} and
 * {@code {to:<pattern>}}, the first and the last day of the billing period, formatted with a date pattern of
 * {@code java.time} in the language of {@code locale} (see {@link PeriodPattern}). This is the only place where the
 * tool uses a locale; the formats of the invoice ({@code displayFormat}) are locale-free. The abbreviated month names
 * can be configured instead ({@code monthAbbreviations}).
 *
 * @param directory   the directory of the timesheets, overrides {@code timesheetDir} of {@code settings.yaml};
 *                    {@code null} for that one. Resolved by the configuration (absolute after loading)
 * @param fileNamePattern the pattern of the file name, {@code null} for any PDF file: {@code *} and {@code ?} as in the
 *                    shell, case is ignored, matched against the file name only (no directories) and compared
 *                    Unicode-normalized (NFC), because macOS stores umlauts decomposed
 * @param mustContain texts that must occur in the text of the timesheet; whitespace (including line breaks) counts
 *                    as a single space, case is ignored. Never {@code null}
 * @param hoursPattern where the number of hours is in the text of the timesheet, with exactly one {@code {hours}},
 *                    e.g. "Summe {hours}" (see {@link HoursPattern}); {@code null} for none, then the hours are asked
 *                    without a default
 * @param locale      the language tag of month and day names in the patterns, e.g. "de" or "en"; default
 *                    {@value #DEFAULT_LOCALE}
 * @param monthAbbreviations the abbreviated month names for {@code MMM} and {@code LLL} in the patterns, exactly 12
 *                    non-blank entries from January to December, because other programs may abbreviate differently
 *                    than Java (e.g. "Sep." instead of "Sept."); {@code null} for those of {@code locale}, which
 *                    also provides everything else (full month names, day names)
 */
public record TimesheetSelection(String directory, String fileNamePattern, List<String> mustContain,
                                 String hoursPattern, String locale, List<String> monthAbbreviations) {

    public static final String DEFAULT_LOCALE = "de";

    /** Nothing configured: the default directory, any PDF file, no check of the content. */
    public static final TimesheetSelection NONE = new TimesheetSelection(null, null, null, null, null, null);

    private static final String FILE_NAME_PATTERN = "fileNamePattern";
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    public TimesheetSelection {
        directory = optionalText(directory);
        fileNamePattern = optionalText(fileNamePattern);
        hoursPattern = optionalText(hoursPattern);
        mustContain = mustContain == null ? List.of() : List.copyOf(mustContain);
        locale = optionalText(locale) == null ? DEFAULT_LOCALE : locale;
        Locale parsedLocale = parseLocale(locale);
        if (monthAbbreviations != null) {
            checkMonthAbbreviations(monthAbbreviations);
            monthAbbreviations = List.copyOf(monthAbbreviations);
        }
        if (fileNamePattern != null) {
            if (fileNamePattern.contains("/") || fileNamePattern.contains("\\")) {
                throw new IllegalArgumentException("fileNamePattern is matched against the file name only and must"
                        + " not contain / or \\ (the directory is \"directory\"): " + fileNamePattern);
            }
            PeriodPattern.check(FILE_NAME_PATTERN, fileNamePattern, parsedLocale, monthAbbreviations);
        }
        if (hoursPattern != null) {
            HoursPattern.check(hoursPattern);
        }
        for (String text : mustContain) {
            requireText(text, "mustContain");
            PeriodPattern.check("mustContain", text, parsedLocale, monthAbbreviations);
        }
    }

    /**
     * Exactly 12 non-blank entries, so that a missing or duplicated month is noticed at start-up.
     *
     * @throws IllegalArgumentException otherwise
     */
    private static void checkMonthAbbreviations(List<String> monthAbbreviations) {
        if (monthAbbreviations.size() != PeriodPattern.MONTHS) {
            throw new IllegalArgumentException("monthAbbreviations must have " + PeriodPattern.MONTHS
                    + " entries, January to December, but has " + monthAbbreviations.size());
        }
        for (int i = 0; i < PeriodPattern.MONTHS; i++) {
            String month = monthAbbreviations.get(i);
            if (month == null || month.isBlank()) {
                throw new IllegalArgumentException("monthAbbreviations: the entry for "
                        + Month.of(i + 1).getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " must not be empty");
            }
        }
    }

    /**
     * The locale of a language tag that Java knows.
     *
     * @throws IllegalArgumentException for a tag that is not well-formed or not known, e.g. "xx"
     */
    private static Locale parseLocale(String tag) {
        Locale parsed;
        try {
            parsed = new Locale.Builder().setLanguageTag(tag).build();
        } catch (IllformedLocaleException e) {
            throw new IllegalArgumentException("locale must be a language tag such as de or en: " + tag, e);
        }
        if (!Set.of(Locale.getAvailableLocales()).contains(parsed)) {
            throw new IllegalArgumentException("unknown locale: " + tag + " (a language tag such as de or en)");
        }
        return parsed;
    }

    /** The same selection with another directory, e.g. the resolved one. */
    public TimesheetSelection withDirectory(String directory) {
        return new TimesheetSelection(directory, fileNamePattern, mustContain, hoursPattern, locale,
                monthAbbreviations);
    }

    /** Whether a file name pattern is configured. */
    public boolean hasFileNamePattern() {
        return fileNamePattern != null;
    }

    /**
     * The file name pattern for this billing period, with the placeholders filled in, e.g.
     * "Tätigkeitsbericht*2026-10*.pdf"; empty without a pattern.
     */
    public String fileNamePatternFor(BillingPeriod period) {
        return fileNamePattern == null ? "" : pattern(FILE_NAME_PATTERN, fileNamePattern).format(period);
    }

    /** Whether the file name (without directories) matches the pattern; always true without a pattern. */
    public boolean matchesFileName(String name, BillingPeriod period) {
        Objects.requireNonNull(name, "name must not be null");
        if (fileNamePattern == null) {
            return true;
        }
        String regex = pattern(FILE_NAME_PATTERN, fileNamePattern).format(period, TimesheetSelection::globToRegex,
                value -> Pattern.quote(nfc(value)));
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL)
                .matcher(nfc(name)).matches();
    }

    /** The texts that must occur in the timesheet for this billing period, e.g. "Oktober 2026". */
    public List<String> expectedTexts(BillingPeriod period) {
        return mustContain.stream().map(text -> pattern("mustContain", text).format(period)).toList();
    }

    /**
     * The expected texts that do not occur in the text of the timesheet; whitespace counts as a single space, case
     * and Unicode normalization are ignored.
     *
     * @param text the text of the timesheet
     */
    public List<String> missingTexts(String text, BillingPeriod period) {
        Objects.requireNonNull(text, "text must not be null");
        String normalizedText = normalize(text);
        List<String> missing = new ArrayList<>();
        for (String expected : expectedTexts(period)) {
            if (!normalizedText.contains(normalize(expected))) {
                missing.add(expected);
            }
        }
        return missing;
    }

    /** Whether a pattern for the hours is configured. */
    public boolean hasHoursPattern() {
        return hoursPattern != null;
    }

    /**
     * Every value of the hours pattern in the text of the timesheet, in the order of the text; empty without a
     * pattern.
     *
     * @param text the text of the timesheet
     */
    public List<HoursPattern.Match> findHours(String text) {
        Objects.requireNonNull(text, "text must not be null");
        return hoursPattern == null ? List.of() : new HoursPattern(hoursPattern).find(text);
    }

    private PeriodPattern pattern(String what, String text) {
        return new PeriodPattern(what, text, parseLocale(locale), monthAbbreviations);
    }

    private static String globToRegex(String glob) {
        StringBuilder regex = new StringBuilder();
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*' || c == '?') {
                regex.append(quote(literal)).append(c == '*' ? ".*" : ".");
                literal.setLength(0);
            } else {
                literal.append(c);
            }
        }
        return regex.append(quote(literal)).toString();
    }

    private static String quote(CharSequence literal) {
        return literal.length() == 0 ? "" : Pattern.quote(nfc(literal.toString()));
    }

    private static String nfc(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    private static String normalize(String text) {
        return WHITESPACE.matcher(nfc(text)).replaceAll(" ").trim().toLowerCase(Locale.ROOT);
    }
}
