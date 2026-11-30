package de.steffendingel.einvoicegenerator.config;

import de.steffendingel.einvoicegenerator.format.InvoiceFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.format.TimesheetLabel;
import de.steffendingel.einvoicegenerator.model.Seller;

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
 * @param invoiceFormat    number and date formats of the invoice ({@code null} for the defaults)
 * @param paymentNote      payment note on the invoice and in the XML ({@code null} for the default)
 * @param timesheetLabel   label of the timesheet on the invoice and in the XML ({@code null} for the
 *                         default)
 * @param vatRate          VAT rate in percent for all invoices, greater than 0 and less than 100, at most
 *                         two decimals ({@code null} for {@link #DEFAULT_VAT_RATE}); trailing zeros are
 *                         removed (19.00 becomes 19)
 * @param counterFile      file with the next invoice number ({@code invoice-counter} next to
 *                         {@code settings.yaml})
 */
public record Settings(Seller seller, Path outputDir, Path logo, Path template, String fileNameTemplate,
                       InvoiceFormat invoiceFormat, PaymentNote paymentNote, TimesheetLabel timesheetLabel,
                       BigDecimal vatRate, Path counterFile) {

    /** Standard German VAT rate in percent, used when {@code vatRate} is not configured. */
    public static final BigDecimal DEFAULT_VAT_RATE = new BigDecimal("19");

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    public Settings {
        Objects.requireNonNull(seller, "seller must not be null");
        Objects.requireNonNull(outputDir, "outputDir must not be null");
        Objects.requireNonNull(counterFile, "counterFile must not be null");
        fileNameTemplate = fileNameTemplate == null || fileNameTemplate.isBlank() ? null : fileNameTemplate;
        invoiceFormat = invoiceFormat == null ? InvoiceFormat.defaults() : invoiceFormat;
        paymentNote = paymentNote == null ? new PaymentNote(null) : paymentNote;
        timesheetLabel = timesheetLabel == null ? new TimesheetLabel(null) : timesheetLabel;
        vatRate = vatRate == null ? DEFAULT_VAT_RATE : checkVatRate(vatRate);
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

    public Optional<Path> logoFile() {
        return Optional.ofNullable(logo);
    }

    public Optional<Path> templateFile() {
        return Optional.ofNullable(template);
    }
}
