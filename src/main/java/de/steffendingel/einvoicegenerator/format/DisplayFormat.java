package de.steffendingel.einvoicegenerator.format;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * The number and date formats of the invoice, from {@code displayFormat} in {@code settings.yaml}; the
 * defaults give German formats, e.g. "3.562,50 €" and "02.11.2026".
 *
 * <p>Used by the template (as {@code format}), for the expected texts of the text check of the ZUGFeRD layer,
 * for the payment note and the timesheet label, and by the dialog, so that all of them use exactly the same
 * formats. The locale plays no role: the separators come from the configuration, date patterns contain
 * only numeric fields and the number patterns may not contain the locale's currency sign {@code ¤}.
 *
 * <p>No format rounds: a value with more decimals than its pattern shows is an error, otherwise the PDF
 * would show another value than the XML.
 */
public final class DisplayFormat {

    public static final String DEFAULT_DATE = "dd.MM.yyyy";
    public static final String DEFAULT_SHORT_DATE = "dd.MM.yy";
    public static final String DEFAULT_MONTH = "MM/yyyy";
    public static final String DEFAULT_MONEY = "#,##0.00 €";
    public static final String DEFAULT_HOURS = "#,##0.00";
    public static final String DEFAULT_VAT_RATE = "0.## %";
    public static final String DEFAULT_DECIMAL_SEPARATOR = ",";
    public static final String DEFAULT_GROUPING_SEPARATOR = ".";

    /** Values formatted when the format is created, so that unsuitable patterns fail at start-up. */
    private static final LocalDate SAMPLE_DATE = LocalDate.of(2026, 11, 9);
    private static final BigDecimal SAMPLE_MONEY = new BigDecimal("1234.56");
    private static final BigDecimal SAMPLE_HOURS = new BigDecimal("1234");
    private static final BigDecimal SAMPLE_VAT_RATE = new BigDecimal("19");

    /** After the sample values, which the constructor needs. */
    private static final DisplayFormat DEFAULTS = new DisplayFormat(null, null, null, null, null, null, null, null);

    private final String datePattern;
    private final String shortDatePattern;
    private final String monthPattern;
    private final String moneyPattern;
    private final String hoursPattern;
    private final String vatRatePattern;
    private final char decimalSeparator;
    /** Empty for none. */
    private final String groupingSeparator;

    private final DatePattern date;
    private final DatePattern shortDate;
    private final DatePattern month;
    private final DecimalFormatSymbols symbols;
    private final int hoursDecimals;

    /**
     * Each parameter may be {@code null} for its default ({@code DEFAULT_...}).
     *
     * @param date              {@link DateTimeFormatter} pattern with day, month and year, e.g. {@code dd.MM.yyyy}
     * @param shortDate         like {@code date}, e.g. {@code dd.MM.yy}
     * @param month             {@link DateTimeFormatter} pattern with month and year, e.g. {@code MM/yyyy}
     * @param money             {@link DecimalFormat} pattern with exactly two decimals, e.g. {@code #,##0.00 €}
     * @param hours             {@link DecimalFormat} pattern, e.g. {@code #,##0.00}
     * @param vatRate           {@link DecimalFormat} pattern with {@code %}, e.g. {@code 0.## %}
     * @param decimalSeparator  one character, e.g. {@code ","}
     * @param groupingSeparator one character, e.g. {@code "."}, or {@code ""} for none
     * @throws IllegalArgumentException for an invalid pattern or separator; the message starts with the name of
     *                                  the parameter, e.g. "money: ..."
     */
    public DisplayFormat(String date, String shortDate, String month, String money, String hours, String vatRate,
                         String decimalSeparator, String groupingSeparator) {
        this.datePattern = orDefault(date, DEFAULT_DATE, "date");
        this.shortDatePattern = orDefault(shortDate, DEFAULT_SHORT_DATE, "shortDate");
        this.monthPattern = orDefault(month, DEFAULT_MONTH, "month");
        this.moneyPattern = orDefault(money, DEFAULT_MONEY, "money");
        this.hoursPattern = orDefault(hours, DEFAULT_HOURS, "hours");
        this.vatRatePattern = orDefault(vatRate, DEFAULT_VAT_RATE, "vatRate");
        String decimal = decimalSeparator == null ? DEFAULT_DECIMAL_SEPARATOR : decimalSeparator;
        this.groupingSeparator = groupingSeparator == null ? DEFAULT_GROUPING_SEPARATOR : groupingSeparator;
        checkSeparator(decimal, "decimalSeparator");
        if (!this.groupingSeparator.isEmpty()) {
            checkSeparator(this.groupingSeparator, "groupingSeparator");
            if (this.groupingSeparator.equals(decimal)) {
                throw new IllegalArgumentException("groupingSeparator must differ from decimalSeparator: \""
                        + decimal + "\"");
            }
        }
        this.decimalSeparator = decimal.charAt(0);

        this.date = DatePattern.parse(datePattern, "date", true);
        this.shortDate = DatePattern.parse(shortDatePattern, "shortDate", true);
        this.month = DatePattern.parse(monthPattern, "month", false);

        symbols = DecimalFormatSymbols.getInstance(Locale.ROOT);
        symbols.setDecimalSeparator(this.decimalSeparator);
        symbols.setMonetaryDecimalSeparator(this.decimalSeparator);
        if (!this.groupingSeparator.isEmpty()) {
            symbols.setGroupingSeparator(this.groupingSeparator.charAt(0));
            symbols.setMonetaryGroupingSeparator(this.groupingSeparator.charAt(0));
        }
        DecimalFormat moneyFormat = checkNumberPattern(moneyPattern, "money", 1);
        if (moneyFormat.getMinimumFractionDigits() != 2 || moneyFormat.getMaximumFractionDigits() != 2) {
            throw new IllegalArgumentException("money: the pattern must have exactly two decimals, e.g. #,##0.00 €: "
                    + moneyPattern);
        }
        hoursDecimals = checkNumberPattern(hoursPattern, "hours", 1).getMaximumFractionDigits();
        checkNumberPattern(vatRatePattern, "vatRate", 100);

        sample("money", () -> money(SAMPLE_MONEY));
        sample("hours", () -> hours(SAMPLE_HOURS));
        sample("vatRate", () -> vatRate(SAMPLE_VAT_RATE));
    }

    /** The default formats (German). */
    public static DisplayFormat defaults() {
        return DEFAULTS;
    }

    /** E.g. "3.562,50 €" (with the default format). */
    public String money(BigDecimal amount) {
        return number(moneyPattern, amount, "amount");
    }

    /** E.g. "37,50" (with the default format). */
    public String hours(BigDecimal hours) {
        return number(hoursPattern, hours, "hours");
    }

    /** E.g. "19 %" for 19 (with the default format). The rate is in percent, as in the invoice. */
    public String vatRate(BigDecimal percent) {
        Objects.requireNonNull(percent, "percent must not be null");
        // the pattern contains "%", which multiplies by 100
        return number(vatRatePattern, percent.movePointLeft(2), "VAT rate");
    }

    /** E.g. "02.11.2026" (with the default format). */
    public String date(LocalDate date) {
        return this.date.format(Objects.requireNonNull(date, "date must not be null"));
    }

    /** E.g. "02.11.26" (with the default format). */
    public String shortDate(LocalDate date) {
        return shortDate.format(Objects.requireNonNull(date, "date must not be null"));
    }

    /** The month of the date, e.g. "10/2026" (with the default format). */
    public String month(LocalDate date) {
        return month.format(Objects.requireNonNull(date, "date must not be null"));
    }

    /** "DE89 3704 0044 0532 0130 00" (groups of four, as printed on invoices; not configurable). */
    public String iban(String iban) {
        String compact = Objects.requireNonNull(iban, "iban must not be null").replace(" ", "");
        return compact.replaceAll("(.{4})(?!$)", "$1 ");
    }

    /**
     * Reads a date in format {@code date}; leading zeros are optional where the pattern separates the
     * fields, e.g. "9.11.2026" for {@code dd.MM.yyyy}.
     *
     * @throws DateTimeParseException if the text is no valid date in this format
     */
    public LocalDate parseDate(String text) {
        return LocalDate.parse(text, date.input());
    }

    /**
     * Reads a month in format {@code month}, e.g. "10/2026" or "1/2027" for {@code MM/yyyy}.
     *
     * @throws DateTimeParseException if the text is no valid month in this format
     */
    public YearMonth parseMonth(String text) {
        return YearMonth.parse(text, month.input());
    }

    /** The decimal separator, e.g. ','. */
    public char decimalSeparator() {
        return decimalSeparator;
    }

    /** The maximum number of decimals the hours pattern shows. */
    public int hoursDecimals() {
        return hoursDecimals;
    }

    private String number(String pattern, BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        DecimalFormat format = decimalFormat(pattern);
        BigDecimal shown = value.multiply(BigDecimal.valueOf(format.getMultiplier()));
        if (Math.max(shown.stripTrailingZeros().scale(), 0) > format.getMaximumFractionDigits()) {
            throw new IllegalArgumentException(name + " " + shown.stripTrailingZeros().toPlainString()
                    + " has more decimals than the pattern \"" + pattern + "\" shows (the format must not round,"
                    + " otherwise the PDF would differ from the XML)");
        }
        return format.format(value);
    }

    /** A new instance per call, because {@link DecimalFormat} is not thread-safe. */
    private DecimalFormat decimalFormat(String pattern) {
        DecimalFormat format = new DecimalFormat(pattern, symbols);
        format.setParseBigDecimal(true);
        format.setRoundingMode(RoundingMode.UNNECESSARY); // safety net: rounding throws
        if (groupingSeparator.isEmpty()) {
            format.setGroupingUsed(false);
        }
        return format;
    }

    private DecimalFormat checkNumberPattern(String pattern, String name, int multiplier) {
        if (pattern.indexOf('¤') >= 0) {
            throw new IllegalArgumentException(name + ": ¤ (the currency sign of the locale) is not allowed;"
                    + " write the symbol itself, e.g. #,##0.00 €: " + pattern);
        }
        DecimalFormat format;
        try {
            format = decimalFormat(pattern);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(name + ": invalid number pattern \"" + pattern + "\" (" + e.getMessage()
                    + "); in the pattern, \",\" is always the grouping and \".\" the decimal separator, e.g. #,##0.00",
                    e);
        }
        if (format.isGroupingUsed() && format.getGroupingSize() != 3) {
            throw new IllegalArgumentException(name + ": the grouping in \"" + pattern + "\" is not every three digits;"
                    + " in the pattern, \",\" is always the grouping and \".\" the decimal separator, e.g. #,##0.00"
                    + " (the separators in the output are decimalSeparator and groupingSeparator)");
        }
        if (format.getMultiplier() != multiplier) {
            throw new IllegalArgumentException(name + (multiplier == 1
                    ? ": % and ‰ are not allowed (they multiply the value): "
                    : ": the pattern must contain % (e.g. 0.## %), because the rate is passed as a fraction: ")
                    + pattern);
        }
        DecimalFormat plain = decimalFormat(pattern);
        plain.setGroupingUsed(false);
        plain.setRoundingMode(RoundingMode.HALF_UP);
        BigDecimal million = BigDecimal.valueOf(1_000_000).divide(BigDecimal.valueOf(multiplier));
        if (!plain.format(million).contains("1000000")) {
            throw new IllegalArgumentException(name + ": scientific notation is not allowed: " + pattern);
        }
        return format;
    }

    private static void checkSeparator(String separator, String name) {
        if (separator.length() != 1 || Character.isDigit(separator.charAt(0))) {
            throw new IllegalArgumentException(name + " must be a single character that is not a digit: \""
                    + separator + "\"");
        }
    }

    private static String orDefault(String pattern, String defaultPattern, String name) {
        if (pattern == null) {
            return defaultPattern;
        }
        if (pattern.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank (leave the key out for the default \""
                    + defaultPattern + "\")");
        }
        return pattern;
    }

    private static void sample(String name, Runnable formatting) {
        try {
            formatting.run();
        } catch (IllegalArgumentException | ArithmeticException e) {
            throw new IllegalArgumentException(name + ": " + e.getMessage(), e);
        }
    }

    @Override
    public String toString() {
        return "DisplayFormat[date=" + datePattern + ", shortDate=" + shortDatePattern + ", month=" + monthPattern
                + ", money=" + moneyPattern + ", hours=" + hoursPattern + ", vatRate=" + vatRatePattern
                + ", decimalSeparator=" + decimalSeparator + ", groupingSeparator=" + groupingSeparator + "]";
    }

    /**
     * A date pattern with numeric fields only ({@code d}, {@code M}, {@code y}) and literal text; a formatter
     * for the output and a more tolerant one for the input in the dialog.
     */
    private record DatePattern(DateTimeFormatter output, DateTimeFormatter input) {

        private static final String RESERVED = "[]{}#";

        String format(LocalDate date) {
            return output.format(date);
        }

        /** A field ({@code letter} is d, M or y) or literal text ({@code letter} is 0). */
        private record Token(char letter, int length, String text) {
            boolean isField() {
                return letter != 0;
            }
        }

        static DatePattern parse(String pattern, String name, boolean withDay) {
            List<Token> tokens = tokenize(pattern, name);
            Set<ChronoField> fields = EnumSet.noneOf(ChronoField.class);
            DateTimeFormatterBuilder output = new DateTimeFormatterBuilder();
            DateTimeFormatterBuilder input = new DateTimeFormatterBuilder();
            for (int i = 0; i < tokens.size(); i++) {
                Token token = tokens.get(i);
                if (!token.isField()) {
                    output.appendLiteral(token.text());
                    input.appendLiteral(token.text());
                    continue;
                }
                ChronoField field = switch (token.letter()) {
                    case 'd' -> ChronoField.DAY_OF_MONTH;
                    case 'M' -> ChronoField.MONTH_OF_YEAR;
                    default -> ChronoField.YEAR;
                };
                if (!fields.add(field)) {
                    throw new IllegalArgumentException(name + ": \"" + token.letter() + "\" appears more than once: "
                            + pattern);
                }
                boolean separated = (i == 0 || !tokens.get(i - 1).isField())
                        && (i == tokens.size() - 1 || !tokens.get(i + 1).isField());
                if (field == ChronoField.YEAR) {
                    if (token.length() == 2) {
                        output.appendValueReduced(field, 2, 2, 2000);
                        input.appendValueReduced(field, 2, 2, 2000);
                    } else if (token.length() == 4) {
                        output.appendValue(field, 4);
                        input.appendValue(field, 4);
                    } else {
                        throw new IllegalArgumentException(name + ": the year must be yy or yyyy: " + pattern);
                    }
                } else {
                    if (token.length() > 2) {
                        throw new IllegalArgumentException(name + ": only numeric fields are allowed (d, dd, M, MM),"
                                + " no names: " + pattern);
                    }
                    if (token.length() == 1) {
                        if (!separated) {
                            throw new IllegalArgumentException(name + ": \"" + token.letter() + "\" needs a separator"
                                    + " next to it, or write it with two letters: " + pattern);
                        }
                        output.appendValue(field);
                    } else {
                        output.appendValue(field, 2);
                    }
                    if (separated) {
                        input.appendValue(field, 1, 2, SignStyle.NOT_NEGATIVE);
                    } else {
                        input.appendValue(field, 2);
                    }
                }
            }
            Set<ChronoField> required = withDay
                    ? EnumSet.of(ChronoField.DAY_OF_MONTH, ChronoField.MONTH_OF_YEAR, ChronoField.YEAR)
                    : EnumSet.of(ChronoField.MONTH_OF_YEAR, ChronoField.YEAR);
            if (!fields.equals(required)) {
                throw new IllegalArgumentException(name + (withDay
                        ? ": the pattern needs day (d), month (M) and year (y), e.g. dd.MM.yyyy: "
                        : ": the pattern needs month (M) and year (y) and no day, e.g. MM/yyyy: ") + pattern);
            }
            return new DatePattern(output.toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT),
                    input.toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT));
        }

        /** Splits the pattern into fields and literal text; text in single quotes is literal. */
        private static List<Token> tokenize(String pattern, String name) {
            List<Token> tokens = new ArrayList<>();
            StringBuilder literal = new StringBuilder();
            int i = 0;
            while (i < pattern.length()) {
                char c = pattern.charAt(i);
                if (c == '\'') {
                    int end = i + 1;
                    StringBuilder quoted = new StringBuilder();
                    while (true) {
                        if (end >= pattern.length()) {
                            throw new IllegalArgumentException(name + ": unmatched single quote: " + pattern);
                        }
                        if (pattern.charAt(end) == '\'') {
                            if (end + 1 < pattern.length() && pattern.charAt(end + 1) == '\'') {
                                quoted.append('\'');
                                end += 2;
                                continue;
                            }
                            break;
                        }
                        quoted.append(pattern.charAt(end++));
                    }
                    // '' outside of quoted text is a single quote
                    literal.append(end == i + 1 ? "'" : quoted);
                    i = end + 1;
                } else if (c == 'd' || c == 'M' || c == 'y') {
                    int end = i;
                    while (end < pattern.length() && pattern.charAt(end) == c) {
                        end++;
                    }
                    if (!literal.isEmpty()) {
                        tokens.add(new Token((char) 0, 0, literal.toString()));
                        literal.setLength(0);
                    }
                    tokens.add(new Token(c, end - i, null));
                    i = end;
                } else if (Character.isLetter(c)) {
                    throw new IllegalArgumentException(name + ": only the fields d, M and y are allowed (put text in"
                            + " single quotes): \"" + c + "\" in " + pattern);
                } else if (RESERVED.indexOf(c) >= 0) {
                    throw new IllegalArgumentException(name + ": \"" + c + "\" is reserved (put it in single quotes): "
                            + pattern);
                } else {
                    literal.append(c);
                    i++;
                }
            }
            if (!literal.isEmpty()) {
                tokens.add(new Token((char) 0, 0, literal.toString()));
            }
            return tokens;
        }
    }
}
