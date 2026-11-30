package de.steffendingel.einvoicegenerator.config;

import de.steffendingel.einvoicegenerator.format.InvoiceFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.format.TimesheetLabel;
import de.steffendingel.einvoicegenerator.model.Seller;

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
 * @param counterFile      file with the next invoice number ({@code invoice-counter} next to
 *                         {@code settings.yaml})
 */
public record Settings(Seller seller, Path outputDir, Path logo, Path template, String fileNameTemplate,
                       InvoiceFormat invoiceFormat, PaymentNote paymentNote, TimesheetLabel timesheetLabel,
                       Path counterFile) {

    public Settings {
        Objects.requireNonNull(seller, "seller must not be null");
        Objects.requireNonNull(outputDir, "outputDir must not be null");
        Objects.requireNonNull(counterFile, "counterFile must not be null");
        fileNameTemplate = fileNameTemplate == null || fileNameTemplate.isBlank() ? null : fileNameTemplate;
        invoiceFormat = invoiceFormat == null ? InvoiceFormat.defaults() : invoiceFormat;
        paymentNote = paymentNote == null ? new PaymentNote(null) : paymentNote;
        timesheetLabel = timesheetLabel == null ? new TimesheetLabel(null) : timesheetLabel;
    }

    public Optional<Path> logoFile() {
        return Optional.ofNullable(logo);
    }

    public Optional<Path> templateFile() {
        return Optional.ofNullable(template);
    }
}
