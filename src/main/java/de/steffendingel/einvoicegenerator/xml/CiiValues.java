package de.steffendingel.einvoicegenerator.xml;

import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.InvoiceType;
import de.steffendingel.einvoicegenerator.api.Unit;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Base64;

/**
 * The values of the model as the CII XML writes them, for the template {@code cii.ftlx}, where it is available as
 * {@code cii}. Public only because FreeMarker calls the methods by reflection; used by nothing else.
 *
 * <p>Formatting is done here and not with FreeMarker's own formats, so that the XML does not depend on a locale
 * or a FreeMarker setting.
 */
public final class CiiValues {

    /** Format 102 ({@link Cii#DATE_FORMAT}). */
    static final DateTimeFormatter DATE_102 = DateTimeFormatter.ofPattern("uuuuMMdd");

    CiiValues() {
    }

    /**
     * @param type the type of the invoice
     * @return the invoice type code (BT-3)
     */
    public String typeCode(InvoiceType type) {
        return Cii.typeCode(type);
    }

    /**
     * @param unit the unit of the quantity
     * @return the unit code (BT-130)
     */
    public String unitCode(Unit unit) {
        return Cii.unitCode(unit);
    }

    /**
     * @param date a date
     * @return the date in format 102, e.g. "20261102"; without a time and therefore without a time zone
     */
    public String date(LocalDate date) {
        return DATE_102.format(date);
    }

    /**
     * @param value a quantity, price, amount or VAT rate, normalized by the model
     * @return the value as it is, without exponent, e.g. "3562.50", "-37.50" or "19"
     */
    public String decimal(BigDecimal value) {
        return value.toPlainString();
    }

    /**
     * @param attachment an attachment
     * @return its content in Base64, in one line
     */
    public String base64(Attachment attachment) {
        return Base64.getEncoder().encodeToString(attachment.content());
    }
}
