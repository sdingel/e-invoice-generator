package de.steffendingel.einvoicegenerator.einvoice;

import de.steffendingel.einvoicegenerator.AppInfo;

import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.xmpbox.XMPMetadata;
import org.apache.xmpbox.schema.DublinCoreSchema;
import org.mustangproject.ZUGFeRD.PDFAConformanceLevel;
import org.mustangproject.ZUGFeRD.ZUGFeRDExporterFromA3;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Calendar;
import java.util.Objects;

/**
 * Step ⑧ with Mustang: embeds the XML as {@code factur-x.xml} into the PDF/A-3 document and writes the
 * ZUGFeRD and PDF/A metadata. Producer and creator name the tool with its version, the creator (shown by
 * PDF viewers in the document properties) and the creator tool (XMP) also the project URL. Title, author
 * and subject come from the document information that the template wrote and are repeated in the XMP
 * metadata.
 */
public final class ZugferdXmlEmbedder implements EInvoiceXmlEmbedder {

    @Override
    public byte[] embed(byte[] pdf, byte[] xml) throws IOException {
        Objects.requireNonNull(pdf, "pdf must not be null");
        Objects.requireNonNull(xml, "xml must not be null");
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        try (ZUGFeRDExporterFromA3 exporter = new DocumentInformationExporter()) {
            exporter.setProducer(AppInfo.nameAndVersion())
                    .setCreator(AppInfo.nameAndVersion())
                    .setCreatorTool(AppInfo.nameAndVersion() + " (" + AppInfo.URL + ")")
                    .setProfile(Zugferd.PROFILE)
                    // Mustang would declare PDF/A-3u by default; the documents are created as PDF/A-3b
                    .setConformanceLevel(PDFAConformanceLevel.BASIC)
                    .load(pdf);
            exporter.setXML(xml);
            exporter.export(result);
        } catch (RuntimeException e) {
            throw new IOException("cannot embed the XML into the PDF: " + e.getMessage(), e);
        }
        return result.toByteArray();
    }

    /**
     * Adjusts the metadata that Mustang writes:
     * <ul>
     *   <li>Dublin Core (XMP): Mustang writes the creator as {@code dc:creator} and no title. Instead, title,
     *       author and subject of the document information (written by the template, Mustang leaves them
     *       unchanged) become {@code dc:title}, {@code dc:creator} and {@code dc:description}, so the
     *       document information and the XMP metadata agree. A value the template does not set (or sets
     *       empty) is left out of both.</li>
     *   <li>Creator (document information): names the creating application, like the XMP creator tool, so
     *       it gets the same value, including the project URL.</li>
     *   <li>Producer: Mustang appends "(via mustangproject.org &lt;version&gt;)", but in 2.26.0 the version is
     *       an unreplaced placeholder "${project.version}". The Mustang version from our POM is filled in;
     *       once Mustang writes it itself, there is nothing left to replace.</li>
     * </ul>
     */
    private static final class DocumentInformationExporter extends ZUGFeRDExporterFromA3 {

        @Override
        protected void writeDublinCoreSchema(XMPMetadata xmp) {
            DublinCoreSchema dc = getDublinCoreSchema(xmp);
            dc.setFormat("application/pdf");
            dc.addDate(Calendar.getInstance());
            PDDocumentInformation info = doc.getDocumentInformation();
            if (isSet(info.getTitle())) {
                dc.setTitle(info.getTitle());
            }
            if (isSet(info.getAuthor())) {
                dc.addCreator(info.getAuthor());
            }
            if (isSet(info.getSubject())) {
                dc.setDescription(info.getSubject());
            }
        }

        @Override
        protected void writeDocumentInformation() {
            super.writeDocumentInformation();
            PDDocumentInformation info = doc.getDocumentInformation();
            info.setCreator(creatorTool);
            info.setProducer(info.getProducer().replace("${project.version}", AppInfo.MUSTANG_VERSION));
            // an empty entry has no XMP counterpart (see writeDublinCoreSchema), so it is removed
            if (!isSet(info.getTitle())) {
                info.setTitle(null);
            }
            if (!isSet(info.getAuthor())) {
                info.setAuthor(null);
            }
            if (!isSet(info.getSubject())) {
                info.setSubject(null);
            }
        }

        private static boolean isSet(String value) {
            return value != null && !value.isBlank();
        }
    }
}
