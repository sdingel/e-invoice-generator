package de.steffendingel.einvoicegenerator.app;

import de.steffendingel.einvoicegenerator.business.FileInvoiceArchive;
import de.steffendingel.einvoicegenerator.business.FileInvoiceNumberSource;
import de.steffendingel.einvoicegenerator.business.InvoiceFactory;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.zugferd.ZugferdConfiguration;

import java.nio.file.Path;
import java.util.Objects;

/**
 * The loaded {@code settings.yaml}: the objects that {@link ConfigLoader} has built from its values, each of them
 * checked by its constructor. {@link App} wires them to the layers.
 *
 * @param displayFormat  number and date formats of the invoice, also of the dialog
 * @param invoiceFactory seller, texts, VAT rate and currency of the invoices
 * @param archive        the directory of the invoices ({@code outputDir}) and the file name templates
 * @param invoiceNumbers the invoice counter ({@value ConfigLoader#COUNTER_FILE_NAME} next to
 *                       {@code settings.yaml}); not read yet, so it may not exist
 * @param zugferd        invoice template, logo, formats and bank details of the ZUGFeRD layer
 * @param dryRunPrefix   the prefix of the invoice number in a dry run, not blank
 * @param timesheetDir   the directory of the timesheets ({@code timesheetDir}, absolute), {@code null} if not
 *                       configured; it may not exist
 */
public record Settings(DisplayFormat displayFormat, InvoiceFactory invoiceFactory, FileInvoiceArchive archive,
                       FileInvoiceNumberSource invoiceNumbers, ZugferdConfiguration zugferd, String dryRunPrefix,
                       Path timesheetDir) {

    public Settings {
        Objects.requireNonNull(displayFormat, "displayFormat must not be null");
        Objects.requireNonNull(invoiceFactory, "invoiceFactory must not be null");
        Objects.requireNonNull(archive, "archive must not be null");
        Objects.requireNonNull(invoiceNumbers, "invoiceNumbers must not be null");
        Objects.requireNonNull(zugferd, "zugferd must not be null");
        Objects.requireNonNull(dryRunPrefix, "dryRunPrefix must not be null");
    }
}
