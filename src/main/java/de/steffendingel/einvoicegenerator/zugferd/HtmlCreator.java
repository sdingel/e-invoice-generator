package de.steffendingel.einvoicegenerator.zugferd;

import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import freemarker.cache.StringTemplateLoader;
import freemarker.core.TemplateClassResolver;
import freemarker.template.Configuration;
import freemarker.template.Template;
import freemarker.template.TemplateException;
import freemarker.template.TemplateExceptionHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Step 1 of writing a ZUGFeRD invoice: fills the template with FreeMarker and returns the XHTML for the PDF.
 *
 * <p>The template is the built-in {@code templates/invoice.ftlh} or an own template file. It is read and parsed
 * when the layer is created, so that a missing template or a syntax error is noticed at start-up; it cannot
 * include other templates. It gets the invoice ({@code invoice}), the {@link DisplayFormat} ({@code format}), the
 * bank details of the configured seller ({@code bankAccount}, see {@link BankAccount}) and the URI of the logo
 * ({@code logo}, only if one is configured). HTML escaping is active because templates use the
 * {@code .ftlh} extension. The built-in {@code ?new} is disabled, so a template cannot create Java objects.
 *
 * <p>The locale plays no role: FreeMarker gets a fixed locale and the number format {@code c}, so that a number
 * printed without {@code format} (e.g. {@code ${invoice.item.quantity}}) is "37.5" on every system.
 */
final class HtmlCreator {

    /** Records are accessible as {@code ${invoice.buyer.name}} only from this version on. */
    private static final freemarker.template.Version VERSION = Configuration.VERSION_2_3_35;

    private static final String BUILT_IN_TEMPLATE = "/templates/invoice.ftlh";

    private final Template template;
    private final String logoUri;
    private final DisplayFormat format;
    private final BankAccount bankAccount;

    /**
     * @param templateFile template file ({@code .ftlh}) or {@code null} for the built-in template
     * @param logoUri      URI of the logo for the template, or {@code null} for no logo
     * @param format       the formats for {@code format} in the template
     * @param bankAccount  the bank details of the configured seller for {@code bankAccount} in the template
     * @throws IOException if the template is missing or has a syntax error
     */
    HtmlCreator(Path templateFile, String logoUri, DisplayFormat format, BankAccount bankAccount) throws IOException {
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.bankAccount = Objects.requireNonNull(bankAccount, "bankAccount must not be null");
        this.logoUri = logoUri;
        String name;
        String source;
        if (templateFile == null) {
            name = "invoice.ftlh";
            source = builtInTemplate();
        } else {
            if (!Files.isRegularFile(templateFile)) {
                throw new IOException("template not found: " + templateFile);
            }
            name = templateFile.getFileName().toString();
            source = Files.readString(templateFile, StandardCharsets.UTF_8);
        }
        StringTemplateLoader loader = new StringTemplateLoader();
        loader.putTemplate(name, source);
        Configuration configuration = new Configuration(VERSION);
        configuration.setTemplateLoader(loader);
        configuration.setLocale(Locale.ROOT);
        configuration.setNumberFormat("c");
        configuration.setDefaultEncoding(StandardCharsets.UTF_8.name());
        configuration.setRecognizeStandardFileExtensions(true); // .ftlh → HTML escaping
        configuration.setTemplateExceptionHandler(TemplateExceptionHandler.RETHROW_HANDLER);
        configuration.setLogTemplateExceptions(false);
        configuration.setWrapUncheckedExceptions(true);
        configuration.setFallbackOnNullLoopVariable(false);
        // A template must not create Java objects with ?new (e.g. freemarker.template.utility.Execute)
        configuration.setNewBuiltinClassResolver(TemplateClassResolver.ALLOWS_NOTHING_RESOLVER);
        // e.g. freemarker.core.ParseException with template name, line and column
        this.template = configuration.getTemplate(name);
    }

    private static String builtInTemplate() throws IOException {
        try (InputStream in = HtmlCreator.class.getResourceAsStream(BUILT_IN_TEMPLATE)) {
            if (in == null) {
                throw new IOException("built-in template not found: " + BUILT_IN_TEMPLATE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Fills the template.
     *
     * @param invoice the invoice
     * @return the XHTML
     * @throws InvoiceValidationException if the template contains an error, e.g. a variable that does not exist, or
     *                                    the invoice (not a cancellation) has other bank details than the configured
     *                                    ones, which the template shows
     */
    String create(Invoice invoice) throws InvoiceValidationException {
        Objects.requireNonNull(invoice, "invoice must not be null");
        if (!invoice.isCancellation() && !bankAccount.isOf(invoice.seller())) {
            // the PDF would show other bank details than the XML
            throw new InvoiceValidationException("the bank details of the invoice (" + describe(
                    invoice.seller().iban(), invoice.seller().bic()) + ") differ from the configured ones ("
                    + describe(bankAccount.iban(), bankAccount.bic()) + ")");
        }
        Map<String, Object> model = new HashMap<>();
        model.put("invoice", invoice);
        model.put("format", format);
        model.put("bankAccount", bankAccount);
        if (logoUri != null) {
            model.put("logo", logoUri);
        }
        StringWriter html = new StringWriter();
        try {
            template.process(model, html);
        } catch (TemplateException e) {
            // e.g. "The following has evaluated to null or missing: ==> invoice.buyer.nam [in template ... at line 12]"
            throw new InvoiceValidationException("error in template " + template.getName() + ": "
                    + e.getMessageWithoutStackTop(), e);
        } catch (IOException e) {
            // e.g. an <#include> of another template, which is not available
            throw new InvoiceValidationException("error in template " + template.getName() + ": " + e.getMessage(),
                    e);
        }
        return html.toString();
    }

    private static String describe(String iban, String bic) {
        return "IBAN " + iban + ", " + (bic == null ? "no BIC" : "BIC " + bic);
    }
}
