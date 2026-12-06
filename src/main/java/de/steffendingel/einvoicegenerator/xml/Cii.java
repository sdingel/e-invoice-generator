package de.steffendingel.einvoicegenerator.xml;

import de.steffendingel.einvoicegenerator.api.InvoiceType;
import de.steffendingel.einvoicegenerator.api.Unit;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

/**
 * The fixed values of the CII XML that the writer (template {@code cii.ftlx}) and the reader share, and the
 * mapping of the codes, which are details of the format and not part of the model.
 */
final class Cii {

    static final String RSM = "urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100";
    static final String RAM = "urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100";
    static final String UDT = "urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100";
    static final String QDT = "urn:un:unece:uncefact:data:standard:QualifiedDataType:100";

    /** The prefixes used in the XPath expressions of the reader and the template. */
    static final Map<String, String> NAMESPACES = Map.of("rsm", RSM, "ram", RAM, "udt", UDT, "qdt", QDT);

    /** Specification identifier (BT-24): the core invoice of EN 16931, the ZUGFeRD profile EN 16931. */
    static final String GUIDELINE_ID = "urn:cen.eu:en16931:2017";

    /** Date format 102 of UNTDID 2379: {@code yyyyMMdd}. */
    static final String DATE_FORMAT = "102";

    /** Tax type code: value added tax. */
    static final String VAT = "VAT";

    /** VAT category code (BT-118, BT-151): standard rate, the only one the tool supports. */
    static final String STANDARD_RATE = "S";

    /** Payment means type code (BT-81): SEPA credit transfer. */
    static final String SEPA_CREDIT_TRANSFER = "58";

    /** Scheme of an electronic address (BT-34-1, BT-49-1): e-mail. */
    static final String EMAIL_SCHEME = "EM";

    /** Scheme of a seller tax registration: VAT identification number (BT-31). */
    static final String VAT_ID_SCHEME = "VA";

    /** Scheme of a seller tax registration: tax number (BT-32). */
    static final String TAX_NUMBER_SCHEME = "FC";

    /** Type code of an additional document (BG-24): supporting document. */
    static final String SUPPORTING_DOCUMENT = "916";

    /** MIME type of every attachment (BT-125-1); the model has no MIME type, attachments are always PDF. */
    static final String PDF = "application/pdf";

    private Cii() {
    }

    /**
     * The invoice type code (BT-3) of UNTDID 1001: 380 commercial invoice, 384 corrected invoice (a cancellation
     * repeats the original with negative amounts, see docs/architecture.md).
     */
    static String typeCode(InvoiceType type) {
        return switch (type) {
            case INVOICE -> "380";
            case CANCELLATION -> "384";
        };
    }

    static Optional<InvoiceType> invoiceType(String typeCode) {
        return Arrays.stream(InvoiceType.values()).filter(type -> typeCode(type).equals(typeCode)).findFirst();
    }

    /** The unit code (BT-130) of UN/ECE Recommendation 20. */
    static String unitCode(Unit unit) {
        return switch (unit) {
            case HOUR -> "HUR";
        };
    }

    static Optional<Unit> unit(String unitCode) {
        return Arrays.stream(Unit.values()).filter(unit -> unitCode(unit).equals(unitCode)).findFirst();
    }
}
