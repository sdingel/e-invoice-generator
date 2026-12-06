package de.steffendingel.einvoicegenerator.html;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.model.Invoice;
import freemarker.core.TemplateClassResolver;
import freemarker.template.Configuration;
import freemarker.template.Template;
import freemarker.template.TemplateException;
import freemarker.template.TemplateExceptionHandler;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Step ② with FreeMarker: fills the built-in template {@code templates/invoice.ftlh} or a template file
 * configured by the user.
 *
 * <p>The template gets the records of the model ({@code invoice}, {@code seller}, {@code customer}),
 * the attachment labels, the optional logo and the configured {@link DisplayFormat} as {@code format}. HTML
 * escaping is active because templates use the {@code .ftlh} extension. The built-in {@code ?new} is disabled,
 * so a template cannot create Java objects.
 *
 * <p>The locale plays no role: FreeMarker gets a fixed locale and the number format {@code c}, so that a number
 * printed without {@code format} (e.g. {@code ${invoice.hours}}) is "37.5" on every system.
 */
public final class FreemarkerHtmlRenderer implements InvoiceHtmlRenderer {

    /** Records are accessible as {@code ${customer.name}} only from this version on. */
    private static final freemarker.template.Version VERSION = Configuration.VERSION_2_3_35;

    /** Image formats the PDF conversion (step ③) can embed; SVG would need an extra library. */
    private static final Pattern SUPPORTED_LOGO = Pattern.compile("(?i).+\\.(pdf|png|jpe?g)");

    private static final String BUILT_IN_DIRECTORY = "/templates";
    private static final String BUILT_IN_TEMPLATE = "invoice.ftlh";

    private final Configuration configuration;
    private final String templateName;
    private final Path logo;
    private final DisplayFormat format;

    /** Uses the built-in template, no logo and the default formats. */
    public FreemarkerHtmlRenderer() throws IOException {
        this(null, null);
    }

    /** Uses the default formats. */
    public FreemarkerHtmlRenderer(Path template, Path logo) throws IOException {
        this(template, logo, DisplayFormat.defaults());
    }

    /**
     * @param template template file ({@code .ftlh}) or {@code null} for the built-in template
     * @param logo     logo file or {@code null} for no logo
     * @param format   the formats for {@code format} in the template
     */
    public FreemarkerHtmlRenderer(Path template, Path logo, DisplayFormat format) throws IOException {
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.configuration = new Configuration(VERSION);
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
        if (template == null) {
            configuration.setClassForTemplateLoading(FreemarkerHtmlRenderer.class, BUILT_IN_DIRECTORY);
            this.templateName = BUILT_IN_TEMPLATE;
        } else {
            if (!Files.isRegularFile(template)) {
                throw new IOException("template not found: " + template);
            }
            Path absolute = template.toAbsolutePath();
            configuration.setDirectoryForTemplateLoading(absolute.getParent().toFile());
            this.templateName = absolute.getFileName().toString();
        }
        if (logo != null && !Files.isRegularFile(logo)) {
            throw new IOException("logo not found: " + logo);
        }
        if (logo != null && !SUPPORTED_LOGO.matcher(logo.getFileName().toString()).matches()) {
            throw new IOException("unsupported logo format (use PDF, PNG or JPEG): " + logo);
        }
        this.logo = logo;
    }

    @Override
    public String renderHtml(Invoice invoice, List<String> attachmentLabels) throws IOException {
        Objects.requireNonNull(invoice, "invoice must not be null");
        Map<String, Object> model = new HashMap<>();
        model.put("invoice", invoice);
        model.put("seller", invoice.seller());
        model.put("customer", invoice.customer());
        model.put("attachments", attachmentLabels == null ? List.of() : List.copyOf(attachmentLabels));
        model.put("format", format);
        if (logo != null) {
            model.put("logo", logo.toAbsolutePath().toUri().toString());
        }

        Template template = configuration.getTemplate(templateName);
        StringWriter html = new StringWriter();
        try {
            template.process(model, html);
        } catch (TemplateException e) {
            // e.g. "The following has evaluated to null or missing: ==> customer.nam [in template ... at line 12]"
            throw new IOException("error in template " + templateName + ": " + e.getMessageWithoutStackTop(), e);
        }
        return html.toString();
    }
}
