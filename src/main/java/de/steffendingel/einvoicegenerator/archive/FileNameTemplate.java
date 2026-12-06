package de.steffendingel.einvoicegenerator.archive;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.PreparedInvoice;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * File name of an invoice, e.g. {@code "{invoiceDate} {sellerName} {customerShortName} Rechnung {number}
 * für {period}.pdf"} → "2026-11-09 Max Mustermann Beispielkunde Rechnung 304 für 2026-10.pdf".
 *
 * <p>Characters that are not allowed in file names on common systems are replaced by "-" in the values
 * of the placeholders; in the fixed text of the template they are an error (no subdirectories).
 *
 * <p>Cancellations have a template of their own ({@link #CANCELLATION_DEFAULT}) with the same rules, so that
 * "Rechnung" and "Stornorechnung" are only defaults of the configuration, not fixed in the code.
 *
 * <p>The file of a dry run has the suffix {@value #DRY_RUN_SUFFIX} before the extension, e.g.
 * "… Rechnung 304 für 2026-10-dry-run.pdf"; such files are not taken for invoices.
 */
final class FileNameTemplate {

    static final String DEFAULT = "{invoiceDate} {sellerName} {customerShortName} Rechnung {number} für {period}.pdf";
    static final String CANCELLATION_DEFAULT =
            "{invoiceDate} {sellerName} {customerShortName} Stornorechnung {number} für {period}.pdf";
    static final String DRY_RUN_SUFFIX = "-dry-run";

    private static final String EXTENSION = ".pdf";

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z]+)}");
    private static final Pattern FORBIDDEN = Pattern.compile("[/\\\\:*?\"<>|\\p{Cntrl}]");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM", Locale.ROOT);

    /** Placeholders and their values; the period is the month in which the billing period starts. */
    private static final Map<String, Function<PreparedInvoice, String>> VALUES = Map.of(
            "invoiceDate", prepared -> DATE.format(prepared.invoice().invoiceDate()),
            "period", prepared -> MONTH.format(prepared.invoice().period().from()),
            "number", prepared -> prepared.invoice().invoiceNumber(),
            "sellerName", prepared -> prepared.invoice().seller().name(),
            "customerShortName", prepared -> prepared.customer().shortName(),
            "customerName", prepared -> prepared.customer().name(),
            "customerId", prepared -> prepared.customer().id());

    private final String template;

    /** A template for invoices, {@code null} for {@link #DEFAULT}; see {@link #FileNameTemplate(String, String, String)}. */
    FileNameTemplate(String template) {
        this(template, DEFAULT, "file name template");
    }

    /**
     * @param template     template or {@code null} for the default; ".pdf" is appended if missing
     * @param defaultValue the default, e.g. {@link #DEFAULT} or {@link #CANCELLATION_DEFAULT}
     * @param what         what the template is, for error messages, e.g. "file name template"
     * @throws IllegalArgumentException for unknown placeholders, without {@code {number}}, for characters
     *                                  that are not allowed in file names in the fixed text or if it ends in
     *                                  the suffix of a dry run
     */
    FileNameTemplate(String template, String defaultValue, String what) {
        String value = template == null || template.isBlank() ? defaultValue : template.trim();
        if (!value.toLowerCase(Locale.ROOT).endsWith(EXTENSION)) {
            value = value + EXTENSION;
        }
        Set<String> unknown = new TreeSet<>();
        Matcher matcher = PLACEHOLDER.matcher(value);
        while (matcher.find()) {
            if (!VALUES.containsKey(matcher.group(1))) {
                unknown.add("{" + matcher.group(1) + "}");
            }
        }
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("unknown placeholder(s) in " + what + ": "
                    + String.join(", ", unknown) + " (known: " + String.join(", ", new TreeSet<>(VALUES.keySet()).stream()
                    .map(name -> "{" + name + "}").toList()) + ")");
        }
        if (!value.contains("{number}")) {
            throw new IllegalArgumentException(what + " must contain {number}: " + value);
        }
        if (FORBIDDEN.matcher(PLACEHOLDER.matcher(value).replaceAll("")).find()) {
            throw new IllegalArgumentException(what + " must not contain / \\ : * ? \" < > | or"
                    + " control characters (no subdirectories): " + value);
        }
        if (isDryRun(value)) {
            // Its invoices would be taken for dry runs and escape the duplicate checks
            throw new IllegalArgumentException(what + " must not end in \"" + DRY_RUN_SUFFIX + EXTENSION
                    + "\", which marks the file of a dry run: " + value);
        }
        this.template = value;
    }

    String fileName(PreparedInvoice invoice) {
        Objects.requireNonNull(invoice, "invoice must not be null");
        return replace(placeholder -> sanitize(VALUES.get(placeholder).apply(invoice)));
    }

    /** The file name of a dry run: {@link #fileName} with {@value #DRY_RUN_SUFFIX} before the extension. */
    String dryRunFileName(PreparedInvoice invoice) {
        String fileName = fileName(invoice);
        int extension = fileName.length() - EXTENSION.length();
        return fileName.substring(0, extension) + DRY_RUN_SUFFIX + fileName.substring(extension);
    }

    /** Whether this is the name of a dry run file (in any case, like the extension). */
    static boolean isDryRun(String fileName) {
        return fileName.toLowerCase(Locale.ROOT).endsWith(DRY_RUN_SUFFIX + EXTENSION);
    }

    /**
     * Matches file names of any invoice for this customer and period (other date and number); may also match
     * dry run files (see {@link #isDryRun}).
     */
    Pattern patternFor(Customer customer, BillingPeriod period) {
        return pattern(Map.of(
                "period", MONTH.format(period.from()),
                "customerShortName", customer.shortName(),
                "customerName", customer.name(),
                "customerId", customer.id()));
    }

    /**
     * Matches file names of any invoice for this period, of any customer (other date and number); without
     * {@code {period}} in the template, of any period. May also match dry run files (see {@link #isDryRun}).
     */
    Pattern patternFor(BillingPeriod period) {
        return pattern(Map.of("period", MONTH.format(period.from())));
    }

    /**
     * Matches file names of any invoice with this number (any date, customer and period); may also match dry
     * run files (see {@link #isDryRun}).
     */
    Pattern patternForNumber(String number) {
        return pattern(Map.of("number", number));
    }

    /** Placeholders in {@code fixed} must have that value; all others may have any value. */
    private Pattern pattern(Map<String, String> fixed) {
        List<String> parts = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(template);
        int last = 0;
        while (matcher.find()) {
            parts.add(Pattern.quote(template.substring(last, matcher.start())));
            String placeholder = matcher.group(1);
            parts.add(fixed.containsKey(placeholder) ? Pattern.quote(sanitize(fixed.get(placeholder))) : ".+?");
            last = matcher.end();
        }
        parts.add(Pattern.quote(template.substring(last)));
        return Pattern.compile(String.join("", parts));
    }

    private String replace(Function<String, String> value) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(result, Matcher.quoteReplacement(value.apply(matcher.group(1))));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static String sanitize(String value) {
        return FORBIDDEN.matcher(value).replaceAll("-").trim();
    }

    @Override
    public String toString() {
        return template;
    }
}
