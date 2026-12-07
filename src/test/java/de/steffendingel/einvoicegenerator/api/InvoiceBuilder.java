package de.steffendingel.einvoicegenerator.api;

import java.time.LocalDate;
import java.util.List;

/**
 * Copies an invoice with single values changed, for tests. {@link #item(LineItem)} also recalculates the totals,
 * so that a changed line item gives a valid invoice; {@link #totals(Totals)} sets them afterwards, e.g. to test
 * the checks of the canonical constructor.
 */
public final class InvoiceBuilder {
    private InvoiceType type;
    private String invoiceNumber;
    private LocalDate invoiceDate;
    private LocalDate dueDate;
    private BillingPeriod period;
    private Seller seller;
    private Buyer buyer;
    private References references;
    private LineItem item;
    private String currency;
    private Totals totals;
    private String paymentTerms;
    private String paymentReference;
    private PrecedingInvoice precedingInvoice;
    private String cancellationReason;
    private List<Attachment> attachments;

    private InvoiceBuilder(Invoice invoice) {
        type = invoice.type();
        invoiceNumber = invoice.invoiceNumber();
        invoiceDate = invoice.invoiceDate();
        dueDate = invoice.dueDate();
        period = invoice.period();
        seller = invoice.seller();
        buyer = invoice.buyer();
        references = invoice.references();
        item = invoice.item();
        currency = invoice.currency();
        totals = invoice.totals();
        paymentTerms = invoice.paymentTerms();
        paymentReference = invoice.paymentReference();
        precedingInvoice = invoice.precedingInvoice();
        cancellationReason = invoice.cancellationReason();
        attachments = invoice.attachments();
    }

    public static InvoiceBuilder copyOf(Invoice invoice) {
        return new InvoiceBuilder(invoice);
    }

    public InvoiceBuilder type(InvoiceType value) {
        type = value;
        return this;
    }

    public InvoiceBuilder invoiceNumber(String value) {
        invoiceNumber = value;
        return this;
    }

    public InvoiceBuilder invoiceDate(LocalDate value) {
        invoiceDate = value;
        return this;
    }

    public InvoiceBuilder dueDate(LocalDate value) {
        dueDate = value;
        return this;
    }

    public InvoiceBuilder period(BillingPeriod value) {
        period = value;
        return this;
    }

    public InvoiceBuilder seller(Seller value) {
        seller = value;
        return this;
    }

    public InvoiceBuilder buyer(Buyer value) {
        buyer = value;
        return this;
    }

    public InvoiceBuilder references(References value) {
        references = value;
        return this;
    }

    /** The line item and the totals calculated from it. */
    public InvoiceBuilder item(LineItem value) {
        item = value;
        totals = Totals.calculate(value);
        return this;
    }

    public InvoiceBuilder currency(String value) {
        currency = value;
        return this;
    }

    public InvoiceBuilder totals(Totals value) {
        totals = value;
        return this;
    }

    public InvoiceBuilder paymentTerms(String value) {
        paymentTerms = value;
        return this;
    }

    public InvoiceBuilder paymentReference(String value) {
        paymentReference = value;
        return this;
    }

    public InvoiceBuilder precedingInvoice(PrecedingInvoice value) {
        precedingInvoice = value;
        return this;
    }

    public InvoiceBuilder cancellationReason(String value) {
        cancellationReason = value;
        return this;
    }

    public InvoiceBuilder attachments(List<Attachment> value) {
        attachments = value;
        return this;
    }

    public Invoice build() {
        return new Invoice(type, invoiceNumber, invoiceDate, dueDate, period, seller, buyer, references, item,
                currency, totals, paymentTerms, paymentReference, precedingInvoice, cancellationReason, attachments);
    }
}
