package de.steffendingel.einvoicegenerator.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/** Example data of the invoice model for tests (obviously fictitious, see CLAUDE.md). */
public final class TestData {

    /** Date of the example cancellation. */
    public static final LocalDate CANCELLATION_DATE = LocalDate.of(2026, 12, 1);

    private TestData() {
    }

    public static Address sellerAddress() {
        return new Address("Musterstraße 1", "12345", "Musterstadt", "DE");
    }

    public static Seller seller() {
        return new Seller("Max Mustermann", sellerAddress(), "DE123456789", null,
                "DE89 3704 0044 0532 0130 00", "COBADEFFXXX", "max@example.com", "+49 000 0000000");
    }

    public static Buyer buyer() {
        return new Buyer("Beispiel GmbH", new Address("Beispielweg 2", "54321", "Beispielstadt", "DE"), "K-4711",
                "buchhaltung@example.com", "Erika Musterfrau");
    }

    /** All four references. */
    public static References references() {
        return new References("Vertrag vom 15.01.2026", "4500012345", "ABC-123", "70001234");
    }

    /** The line item of the proof of concept: 37.5 h × 95.00 € at 19 %. */
    public static LineItem item() {
        return item("37.5", "95.00");
    }

    public static LineItem item(String quantity, String unitPrice) {
        return new LineItem("Beratungs- und Entwicklungsleistungen", new BigDecimal(quantity), Unit.HOUR,
                new BigDecimal(unitPrice), new BigDecimal("19"));
    }

    public static Attachment attachment() {
        return attachment("timesheet-2026-10.pdf");
    }

    public static Attachment attachment(String fileName) {
        return new Attachment(fileName, "Tätigkeitsnachweis 10/2026", new byte[] {'%', 'P', 'D', 'F'});
    }

    /**
     * The invoice from the proof of concept: 37.5 h × 95.00 € = 3,562.50 € net, 676.88 € VAT, invoice number 302,
     * with all references, a payment reference and a timesheet.
     */
    public static Invoice invoice() {
        return invoice(item(), List.of(attachment()));
    }

    /** The example invoice with another line item and other attachments; the totals are calculated. */
    public static Invoice invoice(LineItem item, List<Attachment> attachments) {
        return new Invoice(InvoiceType.INVOICE, "302", LocalDate.of(2026, 11, 2), LocalDate.of(2026, 12, 2),
                BillingPeriod.of(YearMonth.of(2026, 10)), seller(), buyer(), references(), item, "EUR",
                Totals.calculate(item), "Ich bitte um Überweisung des Rechnungsbetrags bis zum 02.12.2026"
                        + " auf das angegebene Konto.", "Rechnung 302 vom 02.11.2026", null, null,
                attachments);
    }

    /** The full cancellation of the example invoice: number 310, without reason. */
    public static Invoice cancellation() {
        return cancellation(null);
    }

    /** The full cancellation of the example invoice: number 310, with a reason or {@code null}. */
    public static Invoice cancellation(String reason) {
        Invoice original = invoice();
        LineItem item = negated(original.item());
        return new Invoice(InvoiceType.CANCELLATION, "310", CANCELLATION_DATE, null, original.period(),
                seller().withoutBankDetails(), buyer(), original.references(), item, original.currency(),
                Totals.calculate(item), "Wird mit der korrigierten Rechnung verrechnet.", null,
                new PrecedingInvoice(original.invoiceNumber(), original.invoiceDate()), reason, List.of());
    }

    /** The line item with the negated quantity, as in a cancellation. */
    public static LineItem negated(LineItem item) {
        return new LineItem(item.name(), item.quantity().negate(), item.unit(), item.unitPrice(), item.vatRate());
    }
}
