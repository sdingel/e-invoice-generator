package de.steffendingel.einvoicegenerator.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.business.CancellationNote;
import de.steffendingel.einvoicegenerator.business.ConfiguredReferences;
import de.steffendingel.einvoicegenerator.business.Customer;
import de.steffendingel.einvoicegenerator.business.InvoiceFactory;
import de.steffendingel.einvoicegenerator.business.InvoiceService;
import de.steffendingel.einvoicegenerator.business.PaymentNote;
import de.steffendingel.einvoicegenerator.business.PaymentReference;
import de.steffendingel.einvoicegenerator.business.ReplacementNote;
import de.steffendingel.einvoicegenerator.business.TimesheetLabel;
import de.steffendingel.einvoicegenerator.business.TimesheetSelection;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.zugferd.BankAccount;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigLoaderTest {

    private static final Path EXAMPLES = Path.of("examples", "config");

    @TempDir
    Path home;

    @TempDir
    Path configDir;

    private ConfigLoader loader() {
        return new ConfigLoader(home);
    }

    private Path write(String fileName, String yaml) throws IOException {
        return Files.writeString(configDir.resolve(fileName), yaml);
    }

    private static final String SELLER = """
            seller:
              name: Max Mustermann
              address: { street: Musterstraße 1, zip: "12345", city: Musterstadt, country: DE }
              vatId: DE123456789
              iban: DE89370400440532013000
              email: max@example.com
            """;

    private static final String CUSTOMER = """
            customers:
              - id: beispiel
                name: Beispiel GmbH
                address: { street: Beispielweg 2, zip: "54321", city: Beispielstadt, country: DE }
                customerNumber: "10001"
                hourlyRate: 95.00
                paymentTermDays: 30
                itemName: Beratung
            """;

    @Nested
    class Examples {

        @Test
        void exampleSettingsAreValid() throws Exception {
            Settings settings = loader().loadSettings(EXAMPLES.resolve("settings.yaml"));

            Seller seller = settings.invoiceFactory().seller();
            assertThat(seller.name()).isEqualTo("Max Mustermann");
            assertThat(seller.address().zip()).isEqualTo("12345");
            assertThat(seller.vatId()).isEqualTo("DE123456789");
            assertThat(seller.taxNumber()).isNull();
            assertThat(seller.iban()).isEqualTo("DE89370400440532013000");
            assertThat(seller.phone()).isEqualTo("+49 000 0000000");
            assertThat(settings.archive().directory()).isEqualTo(home.resolve("invoices").toAbsolutePath());
            assertThat(settings.zugferd().logo()).isNull();
            assertThat(settings.zugferd().template()).isNull();
            assertThat(settings.zugferd().bankAccount()).isEqualTo(BankAccount.of(seller));
            assertThat(settings.archive().fileNameTemplate())
                    .isEqualTo("{invoiceDate} {sellerName} {customerShortName} Rechnung {number} für {period}.pdf");
            assertThat(settings.archive().cancellationFileNameTemplate())
                    .isEqualTo("{invoiceDate} {sellerName} {customerShortName} Stornorechnung {number} für {period}.pdf");
            assertThat(settings.displayFormat()).hasToString(DisplayFormat.defaults().toString());
            assertThat(settings.invoiceFactory().paymentNote()).isEqualTo(new PaymentNote(PaymentNote.DEFAULT));
            assertThat(settings.invoiceFactory().paymentReference())
                    .isEqualTo(new PaymentReference(PaymentReference.DEFAULT));
            assertThat(settings.invoiceFactory().cancellationNote()).isEqualTo(new CancellationNote(CancellationNote.DEFAULT));
            assertThat(settings.invoiceFactory().replacementNote())
                    .isEqualTo(new ReplacementNote(ReplacementNote.DEFAULT));
            assertThat(settings.invoiceFactory().timesheetLabel()).isEqualTo(new TimesheetLabel(TimesheetLabel.DEFAULT));
            assertThat(settings.invoiceFactory().vatRate()).isEqualByComparingTo("19");
            assertThat(settings.invoiceFactory().currency()).isEqualTo("EUR");
            assertThat(settings.invoiceNumbers().file()).isEqualTo(EXAMPLES.resolve("invoice-counter").toAbsolutePath());
            assertThat(settings.dryRunPrefix()).isEqualTo(InvoiceService.DEFAULT_DRY_RUN_PREFIX).isEqualTo("ENTWURF-");
            assertThat(settings.timesheetDir()).isNull();
        }

        @Test
        void exampleCustomersAreValid() throws Exception {
            List<Customer> customers = loader().loadCustomers(EXAMPLES.resolve("customers.yaml"));

            assertThat(customers).extracting(Customer::id).containsExactly("beispiel", "muster");
            Customer first = customers.get(0);
            assertThat(first.shortName()).isEqualTo("Beispielkunde");
            assertThat(first.hourlyRate()).isEqualByComparingTo("95.00");
            assertThat(first.paymentTermDays()).isEqualTo(30);
            assertThat(first.customerNumber()).isEqualTo("10001");
            assertThat(first.contact()).isEqualTo("Erika Musterfrau");
            assertThat(first.email()).isEqualTo("buchhaltung@example.com");
            assertThat(first.itemName()).isEqualTo("Beratungs- und Entwicklungsleistungen");
            assertThat(first.references())
                    .isEqualTo(new ConfiguredReferences("Vertrag vom 15.01.2026", ConfiguredReferences.ASK, "ABC-123", "70001234"));
            Customer second = customers.get(1);
            assertThat(second.address().zip()).isEqualTo("01067");
            assertThat(second.hourlyRate()).isEqualByComparingTo("110");
            assertThat(second.customerNumber()).isEqualTo("10027");
            assertThat(second.contact()).isNull();
            assertThat(second.email()).isNull();
            assertThat(second.shortName()).isEqualTo("Muster AG"); // defaults to the name
            assertThat(second.references()).isEqualTo(ConfiguredReferences.NONE);
            assertThat(first.timesheet()).isEqualTo(TimesheetSelection.NONE);
            assertThat(second.timesheet()).isEqualTo(new TimesheetSelection(
                    home.resolve("Timesheets/muster").toAbsolutePath().toString(), "Stundennachweis*{from:yyyy-MM}*.pdf",
                    List.of("Muster AG", "{from:MMMM yyyy}"), "Insgesamt Gebucht: {hours}", "de", null));
        }
    }

    @Nested
    class Trimming {

        @Test
        void trimsTheTextsOfTheSettings() throws Exception {
            Path file = write("settings.yaml", """
                    seller:
                      name: "  Max Mustermann "
                      address: { street: " Musterstraße 1", zip: " 12345 ", city: Musterstadt, country: " DE " }
                      vatId: " DE123456789 "
                      iban: " DE89370400440532013000 "
                      email: " max@example.com "
                    outputDir: " out "
                    fileName: " Rechnung {number}.pdf "
                    paymentNote: " Zahlbar bis {dueDate}. "
                    currency: " EUR "
                    displayFormat:
                      date: " yyyy-MM-dd "
                    """);

            Settings settings = loader().loadSettings(file);

            Seller seller = settings.invoiceFactory().seller();
            assertThat(seller.name()).isEqualTo("Max Mustermann");
            assertThat(seller.address().street()).isEqualTo("Musterstraße 1");
            assertThat(seller.address().zip()).isEqualTo("12345");
            assertThat(seller.address().country()).isEqualTo("DE");
            assertThat(seller.vatId()).isEqualTo("DE123456789");
            assertThat(seller.iban()).isEqualTo("DE89370400440532013000");
            assertThat(seller.email()).isEqualTo("max@example.com");
            assertThat(settings.archive().directory()).isEqualTo(configDir.resolve("out").toAbsolutePath());
            assertThat(settings.archive().fileNameTemplate()).isEqualTo("Rechnung {number}.pdf");
            assertThat(settings.invoiceFactory().paymentNote()).hasToString("Zahlbar bis {dueDate}.");
            assertThat(settings.invoiceFactory().currency()).isEqualTo("EUR");
            assertThat(settings.displayFormat().date(LocalDate.of(2026, 11, 2))).isEqualTo("2026-11-02");
        }

        @Test
        void trimsTheTextsOfTheCustomers() throws Exception {
            Path file = write("customers.yaml", """
                    customers:
                      - id: " beispiel "
                        name: " Beispiel GmbH "
                        address: { street: Beispielweg 2, zip: "54321", city: " Beispielstadt ", country: DE }
                        customerNumber: " 10001 "
                        contact: " Erika Musterfrau "
                        hourlyRate: 95.00
                        paymentTermDays: 30
                        itemName: " Beratung "
                        references:
                          orderNumber: "  4500012345 "
                          buyerReference: " <ask> "
                    """);

            Customer customer = loader().loadCustomers(file).get(0);

            assertThat(customer.id()).isEqualTo("beispiel");
            assertThat(customer.name()).isEqualTo("Beispiel GmbH");
            assertThat(customer.address().city()).isEqualTo("Beispielstadt");
            assertThat(customer.customerNumber()).isEqualTo("10001");
            assertThat(customer.contact()).isEqualTo("Erika Musterfrau");
            assertThat(customer.itemName()).isEqualTo("Beratung");
            assertThat(customer.references())
                    .isEqualTo(new ConfiguredReferences(null, "4500012345", ConfiguredReferences.ASK, null));
        }

        @Test
        void keepsASpaceAsGroupingSeparator() throws Exception {
            Path file = write("settings.yaml", SELLER + "outputDir: out\n"
                    + "displayFormat:\n"
                    + "  decimalSeparator: \",\"\n"
                    + "  groupingSeparator: \" \"\n");

            DisplayFormat format = loader().loadSettings(file).displayFormat();

            assertThat(format.money(new BigDecimal("1234.50"))).isEqualTo("1 234,50 €");
        }
    }

    @Nested
    class Paths {

        @Test
        void resolvesRelativePathsAgainstTheSettingsFile() throws Exception {
            Files.writeString(configDir.resolve("logo.svg"), "<svg/>");
            Path file = write("settings.yaml", SELLER + "outputDir: out\nlogo: logo.svg\n");

            Settings settings = loader().loadSettings(file);

            assertThat(settings.archive().directory()).isEqualTo(configDir.resolve("out").toAbsolutePath());
            assertThat(settings.zugferd().logo()).isEqualTo(configDir.resolve("logo.svg").toAbsolutePath());
            assertThat(settings.invoiceFactory().seller().phone()).isNull(); // optional, SELLER has none
        }

        @Test
        void resolvesTildeToTheHomeDirectory() throws Exception {
            Files.createDirectories(home.resolve("config"));
            Files.writeString(home.resolve("config/invoice.ftlh"), "<html/>");
            // A bare "~" would mean null in YAML, so "~/" is used for the home directory itself
            Path file = write("settings.yaml", SELLER + "outputDir: ~/\ntemplate: ~/config/invoice.ftlh\n");

            Settings settings = loader().loadSettings(file);

            assertThat(settings.archive().directory()).isEqualTo(home.toAbsolutePath());
            assertThat(settings.zugferd().template()).isEqualTo(home.resolve("config/invoice.ftlh").toAbsolutePath());
        }

        @Test
        void resolvesTheWindowsSpellingOfTheTildeOnEverySystem() throws Exception {
            Path file = write("settings.yaml", SELLER + "outputDir: ~\\invoices\n");

            assertThat(loader().loadSettings(file).archive().directory()).isEqualTo(home.resolve("invoices").toAbsolutePath());
        }

        @Test
        void fileNameTemplatesAreOptionalAndCounterFileIsNextToTheSettings() throws Exception {
            Path file = write("settings.yaml", SELLER + "outputDir: out\n");

            Settings settings = loader().loadSettings(file);

            assertThat(settings.archive().fileNameTemplate())
                    .isEqualTo("{invoiceDate} {sellerName} {customerShortName} Rechnung {number} für {period}.pdf");
            assertThat(settings.archive().cancellationFileNameTemplate())
                    .isEqualTo("{invoiceDate} {sellerName} {customerShortName} Stornorechnung {number} für {period}.pdf");
            assertThat(settings.invoiceFactory().cancellationNote()).isEqualTo(new CancellationNote(CancellationNote.DEFAULT));
            assertThat(settings.displayFormat()).isSameAs(DisplayFormat.defaults());
            assertThat(settings.invoiceFactory().paymentNote()).isEqualTo(new PaymentNote(PaymentNote.DEFAULT));
            assertThat(settings.invoiceFactory().timesheetLabel()).isEqualTo(new TimesheetLabel(TimesheetLabel.DEFAULT));
            assertThat(settings.invoiceFactory().vatRate()).isEqualByComparingTo("19");
            assertThat(settings.invoiceFactory().currency()).isEqualTo("EUR");
            assertThat(settings.invoiceNumbers().file()).isEqualTo(configDir.resolve("invoice-counter").toAbsolutePath());
        }

        @Test
        void reportsAnOutputDirThatIsAFileAndAnInvalidFileNameTemplate() throws IOException {
            Files.writeString(configDir.resolve("out"), "a file");
            Path outputDirIsAFile = write("file.yaml", SELLER + "outputDir: out\n");
            Path invalidTemplate = write("template.yaml", SELLER + "outputDir: dir\nfileName: \"Rechnung.pdf\"\n");

            assertThatThrownBy(() -> loader().loadSettings(outputDirIsAFile))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("file.yaml: the invoice directory is a file, not a directory");
            assertThatThrownBy(() -> loader().loadSettings(invalidTemplate))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("template.yaml: file name template must contain {number}");
        }

        @Test
        void reportsAMissingLogoOrTemplate() throws IOException {
            Path file = write("settings.yaml", SELLER + "outputDir: out\nlogo: missing.svg\n");

            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("logo not found")
                    .hasMessageContaining("missing.svg");
        }

        /**
         * E.g. "|" on Windows; the NUL character is invalid on every system (on Linux the only one). The reason
         * comes from the file system and differs between systems, so it is taken from there.
         */
        @ParameterizedTest
        @ValueSource(strings = {"outputDir", "logo", "template"})
        void reportsAnInvalidPathWithItsKey(String key) throws IOException {
            String settings = SELLER + (key.equals("outputDir") ? "" : "outputDir: out\n") + key + ": \"a\\0b\"\n";
            Path file = write("settings.yaml", settings);
            String reason = assertThrows(InvalidPathException.class, () -> configDir.resolve("a\0b")).getReason();

            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessage(file + ": " + key + ": invalid path \"a\0b\": " + reason);
        }

        @Test
        void requiresTheOutputDirectory() throws IOException {
            Path file = write("settings.yaml", SELLER);

            assertThatThrownBy(() -> loader().loadSettings(file)).hasMessageContaining("\"outputDir\" is missing");
        }
    }

    @Nested
    class Errors {

        @Test
        void reportsTyposInRequiredKeysAsMissingKey() throws IOException {
            Path file = write("customers.yaml", CUSTOMER.replace("hourlyRate:", "hourlyRat:"));

            assertThatThrownBy(() -> loader().loadCustomers(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("customers.yaml")
                    .hasMessageContaining("customers[0]: hourlyRate must not be null");
        }

        @Test
        void reportsTyposInOptionalAndNestedKeys() throws IOException {
            Path optional = write("optional.yaml", CUSTOMER + "    emial: x@example.com\n");

            assertThatThrownBy(() -> loader().loadCustomers(optional))
                    .hasMessageContaining("customers[0].emial: Unrecognized field \"emial\"");
        }

        @Test
        void readsTheTimesheetLabel() throws Exception {
            Path file = write("settings.yaml", SELLER + "outputDir: out\ntimesheetLabel: \"Nachweis {period}\"\n");

            assertThat(loader().loadSettings(file).invoiceFactory().timesheetLabel()).hasToString("Nachweis {period}");
        }

        @Test
        void readsTheCancellationNoteAndFileName() throws Exception {
            Path file = write("settings.yaml", SELLER + "outputDir: out\n"
                    + "cancellationNote: \"Storno zu Rechnung {precedingInvoiceNumber}.\"\n"
                    + "cancellationFileName: \"Storno {number}.pdf\"\n");

            Settings settings = loader().loadSettings(file);

            assertThat(settings.invoiceFactory().cancellationNote()).hasToString("Storno zu Rechnung {precedingInvoiceNumber}.");
            assertThat(settings.archive().cancellationFileNameTemplate()).isEqualTo("Storno {number}.pdf");
        }

        @Test
        void readsTheReplacementNote() throws Exception {
            Path file = write("settings.yaml", SELLER + "outputDir: out\n"
                    + "replacementNote: \"Ersetzt {precedingInvoiceNumber} (Storno {cancellationNumber}).\"\n");

            assertThat(loader().loadSettings(file).invoiceFactory().replacementNote())
                    .hasToString("Ersetzt {precedingInvoiceNumber} (Storno {cancellationNumber}).");
        }

        @Test
        void reportsAnInvalidReplacementNote() throws IOException {
            Path file = write("settings.yaml", SELLER + "outputDir: out\nreplacementNote: \"Bis {dueDate}\"\n");

            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("settings.yaml: replacementNote: unknown placeholder in replacement note:"
                            + " {dueDate}");
        }

        @Test
        void reportsAnInvalidCancellationNote() throws IOException {
            Path file = write("settings.yaml", SELLER + "outputDir: out\ncancellationNote: \"Bis {dueDate}\"\n");

            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("settings.yaml: cancellationNote: unknown placeholder in cancellation note:"
                            + " {dueDate}");
        }

        @Test
        void readsThePaymentNoteAndTheDisplayFormat() throws Exception {
            Path file = write("settings.yaml", SELLER + "outputDir: out\n"
                    + "paymentNote: \"Payable by {dueDate} ({paymentTermDays} days).\"\n"
                    + "displayFormat:\n"
                    + "  date: yyyy-MM-dd\n"
                    + "  money: \"€ #,##0.00\"\n"
                    + "  decimalSeparator: \".\"\n"
                    + "  groupingSeparator: \",\"\n");

            Settings settings = loader().loadSettings(file);

            assertThat(settings.invoiceFactory().paymentNote()).hasToString("Payable by {dueDate} ({paymentTermDays} days).");
            DisplayFormat format = settings.displayFormat();
            assertThat(format.date(LocalDate.of(2026, 11, 2))).isEqualTo("2026-11-02");
            assertThat(format.money(new BigDecimal("3562.50"))).isEqualTo("€ 3,562.50");
            assertThat(format.shortDate(LocalDate.of(2026, 11, 2))).isEqualTo("02.11.26"); // default
        }

        @Test
        void reportsAnInvalidDisplayFormat() throws IOException {
            Path money = write("money.yaml", SELLER + "outputDir: out\ndisplayFormat:\n  money: \"#,##0 €\"\n");
            Path typo = write("typo.yaml", SELLER + "outputDir: out\ndisplayFormat:\n  monney: \"#,##0.00\"\n");

            assertThatThrownBy(() -> loader().loadSettings(money))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("money.yaml: displayFormat.money: the pattern must have exactly two decimals");
            assertThatThrownBy(() -> loader().loadSettings(typo))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("displayFormat.monney: Unrecognized field \"monney\"");
        }

        @Test
        void usesNineteenPercentVatWhenTheRateIsMissingOrEmpty() throws Exception {
            Path missing = write("missing.yaml", SELLER + "outputDir: out\n");
            Path empty = write("empty.yaml", SELLER + "outputDir: out\nvatRate:\n");

            assertThat(loader().loadSettings(missing).invoiceFactory().vatRate()).isEqualTo(new BigDecimal("19"));
            assertThat(loader().loadSettings(empty).invoiceFactory().vatRate()).isEqualTo(new BigDecimal("19"));
        }

        @ParameterizedTest(name = "vatRate: {0} → {1}")
        @CsvSource({
                "7,      7",
                "7.5,    7.5",
                "19.00,  19",       // trailing zeros are removed
                "20,     20",
                "0.01,   0.01",
                "99.99,  99.99",
                "'\"7\"', 7",       // quoted: also accepted
        })
        void readsTheVatRate(String value, String expected) throws Exception {
            Path file = write("settings.yaml", SELLER + "outputDir: out\nvatRate: " + value + "\n");

            assertThat(loader().loadSettings(file).invoiceFactory().vatRate()).isEqualTo(new BigDecimal(expected));
        }

        @ParameterizedTest(name = "vatRate: {0}")
        @CsvSource(delimiter = '|', value = {
                "0       | vatRate must be greater than 0 and less than 100 (in percent, e.g. 19): 0",
                "-7      | vatRate must be greater than 0 and less than 100 (in percent, e.g. 19): -7",
                "100     | vatRate must be greater than 0 and less than 100 (in percent, e.g. 19): 100",
                "7.555   | vatRate must have at most two decimals: 7.555",
                "7,5     | vatRate: must be a number with \".\" as decimal separator, e.g. 7.5: 7,5",
                "neunzehn| vatRate: must be a number with \".\" as decimal separator, e.g. 7.5: neunzehn",
        })
        void rejectsAnInvalidVatRate(String value, String message) throws IOException {
            Path file = write("settings.yaml", SELLER + "outputDir: out\nvatRate: " + value + "\n");
            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("settings.yaml: " + message);
        }

        @Test
        void usesEuroWhenTheCurrencyIsMissingOrEmpty() throws Exception {
            Path missing = write("missing.yaml", SELLER + "outputDir: out\n");
            Path empty = write("empty.yaml", SELLER + "outputDir: out\ncurrency:\n");
            Path blank = write("blank.yaml", SELLER + "outputDir: out\ncurrency: \" \"\n");

            assertThat(loader().loadSettings(missing).invoiceFactory().currency()).isEqualTo(InvoiceFactory.DEFAULT_CURRENCY).isEqualTo("EUR");
            assertThat(loader().loadSettings(empty).invoiceFactory().currency()).isEqualTo("EUR");
            assertThat(loader().loadSettings(blank).invoiceFactory().currency()).isEqualTo("EUR");
        }

        @ParameterizedTest(name = "currency: {0}")
        @CsvSource({
                "EUR,     EUR",
                "DKK,     DKK",
                "CHF,     CHF",
                "USD,     USD",
                "'\"SEK\"', SEK",   // quoted: also accepted
        })
        void readsTheCurrency(String value, String expected) throws Exception {
            Path file = write("settings.yaml", SELLER + "outputDir: out\ncurrency: " + value + "\n");

            assertThat(loader().loadSettings(file).invoiceFactory().currency()).isEqualTo(expected);
        }

        @ParameterizedTest(name = "currency: {0}")
        @CsvSource(delimiter = '|', value = {
                "dkk  | currency must be an ISO 4217 code of three uppercase letters like \"EUR\": dkk",
                "Dkk  | currency must be an ISO 4217 code of three uppercase letters like \"EUR\": Dkk",
                "EURO | currency must be an ISO 4217 code of three uppercase letters like \"EUR\": EURO",
                "€    | currency must be an ISO 4217 code of three uppercase letters like \"EUR\": €",
                "ABC  | currency is not a known ISO 4217 code: ABC",
                "JPY  | currency must have exactly two decimals (minor units), but it has none: JPY",
                "ISK  | currency must have exactly two decimals (minor units), but it has none: ISK",
                "KWD  | currency must have exactly two decimals (minor units), but it has 3: KWD",
                "XAU  | currency must have exactly two decimals (minor units), but none are defined for it"
                        + " (not a real currency): XAU",
                "XXX  | currency must have exactly two decimals (minor units), but none are defined for it"
                        + " (not a real currency): XXX",
        })
        void rejectsAnInvalidCurrency(String value, String message) throws IOException {
            Path file = write("settings.yaml", SELLER + "outputDir: out\ncurrency: " + value + "\n");
            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("settings.yaml: " + message);
        }

        @Test
        void rejectsAVatRateThatTheVatRateFormatCannotShow() throws Exception {
            Path tooPrecise = write("precise.yaml", SELLER + "outputDir: out\nvatRate: 7.5\n"
                    + "displayFormat:\n  vatRate: \"0 %\"\n");
            Path fits = write("fits.yaml", SELLER + "outputDir: out\nvatRate: 7\n"
                    + "displayFormat:\n  vatRate: \"0 %\"\n");

            assertThatThrownBy(() -> loader().loadSettings(tooPrecise))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("precise.yaml: vatRate 7.5 cannot be shown with displayFormat.vatRate:"
                            + " VAT rate 7.5 has more decimals than the pattern \"0 %\" shows");
            Settings settings = loader().loadSettings(fits);
            assertThat(settings.displayFormat().vatRate(settings.invoiceFactory().vatRate())).isEqualTo("7 %");
        }

        @Test
        void readsThePaymentReference() throws Exception {
            Path configured = write("configured.yaml", SELLER + "outputDir: out\n"
                    + "paymentReference: \" RE {invoiceNumber} \"\n");
            Path missing = write("missing.yaml", SELLER + "outputDir: out\n");

            assertThat(loader().loadSettings(configured).invoiceFactory().paymentReference())
                    .hasToString("RE {invoiceNumber}");
            assertThat(loader().loadSettings(missing).invoiceFactory().paymentReference())
                    .isEqualTo(new PaymentReference(PaymentReference.DEFAULT));
        }

        @Test
        void reportsAnInvalidPaymentReference() throws IOException {
            Path file = write("settings.yaml", SELLER + "outputDir: out\npaymentReference: \"Rechnung {number}\"\n");

            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("settings.yaml: paymentReference: unknown placeholder in payment reference:"
                            + " {number}");
        }

        @Test
        void readsTheDryRunPrefix() throws Exception {
            Path configured = write("configured.yaml", SELLER + "outputDir: out\ndryRunPrefix: \"TEST_\"\n");
            Path trimmed = write("trimmed.yaml", SELLER + "outputDir: out\ndryRunPrefix: \"ENTWURF \"\n");
            Path missing = write("missing.yaml", SELLER + "outputDir: out\ndryRunPrefix:\n");

            assertThat(loader().loadSettings(configured).dryRunPrefix()).isEqualTo("TEST_");
            // trimmed like every value, so the separator cannot be a space
            assertThat(loader().loadSettings(trimmed).dryRunPrefix()).isEqualTo("ENTWURF");
            assertThat(loader().loadSettings(missing).dryRunPrefix()).isEqualTo("ENTWURF-");
        }

        @ParameterizedTest
        @ValueSource(strings = {"\"\"", "\"  \""})
        void rejectsABlankDryRunPrefix(String value) throws IOException {
            Path file = write("settings.yaml", SELLER + "outputDir: out\ndryRunPrefix: " + value + "\n");

            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageEndingWith("settings.yaml: dryRunPrefix must not be blank, so that a dry run is always"
                            + " recognizable (leave the key out for the default \"ENTWURF-\")");
        }

        @Test
        void reportsAnInvalidPaymentNote() throws IOException {
            Path file = write("settings.yaml", SELLER + "outputDir: out\npaymentNote: \"Bis {dueDate:dd.MM.}\"\n");

            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("paymentNote: unknown placeholder in payment note: {dueDate:dd.MM.}");
        }

        @Test
        void reportsAnInvalidTimesheetLabel() throws IOException {
            Path unknown = write("unknown.yaml", SELLER + "outputDir: out\ntimesheetLabel: \"Nachweis {month}\"\n");
            Path blank = write("blank.yaml", SELLER + "outputDir: out\ntimesheetLabel: \" \"\n");

            assertThatThrownBy(() -> loader().loadSettings(unknown))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("unknown.yaml: timesheetLabel: unknown placeholder in timesheet label: {month}");
            assertThatThrownBy(() -> loader().loadSettings(blank))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("timesheetLabel: timesheet label must not be blank");
        }

        @Test
        void requiresTheCustomerNumberInQuotes() throws IOException {
            Path missing = write("customers.yaml", CUSTOMER.replace("    customerNumber: \"10001\"\n", ""));
            assertThatThrownBy(() -> loader().loadCustomers(missing))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("customers[0]: customerNumber must not be null");

            Path unquoted = write("customers.yaml", CUSTOMER.replace("\"10001\"", "10001"));
            assertThatThrownBy(() -> loader().loadCustomers(unquoted))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("customers[0].customerNumber: text must be in quotes");
        }

        @Test
        void theFreeFieldsAndTheVatIdOfTheCustomerAreGone() throws IOException {
            Path fields = write("customers.yaml", CUSTOMER + "    fields:\n      ansprechpartner: \"Erika\"\n");
            assertThatThrownBy(() -> loader().loadCustomers(fields))
                    .hasMessageContaining("customers[0].fields: Unrecognized field \"fields\"");

            Path vatId = write("customers.yaml", CUSTOMER + "    vatId: DE987654321\n");
            assertThatThrownBy(() -> loader().loadCustomers(vatId))
                    .hasMessageContaining("customers[0].vatId: Unrecognized field \"vatId\"");
        }

        @Test
        void readsReferencesWithAsk() throws Exception {
            Path file = write("customers.yaml", CUSTOMER
                    + "    references:\n      orderNumber: \"4500012345\"\n      buyerReference: <ask>\n");

            assertThat(loader().loadCustomers(file).get(0).references())
                    .isEqualTo(new ConfiguredReferences(null, "4500012345", ConfiguredReferences.ASK, null));
        }

        @Test
        void reportsTyposInTheReferences() throws IOException {
            Path file = write("customers.yaml", CUSTOMER + "    references:\n      orderNo: \"4500012345\"\n");

            assertThatThrownBy(() -> loader().loadCustomers(file))
                    .hasMessageContaining("customers[0].references.orderNo: Unrecognized field \"orderNo\"");
        }

        @Test
        void rejectsAnUnquotedNumberAsReference() throws IOException {
            Path file = write("customers.yaml", CUSTOMER + "    references:\n      supplierNumber: 0070001234\n");

            assertThatThrownBy(() -> loader().loadCustomers(file))
                    .hasMessageContaining("customers[0].references.supplierNumber: text must be in quotes");
        }

        @Test
        void doesNotTurnAMissingPaymentTermIntoZero() throws IOException {
            Path file = write("customers.yaml", CUSTOMER.replace("    paymentTermDays: 30\n", ""));

            assertThatThrownBy(() -> loader().loadCustomers(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("paymentTermDays");
        }

        @Test
        void rejectsAFloatingPointNumberForThePaymentTerm() throws IOException {
            Path file = write("customers.yaml", CUSTOMER.replace("paymentTermDays: 30", "paymentTermDays: 14.7"));

            assertThatThrownBy(() -> loader().loadCustomers(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("customers[0].paymentTermDays: must be a whole number (line 7)");
        }

        @Test
        void rejectsInvalidCustomerIds() throws IOException {
            Path file = write("customers.yaml", CUSTOMER.replace("id: beispiel", "id: \"2\""));

            assertThatThrownBy(() -> loader().loadCustomers(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("customers[0]: id must consist of lowercase letters, digits and hyphens");
        }

        @Test
        void rejectsAnIbanWithWrongCheckDigits() throws IOException {
            Path file = write("settings.yaml", SELLER.replace("DE89370400440532013000", "DE89370400440532013001")
                    + "outputDir: out\n");

            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("seller")
                    .hasMessageContaining("iban has wrong check digits");
        }

        @Test
        void requiresAnIbanOfTheSeller() throws IOException {
            // optional in the model only because a cancellation has no bank details
            Path file = write("settings.yaml", SELLER.replace("  iban: DE89370400440532013000\n", "")
                    + "outputDir: out\n");

            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageEndingWith("settings.yaml: seller.iban is missing");
        }

        @Test
        void rejectsImplausibleEmailsOfSellerAndCustomer() throws IOException {
            Path settings = write("settings.yaml", SELLER.replace("max@example.com", "max@example")
                    + "outputDir: out\n");
            Path customers = write("customers.yaml", CUSTOMER + "    email: buchhaltung.example.com\n");

            assertThatThrownBy(() -> loader().loadSettings(settings))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("seller")
                    .hasMessageContaining("email is not a plausible e-mail address");
            assertThatThrownBy(() -> loader().loadCustomers(customers))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("customers[0]")
                    .hasMessageContaining("email is not a plausible e-mail address");
        }

        @Test
        void requiresQuotedZipCodes() throws IOException {
            Path file = write("customers.yaml", CUSTOMER.replace("zip: \"54321\"", "zip: 54321"));

            assertThatThrownBy(() -> loader().loadCustomers(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("customers[0].address.zip: text must be in quotes");
        }

        @Test
        void passesOnValidationErrorsOfTheModel() throws IOException {
            Path file = write("customers.yaml", CUSTOMER.replace("hourlyRate: 95.00", "hourlyRate: 0"));

            assertThatThrownBy(() -> loader().loadCustomers(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("customers[0]")
                    .hasMessageContaining("hourlyRate must be positive");
        }

        @Test
        void requiresVatIdOrTaxNumberOfTheSeller() throws IOException {
            Path file = write("settings.yaml", SELLER.replace("  vatId: DE123456789\n", "") + "outputDir: out\n");

            assertThatThrownBy(() -> loader().loadSettings(file))
                    .isInstanceOf(ConfigException.class)
                    .hasMessageContaining("seller")
                    .hasMessageContaining("vatId or taxNumber");
        }

        @Test
        void rejectsDuplicateCustomerIds() throws IOException {
            String second = CUSTOMER.substring(CUSTOMER.indexOf("  - id:"));
            Path file = write("customers.yaml", CUSTOMER + second);

            assertThatThrownBy(() -> loader().loadCustomers(file)).hasMessageContaining("duplicate customer id(s): beispiel");
        }

        @Test
        void rejectsDuplicateCustomerNumbers() throws IOException {
            String second = CUSTOMER.substring(CUSTOMER.indexOf("  - id:")).replace("id: beispiel", "id: muster")
                    .replace("\"10001\"", "\" 10001 \"");
            Path file = write("customers.yaml", CUSTOMER + second);

            assertThatThrownBy(() -> loader().loadCustomers(file))
                    .hasMessageContaining("duplicate customer number(s): 10001");
        }

        @Test
        void rejectsAFileWithoutCustomers() throws IOException {
            Path file = write("customers.yaml", "customers: []\n");

            assertThatThrownBy(() -> loader().loadCustomers(file)).hasMessageContaining("no customers defined");
        }

        @Test
        void reportsMissingEmptyAndBrokenFiles() throws IOException {
            Path empty = write("empty.yaml", "");
            Path broken = write("broken.yaml", "customers: [ { id: x\n");

            assertThatThrownBy(() -> loader().loadCustomers(configDir.resolve("missing.yaml")))
                    .isInstanceOf(ConfigException.class).hasMessageContaining("file not found");
            assertThatThrownBy(() -> loader().loadCustomers(empty))
                    .isInstanceOf(ConfigException.class).hasMessageContaining("file is empty");
            assertThatThrownBy(() -> loader().loadCustomers(broken))
                    .isInstanceOf(ConfigException.class).hasMessageContaining("broken.yaml");
        }
    }

    /** {@code timesheetDir} in {@code settings.yaml} and {@code timesheet} of a customer (#116). */
    @Nested
    class Timesheets {

        @Test
        void theTimesheetDirectoryIsOptionalAndResolvedLikeTheOtherPaths() throws Exception {
            Path none = write("none.yaml", SELLER + "outputDir: out\n");
            Path tilde = write("tilde.yaml", SELLER + "outputDir: out\ntimesheetDir: ~/Downloads\n");
            Path relative = write("relative.yaml", SELLER + "outputDir: out\ntimesheetDir: nachweise\n");

            assertThat(loader().loadSettings(none).timesheetDir()).isNull();
            // not checked: it may be created later or be on a drive that is not mounted
            assertThat(loader().loadSettings(tilde).timesheetDir()).isEqualTo(home.resolve("Downloads").toAbsolutePath());
            assertThat(loader().loadSettings(relative).timesheetDir())
                    .isEqualTo(configDir.resolve("nachweise").toAbsolutePath());
        }

        @Test
        void readsTheTimesheetOfACustomerAndResolvesItsDirectory() throws Exception {
            Path file = write("customers.yaml", CUSTOMER + """
                        timesheet:
                          directory: ~/Timesheets/beispiel
                          fileNamePattern: " Tätigkeitsbericht*{from:yyyy-MM}*.pdf "
                          mustContain:
                            - "Beispiel GmbH"
                            - "{from:MMMM yyyy}"
                          hoursPattern: " Summe {hours} "
                          locale: de
                          monthAbbreviations: [Jan., Feb., März, Apr., Mai, Juni, Juli, Aug., Sep., Okt., Nov., Dez.]
                    """);

            TimesheetSelection timesheet = loader().loadCustomers(file).get(0).timesheet();

            assertThat(timesheet).isEqualTo(new TimesheetSelection(
                    home.resolve("Timesheets/beispiel").toAbsolutePath().toString(),
                    "Tätigkeitsbericht*{from:yyyy-MM}*.pdf", List.of("Beispiel GmbH", "{from:MMMM yyyy}"), "Summe {hours}",
                    "de", List.of("Jan.", "Feb.", "März", "Apr.", "Mai", "Juni", "Juli", "Aug.", "Sep.", "Okt.", "Nov.",
                            "Dez.")));
        }

        @Test
        void theTimesheetOfACustomerIsOptionalAndARelativeDirectoryIsRelativeToTheCustomersFile() throws Exception {
            Path none = write("none.yaml", CUSTOMER);
            Path relative = write("relative.yaml", CUSTOMER + "    timesheet:\n      directory: nachweise\n");

            assertThat(loader().loadCustomers(none).get(0).timesheet()).isEqualTo(TimesheetSelection.NONE);
            assertThat(loader().loadCustomers(relative).get(0).timesheet())
                    .isEqualTo(new TimesheetSelection(configDir.resolve("nachweise").toAbsolutePath().toString(), null,
                            null, null, null, null));
        }

        @Test
        void reportsAnInvalidTimesheetOfACustomer() throws IOException {
            Path locale = write("locale.yaml", CUSTOMER + "    timesheet:\n      locale: xx\n");
            Path pattern = write("pattern.yaml", CUSTOMER + "    timesheet:\n      mustContain: [\"{from:HH:mm}\"]\n");
            Path typo = write("typo.yaml", CUSTOMER + "    timesheet:\n      mustContains: [\"Beispiel\"]\n");
            Path eleven = write("eleven.yaml", CUSTOMER
                    + "    timesheet:\n      monthAbbreviations: [a, b, c, d, e, f, g, h, i, j, k]\n");
            Path empty = write("empty.yaml", CUSTOMER
                    + "    timesheet:\n      monthAbbreviations: [a, b, c, d, e, f, g, h, i, j, k, \"\"]\n");
            // renamed to fileNamePattern in #127, no special message
            Path oldName = write("old-name.yaml", CUSTOMER + "    timesheet:\n      fileName: \"*.pdf\"\n");
            Path noHours = write("no-hours.yaml", CUSTOMER + "    timesheet:\n      hoursPattern: \"Summe\"\n");
            Path twice = write("twice.yaml", CUSTOMER
                    + "    timesheet:\n      hoursPattern: \"{hours} von {hours}\"\n");
            Path otherPlaceholder = write("other.yaml", CUSTOMER
                    + "    timesheet:\n      hoursPattern: \"Summe {from:MM} {hours}\"\n");
            Path bare = write("bare.yaml", CUSTOMER + "    timesheet:\n      hoursPattern: \"{hours}\"\n");

            assertThatThrownBy(() -> loader().loadCustomers(locale)).isInstanceOf(ConfigException.class)
                    .hasMessageContaining("locale.yaml: customers[0].timesheet: unknown locale: xx");
            assertThatThrownBy(() -> loader().loadCustomers(pattern)).isInstanceOf(ConfigException.class)
                    .hasMessageContaining("customers[0].timesheet: the date pattern in mustContain cannot format a"
                            + " date: {from:HH:mm}");
            assertThatThrownBy(() -> loader().loadCustomers(typo)).isInstanceOf(ConfigException.class)
                    .hasMessageContaining("customers[0].timesheet.mustContains: Unrecognized field");
            assertThatThrownBy(() -> loader().loadCustomers(eleven)).isInstanceOf(ConfigException.class)
                    .hasMessageContaining("eleven.yaml: customers[0].timesheet: monthAbbreviations must have 12"
                            + " entries, January to December, but has 11");
            assertThatThrownBy(() -> loader().loadCustomers(empty)).isInstanceOf(ConfigException.class)
                    .hasMessageContaining("empty.yaml: customers[0].timesheet: monthAbbreviations: the entry for"
                            + " December must not be empty");
            assertThatThrownBy(() -> loader().loadCustomers(oldName)).isInstanceOf(ConfigException.class)
                    .hasMessageContaining("customers[0].timesheet.fileName: Unrecognized field");
            assertThatThrownBy(() -> loader().loadCustomers(noHours)).isInstanceOf(ConfigException.class)
                    .hasMessageContaining("no-hours.yaml: customers[0].timesheet: hoursPattern must contain {hours}"
                            + " exactly once: Summe");
            assertThatThrownBy(() -> loader().loadCustomers(twice)).isInstanceOf(ConfigException.class)
                    .hasMessageContaining("twice.yaml: customers[0].timesheet: hoursPattern must contain {hours}"
                            + " exactly once");
            assertThatThrownBy(() -> loader().loadCustomers(otherPlaceholder)).isInstanceOf(ConfigException.class)
                    .hasMessageContaining("other.yaml: customers[0].timesheet: unknown placeholder in hoursPattern:"
                            + " {from:MM} (known: {hours})");
            assertThatThrownBy(() -> loader().loadCustomers(bare)).isInstanceOf(ConfigException.class)
                    .hasMessageContaining("bare.yaml: customers[0].timesheet: hoursPattern needs text besides {hours}");
        }
    }
}
