package de.steffendingel.einvoicegenerator.xml;

import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceType;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.LineItem;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.References;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.api.Totals;
import de.steffendingel.einvoicegenerator.api.Unit;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

/**
 * Reads CII XML into an {@link Invoice} with XPath. It reads the XML this tool writes ({@code cii.ftlx}), strictly
 * (see docs/architecture.md, reading rules):
 * <ol>
 *   <li>Values that are read are checked: a value must occur exactly once (an optional one at most once), have its
 *       format (dates in format 102, decimals without exponent) and pass the checks of the model's constructors.
 *       Values that the writer derives from the model by a fixed rule (e.g. the line net amount, the seller as
 *       contact) must be the derived ones.</li>
 *   <li>Fixed values of the template on which the meaning of a read value depends are checked: the specification
 *       identifier (format detection), the type and unit codes, VAT category {@code S}, payment means {@code 58},
 *       e-mail addresses with scheme {@code EM}, attachments as supporting documents of type
 *       {@code application/pdf}.</li>
 *   <li>Elements that the tool never writes and that would change the meaning of the read values are errors
 *       (e.g. a second line item, a second VAT category, allowances and charges, a rounding amount).</li>
 *   <li>Everything else is ignored (e.g. the line ID, the ID of an attachment, unknown elements).</li>
 * </ol>
 * The first violation is an {@link InvoiceValidationException}.
 */
final class CiiReader {

    private static final String ROOT = "/rsm:CrossIndustryInvoice";
    private static final String CONTEXT = ROOT + "/rsm:ExchangedDocumentContext";
    private static final String DOCUMENT = ROOT + "/rsm:ExchangedDocument";
    private static final String TRANSACTION = ROOT + "/rsm:SupplyChainTradeTransaction";
    private static final String LINE = TRANSACTION + "/ram:IncludedSupplyChainTradeLineItem";
    private static final String LINE_TAX = LINE + "/ram:SpecifiedLineTradeSettlement/ram:ApplicableTradeTax";
    private static final String AGREEMENT = TRANSACTION + "/ram:ApplicableHeaderTradeAgreement";
    private static final String SELLER = AGREEMENT + "/ram:SellerTradeParty";
    private static final String BUYER = AGREEMENT + "/ram:BuyerTradeParty";
    private static final String ATTACHMENT = AGREEMENT + "/ram:AdditionalReferencedDocument";
    private static final String DELIVERY = TRANSACTION + "/ram:ApplicableHeaderTradeDelivery";
    private static final String SETTLEMENT = TRANSACTION + "/ram:ApplicableHeaderTradeSettlement";
    private static final String PAYMENT_MEANS = SETTLEMENT + "/ram:SpecifiedTradeSettlementPaymentMeans";
    private static final String TAX = SETTLEMENT + "/ram:ApplicableTradeTax";
    private static final String PAYMENT_TERMS = SETTLEMENT + "/ram:SpecifiedTradePaymentTerms";
    private static final String SUMMATION = SETTLEMENT + "/ram:SpecifiedTradeSettlementHeaderMonetarySummation";
    private static final String PRECEDING_INVOICE = SETTLEMENT + "/ram:InvoiceReferencedDocument";

    /** Elements this tool never writes and that would change the meaning of the values read (reading rule 3). */
    private static final List<Forbidden> FORBIDDEN = List.of(
            new Forbidden("SpecifiedTradeAllowanceCharge", "an allowance or charge (BG-20, BG-21, BG-27, BG-28)"),
            new Forbidden("AppliedTradeAllowanceCharge", "a price discount (BT-147)"),
            new Forbidden("SpecifiedLogisticsServiceCharge", "a logistics service charge"),
            new Forbidden("AllowanceTotalAmount", "a sum of allowances (BT-107)"),
            new Forbidden("ChargeTotalAmount", "a sum of charges (BT-108)"),
            new Forbidden("RoundingAmount", "a rounding amount (BT-114)"),
            new Forbidden("BasisQuantity", "a price base quantity (BT-149)"),
            new Forbidden("TotalPrepaidAmount", "a prepaid amount (BT-113)"),
            new Forbidden("SpecifiedAdvancePayment", "an advance payment"),
            new Forbidden("PayeeTradeParty", "a payee other than the seller (BG-10)"),
            new Forbidden("TaxCurrencyCode", "a VAT accounting currency (BT-6)"));

    private static final DateTimeFormatter DATE_102 =
            DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT);

    /** A decimal as the XML schema allows it, without exponent (which {@link BigDecimal} would accept). */
    private static final Pattern DECIMAL = Pattern.compile("[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)");

    /**
     * Reads an invoice.
     *
     * @param xml the CII XML
     * @return the invoice
     * @throws InvoiceValidationException if the XML is not a CII invoice that this tool can have written; the
     *                                    message names the first violation
     */
    Invoice read(byte[] xml) throws InvoiceValidationException {
        Objects.requireNonNull(xml, "xml must not be null");
        Xml x = new Xml(parse(xml));
        checkFormat(x);
        checkStructure(x);

        String typeCode = x.required(DOCUMENT + "/ram:TypeCode", "invoice type code (BT-3)");
        InvoiceType type = Cii.invoiceType(typeCode).orElseThrow(() -> new InvoiceValidationException(
                "the invoice type code (BT-3) is \"" + typeCode + "\" instead of \""
                        + Cii.typeCode(InvoiceType.INVOICE) + "\" (invoice) or \""
                        + Cii.typeCode(InvoiceType.CANCELLATION) + "\" (cancellation)"));
        BillingPeriod period = build("billing period", () -> new BillingPeriod(
                x.date(SETTLEMENT + "/ram:BillingSpecifiedPeriod/ram:StartDateTime/udt:DateTimeString",
                        "start of the billing period (BT-73)"),
                x.date(SETTLEMENT + "/ram:BillingSpecifiedPeriod/ram:EndDateTime/udt:DateTimeString",
                        "end of the billing period (BT-74)")));
        x.requireEqual(x.date(DELIVERY + "/ram:ActualDeliverySupplyChainEvent/ram:OccurrenceDateTime"
                + "/udt:DateTimeString", "delivery date (BT-72)"), period.to(), "delivery date (BT-72)",
                "end of the billing period (BT-74)");
        LineItem item = readItem(x);
        Totals totals = readTotals(x);
        String currency = x.required(SETTLEMENT + "/ram:InvoiceCurrencyCode", "currency (BT-5)");
        x.requireValue(SUMMATION + "/ram:TaxTotalAmount/@currencyID", "currency of the VAT amount (BT-110)",
                currency);

        Seller seller = readSeller(x);
        Buyer buyer = readBuyer(x);
        References references = build("references", () -> new References(
                x.optional(AGREEMENT + "/ram:ContractReferencedDocument/ram:IssuerAssignedID", "contract (BT-12)"),
                x.optional(AGREEMENT + "/ram:BuyerOrderReferencedDocument/ram:IssuerAssignedID",
                        "order number (BT-13)"),
                x.optional(AGREEMENT + "/ram:BuyerReference", "buyer reference (BT-10)"),
                x.optional(SELLER + "/ram:ID", "supplier number (BT-29)")));
        List<Attachment> attachments = readAttachments(x);
        PrecedingInvoice precedingInvoice = readPrecedingInvoice(x);

        String invoiceNumber = x.required(DOCUMENT + "/ram:ID", "invoice number (BT-1)");
        LocalDate invoiceDate = x.date(DOCUMENT + "/ram:IssueDateTime/udt:DateTimeString", "invoice date (BT-2)");
        LocalDate dueDate = x.optionalDate(PAYMENT_TERMS + "/ram:DueDateDateTime/udt:DateTimeString",
                "due date (BT-9)");
        String paymentTerms = x.required(PAYMENT_TERMS + "/ram:Description", "payment terms (BT-20)");
        String paymentReference = x.optional(SETTLEMENT + "/ram:PaymentReference", "payment reference (BT-83)");
        String cancellationReason = x.optional(DOCUMENT + "/ram:IncludedNote/ram:Content", "invoice note (BT-22)");
        // the model rejects these with a NullPointerException, as they are missing values, not invalid ones
        if (type == InvoiceType.INVOICE && dueDate == null) {
            throw new InvoiceValidationException("the due date (BT-9) is missing");
        }
        if (type == InvoiceType.CANCELLATION && precedingInvoice == null) {
            throw new InvoiceValidationException("the preceding invoice (BG-3) is missing");
        }
        return build("invoice", () -> new Invoice(type, invoiceNumber, invoiceDate, dueDate, period, seller, buyer,
                references, item, currency, totals, paymentTerms, paymentReference, precedingInvoice,
                cancellationReason, attachments));
    }

    /** Format detection: only CII according to EN 16931. */
    private static void checkFormat(Xml x) throws InvoiceValidationException {
        Element root = x.document.getDocumentElement();
        if (!Cii.RSM.equals(root.getNamespaceURI()) || !"CrossIndustryInvoice".equals(root.getLocalName())) {
            throw new InvoiceValidationException("not a CII invoice: the root element is "
                    + (root.getNamespaceURI() == null ? "" : "{" + root.getNamespaceURI() + "}")
                    + root.getLocalName() + " instead of {" + Cii.RSM + "}CrossIndustryInvoice");
        }
        x.requireValue(CONTEXT + "/ram:GuidelineSpecifiedDocumentContextParameter/ram:ID",
                "specification identifier (BT-24)", Cii.GUIDELINE_ID);
    }

    /** Reading rule 3, and the structure that the meaning of the read values depends on. */
    private static void checkStructure(Xml x) throws InvoiceValidationException {
        int lines = x.count(LINE);
        if (lines != 1) {
            throw new InvoiceValidationException(lines + " line items (BG-25) instead of one");
        }
        int categories = x.count(TAX);
        if (categories != 1) {
            throw new InvoiceValidationException(categories + " VAT breakdowns (BG-23) instead of one");
        }
        for (Forbidden forbidden : FORBIDDEN) {
            if (x.count("//ram:" + forbidden.element()) > 0) {
                throw new InvoiceValidationException("the invoice contains " + forbidden.description() + " (ram:"
                        + forbidden.element() + "), which this tool never writes");
            }
        }
        for (String tax : List.of(LINE_TAX, TAX)) {
            String where = tax.equals(TAX) ? "VAT breakdown" : "line item";
            x.requireValue(tax + "/ram:TypeCode", "tax type of the " + where, Cii.VAT);
            x.requireValue(tax + "/ram:CategoryCode", "VAT category of the " + where + " (BT-"
                    + (tax.equals(TAX) ? "118" : "151") + ")", Cii.STANDARD_RATE);
        }
    }

    private static LineItem readItem(Xml x) throws InvoiceValidationException {
        String unitCode = x.required(LINE + "/ram:SpecifiedLineTradeDelivery/ram:BilledQuantity/@unitCode",
                "unit (BT-130)");
        Unit unit = Cii.unit(unitCode).orElseThrow(() -> new InvoiceValidationException("the unit (BT-130) is \""
                + unitCode + "\" instead of \"" + Cii.unitCode(Unit.HOUR) + "\""));
        BigDecimal quantity = x.decimal(LINE + "/ram:SpecifiedLineTradeDelivery/ram:BilledQuantity",
                "quantity (BT-129)");
        BigDecimal unitPrice = x.decimal(LINE + "/ram:SpecifiedLineTradeAgreement/ram:NetPriceProductTradePrice"
                + "/ram:ChargeAmount", "unit price (BT-146)");
        BigDecimal vatRate = x.decimal(LINE_TAX + "/ram:RateApplicablePercent", "VAT rate of the line item (BT-152)");
        String name = x.required(LINE + "/ram:SpecifiedTradeProduct/ram:Name", "item name (BT-153)");
        LineItem item = build("line item", () -> new LineItem(name, quantity, unit, unitPrice, vatRate));
        x.requireEqual(x.decimal(TAX + "/ram:RateApplicablePercent", "VAT rate (BT-119)"), item.vatRate(),
                "VAT rate (BT-119)", "VAT rate of the line item (BT-152)");
        return item;
    }

    /** The totals, and the amounts that the writer derives from them. */
    private static Totals readTotals(Xml x) throws InvoiceValidationException {
        Totals totals = build("totals", () -> new Totals(
                x.decimal(SUMMATION + "/ram:TaxBasisTotalAmount", "net amount (BT-109)"),
                x.decimal(SUMMATION + "/ram:TaxTotalAmount", "VAT amount (BT-110)"),
                x.decimal(SUMMATION + "/ram:GrandTotalAmount", "gross amount (BT-112)")));
        String net = "net amount (BT-109)";
        x.requireEqual(x.decimal(LINE + "/ram:SpecifiedLineTradeSettlement"
                + "/ram:SpecifiedTradeSettlementLineMonetarySummation/ram:LineTotalAmount", "line net amount (BT-131)"),
                totals.netAmount(), "line net amount (BT-131)", net);
        x.requireEqual(x.decimal(SUMMATION + "/ram:LineTotalAmount", "sum of the line net amounts (BT-106)"),
                totals.netAmount(), "sum of the line net amounts (BT-106)", net);
        x.requireEqual(x.decimal(TAX + "/ram:BasisAmount", "taxable amount (BT-116)"), totals.netAmount(),
                "taxable amount (BT-116)", net);
        x.requireEqual(x.decimal(TAX + "/ram:CalculatedAmount", "VAT amount of the category (BT-117)"),
                totals.vatAmount(), "VAT amount of the category (BT-117)", "VAT amount (BT-110)");
        x.requireEqual(x.decimal(SUMMATION + "/ram:DuePayableAmount", "amount due (BT-115)"), totals.grossAmount(),
                "amount due (BT-115)", "gross amount (BT-112)");
        return totals;
    }

    private static Seller readSeller(Xml x) throws InvoiceValidationException {
        String name = x.required(SELLER + "/ram:Name", "seller name (BT-27)");
        String email = x.email(SELLER, "electronic address of the seller (BT-34)", true);
        // for a freelancer, the contact (BG-6) is the seller
        x.requireValue(SELLER + "/ram:DefinedTradeContact/ram:PersonName", "seller contact (BT-41)", name);
        x.requireValue(SELLER + "/ram:DefinedTradeContact/ram:EmailURIUniversalCommunication/ram:URIID",
                "e-mail address of the seller contact (BT-43)", email);
        String phone = x.optional(SELLER + "/ram:DefinedTradeContact/ram:TelephoneUniversalCommunication"
                + "/ram:CompleteNumber", "phone of the seller contact (BT-42)");
        Address address = readAddress(x, SELLER, "seller");
        String vatId = x.optional(SELLER + "/ram:SpecifiedTaxRegistration/ram:ID[@schemeID = '" + Cii.VAT_ID_SCHEME
                + "']", "VAT identifier of the seller (BT-31)");
        String taxNumber = x.optional(SELLER + "/ram:SpecifiedTaxRegistration/ram:ID[@schemeID = '"
                + Cii.TAX_NUMBER_SCHEME + "']", "tax number of the seller (BT-32)");
        String iban = null;
        String bic = null;
        int paymentMeans = x.count(PAYMENT_MEANS);
        if (paymentMeans > 1) {
            throw new InvoiceValidationException(paymentMeans + " payment instructions (BG-16) instead of one");
        }
        if (paymentMeans == 1) {
            x.requireValue(PAYMENT_MEANS + "/ram:TypeCode", "payment means (BT-81)", Cii.SEPA_CREDIT_TRANSFER);
            iban = x.required(PAYMENT_MEANS + "/ram:PayeePartyCreditorFinancialAccount/ram:IBANID", "IBAN (BT-84)");
            bic = x.optional(PAYMENT_MEANS + "/ram:PayeeSpecifiedCreditorFinancialInstitution/ram:BICID",
                    "BIC (BT-86)");
        }
        String finalIban = iban;
        String finalBic = bic;
        return build("seller", () -> new Seller(name, address, vatId, taxNumber, finalIban, finalBic, email, phone));
    }

    private static Buyer readBuyer(Xml x) throws InvoiceValidationException {
        String name = x.required(BUYER + "/ram:Name", "buyer name (BT-44)");
        Address address = readAddress(x, BUYER, "buyer");
        String customerNumber = x.required(BUYER + "/ram:ID", "buyer identifier (BT-46)");
        String email = x.email(BUYER, "electronic address of the buyer (BT-49)", false);
        String contact = x.optional(BUYER + "/ram:DefinedTradeContact/ram:PersonName", "buyer contact (BT-56)");
        return build("buyer", () -> new Buyer(name, address, customerNumber, email, contact));
    }

    private static Address readAddress(Xml x, String party, String name) throws InvoiceValidationException {
        String address = party + "/ram:PostalTradeAddress";
        String street = x.required(address + "/ram:LineOne", "street of the " + name);
        String zip = x.required(address + "/ram:PostcodeCode", "postal code of the " + name);
        String city = x.required(address + "/ram:CityName", "city of the " + name);
        String country = x.required(address + "/ram:CountryID", "country of the " + name);
        return build("address of the " + name, () -> new Address(street, zip, city, country));
    }

    private static List<Attachment> readAttachments(Xml x) throws InvoiceValidationException {
        List<Attachment> attachments = new ArrayList<>();
        int count = x.count(ATTACHMENT);
        for (int i = 1; i <= count; i++) {
            String document = ATTACHMENT + "[" + i + "]";
            String name = "attachment " + i;
            x.requireValue(document + "/ram:TypeCode", "type code of " + name + " (BG-24)", Cii.SUPPORTING_DOCUMENT);
            String binary = document + "/ram:AttachmentBinaryObject";
            x.requireValue(binary + "/@mimeCode", "MIME type of " + name + " (BT-125-1)", Cii.PDF);
            String fileName = x.required(binary + "/@filename", "file name of " + name + " (BT-125-2)");
            String description = x.required(document + "/ram:Name", "description of " + name + " (BT-123)");
            byte[] content;
            try {
                content = Base64.getDecoder().decode(x.required(binary, "content of " + name + " (BT-125)"));
            } catch (IllegalArgumentException e) {
                throw new InvoiceValidationException("the content of " + name + " (BT-125) is not valid Base64: "
                        + e.getMessage(), e);
            }
            attachments.add(build(name, () -> new Attachment(fileName, description, content)));
        }
        return attachments;
    }

    private static PrecedingInvoice readPrecedingInvoice(Xml x) throws InvoiceValidationException {
        int count = x.count(PRECEDING_INVOICE);
        if (count == 0) {
            return null;
        }
        if (count > 1) {
            throw new InvoiceValidationException(count + " preceding invoices (BG-3) instead of at most one");
        }
        String number = x.required(PRECEDING_INVOICE + "/ram:IssuerAssignedID", "preceding invoice (BT-25)");
        LocalDate date = x.date(PRECEDING_INVOICE + "/ram:FormattedIssueDateTime/qdt:DateTimeString",
                "date of the preceding invoice (BT-26)");
        return build("preceding invoice", () -> new PrecedingInvoice(number, date));
    }

    /** Calls a constructor of the model; its checks become a validation error that names the part. */
    private static <T> T build(String part, Constructor<T> constructor) throws InvoiceValidationException {
        try {
            return constructor.get();
        } catch (IllegalArgumentException e) {
            throw new InvoiceValidationException(part + ": " + e.getMessage(), e);
        }
    }

    private static Document parse(byte[] xml) throws InvoiceValidationException {
        DocumentBuilder builder;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            // no DTD, so no external entities and no entity expansion
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            // Messages of the parser in English like the rest of the message, not in the default locale.
            // Locale.ROOT, because Locale.ENGLISH falls back to the default locale (the JDK has no "_en" bundle).
            factory.setAttribute("http://apache.org/xml/properties/locale", Locale.ROOT);
            builder = factory.newDocumentBuilder();
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("cannot create the XML parser", e);
        }
        // The default handler also prints every error to stderr ("[Fatal Error] ..."); the exception is enough
        builder.setErrorHandler(new ErrorHandler() {
            @Override
            public void warning(SAXParseException e) {
                // not a reason to reject the XML
            }

            @Override
            public void error(SAXParseException e) throws SAXParseException {
                throw e;
            }

            @Override
            public void fatalError(SAXParseException e) throws SAXParseException {
                throw e;
            }
        });
        try {
            return builder.parse(new ByteArrayInputStream(xml));
        } catch (SAXException e) {
            throw new InvoiceValidationException("not a readable XML document: " + e.getMessage(), e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** An element of reading rule 3. */
    private record Forbidden(String element, String description) {}

    /** A constructor of the model, which may throw a validation error while its arguments are read. */
    @FunctionalInterface
    private interface Constructor<T> {
        T get() throws InvoiceValidationException;
    }

    /** XPath on the parsed XML, with the prefixes of {@link Cii#NAMESPACES}; values are taken exactly as written. */
    private static final class Xml {

        private final Document document;
        private final XPath xpath;

        Xml(Document document) {
            this.document = document;
            this.xpath = XPathFactory.newInstance().newXPath();
            xpath.setNamespaceContext(new NamespaceContext() {
                @Override
                public String getNamespaceURI(String prefix) {
                    return Cii.NAMESPACES.getOrDefault(prefix, XMLConstants.NULL_NS_URI);
                }

                @Override
                public String getPrefix(String namespaceURI) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public Iterator<String> getPrefixes(String namespaceURI) {
                    throw new UnsupportedOperationException();
                }
            });
        }

        int count(String path) {
            return nodes(path).getLength();
        }

        /** The text of the element or attribute at the path, which must occur exactly once. */
        String required(String path, String name) throws InvoiceValidationException {
            String value = optional(path, name);
            if (value == null) {
                throw new InvoiceValidationException("the " + name + " is missing");
            }
            return value;
        }

        /** The text of the element or attribute at the path, which may occur at most once; {@code null} if not. */
        String optional(String path, String name) throws InvoiceValidationException {
            NodeList nodes = nodes(path);
            if (nodes.getLength() > 1) {
                throw new InvoiceValidationException("the " + name + " occurs " + nodes.getLength()
                        + " times instead of once");
            }
            return nodes.getLength() == 0 ? null : nodes.item(0).getTextContent();
        }

        /** A value that must be exactly the expected one (a fixed value of the template). */
        void requireValue(String path, String name, String expected) throws InvoiceValidationException {
            String value = required(path, name);
            if (!value.equals(expected)) {
                throw new InvoiceValidationException("the " + name + " is \"" + value + "\" instead of \""
                        + expected + "\"");
            }
        }

        /** A value that the writer derives from another one by a fixed rule. */
        void requireEqual(Object value, Object expected, String name, String expectedName)
                throws InvoiceValidationException {
            boolean equal = value instanceof BigDecimal decimal && expected instanceof BigDecimal other
                    ? decimal.compareTo(other) == 0 : value.equals(expected);
            if (!equal) {
                throw new InvoiceValidationException("the " + name + " (" + text(value) + ") differs from the "
                        + expectedName + " (" + text(expected) + ")");
            }
        }

        private static String text(Object value) {
            return value instanceof BigDecimal decimal ? decimal.toPlainString() : value.toString();
        }

        /** An electronic address with scheme {@code EM}. */
        String email(String party, String name, boolean required) throws InvoiceValidationException {
            String path = party + "/ram:URIUniversalCommunication/ram:URIID";
            String email = required ? required(path, name) : optional(path, name);
            if (email != null) {
                requireValue(path + "/@schemeID", "scheme of the " + name, Cii.EMAIL_SCHEME);
            }
            return email;
        }

        /** A date in the {@code DateTimeString} element at the path, in format 102. */
        LocalDate date(String path, String name) throws InvoiceValidationException {
            LocalDate date = optionalDate(path, name);
            if (date == null) {
                throw new InvoiceValidationException("the " + name + " is missing");
            }
            return date;
        }

        LocalDate optionalDate(String path, String name) throws InvoiceValidationException {
            String text = optional(path, name);
            if (text == null) {
                return null;
            }
            requireValue(path + "/@format", "format of the " + name, Cii.DATE_FORMAT);
            try {
                return LocalDate.parse(text, DATE_102);
            } catch (DateTimeParseException e) {
                throw new InvoiceValidationException("the " + name + " is not a valid date in format "
                        + Cii.DATE_FORMAT + " (yyyyMMdd): " + text, e);
            }
        }

        BigDecimal decimal(String path, String name) throws InvoiceValidationException {
            String text = required(path, name);
            if (!DECIMAL.matcher(text).matches()) {
                throw new InvoiceValidationException("the " + name + " is not a decimal number: " + text);
            }
            return new BigDecimal(text);
        }

        private NodeList nodes(String path) {
            try {
                return (NodeList) xpath.evaluate(path, document, XPathConstants.NODESET);
            } catch (XPathExpressionException e) {
                throw new IllegalStateException("invalid XPath " + path, e);
            }
        }
    }
}
