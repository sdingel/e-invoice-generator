package de.steffendingel.einvoicegenerator.app;

import de.steffendingel.einvoicegenerator.business.HoursPattern;
import de.steffendingel.einvoicegenerator.business.TimesheetSelection;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The question for the hours in the invoice dialog, after the timesheet.
 *
 * <p>If the customer has a {@code timesheet.hoursPattern}, the hours found in the text of the chosen timesheet are
 * the default (#127): a line shows the value and the text it was found in, and Enter takes it; it is never used
 * silently. There is no default, only a note, if nothing is found, if different values are found, if the value could
 * not be typed in the dialog (too many decimals, not positive, minutes of 60 or more; it is never rounded) or if the
 * text of the timesheet cannot be read. Without {@code hoursPattern} the hours are asked without a default and
 * without a note.
 *
 * <p>Warnings that have to be confirmed, together, otherwise the hours are asked again: hours that differ from the
 * hours found, and more than {@link #MAX_PLAUSIBLE_HOURS} hours (also for the default).
 */
final class HoursQuestion {

    /** At most two decimals for the hours (quarter hours are enough), fewer if the hours format shows fewer. */
    private static final int MAX_HOURS_DECIMALS = 2;
    /** More hours than this in one billing period are probably a typo (e.g. 375 instead of 37,5). */
    static final BigDecimal MAX_PLAUSIBLE_HOURS = new BigDecimal("200");

    private final Console console;
    private final DialogSupport support;
    private final DisplayFormat format;
    /** Digits with the configured decimal separator; no sign, exponent or grouping separator. */
    private final Pattern hoursInput;
    private final int hoursDecimals;

    HoursQuestion(Console console, DialogSupport support, DisplayFormat format) {
        this.console = Objects.requireNonNull(console, "console must not be null");
        this.support = Objects.requireNonNull(support, "support must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.hoursDecimals = Math.min(MAX_HOURS_DECIMALS, format.hoursDecimals());
        this.hoursInput = Pattern.compile("[0-9]+" + (hoursDecimals == 0 ? ""
                : "(" + Pattern.quote(String.valueOf(format.decimalSeparator())) + "[0-9]{1," + hoursDecimals + "})?"));
    }

    /**
     * Asks for the hours until they are entered and their warnings are confirmed.
     *
     * @param selection the timesheet selection of the customer, with its {@code hoursPattern}
     * @param timesheet the chosen timesheet, with its text
     */
    BigDecimal ask(TimesheetSelection selection, TimesheetQuestion.TimesheetFile timesheet) {
        Optional<BigDecimal> found = hoursInTimesheet(selection, timesheet.text());
        while (true) {
            BigDecimal hours = askPositiveHours(found);
            List<String> warnings = new ArrayList<>();
            if (found.isPresent() && hours.compareTo(found.get()) != 0) {
                warnings.add(format.hours(hours) + " hours differ from the " + format.hours(found.get())
                        + " hours in the timesheet.");
            }
            if (hours.compareTo(MAX_PLAUSIBLE_HOURS) > 0) {
                warnings.add(format.hours(hours) + " hours are more than " + format.hours(MAX_PLAUSIBLE_HOURS)
                        + " hours in one billing period.");
            }
            if (support.confirmWarnings(warnings)) {
                return hours;
            }
        }
    }

    /**
     * The hours found in the timesheet, to be the default; prints the value found or a note why there is no default.
     * Empty without {@code hoursPattern}, then nothing is printed. If the text cannot be read and {@code mustContain}
     * is configured, the timesheet question has already warned about it, so nothing is printed either.
     */
    private Optional<BigDecimal> hoursInTimesheet(TimesheetSelection selection, TimesheetQuestion.TimesheetText text) {
        if (!selection.hasHoursPattern()) {
            return Optional.empty();
        }
        if (!text.readable()) {
            if (selection.mustContain().isEmpty()) {
                console.println(text.error() != null
                        ? "ℹ The hours cannot be read from the timesheet: " + text.error() + "."
                        : "ℹ The timesheet contains no text that can be read (e.g. a scan), so the hours cannot be"
                        + " read from it.");
            }
            return Optional.empty();
        }
        List<HoursPattern.Match> matches = HoursPattern.distinct(selection.findHours(text.text()));
        if (matches.isEmpty()) {
            console.println("ℹ No hours found in the timesheet (\"" + selection.hoursPattern() + "\").");
            return Optional.empty();
        }
        if (matches.size() > 1) {
            console.println("ℹ Different hours in the timesheet: " + matches.stream()
                    .map(match -> "\"" + match.text() + "\"").collect(Collectors.joining(", ")) + ".");
            return Optional.empty();
        }
        HoursPattern.Match match = matches.get(0);
        Optional<String> unusable = unusable(match);
        if (unusable.isPresent()) {
            console.println("ℹ Hours in the timesheet: " + match.value() + " (\"" + match.text() + "\"), not used: "
                    + unusable.get() + ".");
            return Optional.empty();
        }
        BigDecimal hours = match.hours().orElseThrow();
        console.println("ℹ Hours in the timesheet: " + input(hours) + " (\"" + match.text() + "\")");
        return Optional.of(hours);
    }

    /** Why the value cannot be the default, as it could not be typed in the dialog; empty if it can. */
    private Optional<String> unusable(HoursPattern.Match match) {
        if (!match.hasValidMinutes()) {
            return Optional.of("the minutes must be less than 60");
        }
        Optional<BigDecimal> hours = match.hours();
        if (hours.isEmpty() || hours.get().stripTrailingZeros().scale() > hoursDecimals) {
            return Optional.of(hoursDecimals == 0 ? "not a whole number"
                    : "more than " + (hoursDecimals == 1 ? "one decimal" : "two decimals"));
        }
        if (hours.get().signum() <= 0) {
            return Optional.of("the hours must be positive");
        }
        return Optional.empty();
    }

    /** The hours as they are typed: decimal separator of the hours format, no grouping, no trailing zeros. */
    private String input(BigDecimal hours) {
        return hours.stripTrailingZeros().toPlainString().replace('.', format.decimalSeparator());
    }

    /** Asks until positive hours are entered; Enter takes the default, if there is one. */
    private BigDecimal askPositiveHours(Optional<BigDecimal> defaultValue) {
        String prompt = defaultValue.map(hours -> "Hours [" + input(hours) + "]: ").orElse("Hours: ");
        while (true) {
            String answer = console.readLine(prompt).trim();
            if (answer.isEmpty() && defaultValue.isPresent()) {
                return defaultValue.get();
            }
            if (hoursInput.matcher(answer).matches()) {
                BigDecimal hours = new BigDecimal(answer.replace(format.decimalSeparator(), '.'));
                if (hours.signum() > 0) {
                    return hours;
                }
            }
            console.println(hoursDecimals == 0
                    ? "  Please enter a positive whole number, e.g. 37."
                    : "  Please enter a positive number with at most " + (hoursDecimals == 1 ? "one decimal" : "two decimals")
                    + ", e.g. 37" + format.decimalSeparator() + "5 (no grouping separators).");
        }
    }
}
