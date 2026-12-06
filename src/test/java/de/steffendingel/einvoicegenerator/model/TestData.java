package de.steffendingel.einvoicegenerator.model;

import de.steffendingel.einvoicegenerator.InvoiceCalculator;
import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.Seller;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Example data of the business side for tests (obviously fictitious, see CLAUDE.md): configured customer, request
 * from the dialog and the invoices the calculator builds from them.
 */
public final class TestData {

    /** Date of the example cancellation. */
    public static final LocalDate CANCELLATION_DATE = LocalDate.of(2026, 12, 1);

    /** The file name of the example timesheet. */
    public static final String TIMESHEET_FILE_NAME = "stundennachweis-2026-10.pdf";

    private static final String TIMESHEET = "/timesheet/" + TIMESHEET_FILE_NAME;

    private TestData() {
    }

    public static Address sellerAddress() {
        return new Address("Musterstraße 1", "12345", "Musterstadt", "DE");
    }

    public static Seller seller() {
        return new Seller("Max Mustermann", sellerAddress(), "DE123456789", null,
                "DE89 3704 0044 0532 0130 00", "COBADEFFXXX", "max@example.com", "+49 000 0000000");
    }

    public static Customer customer() {
        return customer(new BigDecimal("95.00"), 30);
    }

    public static Customer customer(BigDecimal hourlyRate, int paymentTermDays) {
        return new Customer("beispiel", "Beispiel GmbH", "Beispielkunde",
                new Address("Beispielweg 2", "54321", "Beispielstadt", "DE"), "K-4711", "Erika Musterfrau",
                "buchhaltung@example.com", hourlyRate, paymentTermDays, "Beratungs- und Entwicklungsleistungen",
                references());
    }

    /** Copy of the example customer with other configured references. */
    public static Customer customerWithReferences(References references) {
        Customer c = customer();
        return new Customer(c.id(), c.name(), c.shortName(), c.address(), c.customerNumber(), c.contact(), c.email(),
                c.hourlyRate(), c.paymentTermDays(), c.itemName(), references);
    }

    /** All four references, as configured for the example customer. */
    public static References references() {
        return new References("Vertrag vom 15.01.2026", "4500012345", "ABC-123", "70001234");
    }

    /** The references of the example customer on the invoice. */
    public static de.steffendingel.einvoicegenerator.api.References invoiceReferences() {
        References r = references();
        return new de.steffendingel.einvoicegenerator.api.References(r.contract(), r.orderNumber(),
                r.buyerReference(), r.supplierNumber());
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
        return new InvoiceCalculator(seller()).calculate(request("37.5"), "302");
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
        return new PreparedInvoice(request.customer(), new InvoiceCalculator(seller()).calculate(request, number));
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
        return new InvoiceCalculator(seller()).calculateCancellation(invoice(), customer(), CANCELLATION_DATE,
                reason, "310");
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
