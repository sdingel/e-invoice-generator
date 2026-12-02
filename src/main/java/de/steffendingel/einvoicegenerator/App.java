package de.steffendingel.einvoicegenerator;

import de.steffendingel.einvoicegenerator.archive.FileInvoiceArchive;
import de.steffendingel.einvoicegenerator.cli.CancellationDialog;
import de.steffendingel.einvoicegenerator.cli.Console;
import de.steffendingel.einvoicegenerator.cli.InteractiveDialog;
import de.steffendingel.einvoicegenerator.cli.JLineConsole;
import de.steffendingel.einvoicegenerator.config.ConfigException;
import de.steffendingel.einvoicegenerator.config.ConfigLoader;
import de.steffendingel.einvoicegenerator.config.HomePaths;
import de.steffendingel.einvoicegenerator.config.Settings;
import de.steffendingel.einvoicegenerator.einvoice.MustangValidator;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdInvoiceReader;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdXmlEmbedder;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdXmlGenerator;
import de.steffendingel.einvoicegenerator.html.FreemarkerHtmlRenderer;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.numbering.FileInvoiceNumberSource;
import de.steffendingel.einvoicegenerator.pdf.OpenHtmlToPdfConverter;
import de.steffendingel.einvoicegenerator.pdf.PdfBoxPageAppender;
import de.steffendingel.einvoicegenerator.pdf.PdfBoxTextVerifier;
import de.steffendingel.einvoicegenerator.pdf.VeraPdfValidator;

import com.openhtmltopdf.util.XRLog;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Entry point: reads the configuration, creates the implementations of the steps and starts the dialog.
 *
 * <p>Usage: {@code e-invoice-generator [cancel [<number>]] [--config <directory>] [--dry-run] [--help]
 * [--version]}; without {@code cancel} the invoice dialog starts, with it the cancellation dialog. The default
 * configuration directory is {@code ~/rechnungen/config}.
 */
public final class App {

    static final String DEFAULT_CONFIG_DIRECTORY = "rechnungen/config";

    /** Exit code: invoice or cancellation (or dry run) created, help or version shown. */
    static final int EXIT_SUCCESS = 0;
    /** Exit code: error (configuration, start, generation or a bug). */
    static final int EXIT_ERROR = 1;
    /** Exit code: aborted by the user. */
    static final int EXIT_ABORTED = 2;

    private static final String USAGE = """
            Usage: e-invoice-generator [cancel [<number>]] [--config <directory>] [--dry-run] [--help] [--version]

              cancel [<number>]     cancel the invoice with this number completely (asked if not given);
                                    create the corrected invoice afterwards without cancel
              --config <directory>  configuration directory with settings.yaml, customers.yaml and
                                    invoice-counter (default: ~/rechnungen/config)
              --dry-run             create the next invoice or cancellation for testing (e.g. a template):
                                    stored with the suffix -dry-run, the invoice counter is not changed
              --help                show this help
              --version             show the version
            """;

    /** What the command line asks for: the invoice dialog, the cancellation dialog, help or version. */
    enum Command { RUN, CANCEL, HELP, VERSION }

    /** The subcommand that starts the cancellation dialog. */
    static final String CANCEL = "cancel";

    /**
     * Parsed command line.
     *
     * @param invoiceNumber the number of the invoice to cancel, or {@code null} (always for other commands than
     *                      {@link Command#CANCEL})
     */
    record Options(Command command, Path configDirectory, boolean dryRun, String invoiceNumber) {

        Options(Command command, Path configDirectory, boolean dryRun) {
            this(command, configDirectory, dryRun, null);
        }
    }

    private App() {
    }

    public static void main(String[] args) {
        quietLibraryLogging();
        Path home = Path.of(System.getProperty("user.home"));
        int exitCode;
        try (JLineConsole console = new JLineConsole()) {
            exitCode = run(args, console, home, Path.of("").toAbsolutePath(), LocalDate.now(), System.err);
        } catch (IOException e) {
            System.err.println("Cannot open the terminal: " + e.getMessage());
            exitCode = EXIT_ERROR;
        }
        System.exit(exitCode);
    }

    /**
     * Runs the application; separated from {@link #main} for tests. Unexpected exceptions (bugs) are
     * reported with their type, message and stack trace.
     *
     * @return {@link #EXIT_SUCCESS}, {@link #EXIT_ERROR} or {@link #EXIT_ABORTED}
     */
    static int run(String[] args, Console console, Path home, Path workingDirectory, LocalDate today, PrintStream err) {
        try {
            return runChecked(args, console, home, workingDirectory, today, err);
        } catch (RuntimeException e) {
            err.println("Unexpected error: " + e);
            e.printStackTrace(err);
            return EXIT_ERROR;
        }
    }

    private static int runChecked(String[] args, Console console, Path home, Path workingDirectory, LocalDate today,
                                  PrintStream err) {
        Options options;
        try {
            options = parse(args, home);
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            err.print(USAGE);
            return EXIT_ERROR;
        }
        if (options.command() == Command.HELP) {
            console.println(AppInfo.nameAndVersion() + "\n\n" + USAGE);
            return EXIT_SUCCESS;
        }
        if (options.command() == Command.VERSION) {
            console.println(AppInfo.nameAndVersion() + "\n" + AppInfo.URL);
            return EXIT_SUCCESS;
        }
        Path configDirectory = options.configDirectory();

        Settings settings;
        List<Customer> customers;
        InvoiceService service;
        try {
            if (!Files.isDirectory(configDirectory)) {
                throw new ConfigException("configuration directory not found: " + configDirectory
                        + ". Examples are in the repository under examples/config/.");
            }
            ConfigLoader loader = new ConfigLoader(home);
            settings = loader.loadSettings(configDirectory.resolve("settings.yaml"));
            customers = loader.loadCustomers(configDirectory.resolve("customers.yaml"));
            service = createService(settings);
        } catch (ConfigException e) {
            err.println("Configuration: " + e.getMessage());
            return EXIT_ERROR;
        } catch (IOException | IllegalArgumentException e) {
            err.println("Cannot start: " + e.getMessage());
            return EXIT_ERROR;
        }
        if (options.command() == Command.CANCEL) {
            return exitCode(new CancellationDialog(service, customers, console, today, settings.invoiceFormat(),
                    options.invoiceNumber(), options.dryRun()).run());
        }
        return exitCode(new InteractiveDialog(service, customers, console, today, workingDirectory, home,
                settings.invoiceFormat(), settings.timesheetLabel(), options.dryRun()).run());
    }

    /** The exit code for how the dialog ended. */
    static int exitCode(InteractiveDialog.Outcome outcome) {
        return switch (outcome) {
            case CREATED -> EXIT_SUCCESS;
            case FAILED -> EXIT_ERROR;
            case ABORTED -> EXIT_ABORTED;
        };
    }

    /** Creates the implementations of all steps; fails early, e.g. on a missing font or counter file. */
    static InvoiceService createService(Settings settings) throws IOException {
        FileInvoiceNumberSource numbers = new FileInvoiceNumberSource(settings.counterFile());
        numbers.peekNext(); // missing or invalid counter file: report now, not after all the questions
        Path templateDirectory = settings.templateFile().map(Path::getParent).orElse(null);
        return new InvoiceService(
                numbers,
                new InvoiceCalculator(settings.seller(), settings.invoiceFormat(), settings.paymentNote(),
                        settings.cancellationNote(), settings.vatRate(), settings.currency()),
                new FreemarkerHtmlRenderer(settings.template(), settings.logo(), settings.invoiceFormat()),
                new OpenHtmlToPdfConverter(templateDirectory),
                new PdfBoxTextVerifier(),
                settings.invoiceFormat(),
                new PdfBoxPageAppender(),
                new VeraPdfValidator(),
                new ZugferdXmlGenerator(),
                new ZugferdXmlEmbedder(),
                new MustangValidator(),
                new FileInvoiceArchive(settings.outputDir(), settings.fileNameTemplate(),
                        settings.cancellationFileNameTemplate()),
                new ZugferdInvoiceReader());
    }

    /**
     * Parses the command line; {@code --help} and {@code --version} end the parsing. Options may come before or
     * after {@code cancel}; the only word after {@code cancel} that is not an option is the invoice number.
     */
    static Options parse(String[] args, Path home) {
        Path directory = home.resolve(DEFAULT_CONFIG_DIRECTORY);
        boolean dryRun = false;
        boolean cancel = false;
        String number = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--help", "-h" -> {
                    return new Options(Command.HELP, null, false);
                }
                case "--version" -> {
                    return new Options(Command.VERSION, null, false);
                }
                case "--config" -> {
                    if (i + 1 >= args.length) {
                        throw new IllegalArgumentException("--config needs a directory.");
                    }
                    // "~" is expanded here because not every shell does it (e.g. cmd.exe)
                    directory = HomePaths.resolve(args[++i], home, Path.of(""));
                }
                case "--dry-run" -> dryRun = true;
                default -> {
                    String word = args[i];
                    if (word.startsWith("-")) {
                        throw new IllegalArgumentException("Unknown option: " + word);
                    }
                    if (!cancel && word.equals(CANCEL)) {
                        cancel = true;
                    } else if (cancel && number == null) {
                        if (!CancellationDialog.isNumber(word)) {
                            throw new IllegalArgumentException("Not an invoice number: " + word);
                        }
                        number = word;
                    } else {
                        throw new IllegalArgumentException("Unexpected argument: " + word);
                    }
                }
            }
        }
        return new Options(cancel ? Command.CANCEL : Command.RUN, directory.toAbsolutePath().normalize(), dryRun,
                number);
    }

    /**
     * openhtmltopdf and veraPDF log a lot via java.util.logging (Mustang via SLF4J, silenced by slf4j-nop).
     * The tool reports problems itself, so only severe messages are kept.
     */
    static void quietLibraryLogging() {
        XRLog.setLoggingEnabled(false);
        Logger root = Logger.getLogger("");
        root.setLevel(Level.SEVERE);
        for (var handler : root.getHandlers()) {
            handler.setLevel(Level.SEVERE);
        }
    }
}
