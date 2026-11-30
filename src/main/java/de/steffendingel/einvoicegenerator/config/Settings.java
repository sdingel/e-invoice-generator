package de.steffendingel.einvoicegenerator.config;

import de.steffendingel.einvoicegenerator.format.CancellationNote;
import de.steffendingel.einvoicegenerator.format.InvoiceFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.format.TimesheetLabel;
import de.steffendingel.einvoicegenerator.model.Seller;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Currency;
import java.util.Objects;
import java.util.Optional;

/**
 * Contents of {@code settings.yaml}. Paths are absolute ("~" and relative paths are resolved by
 * {@link ConfigLoader}).
 *
 * @param outputDir        directory for the generated invoices
 * @param logo             logo for the template, {@code null} if none is configured
 * @param template         own invoice template, {@code null} to use the built-in one
 * @param fileNameTemplate template for the file names of invoices, {@code null} for the default
 * @param cancellationFileNameTemplate template for the file names of cancellations, {@code null} for the
 *                         default
 * @param invoiceFormat    number and date formats of the invoice ({@code null} for the defaults)
 * @param paymentNote      payment note on the invoice and in the XML ({@code null} for the default)
 * @param cancellationNote payment note of a cancellation, on the cancellation and in the XML ({@code null}
 *                         for the default)
 * @param timesheetLabel   label of the timesheet on the invoice and in the XML ({@code null} for the
 *                         default)
 * @param vatRate          VAT rate in percent for all invoices, greater than 0 and less than 100, at most
 *                         two decimals ({@code null} for {@link #DEFAULT_VAT_RATE}); trailing zeros are
 *                         removed (19.00 becomes 19)
 * @param currency         ISO 4217 code of the currency of all invoices, e.g. "DKK" ({@code null} or empty
 *                         for {@link #DEFAULT_CURRENCY}): three uppercase letters, known to
 *                         {@link Currency} and with exactly two decimals. It is the seller's national
 *                         currency, the one the VAT is declared in.
 * @param counterFile      file with the next invoice number ({@code invoice-counter} next to
 *                         {@code settings.yaml})
 */
public record Settings(Seller seller, Path outputDir, Path logo, Path template, String fileNameTemplate,
                       String cancellationFileNameTemplate, InvoiceFormat invoiceFormat, PaymentNote paymentNote,
                       CancellationNote cancellationNote, TimesheetLabel timesheetLabel, BigDecimal vatRate,
                       String currency, Path counterFile) {

    /** Standard German VAT rate in percent, used when {@code vatRate} is not configured. */
    public static final BigDecimal DEFAULT_VAT_RATE = new BigDecimal("19");

    /** Currency used when {@code currency} is not configured. */
    public static final String DEFAULT_CURRENCY = "EUR";

    /**
     * Amounts are always rounded to two decimals (in {@code InvoiceCalculator} and in Mustang), and the
     * {@code money} pattern has exactly two decimals.
     */
    private static final int CURRENCY_DECIMALS = 2;

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    public Settings {
        Objects.requireNonNull(seller, "seller must not be null");
        Objects.requireNonNull(outputDir, "outputDir must not be null");
        Objects.requireNonNull(counterFile, "counterFile must not be null");
        fileNameTemplate = fileNameTemplate == null || fileNameTemplate.isBlank() ? null : fileNameTemplate;
        cancellationFileNameTemplate = cancellationFileNameTemplate == null || cancellationFileNameTemplate.isBlank()
                ? null : cancellationFileNameTemplate;
        invoiceFormat = invoiceFormat == null ? InvoiceFormat.defaults() : invoiceFormat;
        paymentNote = paymentNote == null ? new PaymentNote(null) : paymentNote;
        cancellationNote = cancellationNote == null ? new CancellationNote(null) : cancellationNote;
        timesheetLabel = timesheetLabel == null ? new TimesheetLabel(null) : timesheetLabel;
        vatRate = vatRate == null ? DEFAULT_VAT_RATE : checkVatRate(vatRate);
        currency = currency == null || currency.isBlank() ? DEFAULT_CURRENCY : checkCurrency(currency);
    }

    /**
     * Only the standard rate (category S) is supported: 0 % would need another category and an exemption
     * reason. At most two decimals, so that the rate in the XML is exactly the one shown in the PDF.
     */
    private static BigDecimal checkVatRate(BigDecimal vatRate) {
        if (vatRate.signum() <= 0 || vatRate.compareTo(HUNDRED) >= 0) {
            throw new IllegalArgumentException("vatRate must be greater than 0 and less than 100 (in percent, e.g. 19): "
                    + vatRate.toPlainString());
        }
        BigDecimal normalized = vatRate.stripTrailingZeros();
        if (normalized.scale() > 2) {
            throw new IllegalArgumentException("vatRate must have at most two decimals: " + vatRate.toPlainString());
        }
        return normalized.scale() < 0 ? normalized.setScale(0) : normalized; // 2E+1 → 20
    }

    /**
     * Only currencies with two decimals: no minor units (e.g. JPY) would hide cents that are in the XML,
     * three decimals (e.g. KWD) cannot be represented in EN 16931, and codes that are not real currencies
     * (e.g. XAU, XXX) have no decimals defined (-1). Historical codes (e.g. DEM) cannot be told apart and
     * are left to the e-invoice validation (BR-CL-04).
     */
    private static String checkCurrency(String currency) {
        // checked first: Currency.getInstance("dkk") would report an invalid country code
        if (!currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("currency must be an ISO 4217 code of three uppercase letters like \"EUR\": "
                    + currency);
        }
        Currency known;
        try {
            known = Currency.getInstance(currency);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("currency is not a known ISO 4217 code: " + currency, e);
        }
        if (known.getDefaultFractionDigits() != CURRENCY_DECIMALS) {
            throw new IllegalArgumentException("currency must have exactly two decimals (minor units), "
                    + describeDecimals(known.getDefaultFractionDigits()) + ": " + currency);
        }
        return currency;
    }

    private static String describeDecimals(int decimals) {
        return switch (decimals) {
            case -1 -> "but none are defined for it (not a real currency)";
            case 0 -> "but it has none";
            default -> "but it has " + decimals;
        };
    }

    public Optional<Path> logoFile() {
        return Optional.ofNullable(logo);
    }

    public Optional<Path> templateFile() {
        return Optional.ofNullable(template);
    }
}
