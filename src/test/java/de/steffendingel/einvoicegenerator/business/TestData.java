package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.References;
import de.steffendingel.einvoicegenerator.api.Seller;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Example data of the business side for tests (obviously fictitious, see CLAUDE.md): configured customer, request
 * from the dialog and the invoices the factory builds from them. Seller, buyer and references are those of the
 * invoice model ({@link de.steffendingel.einvoicegenerator.api.TestData}).
 */
public final class TestData {

    /** Date of the example cancellation. */
    public static final LocalDate CANCELLATION_DATE = de.steffendingel.einvoicegenerator.api.TestData.CANCELLATION_DATE;

    /** The file name of the example timesheet. */
    public static final String TIMESHEET_FILE_NAME = "stundennachweis-2026-10.pdf";

    private static final String TIMESHEET = "/timesheet/" + TIMESHEET_FILE_NAME;

    private TestData() {
    }

    public static Seller seller() {
        return de.steffendingel.einvoicegenerator.api.TestData.seller();
    }

    public static Customer customer() {
        return customer(new BigDecimal("95.00"), 30);
    }

    /** The buyer of the invoice model as a configured customer. */
    public static Customer customer(BigDecimal hourlyRate, int paymentTermDays) {
        Buyer buyer = de.steffendingel.einvoicegenerator.api.TestData.buyer();
        return new Customer("beispiel", buyer.name(), "Beispielkunde", buyer.address(), buyer.customerNumber(),
                buyer.contact(), buyer.email(), hourlyRate, paymentTermDays,
                de.steffendingel.einvoicegenerator.api.TestData.item().name(), references(), null);
    }

    /** Copy of the example customer with other configured references. */
    public static Customer customerWithReferences(ConfiguredReferences references) {
        Customer c = customer();
        return new Customer(c.id(), c.name(), c.shortName(), c.address(), c.customerNumber(), c.contact(), c.email(),
                c.hourlyRate(), c.paymentTermDays(), c.itemName(), references, c.timesheet());
    }

    /** All four references of the invoice model, as configured for the example customer. */
    public static ConfiguredReferences references() {
        References r = invoiceReferences();
        return new ConfiguredReferences(r.contract(), r.orderNumber(), r.buyerReference(), r.supplierNumber());
    }

    /** The references of the example customer on the invoice. */
    public static References invoiceReferences() {
        return de.steffendingel.einvoicegenerator.api.TestData.references();
    }

    /** The checked-in example timesheet, a one-page PDF (see {@code timesheet/README.md} in the test resources). */
    public static byte[] timesheet() {
        try (InputStream in = TestData.class.getResourceAsStream(TIMESHEET)) {
            if (in == null) {
                throw new IllegalStateException("test resource not found: " + TIMESHEET);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The request for the example invoice with these hours, for October 2026, dated 02.11.2026. */
    public static InvoiceRequest request(String hours) {
        return new InvoiceRequest(customer(), BillingPeriod.of(YearMonth.of(2026, 10)), new BigDecimal(hours),
                LocalDate.of(2026, 11, 2), invoiceReferences(), TIMESHEET_FILE_NAME, timesheet());
    }

    /**
     * The invoice from the proof of concept: 37.5 h × 95.00 € = 3,562.50 € net, invoice number 302, with the
     * references of the example customer and the timesheet.
     */
    public static Invoice invoice() {
        return new InvoiceFactory(seller()).create(request("37.5"), "302");
    }

    /** The example invoice with another number. */
    public static Invoice invoice(String number) {
        return InvoiceBuilder.copyOf(invoice()).invoiceNumber(number).build();
    }

    /** The example invoice for the example customer. */
    public static PreparedInvoice prepared() {
        return new PreparedInvoice(customer(), invoice());
    }

    /** The example invoice (number 302) for another customer. */
    public static PreparedInvoice prepared(Customer customer) {
        return prepared(request(customer, BillingPeriod.of(YearMonth.of(2026, 10)), LocalDate.of(2026, 11, 2)),
                "302");
    }

    /** The invoice for this request with this number, for the customer of the request. */
    public static PreparedInvoice prepared(InvoiceRequest request, String number) {
        return new PreparedInvoice(request.customer(), new InvoiceFactory(seller()).create(request, number));
    }

    /** A request for 37.5 hours for this customer, period and date, without references. */
    public static InvoiceRequest request(Customer customer, BillingPeriod period, LocalDate invoiceDate) {
        return new InvoiceRequest(customer, period, new BigDecimal("37.5"), invoiceDate, null, TIMESHEET_FILE_NAME,
                timesheet());
    }

    /** The full cancellation of the example invoice: number 310, without reason. */
    public static Invoice cancellation() {
        return cancellation((String) null);
    }

    /** The full cancellation of the example invoice with this reason. */
    public static Invoice cancellation(String reason) {
        return new InvoiceFactory(seller()).createCancellation(invoice(), customer(), CANCELLATION_DATE,
                reason, "310");
    }

    /**
     * The example invoice with another number, replacing the cancelled invoice with number {@code replacedNumber}
     * (dated like the example invoice).
     */
    public static Invoice replacement(String number, String replacedNumber) {
        Invoice invoice = invoice(number);
        return InvoiceBuilder.copyOf(invoice)
                .precedingInvoice(new PrecedingInvoice(replacedNumber, invoice.invoiceDate()))
                .note("Diese Rechnung ersetzt Rechnung " + replacedNumber + ".").build();
    }

    /** The example cancellation with another number, cancelling the invoice with number {@code cancelledNumber}. */
    public static Invoice cancellation(String number, String cancelledNumber) {
        Invoice c = cancellation();
        return InvoiceBuilder.copyOf(c).invoiceNumber(number)
                .precedingInvoice(new PrecedingInvoice(cancelledNumber, c.precedingInvoice().invoiceDate())).build();
    }

    /** The example cancellation for the example customer. */
    public static PreparedInvoice preparedCancellation() {
        return new PreparedInvoice(customer(), cancellation());
    }
}
