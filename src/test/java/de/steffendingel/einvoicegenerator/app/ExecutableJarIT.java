package de.steffendingel.einvoicegenerator.app;

import static org.assertj.core.api.Assertions.assertThat;

import de.steffendingel.einvoicegenerator.business.TestData;
import de.steffendingel.einvoicegenerator.xml.MustangTestValidator;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.jar.Attributes;
import java.util.jar.JarFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * Starts the finished JAR in a separate process, as a user would. Packaging problems (missing libraries
 * next to the JAR, missing resources, a wrong JAR name in the start scripts) only show up here, not in the
 * unit tests.
 * Runs after the package phase (maven-failsafe-plugin).
 */
class ExecutableJarIT {

    private static final Path TARGET = Path.of("target");
    private static final Path LIB = TARGET.resolve("lib");
    private static final Path JAR = LIB.resolve("e-invoice-generator-" + AppInfo.VERSION + ".jar");
    private static final Path SCRIPT = TARGET.resolve("e-invoice-generator");
    private static final Path WINDOWS_SCRIPT = TARGET.resolve("e-invoice-generator.cmd");

    @TempDir
    Path home;

    @TempDir
    Path workDir;

    private record Result(int exitCode, String output) {}

    private Result run(List<String> command, String input) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command).directory(workDir.toFile()).redirectErrorStream(true);
        // The JVM reports these with an extra line ("Picked up …") at the start of the output
        builder.environment().keySet().removeAll(List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS"));
        builder.environment().put("JAVA_HOME", System.getProperty("java.home")); // start scripts use this Java
        Process process = builder.start();
        try (OutputStream in = process.getOutputStream()) {
            in.write(input.getBytes(StandardCharsets.UTF_8));
        }
        String output;
        try (InputStream out = process.getInputStream()) {
            output = new String(out.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertThat(process.waitFor(5, TimeUnit.MINUTES)).as("process finished").isTrue();
        return new Result(process.exitValue(), output);
    }

    private List<String> java(String... args) {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                // The output is read as UTF-8. Since Java 19, the JVM and JLine write redirected output in the
                // native encoding (e.g. windows-1252); the start script switches the console to UTF-8 instead.
                "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                "-Duser.home=" + home, "-jar", JAR.toAbsolutePath().toString()));
        command.addAll(List.of(args));
        return command;
    }

    @Test
    void showsHelp() throws Exception {
        Result result = run(java("--help"), "");

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(result.output()).contains("Usage: e-invoice-generator [cancel [<number>]] [--config <directory>]")
                .contains("--dry-run");
    }

    @Test
    void showsTheVersionFromThePom() throws Exception {
        Result result = run(java("--version"), "");

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(result.output()).startsWith("E-Invoice Generator " + AppInfo.VERSION).doesNotContain("${");
    }

    @Test
    void startScriptRunsTheJar() throws Exception {
        // Each system tests its own script: bash on Windows (Git Bash, WSL) cannot take Windows paths
        List<String> command = OS.current() == OS.WINDOWS
                ? List.of("cmd", "/c", WINDOWS_SCRIPT.toAbsolutePath().toString(), "--help")
                : List.of("bash", SCRIPT.toAbsolutePath().toString(), "--help");

        Result result = run(command, "");

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(result.output()).contains("Usage: e-invoice-generator");
    }

    @Test
    void windowsStartScriptIsPackagedWithWindowsLineEndings() throws IOException {
        String script = Files.readString(WINDOWS_SCRIPT);

        assertThat(script).contains("-jar \"%JAR%\" %*").contains("\r\n").doesNotContain("\r\r\n");
        assertThat(script).contains("lib\\" + JAR.getFileName()).doesNotContain("@project.");
    }

    @Test
    void everyClassPathEntryOfTheManifestExistsInLib() throws IOException {
        String classPath;
        try (JarFile jar = new JarFile(JAR.toFile())) {
            classPath = jar.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
        }

        assertThat(classPath).as("Class-Path of the manifest").isNotBlank();
        // Entries are relative to the directory of the JAR, and the libraries are in the same directory
        assertThat(classPath.split(" "))
                .allSatisfy(entry -> assertThat(entry).endsWith(".jar").doesNotContain("/"))
                .allSatisfy(entry -> assertThat(LIB.resolve(entry)).isRegularFile());
    }

    /**
     * The example configuration with the counter at 302, and a timesheet in the working directory. The first
     * customer reads the hours from the timesheet ("Summe 37:30").
     */
    private Path createConfiguration() throws IOException {
        Path configDir = Files.createDirectories(home.resolve("invoices/config"));
        Files.copy(Path.of("examples/config/settings.yaml"), configDir.resolve("settings.yaml"));
        String customers = Files.readString(Path.of("examples/config/customers.yaml"));
        String itemName = "    itemName: Beratungs- und Entwicklungsleistungen";
        assertThat(customers).contains(itemName);
        Files.writeString(configDir.resolve("customers.yaml"), customers.replaceFirst(Pattern.quote(itemName),
                Matcher.quoteReplacement(itemName + "\n    timesheet:\n      hoursPattern: \"Summe {hours}\"")));
        Files.writeString(configDir.resolve("invoice-counter"), "302\n");
        Files.write(workDir.resolve("nachweis.pdf"), TestData.timesheet());
        return configDir;
    }

    /**
     * Creates invoice 302 for October 2026: invoice date other than today (confirmed); the hours from the timesheet
     * (Enter); references of the example customer: contract, order number (asked), buyer reference, supplier
     * number.
     */
    private Result createInvoice() throws IOException, InterruptedException {
        return run(java(), "\n02.11.2026\ny\n\nnachweis.pdf\n\n\n4500012345\n\n\n\n");
    }

    @Test
    void createsAValidEInvoice() throws Exception {
        Path configDir = createConfiguration();

        Result result = createInvoice();

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(result.output())
                .contains("ℹ Hours in the timesheet: 37,5 (\"Summe 37:30\")")
                .contains("Hours [37,5]: ")
                .contains("37,50 h × 95,00 €")
                .contains("Contract [Vertrag vom 15.01.2026]: ")
                .contains("Order number             4500012345")
                .contains("Creating the invoice …")
                .contains("Invoice created:");
        Path invoice = home.resolve("invoices/2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf");
        assertThat(invoice).exists();
        assertThat(MustangTestValidator.problems(Files.readAllBytes(invoice), "invoice.pdf")).isEmpty();
        assertThat(Files.readString(configDir.resolve("invoice-counter")).trim()).isEqualTo("303");
    }

    @Test
    void cancelsAnInvoice() throws Exception {
        Path configDir = createConfiguration();
        Result invoice = createInvoice();
        assertThat(invoice.exitCode()).as(invoice.output()).isZero();

        // Cancellation date today, with a reason, confirmed
        Result result = run(java("cancel", "302"), "\nFalscher Stundensatz\n\n");

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(result.output())
                .contains("Invoice no. 302 of 02.11.2026 to Beispiel GmbH")
                .contains("Cancels invoice          302 of 02.11.2026")
                .contains("Reason                   Falscher Stundensatz")
                .contains("Creating the cancellation …")
                .contains("Cancellation created:");
        Path cancellation;
        try (var files = Files.list(home.resolve("invoices"))) {
            cancellation = files.filter(file -> file.getFileName().toString()
                    .endsWith(" Max Mustermann Beispielkunde Stornorechnung 303 für 2026-10.pdf")).findFirst().orElseThrow();
        }
        assertThat(MustangTestValidator.problems(Files.readAllBytes(cancellation), "cancellation.pdf")).isEmpty();
        assertThat(Files.readString(configDir.resolve("invoice-counter")).trim()).isEqualTo("304");

        // A second cancellation of the same invoice is refused
        Result again = run(java("cancel", "302"), "");
        assertThat(again.exitCode()).as(again.output()).isEqualTo(1);
        assertThat(again.output()).contains("✘ Invoice 302 was already cancelled by 303");
    }
}
