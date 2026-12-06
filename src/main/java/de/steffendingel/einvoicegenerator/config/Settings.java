package de.steffendingel.einvoicegenerator.config;

import de.steffendingel.einvoicegenerator.api.Checks;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.format.CancellationNote;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.format.TimesheetLabel;

import java.math.BigDecimal;
import java.nio.file.Path;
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
 * @param displayFormat    number and date formats of the invoice ({@code null} for the defaults)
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
 *                         {@link java.util.Currency} and with exactly two decimals. It is the seller's national
 *                         currency, the one the VAT is declared in.
 * @param counterFile      file with the next invoice number ({@code invoice-counter} next to
 *                         {@code settings.yaml})
 */
public record Settings(Seller seller, Path outputDir, Path logo, Path template, String fileNameTemplate,
                       String cancellationFileNameTemplate, DisplayFormat displayFormat, PaymentNote paymentNote,
                       CancellationNote cancellationNote, TimesheetLabel timesheetLabel, BigDecimal vatRate,
                       String currency, Path counterFile) {

    /** Standard German VAT rate in percent, used when {@code vatRate} is not configured. */
    public static final BigDecimal DEFAULT_VAT_RATE = new BigDecimal("19");

    /** Currency used when {@code currency} is not configured. */
    public static final String DEFAULT_CURRENCY = "EUR";

    public Settings {
        Objects.requireNonNull(seller, "seller must not be null");
        if (seller.iban() == null) {
            // optional in the model only because a cancellation has no bank details
            throw new IllegalArgumentException("seller.iban is missing");
        }
        Objects.requireNonNull(outputDir, "outputDir must not be null");
        Objects.requireNonNull(counterFile, "counterFile must not be null");
        fileNameTemplate = fileNameTemplate == null || fileNameTemplate.isBlank() ? null : fileNameTemplate;
        cancellationFileNameTemplate = cancellationFileNameTemplate == null || cancellationFileNameTemplate.isBlank()
                ? null : cancellationFileNameTemplate;
        displayFormat = displayFormat == null ? DisplayFormat.defaults() : displayFormat;
        paymentNote = paymentNote == null ? new PaymentNote(null) : paymentNote;
        cancellationNote = cancellationNote == null ? new CancellationNote(null) : cancellationNote;
        timesheetLabel = timesheetLabel == null ? new TimesheetLabel(null) : timesheetLabel;
        vatRate = vatRate == null ? DEFAULT_VAT_RATE : Checks.requireVatRate(vatRate, "vatRate");
        currency = currency == null || currency.isBlank() ? DEFAULT_CURRENCY : currency;
        Checks.requireCurrency(currency, "currency");
    }

    public Optional<Path> logoFile() {
        return Optional.ofNullable(logo);
    }

    public Optional<Path> templateFile() {
        return Optional.ofNullable(template);
    }
}
