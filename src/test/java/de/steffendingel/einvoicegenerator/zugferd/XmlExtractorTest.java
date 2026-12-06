package de.steffendingel.einvoicegenerator.zugferd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.xml.XmlInvoiceCodec;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Reading a ZUGFeRD invoice: the embedded XML, extracted with PDFBox. */
class XmlExtractorTest {

    private static final XmlExtractor EXTRACTOR = new XmlExtractor();

    private static byte[] eInvoice;

    @BeforeAll
    static void writeInvoice() throws Exception {
        eInvoice = PdfTestSupport.write(PdfTestSupport.invoice());
    }

    /** A copy of the PDF with the given embedded files instead of its own, in a name tree with one kid per file. */
    private static byte[] withEmbeddedFiles(byte[] pdf, Map<String, String> files) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            List<PDNameTreeNode<PDComplexFileSpecification>> kids = new ArrayList<>();
            for (Map.Entry<String, String> file : files.entrySet()) {
                PDEmbeddedFile content = new PDEmbeddedFile(document,
                        new ByteArrayInputStream(file.getValue().getBytes(StandardCharsets.UTF_8)));
                PDComplexFileSpecification specification = new PDComplexFileSpecification();
                specification.setFile(file.getKey());
                specification.setEmbeddedFile(content);
                PDEmbeddedFilesNameTreeNode kid = new PDEmbeddedFilesNameTreeNode();
                kid.setNames(Map.of(file.getKey(), specification));
                kids.add(kid);
            }
            PDEmbeddedFilesNameTreeNode root = new PDEmbeddedFilesNameTreeNode();
            root.setKids(kids);
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(document.getDocumentCatalog());
            names.setEmbeddedFiles(root);
            document.getDocumentCatalog().setNames(names);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void extractsTheXmlOfTheDelegateUnchanged() throws Exception {
        byte[] xml = new XmlInvoiceCodec().writeInvoice(
                new InvoiceWithFormat(PdfTestSupport.invoice(), InvoiceFormat.CII));

        assertThat(EXTRACTOR.extract(eInvoice)).isEqualTo(xml);
    }

    @Test
    void findsTheXmlInANameTreeWithKidsAndIgnoresOtherEmbeddedFiles() throws Exception {
        byte[] pdf = withEmbeddedFiles(eInvoice, Map.of("notes.txt", "notes", "factur-x.xml", "<xml/>"));

        assertThat(new String(EXTRACTOR.extract(pdf), StandardCharsets.UTF_8)).isEqualTo("<xml/>");
    }

    @Test
    void rejectsAPdfWithoutEmbeddedFiles() throws IOException {
        byte[] pdf = TimesheetPdfs.plain(1);

        assertThatThrownBy(() -> EXTRACTOR.extract(pdf))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessage("the PDF contains no embedded factur-x.xml (no embedded files at all)");
    }

    @Test
    void rejectsOlderNamesOfTheXml() throws IOException {
        byte[] pdf = withEmbeddedFiles(eInvoice, Map.of("zugferd-invoice.xml", "<xml/>"));

        assertThatThrownBy(() -> EXTRACTOR.extract(pdf))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessage("the PDF contains no embedded factur-x.xml (embedded files: zugferd-invoice.xml)");
    }

    @Test
    void rejectsMoreThanOneXml() throws IOException {
        byte[] once = withEmbeddedFiles(eInvoice, Map.of("factur-x.xml", "<a/>"));
        byte[] twice;
        // a second kid with the same name: the name tree allows it, but it is not a ZUGFeRD invoice
        try (PDDocument document = Loader.loadPDF(once)) {
            PDEmbeddedFilesNameTreeNode root = document.getDocumentCatalog().getNames().getEmbeddedFiles();
            List<PDNameTreeNode<PDComplexFileSpecification>> kids = new ArrayList<>(root.getKids());
            kids.add(kids.get(0));
            root.setKids(kids);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            twice = out.toByteArray();
        }

        assertThatThrownBy(() -> EXTRACTOR.extract(twice))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessage("the PDF contains more than one embedded factur-x.xml");
    }

    @Test
    void rejectsAPasswordProtectedPdf() throws IOException {
        byte[] pdf = TimesheetPdfs.passwordProtected();

        assertThatThrownBy(() -> EXTRACTOR.extract(pdf))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessage("the PDF is password-protected");
    }

    @Test
    void rejectsADamagedPdf() {
        assertThatThrownBy(() -> EXTRACTOR.extract("%PDF-1.7 this is not a PDF".getBytes()))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessageStartingWith("not a readable PDF: ");
    }
}
