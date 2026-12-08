package de.steffendingel.einvoicegenerator.business;

import static de.steffendingel.einvoicegenerator.api.Checks.requirePositiveWithTwoDecimals;
import static de.steffendingel.einvoicegenerator.api.Checks.requireText;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.References;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Objects;

/**
 * Input from the dialog that an invoice is calculated from.
 *
 * @param hours             worked hours, at most two decimals (e.g. 37.5 or 37.25)
 * @param references        the references on this invoice, as answered in the dialog; {@link References#NONE} for
 *                          {@code null}
 * @param timesheetFileName the file name of the timesheet, e.g. "stundennachweis-2026-10.pdf"
 * @param timesheet         the content of the timesheet, a PDF
 * @param replaced          the cancelled invoice that this invoice replaces, with its cancellation; {@code null} for
 *                          a new independent invoice
 */
public record InvoiceRequest(Customer customer, BillingPeriod period, BigDecimal hours, LocalDate invoiceDate,
                             References references, String timesheetFileName, byte[] timesheet,
                             CancelledInvoice replaced) {

    /** A new independent invoice, which replaces no cancelled invoice. */
    public InvoiceRequest(Customer customer, BillingPeriod period, BigDecimal hours, LocalDate invoiceDate,
                          References references, String timesheetFileName, byte[] timesheet) {
        this(customer, period, hours, invoiceDate, references, timesheetFileName, timesheet, null);
    }

    public InvoiceRequest {
        Objects.requireNonNull(customer, "customer must not be null");
        Objects.requireNonNull(period, "period must not be null");
        requirePositiveWithTwoDecimals(hours, "hours");
        Objects.requireNonNull(invoiceDate, "invoiceDate must not be null");
        references = references == null ? References.NONE : references;
        requireText(timesheetFileName, "timesheetFileName");
        Objects.requireNonNull(timesheet, "timesheet must not be null");
        if (timesheet.length == 0) {
            throw new IllegalArgumentException("timesheet must not be empty");
        }
        timesheet = timesheet.clone();
    }

    /** Returns a copy, so the timesheet cannot be changed from outside. */
    @Override
    public byte[] timesheet() {
        return timesheet.clone();
    }

    // Records compare arrays by reference; compare the content instead.

    @Override
    public boolean equals(Object other) {
        return other instanceof InvoiceRequest that
                && customer.equals(that.customer)
                && period.equals(that.period)
                && hours.equals(that.hours)
                && invoiceDate.equals(that.invoiceDate)
                && references.equals(that.references)
                && timesheetFileName.equals(that.timesheetFileName)
                && Arrays.equals(timesheet, that.timesheet)
                && Objects.equals(replaced, that.replaced);
    }

    @Override
    public int hashCode() {
        return Objects.hash(customer, period, hours, invoiceDate, references, timesheetFileName,
                Arrays.hashCode(timesheet), replaced);
    }

    @Override
    public String toString() {
        return "InvoiceRequest[customer=" + customer.id() + ", period=" + period + ", hours=" + hours
                + ", invoiceDate=" + invoiceDate + ", references=" + references + ", timesheetFileName="
                + timesheetFileName + ", timesheet=" + timesheet.length + " bytes, replaced=" + replaced + "]";
    }
}
