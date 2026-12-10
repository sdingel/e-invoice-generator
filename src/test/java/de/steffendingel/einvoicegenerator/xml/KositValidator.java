package de.steffendingel.einvoicegenerator.xml;

import de.kosit.validationtool.api.AcceptRecommendation;
import de.kosit.validationtool.api.Check;
import de.kosit.validationtool.api.Configuration;
import de.kosit.validationtool.api.InputFactory;
import de.kosit.validationtool.api.Result;
import de.kosit.validationtool.impl.DefaultCheck;
import de.kosit.validationtool.impl.xml.ProcessorProvider;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.XPathCompiler;
import net.sf.saxon.s9api.XPathSelector;

/**
 * The KoSIT validator, the reference validator in Germany, for tests. The tool itself does not use KoSIT; its
 * configuration is downloaded by the build into the test classpath (see {@code src/test/resources/kosit/README.md}).
 * Loading the configuration takes a few seconds, so tests share one instance ({@link #instance()}).
 */
public final class KositValidator {

    private static final String CONFIGURATION = "/kosit/configuration/scenarios.xml";

    private static KositValidator instance;

    private final Processor processor;
    private final Check check;

    private KositValidator() {
        URI configuration;
        try {
            configuration = Objects.requireNonNull(KositValidator.class.getResource(CONFIGURATION),
                    CONFIGURATION + " is missing: the build downloads it, run mvn test-compile once").toURI();
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
        processor = ProcessorProvider.getProcessor();
        check = new DefaultCheck(processor, Configuration.load(configuration, configuration.resolve("."))
                .build(processor));
    }

    /** @return the validator, created at the first call */
    public static synchronized KositValidator instance() {
        if (instance == null) {
            instance = new KositValidator();
        }
        return instance;
    }

    /**
     * Validates an XML.
     *
     * @param xml  the CII XML
     * @param name a name for the report, e.g. "invoice.xml"
     * @return the essentials of the report
     */
    public Report validate(byte[] xml, String name) {
        Result result;
        synchronized (this) {
            result = check.checkInput(InputFactory.read(xml, name));
        }
        return new Report(result.getProcessingErrors(),
                evaluate(result, "/rep:report/rep:scenarioMatched/s:scenario/s:name/normalize-space()"),
                // as with Mustang when an invoice is written: errors and warnings count, notices are ignored
                evaluate(result, "/rep:report//rep:message[@level = ('error', 'warning')]"
                        + "/concat(@level, ': ', @code, ' ', normalize-space())"),
                result.getAcceptRecommendation());
    }

    private List<String> evaluate(Result result, String xpath) {
        try {
            XPathCompiler compiler = processor.newXPathCompiler();
            compiler.declareNamespace("rep", "http://www.xoev.de/de/validator/varl/1");
            compiler.declareNamespace("s", "http://www.xoev.de/de/validator/framework/1/scenarios");
            XPathSelector selector = compiler.compile(xpath).load();
            selector.setContextItem(result.getReport());
            List<String> values = new ArrayList<>();
            selector.evaluate().forEach(item -> values.add(item.getStringValue()));
            return values;
        } catch (SaxonApiException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The essentials of a KoSIT report.
     *
     * @param processingErrors errors of the validator itself, e.g. an input that is not XML
     * @param scenarios        the names of the scenarios applied, e.g. "EN16931 (CII)"
     * @param problems         all messages with level error or warning (schema and Schematron), without notices,
     *                         as "level: code text"
     * @param recommendation   whether KoSIT recommends to accept the invoice
     */
    public record Report(List<String> processingErrors, List<String> scenarios, List<String> problems,
                         AcceptRecommendation recommendation) {}
}
