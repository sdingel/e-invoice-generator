package de.steffendingel.einvoicegenerator.model;

import de.steffendingel.einvoicegenerator.InvoiceCalculator;
import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.Seller;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;

/** Example data for tests (obviously fictitious, see CLAUDE.md). */
public final class TestData {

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
                new Address("Beispielweg 2", "54321", "Beispielstadt", "DE"),
                null, "buchhaltung@example.com", hourlyRate, paymentTermDays,
                "Beratungs- und Entwicklungsleistungen", references(), Map.of());
    }

    /** All four references, as configured for the example customer. */
    public static References references() {
        return new References("Vertrag vom 15.01.2026", "4500012345", "ABC-123", "70001234");
    }

    /**
     * The invoice from the proof of concept: 37.5 h × 95.00 € = 3,562.50 € net, invoice number 302, with
     * the references of the example customer.
     */
    public static Invoice invoice() {
        return invoice(customer());
    }

    /** With the configured references of the customer, as if they were confirmed in the dialog. */
    public static Invoice invoice(Customer customer) {
        return invoice(customer, customer.references().containsAsk() ? References.NONE : customer.references());
    }

    public static Invoice invoice(Customer customer, References references) {
        InvoiceRequest request = new InvoiceRequest(customer, BillingPeriod.of(YearMonth.of(2026, 10)),
                new BigDecimal("37.5"), LocalDate.of(2026, 11, 2), references);
        return new InvoiceCalculator(seller()).calculate(request, "302");
    }

    /** The example invoice with other references. */
    public static Invoice invoice(References references) {
        return invoice(customer(), references);
    }

    /** The example invoice with another seller. */
    public static Invoice invoice(Seller seller) {
        Invoice i = invoice();
        return new Invoice(i.type(), i.number(), i.invoiceDate(), i.dueDate(), i.period(), seller, i.customer(),
                i.references(), i.paymentNote(), i.hours(), i.hourlyRate(), i.netAmount(), i.vatRate(), i.vatAmount(),
                i.grossAmount(), i.currency(), i.precedingInvoice(), i.cancellationReason());
    }

    /** Copy of the example customer with other free fields. */
    public static Customer customerWithFields(Map<String, String> fields) {
        Customer c = customer();
        return new Customer(c.id(), c.name(), c.shortName(), c.address(), c.vatId(), c.email(), c.hourlyRate(),
                c.paymentTermDays(), c.itemText(), c.references(), fields);
    }

    /** Copy of the example customer with other configured references. */
    public static Customer customerWithReferences(References references) {
        Customer c = customer();
        return new Customer(c.id(), c.name(), c.shortName(), c.address(), c.vatId(), c.email(), c.hourlyRate(),
                c.paymentTermDays(), c.itemText(), references, c.fields());
    }

    /** The example invoice as it is read back from its e-invoice. */
    public static StoredInvoice storedInvoice() {
        return storedInvoice(invoice().number());
    }

    /** The example invoice as it is read back from its e-invoice, with another number. */
    public static StoredInvoice storedInvoice(String number) {
        Invoice i = invoice();
        return new StoredInvoice("380", number, i.invoiceDate(), i.period(), i.hours(), i.hourlyRate(),
                i.vatRate(), i.currency(), i.netAmount(), i.vatAmount(), i.grossAmount(), i.references(),
                i.customer().name(), i.customer().address(), null);
    }

    /** Date of the example cancellation. */
    public static final LocalDate CANCELLATION_DATE = LocalDate.of(2026, 12, 1);

    /** The full cancellation of the example invoice: number 310, without reason. */
    public static Invoice cancellation() {
        return cancellation(null);
    }

    /** The full cancellation of the example invoice with this reason. */
    public static Invoice cancellation(String reason) {
        return new InvoiceCalculator(seller()).calculateCancellation(storedInvoice(), customer(), CANCELLATION_DATE,
                reason, "310");
    }

    /** The example cancellation as it is read back from its e-invoice. */
    public static StoredInvoice storedCancellation() {
        return storedCancellation(cancellation().number(), cancellation().precedingInvoice().invoiceNumber());
    }

    /**
     * The example cancellation as it is read back from its e-invoice, with another number and cancelling the
     * invoice with number {@code cancelledNumber}.
     */
    public static StoredInvoice storedCancellation(String number, String cancelledNumber) {
        Invoice c = cancellation();
        return new StoredInvoice("384", number, c.invoiceDate(), c.period(), c.hours(), c.hourlyRate(),
                c.vatRate(), c.currency(), c.netAmount(), c.vatAmount(), c.grossAmount(), c.references(),
                c.customer().name(), c.customer().address(),
                new PrecedingInvoice(cancelledNumber, c.precedingInvoice().invoiceDate()));
    }

    public static InvoiceRequest request(String hours) {
        return new InvoiceRequest(customer(), BillingPeriod.of(YearMonth.of(2026, 10)),
                new BigDecimal(hours), LocalDate.of(2026, 11, 2), references());
    }
}
