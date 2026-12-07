package de.steffendingel.einvoicegenerator.app;

import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.business.CancellationNote;
import de.steffendingel.einvoicegenerator.business.Customer;
import de.steffendingel.einvoicegenerator.business.FileInvoiceArchive;
import de.steffendingel.einvoicegenerator.business.FileInvoiceNumberSource;
import de.steffendingel.einvoicegenerator.business.InvoiceFactory;
import de.steffendingel.einvoicegenerator.business.PaymentNote;
import de.steffendingel.einvoicegenerator.business.TimesheetLabel;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.zugferd.ZugferdConfiguration;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

/**
 * Reads {@code settings.yaml} and {@code customers.yaml}. The YAML is mapped directly onto the records
 * of the model; their constructors validate the values.
 *
 * <p>Unknown keys (typos) and missing numbers are reported as errors. Note: a typo in a required key
 * (e.g. {@code hourlyRat}) is reported as the missing key ({@code hourlyRate must not be null}), because
 * Jackson calls the record constructor before it reports unknown keys. Text values that YAML reads as
 * numbers must be quoted, e.g. {@code zip: "01067"}: unquoted, YAML would drop the leading zero.
 * Floating-point numbers for integers (e.g. {@code paymentTermDays: 14.7}) are rejected instead of being
 * truncated. Paths may start with "~/" or "~\\" (home directory, see {@link HomePaths}) or be relative to
 * the directory of {@code settings.yaml}.
 */
public final class ConfigLoader {

    /** Name of the file with the next invoice number, in the directory of {@code settings.yaml}. */
    public static final String COUNTER_FILE_NAME = "invoice-counter";

    private final ObjectMapper mapper = createMapper();
    private final Path homeDir;

    /** Resolves "~" to the home directory of the current user. */
    public ConfigLoader() {
        this(Path.of(System.getProperty("user.home")));
    }

    /** Resolves "~" to the given directory (for tests). */
    public ConfigLoader(Path homeDir) {
        this.homeDir = Objects.requireNonNull(homeDir, "homeDir must not be null");
    }

    // Structure of the files; paths are resolved afterwards
    private record SettingsFile(Seller seller, String outputDir, String logo, String template, String fileName,
                                String cancellationFileName, DisplayFormatFile displayFormat, String paymentNote,
                                String cancellationNote, String timesheetLabel, BigDecimal vatRate,
                                String currency) {}

    private record DisplayFormatFile(String date, String shortDate, String month, String money, String hours,
                                     String vatRate, String decimalSeparator, String groupingSeparator) {}

    private record CustomersFile(List<Customer> customers) {}

    /**
     * Reads {@code settings.yaml} and builds the objects of {@link Settings} from its values. Required keys and
     * paths are checked here, single values by the constructors of the objects that use them; what spans several
     * keys is checked afterwards.
     */
    public Settings loadSettings(Path file) throws ConfigException {
        SettingsFile raw = read(file, SettingsFile.class);
        if (raw.seller() == null) {
            throw new ConfigException(file + ": \"seller\" is missing");
        }
        if (raw.outputDir() == null || raw.outputDir().isBlank()) {
            throw new ConfigException(file + ": \"outputDir\" is missing");
        }
        Path baseDir = file.toAbsolutePath().getParent();
        DisplayFormat displayFormat = displayFormat(raw.displayFormat(), file);
        PaymentNote paymentNote = create(file, "paymentNote: ", () -> new PaymentNote(raw.paymentNote()));
        CancellationNote cancellationNote = create(file, "cancellationNote: ",
                () -> new CancellationNote(raw.cancellationNote()));
        TimesheetLabel timesheetLabel = create(file, "timesheetLabel: ",
                () -> new TimesheetLabel(raw.timesheetLabel()));
        // the messages start with the key, e.g. "vatRate must ..."
        InvoiceFactory invoiceFactory = create(file, "", () -> new InvoiceFactory(raw.seller(), displayFormat,
                paymentNote, cancellationNote, timesheetLabel, raw.vatRate(), raw.currency()));
        checkVatRateFitsFormat(invoiceFactory.vatRate(), displayFormat, file);
        Path outputDir = resolve(raw.outputDir(), "outputDir", baseDir, file);
        FileInvoiceArchive archive = create(file, "", () -> new FileInvoiceArchive(outputDir, raw.fileName(),
                raw.cancellationFileName()));
        Path logo = existingFile(raw.logo(), "logo", baseDir, file);
        Path template = existingFile(raw.template(), "template", baseDir, file);
        ZugferdConfiguration zugferd = new ZugferdConfiguration(template, logo, displayFormat,
                AppInfo.nameAndVersion(), AppInfo.nameAndVersion() + " (" + AppInfo.URL + ")");
        return new Settings(displayFormat, invoiceFactory, archive,
                new FileInvoiceNumberSource(baseDir.resolve(COUNTER_FILE_NAME)), zugferd);
    }

    /** Builds a value whose constructor checks it, e.g. a text template. */
    private interface Creator<T> {
        T create();
    }

    /**
     * Builds the value; a failed check of its constructor becomes a {@link ConfigException} that names the file.
     *
     * @param key the key that the message of the constructor is about, e.g. "paymentNote: ", or empty if the
     *            message names it itself
     */
    private static <T> T create(Path file, String key, Creator<T> creator) throws ConfigException {
        try {
            return creator.create();
        } catch (IllegalArgumentException e) {
            throw new ConfigException(file + ": " + key + e.getMessage(), e);
        }
    }

    /** E.g. {@code vatRate: 7.5} with {@code displayFormat.vatRate: "0 %"}: report now, not when generating. */
    private static void checkVatRateFitsFormat(BigDecimal vatRate, DisplayFormat format, Path file)
            throws ConfigException {
        try {
            format.vatRate(vatRate);
        } catch (IllegalArgumentException e) {
            throw new ConfigException(file + ": vatRate " + vatRate.toPlainString()
                    + " cannot be shown with displayFormat.vatRate: " + e.getMessage(), e);
        }
    }

    private static DisplayFormat displayFormat(DisplayFormatFile raw, Path file) throws ConfigException {
        if (raw == null) {
            return DisplayFormat.defaults();
        }
        try {
            return new DisplayFormat(raw.date(), raw.shortDate(), raw.month(), raw.money(), raw.hours(),
                    raw.vatRate(), raw.decimalSeparator(), raw.groupingSeparator());
        } catch (IllegalArgumentException e) {
            // the message starts with the key, e.g. "money: ..."
            throw new ConfigException(file + ": displayFormat." + e.getMessage(), e);
        }
    }

    public List<Customer> loadCustomers(Path file) throws ConfigException {
        CustomersFile raw = read(file, CustomersFile.class);
        List<Customer> customers = raw.customers() == null ? List.of() : List.copyOf(raw.customers());
        if (customers.isEmpty()) {
            throw new ConfigException(file + ": no customers defined");
        }
        Set<String> ids = new HashSet<>();
        Set<String> duplicates = customers.stream()
                .map(Customer::id)
                .filter(id -> !ids.add(id))
                .collect(Collectors.toCollection(TreeSet::new));
        if (!duplicates.isEmpty()) {
            throw new ConfigException(file + ": duplicate customer id(s): " + String.join(", ", duplicates));
        }
        // The customer number identifies the buyer on the invoice (BT-46), so two customers must not share it
        Set<String> numbers = new HashSet<>();
        Set<String> duplicateNumbers = customers.stream()
                .map(Customer::customerNumber)
                .filter(number -> !numbers.add(number))
                .collect(Collectors.toCollection(TreeSet::new));
        if (!duplicateNumbers.isEmpty()) {
            throw new ConfigException(file + ": duplicate customer number(s): " + String.join(", ", duplicateNumbers));
        }
        return customers;
    }

    private static ObjectMapper createMapper() {
        ObjectMapper mapper = JsonMapper.builder(new YAMLFactory())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                // otherwise a missing number (e.g. paymentTermDays) would silently become 0
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .build();
        // Unquoted numbers for text values (e.g. zip: 01067) would lose leading zeros
        mapper.coercionConfigFor(LogicalType.Textual).setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
        mapper.coercionConfigFor(LogicalType.Textual).setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
        // Otherwise a floating-point number for an integer (e.g. paymentTermDays: 14.7) would be truncated
        mapper.coercionConfigFor(LogicalType.Integer).setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
        return mapper;
    }

    private <T> T read(Path file, Class<T> type) throws ConfigException {
        String content;
        try {
            content = Files.readString(file);
        } catch (NoSuchFileException e) {
            throw new ConfigException(file + ": file not found", e);
        } catch (IOException e) {
            throw new ConfigException(file + ": cannot read file: " + e.getMessage(), e);
        }
        if (content.isBlank()) {
            throw new ConfigException(file + ": file is empty");
        }
        try {
            return mapper.readValue(content, type);
        } catch (JsonMappingException e) {
            throw new ConfigException(file + ": " + describe(e), e);
        } catch (JacksonException e) {
            throw new ConfigException(file + ": invalid YAML: " + e.getOriginalMessage(), e);
        }
    }

    /** E.g. "customers[1].hourlyRate: hourlyRate must be positive: 0 (line 14)". */
    private static String describe(JsonMappingException e) {
        String path = e.getPath().stream()
                .map(ref -> ref.getFieldName() != null ? "." + ref.getFieldName() : "[" + ref.getIndex() + "]")
                .collect(Collectors.joining())
                .replaceFirst("^\\.", "");
        // Validation errors from the record constructors are the most helpful message
        Throwable cause = e.getCause();
        String message;
        if (cause instanceof IllegalArgumentException || cause instanceof NullPointerException) {
            message = cause.getMessage();
        } else if (e instanceof MismatchedInputException mismatch && mismatch.getTargetType() == String.class
                && e.getOriginalMessage().startsWith("Cannot coerce")) {
            message = "text must be in quotes, e.g. zip: \"01067\" (without quotes, YAML reads a number)";
        } else if (e instanceof InvalidFormatException invalid && invalid.getTargetType() == BigDecimal.class) {
            message = "must be a number with \".\" as decimal separator, e.g. 7.5: " + invalid.getValue();
        } else if (e instanceof MismatchedInputException mismatch && isInteger(mismatch.getTargetType())
                && e.getOriginalMessage().startsWith("Cannot coerce")) {
            message = "must be a whole number";
        } else {
            message = e.getOriginalMessage();
        }
        String line = e.getLocation() != null ? " (line " + e.getLocation().getLineNr() + ")" : "";
        return (path.isEmpty() ? "" : path + ": ") + message + line;
    }

    private static boolean isInteger(Class<?> type) {
        return type == int.class || type == Integer.class;
    }

    private Path existingFile(String value, String name, Path baseDir, Path file) throws ConfigException {
        if (value == null || value.isBlank()) {
            return null;
        }
        Path path = resolve(value, name, baseDir, file);
        if (!Files.isRegularFile(path)) {
            throw new ConfigException(file + ": " + name + " not found: " + path);
        }
        return path;
    }

    /** Resolves a path of the settings; a path the file system rejects (e.g. "|" on Windows) names the key. */
    private Path resolve(String value, String key, Path baseDir, Path file) throws ConfigException {
        String trimmed = value.trim();
        try {
            return HomePaths.resolve(trimmed, homeDir, baseDir).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            throw new ConfigException(file + ": " + key + ": invalid path \"" + trimmed + "\": " + e.getReason(), e);
        }
    }
}
