package de.steffendingel.einvoicegenerator.einvoice;

import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.References;
import de.steffendingel.einvoicegenerator.model.Timesheet;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

import org.mustangproject.BankDetails;
import org.mustangproject.Contact;
import org.mustangproject.FileAttachment;
import org.mustangproject.Item;
import org.mustangproject.Product;
import org.mustangproject.ReferencedDocument;
import org.mustangproject.TradeParty;
import org.mustangproject.ZUGFeRD.TransactionCalculator;
import org.mustangproject.ZUGFeRD.ZUGFeRD2PullProvider;

/**
 * Step ⑦ with Mustang: maps the invoice to a Mustang invoice and creates the CII XML (ZUGFeRD,
 * profile EN 16931).
 *
 * <p>Mustang calculates the totals in the XML itself. They are compared with the amounts of our
 * {@link Invoice} (which appear in the PDF), so PDF and XML cannot contradict each other. The currency
 * (BT-5) is also taken from the {@link Invoice}; there is no separate VAT accounting currency (BT-6), as
 * the invoice currency is the one the VAT is declared in.
 *
 * <p>A cancellation gets type code 384 with negative quantity and amounts, refers to the cancelled invoice
 * (BT-25, BT-26) and has its reason as invoice note (BT-22). It has no due date (BT-9) and no bank details
 * (BG-16), which would ask for a transfer to the seller's account, and no attachments (BG-24).
 */
public final class ZugferdXmlGenerator implements EInvoiceXmlGenerator {

    /** UN/ECE Recommendation 20 unit code for "hour". */
    private static final String UNIT_HOUR = "HUR";

    @Override
    public byte[] generateXml(Invoice invoice, List<Timesheet> timesheets) throws IOException {
        Objects.requireNonNull(invoice, "invoice must not be null");
        org.mustangproject.Invoice transaction = toMustang(invoice, timesheets == null ? List.of() : timesheets);
        checkTotals(invoice, transaction);

        ZUGFeRD2PullProvider provider = new ZUGFeRD2PullProvider();
        provider.setProfile(Zugferd.PROFILE);
        try {
            provider.generateXML(transaction);
        } catch (RuntimeException e) {
            throw new IOException("cannot create the e-invoice XML: " + e.getMessage(), e);
        }
        return provider.getXML();
    }

    private static org.mustangproject.Invoice toMustang(Invoice invoice, List<Timesheet> timesheets) {
        if (invoice.isCancellation() && !timesheets.isEmpty()) {
            throw new IllegalArgumentException("a cancellation has no timesheets");
        }
        Product product = new Product(invoice.customer().itemText(), "", UNIT_HOUR, invoice.vatRate());
        org.mustangproject.Invoice transaction = new org.mustangproject.Invoice()
                .setDocumentCode(invoice.type().typeCode()) // BT-3
                .setNumber(invoice.number())
                .setIssueDate(Zugferd.date(invoice.invoiceDate()))
                // The billing period is what the PDF shows. The delivery date (BT-72, last day of the
                // period) is not required, but without it Mustang writes an empty delivery element,
                // which the validator reports as a warning (PEPPOL-EN16931-R008).
                .setDetailedDeliveryPeriod(Zugferd.date(invoice.period().from()), Zugferd.date(invoice.period().to()))
                .setDeliveryDate(Zugferd.date(invoice.period().to()))
                // BT-20; without it, Mustang would write its own English text ("Please remit until ...")
                .setPaymentTermDescription(invoice.paymentNote())
                .setCurrency(invoice.currency())
                .setSender(seller(invoice.seller(), invoice.references(), !invoice.isCancellation()))
                .setRecipient(buyer(invoice.customer()))
                .addItem(new Item(product, invoice.hourlyRate(), invoice.hours()));
        if (invoice.isCancellation()) {
            // BT-25 and BT-26; replaces setInvoiceReferencedDocumentID/-IssueDate, deprecated for removal
            transaction.addInvoiceReferencedDocument(new ReferencedDocument(invoice.precedingInvoice().invoiceNumber(),
                    Zugferd.date(invoice.precedingInvoice().invoiceDate())));
            if (invoice.cancellationReason() != null) {
                transaction.addNote(invoice.cancellationReason()); // BT-22
            }
        } else {
            transaction.setDueDate(Zugferd.date(invoice.dueDate())); // BT-9
        }
        References references = invoice.references();
        if (references.contract() != null) {
            transaction.setContractReferencedDocument(new ReferencedDocument(references.contract())); // BT-12
        }
        if (references.orderNumber() != null) {
            transaction.setBuyerOrderReferencedDocument(new ReferencedDocument(references.orderNumber())); // BT-13
        }
        if (references.buyerReference() != null) {
            transaction.setReferenceNumber(references.buyerReference()); // BT-10
        }
        for (Timesheet timesheet : timesheets) {
            transaction.embedFileInXML(new FileAttachment(timesheet.fileName(), "application/pdf", "Data",
                    timesheet.pdf()).setDescription(timesheet.label()));
        }
        return transaction;
    }

    /** @param withBankDetails whether the seller's account is given for the payment (BG-16) */
    private static TradeParty seller(Seller seller, References references, boolean withBankDetails) {
        TradeParty party = party(seller.name(), seller.address())
                .setEmail(seller.email())
                // BG-6: for a freelancer, the contact is the seller (BT-41 name, BT-42 phone, BT-43 email)
                .setContact(new Contact(seller.name(), seller.phone(), seller.email()));
        if (references.supplierNumber() != null) {
            party.setID(references.supplierNumber()); // BT-29: the seller's identifier at the buyer
        }
        if (seller.vatId() != null) {
            party.addVATID(seller.vatId());
        }
        if (seller.taxNumber() != null) {
            party.addTaxID(seller.taxNumber());
        }
        if (withBankDetails) {
            party.addBankDetails(seller.bic() == null
                    ? new BankDetails(seller.iban())
                    : new BankDetails(seller.iban(), seller.bic()));
        }
        return party;
    }

    private static TradeParty buyer(Customer customer) {
        TradeParty party = party(customer.name(), customer.address());
        if (customer.vatId() != null) {
            party.addVATID(customer.vatId());
        }
        if (customer.email() != null) {
            party.setEmail(customer.email());
        }
        return party;
    }

    private static TradeParty party(String name, Address address) {
        return new TradeParty(name, address.street(), address.zip(), address.city(), address.country());
    }

    private static void checkTotals(Invoice invoice, org.mustangproject.Invoice transaction) throws IOException {
        TransactionCalculator calculator = new TransactionCalculator(transaction);
        if (calculator.getTaxBasis().compareTo(invoice.netAmount()) != 0
                || calculator.getGrandTotal().compareTo(invoice.grossAmount()) != 0) {
            throw new IOException("amounts in the XML would differ from the invoice: net "
                    + calculator.getTaxBasis() + " vs. " + invoice.netAmount() + ", gross "
                    + calculator.getGrandTotal() + " vs. " + invoice.grossAmount());
        }
    }
}
