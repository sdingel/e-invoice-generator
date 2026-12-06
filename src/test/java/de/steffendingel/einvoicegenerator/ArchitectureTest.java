package de.steffendingel.einvoicegenerator;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Checks the dependencies between the packages and on libraries, as described in {@code docs/architecture.md}
 * (Packages). Every package has a positive list: a dependency that is not listed fails, so a new library or
 * package dependency needs a decision and a change of these rules and the documentation.
 *
 * <p>In the root package because it checks all packages. Only production code is imported, so dependencies of
 * tests (e.g. {@code EInvoiceChainTest} in {@code zugferd} uses {@code xml}) are not checked.
 */
class ArchitectureTest {

    private static final String ROOT = "de.steffendingel.einvoicegenerator";

    private static final String API = ROOT + ".api..";
    private static final String FORMAT = ROOT + ".format..";
    private static final String XML = ROOT + ".xml..";
    private static final String ZUGFERD = ROOT + ".zugferd..";
    private static final String BUSINESS = ROOT + ".business..";
    private static final String APP = ROOT + ".app..";

    /** The JDK, allowed everywhere: {@code java..} and its XML APIs. */
    private static final List<String> JDK = List.of("java..", "javax.xml..", "org.w3c.dom..", "org.xml.sax..");

    private static final String FREEMARKER = "freemarker..";
    private static final String PDFBOX = "org.apache.pdfbox..";
    private static final String XMPBOX = "org.apache.xmpbox..";
    private static final String OPENHTMLTOPDF = "com.openhtmltopdf..";
    private static final String VERAPDF = "org.verapdf..";
    private static final String MUSTANG = "org.mustangproject..";
    private static final String JACKSON = "com.fasterxml.jackson..";
    private static final String JLINE = "org.jline..";
    /** Only to quieten the logging of openhtmltopdf. */
    private static final String OPENHTMLTOPDF_UTIL = "com.openhtmltopdf.util";

    private static final JavaClasses PRODUCTION_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(ROOT);

    @Test
    void everyClassIsInOneOfThePackages() {
        classes().should().resideInAnyPackage(API, FORMAT, XML, ZUGFERD, BUSINESS, APP)
                .because("every package needs dependency rules in this test")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void apiDependsOnTheJdkOnly() {
        onlyDependOn(API).check(PRODUCTION_CLASSES);
    }

    @Test
    void formatDependsOnTheJdkOnly() {
        onlyDependOn(FORMAT).check(PRODUCTION_CLASSES);
    }

    @Test
    void xmlDependsOnApiAndFreeMarker() {
        onlyDependOn(XML, API, FREEMARKER).check(PRODUCTION_CLASSES);
    }

    @Test
    void zugferdDependsOnApiFormatAndThePdfLibraries() {
        onlyDependOn(ZUGFERD, API, FORMAT, FREEMARKER, PDFBOX, XMPBOX, OPENHTMLTOPDF, VERAPDF, MUSTANG)
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void businessDependsOnApiAndFormat() {
        onlyDependOn(BUSINESS, API, FORMAT).check(PRODUCTION_CLASSES);
    }

    @Test
    void appDependsOnAllPackagesAndTheConfigurationAndConsoleLibraries() {
        onlyDependOn(APP, API, FORMAT, XML, ZUGFERD, BUSINESS, JACKSON, JLINE, OPENHTMLTOPDF_UTIL)
                .check(PRODUCTION_CLASSES);
    }

    /**
     * The classes of {@code pkg} may depend only on their own package, the JDK and {@code allowed}.
     */
    private static ArchRule onlyDependOn(String pkg, String... allowed) {
        List<String> packages = new ArrayList<>(JDK);
        packages.add(pkg);
        packages.addAll(List.of(allowed));
        return classes().that().resideInAPackage(pkg)
                .should().onlyDependOnClassesThat().resideInAnyPackage(packages.toArray(String[]::new))
                .because("the dependency rules are described in docs/architecture.md (Packages)");
    }
}
