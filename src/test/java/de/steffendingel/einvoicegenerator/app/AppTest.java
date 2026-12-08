package de.steffendingel.einvoicegenerator.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.junit.jupiter.api.Assertions.assertThrows;

import de.steffendingel.einvoicegenerator.business.TestData;
import de.steffendingel.einvoicegenerator.xml.MustangTestValidator;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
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
        configDir = Files.createDirectories(home.resolve("invoices/config"));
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
        Files.write(workDir.resolve("nachweis.pdf"), TestData.timesheet());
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
        Path invoice = home.resolve("invoices/2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf");
        assertThat(invoice).exists();
        assertThat(MustangTestValidator.problems(Files.readAllBytes(invoice), "invoice.pdf")).isEmpty();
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
                "invoices/2026-11-02 Max Mustermann Beispielkunde Rechnung ENTWURF-302 für 2026-10-dry-run.pdf");
        assertThat(MustangTestValidator.problems(Files.readAllBytes(dryRun), "dry-run.pdf")).isEmpty();
        assertThat(counter()).isEqualTo("302");
        assertThat(dryRunConsole.transcript()).contains("Dry run created: " + dryRun);

        // The real invoice afterwards gets the same number and is not blocked by the dry run
        ScriptedConsole console = answers();
        assertThat(run(console)).as(console.transcript() + errors()).isEqualTo(App.EXIT_SUCCESS);
        assertThat(console.allAnswersUsed()).isTrue();
        assertThat(home.resolve("invoices/2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf"))
                .exists();
        assertThat(dryRun).exists();
        assertThat(counter()).isEqualTo("303");
    }

    @Test
    void cancelsAnInvoiceAndWarnsOnlyAboutInvoicesThatAreNotCancelled() throws Exception {
        createTimesheet();
        assertThat(run(answers())).isEqualTo(App.EXIT_SUCCESS);
        Path invoice = home.resolve("invoices/2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf");

        // Cancellation date today (13.11.2026), with a reason
        ScriptedConsole cancel = new ScriptedConsole("", "Falscher Stundensatz", "");
        int exitCode = run(cancel, "--config", configDir.toString(), "cancel", "302");

        assertThat(exitCode).as(cancel.transcript() + errors()).isEqualTo(App.EXIT_SUCCESS);
        Path cancellation = home.resolve(
                "invoices/2026-11-13 Max Mustermann Beispielkunde Stornorechnung 303 für 2026-10.pdf");
        assertThat(MustangTestValidator.problems(Files.readAllBytes(cancellation), "cancellation.pdf")).isEmpty();
        assertThat(counter()).isEqualTo("304");
        assertThat(cancel.transcript())
                .contains("Invoice no. 302 of 02.11.2026 to Beispiel GmbH")
                .contains("Customer                 beispiel (Beispiel GmbH)")
                .contains("Cancels invoice          302 of 02.11.2026")
                .contains("Total                    =   -4.239,38 €")
                .contains("Cancellation created: " + cancellation);

        // Cancelling it again stops
        ScriptedConsole again = new ScriptedConsole();
        assertThat(run(again, "cancel", "302")).isEqualTo(App.EXIT_ERROR);
        assertThat(again.transcript()).endsWith("✘ Invoice 302 was already cancelled by 303: " + cancellation);

        // The corrected invoice for the same month replaces the cancelled invoice
        ScriptedConsole corrected = new ScriptedConsole("", "", "", "1", "30", "nachweis.pdf", "", "4500012345", "", "",
                "");
        assertThat(run(corrected)).as(corrected.transcript() + errors()).isEqualTo(App.EXIT_SUCCESS);
        assertThat(corrected.transcript())
                .contains("Does this invoice replace a cancelled invoice?\n"
                        + "  1) 302 of 02.11.2026, cancelled by 303 of 13.11.2026\n"
                        + "  2) No, a new independent invoice\n")
                .contains("Replaces                 302 of 02.11.2026 (cancelled by 303 of 13.11.2026)")
                .doesNotContain("⚠");
        assertThat(corrected.allAnswersUsed()).isTrue();
        Path replacement = home.resolve(
                "invoices/2026-11-13 Max Mustermann Beispielkunde Rechnung 304 für 2026-10.pdf");
        assertThat(MustangTestValidator.problems(Files.readAllBytes(replacement), "replacement.pdf")).isEmpty();
        assertThat(invoice).exists();
        assertThat(counter()).isEqualTo("305");

        // Another invoice for the month: the replaced invoice is only a note, the replacement is warned about
        ScriptedConsole another = new ScriptedConsole("", "", "", "");
        assertThat(run(another)).isEqualTo(App.EXIT_ABORTED);
        assertThat(another.transcript())
                .contains("ℹ Invoice 302 for 10/2026 was cancelled by 303 and replaced by 304.\n"
                        + "⚠ There is already an invoice for Beispielkunde for 10/2026:\n"
                        + "  " + replacement + "\n");
    }

    @Test
    void cancelOfANumberThatIsNotStoredIsAnError() {
        ScriptedConsole console = new ScriptedConsole();

        assertThat(run(console, "cancel", "302")).isEqualTo(App.EXIT_ERROR);
        assertThat(console.transcript()).startsWith("✘ Error: no invoice with number 302 found in ");
    }

    @Test
    void cancelDryRunKeepsTheCounter() throws Exception {
        createTimesheet();
        assertThat(run(answers())).isEqualTo(App.EXIT_SUCCESS);
        ScriptedConsole console = new ScriptedConsole("302", "", "", "");

        assertThat(run(console, "cancel", "--dry-run")).as(console.transcript() + errors()).isEqualTo(App.EXIT_SUCCESS);
        assertThat(home.resolve(
                "invoices/2026-11-13 Max Mustermann Beispielkunde Stornorechnung ENTWURF-303 für 2026-10-dry-run.pdf"))
                .exists();
        assertThat(counter()).isEqualTo("303");
    }

    @Test
    void abortingTheCancellationReturnsExitCode2() {
        ScriptedConsole console = new ScriptedConsole();

        assertThat(run(console, "cancel")).isEqualTo(App.EXIT_ABORTED);
        assertThat(console.transcript()).endsWith("Aborted, no cancellation was created.");
    }

    @Nested
    class Start {

        @Test
        void showsHelp() {
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run(console, "--help")).isEqualTo(App.EXIT_SUCCESS);
            assertThat(console.transcript())
                    .contains("E-Invoice Generator " + AppInfo.VERSION)
                    .contains("Usage: e-invoice-generator [cancel [<number>]] [--config <directory>]")
                    .contains("cancel [<number>]     cancel the invoice with this number completely")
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
        void showsHelpAlsoWithCancel() {
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run(console, "cancel", "302", "--help")).isEqualTo(App.EXIT_SUCCESS);
            assertThat(console.transcript()).contains("Usage: e-invoice-generator");
        }

        @Test
        void rejectsFurtherWordsAfterTheNumber() {
            assertThat(run(new ScriptedConsole(), "cancel", "302", "303")).isEqualTo(App.EXIT_ERROR);
            assertThat(errors()).contains("Unexpected argument: 303").contains("Usage:");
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
        void reportsAMissingConfigurationDirectory() {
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
                // the output is not checked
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
        assertThat(App.exitCode(Outcome.CREATED)).isEqualTo(App.EXIT_SUCCESS);
        assertThat(App.exitCode(Outcome.FAILED)).isEqualTo(App.EXIT_ERROR);
        assertThat(App.exitCode(Outcome.ABORTED)).isEqualTo(App.EXIT_ABORTED);
    }

    @Test
    void parsesTheCommandLine() {
        // absolute on every system; Path.of("/home/test") alone has no drive letter on Windows
        Path homeDir = Path.of("/home/test").toAbsolutePath();

        assertThat(App.parse(new String[0], homeDir))
                .isEqualTo(new App.Options(App.Command.RUN, homeDir.resolve("invoices/config"), false));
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

    /** The reason comes from the file system and differs between systems, so it is taken from there. */
    @Test
    void reportsAnInvalidConfigDirectory() {
        Path homeDir = Path.of("/home/test").toAbsolutePath();
        String reason = assertThrows(InvalidPathException.class, () -> Path.of("a\0b")).getReason();

        assertThatIllegalArgumentException()
                .isThrownBy(() -> App.parse(new String[] {"--config", "a\0b"}, homeDir))
                .withMessage("--config: invalid path \"a\0b\": " + reason);
    }

    @Test
    void parsesTheCancelCommand() {
        Path homeDir = Path.of("/home/test").toAbsolutePath();
        Path config = homeDir.resolve("invoices/config");

        assertThat(App.parse(new String[] {"cancel"}, homeDir))
                .isEqualTo(new App.Options(App.Command.CANCEL, config, false, null));
        assertThat(App.parse(new String[] {"cancel", "304"}, homeDir))
                .isEqualTo(new App.Options(App.Command.CANCEL, config, false, "304"));
        assertThat(App.parse(new String[] {"--config", "~/cfg", "cancel", "304"}, homeDir))
                .isEqualTo(new App.Options(App.Command.CANCEL, homeDir.resolve("cfg"), false, "304"));
        assertThat(App.parse(new String[] {"cancel", "--dry-run", "304", "--config", "~/cfg"}, homeDir))
                .isEqualTo(new App.Options(App.Command.CANCEL, homeDir.resolve("cfg"), true, "304"));
        assertThat(App.parse(new String[] {"cancel", "--version"}, homeDir).command()).isEqualTo(App.Command.VERSION);

        assertThatIllegalArgumentException().isThrownBy(() -> App.parse(new String[] {"cancel", "304", "305"}, homeDir))
                .withMessage("Unexpected argument: 305");
        assertThatIllegalArgumentException().isThrownBy(() -> App.parse(new String[] {"cancel", "R304"}, homeDir))
                .withMessage("Not an invoice number: R304");
        assertThatIllegalArgumentException().isThrownBy(() -> App.parse(new String[] {"304"}, homeDir))
                .withMessage("Unexpected argument: 304");
        assertThatIllegalArgumentException().isThrownBy(() -> App.parse(new String[] {"cancel", "cancel"}, homeDir))
                .withMessage("Not an invoice number: cancel");
        assertThatIllegalArgumentException().isThrownBy(() -> App.parse(new String[] {"stornieren"}, homeDir))
                .withMessage("Unexpected argument: stornieren");
    }
}
