package de.steffendingel.einvoicegenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.steffendingel.einvoicegenerator.cli.Console;
import de.steffendingel.einvoicegenerator.cli.InteractiveDialog;
import de.steffendingel.einvoicegenerator.cli.ScriptedConsole;
import de.steffendingel.einvoicegenerator.einvoice.MustangValidator;
import de.steffendingel.einvoicegenerator.pdf.OpenHtmlToPdfConverter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The application from the command line to the stored e-invoice, with all real implementations. */
class AppTest {

    private static final Path EXAMPLES = Path.of("examples", "config");

    @TempDir
    Path home;

    @TempDir
    Path workDir;

    private Path configDir;
    private final ByteArrayOutputStream errors = new ByteArrayOutputStream();

    @BeforeEach
    void copyExampleConfiguration() throws IOException {
        configDir = Files.createDirectories(home.resolve("rechnungen/config"));
        Files.copy(EXAMPLES.resolve("settings.yaml"), configDir.resolve("settings.yaml"));
        Files.copy(EXAMPLES.resolve("customers.yaml"), configDir.resolve("customers.yaml"));
        Files.writeString(configDir.resolve("invoice-counter"), "302\n");
    }

    private int run(ScriptedConsole console, String... args) {
        return App.run(args, console, home, workDir, LocalDate.of(2026, 11, 13),
                new PrintStream(errors, true, StandardCharsets.UTF_8));
    }

    private String errors() {
        return errors.toString(StandardCharsets.UTF_8);
    }

    private void createTimesheet() throws IOException {
        OpenHtmlToPdfConverter converter = new OpenHtmlToPdfConverter(null);
        Files.write(workDir.resolve("nachweis.pdf"), converter.convert(
                "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Nachweis</title></head>"
                        + "<body style=\"font-family: Carlito\"><p>Tätigkeitsnachweis 10/2026</p></body></html>"));
    }

    /**
     * Invoice date other than today (confirmed); references of the example customer: contract, order number
     * (asked), buyer reference, supplier number.
     */
    private static ScriptedConsole answers() {
        return new ScriptedConsole("", "02.11.2026", "y", "", "37,5", "nachweis.pdf", "", "4500012345", "", "", "");
    }

    private String counter() throws IOException {
        return Files.readString(configDir.resolve("invoice-counter")).trim();
    }

    @Test
    void createsAValidEInvoiceFromTheExampleConfiguration() throws Exception {
        createTimesheet();
        ScriptedConsole console = answers();

        int exitCode = run(console);

        assertThat(exitCode).as(console.transcript() + errors()).isEqualTo(App.EXIT_SUCCESS);
        Path invoice = home.resolve("rechnungen/2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf");
        assertThat(invoice).exists();
        assertThat(new MustangValidator().validate(Files.readAllBytes(invoice)).valid()).isTrue();
        assertThat(counter()).isEqualTo("303");
        assertThat(console.transcript())
                .contains("Order number: 4500012345")
                .contains("Order number             4500012345")
                .contains("Invoice created: " + invoice);
    }

    @Test
    void dryRunCreatesTheNextInvoiceWithoutChangingTheCounter() throws Exception {
        createTimesheet();
        ScriptedConsole dryRunConsole = answers();

        int exitCode = run(dryRunConsole, "--dry-run");

        assertThat(exitCode).as(dryRunConsole.transcript() + errors()).isEqualTo(App.EXIT_SUCCESS);
        Path dryRun = home.resolve(
                "rechnungen/2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10-dry-run.pdf");
        assertThat(new MustangValidator().validate(Files.readAllBytes(dryRun)).valid()).isTrue();
        assertThat(counter()).isEqualTo("302");
        assertThat(dryRunConsole.transcript()).contains("Dry run created: " + dryRun);

        // The real invoice afterwards gets the same number and is not blocked by the dry run
        ScriptedConsole console = answers();
        assertThat(run(console)).as(console.transcript() + errors()).isEqualTo(App.EXIT_SUCCESS);
        assertThat(console.allAnswersUsed()).isTrue();
        assertThat(home.resolve("rechnungen/2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf"))
                .exists();
        assertThat(dryRun).exists();
        assertThat(counter()).isEqualTo("303");
    }

    @Nested
    class Start {

        @Test
        void showsHelp() {
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run(console, "--help")).isEqualTo(App.EXIT_SUCCESS);
            assertThat(console.transcript())
                    .contains("E-Invoice Generator " + AppInfo.VERSION)
                    .contains("Usage: e-invoice-generator [--config <directory>]")
                    .contains("--version");
        }

        @Test
        void showsVersion() {
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run(console, "--config", "x", "--version")).isEqualTo(App.EXIT_SUCCESS);
            assertThat(console.transcript())
                    .contains("E-Invoice Generator " + AppInfo.VERSION)
                    .contains("https://github.com/sdingel/e-invoice-generator");
        }

        @Test
        void rejectsUnknownOptions() {
            assertThat(run(new ScriptedConsole(), "--konfig", "x")).isEqualTo(App.EXIT_ERROR);
            assertThat(errors()).contains("Unknown option: --konfig").contains("Usage:");
        }

        @Test
        void usesTheConfigurationDirectoryFromTheCommandLine() throws IOException {
            Path other = Files.createDirectories(workDir.resolve("andere-config"));

            assertThat(run(new ScriptedConsole(), "--config", other.toString())).isEqualTo(App.EXIT_ERROR);
            assertThat(errors()).contains(other.resolve("settings.yaml") + ": file not found");
        }

        @Test
        void reportsAMissingConfigurationDirectory() throws IOException {
            Path missing = workDir.resolve("gibt-es-nicht");

            assertThat(run(new ScriptedConsole(), "--config", missing.toString())).isEqualTo(App.EXIT_ERROR);
            assertThat(errors()).contains("configuration directory not found: " + missing).contains("examples/config");
        }

        @Test
        void reportsAMissingCounterFileBeforeAskingAnything() throws IOException {
            Files.delete(configDir.resolve("invoice-counter"));
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run(console)).isEqualTo(App.EXIT_ERROR);
            assertThat(errors()).contains("invoice counter file not found");
            assertThat(console.transcript()).isEmpty();
        }

        @Test
        void reportsAnInvalidFileNameTemplate() throws IOException {
            Path settings = configDir.resolve("settings.yaml");
            Files.writeString(settings, Files.readString(settings).replace("{number}", "{nummer}"));

            assertThat(run(new ScriptedConsole())).isEqualTo(App.EXIT_ERROR);
            assertThat(errors()).contains("unknown placeholder(s) in file name template: {nummer}");
        }

        @Test
        void reportsAnInvalidCancellationFileNameTemplateBeforeAskingAnything() throws IOException {
            Path settings = configDir.resolve("settings.yaml");
            Files.writeString(settings, Files.readString(settings).replace("Stornorechnung {number}", "Stornorechnung"));
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run(console)).isEqualTo(App.EXIT_ERROR);
            assertThat(errors()).contains("cancellation file name template must contain {number}");
            assertThat(console.transcript()).isEmpty();
        }

        @Test
        void reportsAFileNameTemplateWithASubdirectoryBeforeAskingAnything() throws IOException {
            Path settings = configDir.resolve("settings.yaml");
            Files.writeString(settings, Files.readString(settings).replace("{number} für", "{number}/für"));
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run(console)).isEqualTo(App.EXIT_ERROR);
            assertThat(errors()).contains("file name template must not contain");
            assertThat(console.transcript()).isEmpty();
        }
    }

    @Test
    void reportsUnexpectedErrorsWithTypeMessageAndStackTrace() {
        Console failing = new Console() {
            @Override
            public String readLine(String prompt) {
                throw new IllegalStateException("something went wrong");
            }

            @Override
            public String readPath(String prompt) {
                return readLine(prompt);
            }

            @Override
            public void println(String line) {
            }
        };

        assertThat(App.run(new String[0], failing, home, workDir, LocalDate.of(2026, 11, 13),
                new PrintStream(errors, true, StandardCharsets.UTF_8))).isEqualTo(App.EXIT_ERROR);
        assertThat(errors())
                .startsWith("Unexpected error: java.lang.IllegalStateException: something went wrong")
                .contains("\tat de.steffendingel.einvoicegenerator.");
    }

    @Test
    void abortReturnsExitCode2() {
        ScriptedConsole console = new ScriptedConsole(); // no answers: like Ctrl+D at the first question

        assertThat(run(console)).isEqualTo(App.EXIT_ABORTED).isEqualTo(2);
        assertThat(console.transcript()).endsWith("Aborted, no invoice was created.");
    }

    @Test
    void mapsEachOutcomeOfTheDialogToItsExitCode() {
        assertThat(App.EXIT_SUCCESS).isZero();
        assertThat(App.EXIT_ERROR).isEqualTo(1);
        assertThat(App.exitCode(InteractiveDialog.Outcome.CREATED)).isEqualTo(App.EXIT_SUCCESS);
        assertThat(App.exitCode(InteractiveDialog.Outcome.FAILED)).isEqualTo(App.EXIT_ERROR);
        assertThat(App.exitCode(InteractiveDialog.Outcome.ABORTED)).isEqualTo(App.EXIT_ABORTED);
    }

    @Test
    void parsesTheCommandLine() {
        // absolute on every system; Path.of("/home/test") alone has no drive letter on Windows
        Path homeDir = Path.of("/home/test").toAbsolutePath();

        assertThat(App.parse(new String[0], homeDir))
                .isEqualTo(new App.Options(App.Command.RUN, homeDir.resolve("rechnungen/config"), false));
        assertThat(App.parse(new String[] {"--config", "~/cfg"}, homeDir))
                .isEqualTo(new App.Options(App.Command.RUN, homeDir.resolve("cfg"), false));
        assertThat(App.parse(new String[] {"--config", "~\\cfg"}, homeDir))
                .isEqualTo(new App.Options(App.Command.RUN, homeDir.resolve("cfg"), false));
        assertThat(App.parse(new String[] {"--dry-run", "--config", "~/cfg"}, homeDir))
                .isEqualTo(new App.Options(App.Command.RUN, homeDir.resolve("cfg"), true));
        assertThat(App.parse(new String[] {"--config", "~/cfg", "--dry-run"}, homeDir))
                .isEqualTo(new App.Options(App.Command.RUN, homeDir.resolve("cfg"), true));
        assertThat(App.parse(new String[] {"-h"}, homeDir).command()).isEqualTo(App.Command.HELP);
        assertThat(App.parse(new String[] {"--version"}, homeDir).command()).isEqualTo(App.Command.VERSION);
        assertThatIllegalArgumentException().isThrownBy(() -> App.parse(new String[] {"--config"}, homeDir));
    }
}
