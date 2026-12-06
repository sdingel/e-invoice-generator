package de.steffendingel.einvoicegenerator.xml;

import de.steffendingel.einvoicegenerator.api.Invoice;

import freemarker.core.TemplateClassResolver;
import freemarker.template.Configuration;
import freemarker.template.Template;
import freemarker.template.TemplateException;
import freemarker.template.TemplateExceptionHandler;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Writes an {@link Invoice} as CII XML with the FreeMarker template {@code cii.ftlx}, which looks almost like the
 * finished XML. The template is part of the tool, not of the configuration, and is loaded in the constructor.
 */
final class CiiWriter {

    private static final String TEMPLATE = "cii.ftlx";

    private final Template template;
    private final CiiValues values = new CiiValues();

    CiiWriter() {
        Configuration configuration = new Configuration(Configuration.VERSION_2_3_35);
        configuration.setClassForTemplateLoading(CiiWriter.class, "");
        configuration.setDefaultEncoding(StandardCharsets.UTF_8.name());
        configuration.setRecognizeStandardFileExtensions(true); // .ftlx → XML escaping
        // no value is formatted by FreeMarker (see CiiValues); these only make sure nothing depends on the system
        configuration.setLocale(Locale.ROOT);
        configuration.setNumberFormat("c");
        configuration.setTemplateExceptionHandler(TemplateExceptionHandler.RETHROW_HANDLER);
        configuration.setLogTemplateExceptions(false);
        configuration.setWrapUncheckedExceptions(true);
        configuration.setFallbackOnNullLoopVariable(false);
        configuration.setNewBuiltinClassResolver(TemplateClassResolver.ALLOWS_NOTHING_RESOLVER);
        try {
            this.template = configuration.getTemplate(TEMPLATE);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot load the built-in template " + TEMPLATE, e);
        }
    }

    /**
     * @param invoice the invoice
     * @return the CII XML in UTF-8
     */
    byte[] write(Invoice invoice) {
        Objects.requireNonNull(invoice, "invoice must not be null");
        ByteArrayOutputStream xml = new ByteArrayOutputStream();
        try (Writer writer = new OutputStreamWriter(xml, StandardCharsets.UTF_8)) {
            template.process(Map.of("invoice", invoice, "cii", values), writer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (TemplateException e) {
            // the model guarantees every value the template needs, so this is a bug in the template
            throw new IllegalStateException("error in the built-in template " + TEMPLATE + ": "
                    + e.getMessageWithoutStackTop(), e);
        }
        return xml.toByteArray();
    }
}
