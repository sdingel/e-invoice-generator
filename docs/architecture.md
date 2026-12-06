# Architecture

How the E-Invoice Generator is built and why. For users, see the [README](../README.md); planning
happens in [GitHub issues](https://github.com/sdingel/e-invoice-generator/issues).

## Processing steps

Each step of the diagram in the README has a number and exactly one interface with a defined input
and output, so the steps can be implemented, tested and replaced one by one.

| No. | Step | Interface (implementation) | Input | Output |
|---|---|---|---|---|
| ① | Calculate invoice | – (class `InvoiceCalculator`) | `InvoiceRequest`, invoice number | `Invoice` |
| ② | Fill template | `InvoiceHtmlRenderer` (FreeMarker) | `Invoice`, attachment labels | XHTML |
| ③ | Render to PDF/A | `HtmlToPdfConverter` (openhtmltopdf) | XHTML | invoice PDF (PDF/A-3b) |
| ④ | Read text back | `PdfTextVerifier` (PDFBox) | PDF, expected texts | `ValidationResult` |
| ⑤ | Append timesheet pages | `PdfPageAppender` (PDFBox) | invoice PDF, timesheet PDFs | merged PDF |
| ⑥ | Check PDF/A | `PdfAValidator` (veraPDF) | PDF | `ValidationResult` |
| ⑦ | Create XML | `EInvoiceXmlGenerator` (Mustang) | `Invoice`, timesheets | CII XML (EN 16931, timesheets as BG-24) |
| ⑧ | Embed XML | `EInvoiceXmlEmbedder` (Mustang) | merged PDF, XML | hybrid e-invoice (PDF/A-3b) |
| ⑨ | Validate e-invoice | `EInvoiceValidator` (Mustang validator) | e-invoice | `ValidationResult` |
| ⑩ | Store invoice | `InvoiceArchive` (file system) | `Invoice`, e-invoice | stored file |
| ⑪ | Increment invoice number | `InvoiceNumberSource` (counter file) | used number | – |

`InvoiceService` runs the steps and knows only the interfaces:

- `checkTimesheet`: runs ⑤ and ⑥ on trial right after the timesheet is entered (the timesheet is
  appended to an empty PDF/A-3b page), so problems show up before the invoice is created. No own
  interface is needed for this.
- `findExisting`: warning about double billing (same customer and month): reads the stored files and sorts
  out cancelled invoices (see Double billing).
- `findCancellation`: looks for a stored cancellation of an invoice (see Double billing).
- `prepare`: takes the next number (`peekNext`) and runs ①; the dialog shows the result as summary.
- `prepareCancellation`: ① for a cancellation (see Cancellations): takes the next number from the same
  counter and calculates the cancellation of a stored invoice; `generate` and `generateDryRun` then create it
  like an invoice.
- `generate`: after confirmation ② → ⑪. Every check aborts. The service reports each finished step
  (`Step`) to a `ProgressListener`; failures are `InvoiceGenerationException`s with step and problems.
- `generateDryRun` (`--dry-run`): the same as `generate` up to ⑨, then ⑩ with `InvoiceArchive.storeDryRun`;
  ⑪ is skipped and not reported, the dialog shows it as not done. The invoice is the one the next real
  run would create (same number, content and metadata), so a template can be tested on the finished PDF.
- `loadInvoice`: reads a stored invoice back by its number (see Reading stored invoices), outside the steps.

Rules for the order and for failures:

- The number is used up only in ⑪, so an abort loses no number. `generate` first checks that the
  number is still the next one.
- Nothing is written before ⑩, after all checks; a failure leaves no file behind.
- ⑤ must run before ⑧: appending pages after embedding the XML breaks the XMP metadata and the
  PDF/A conformance.
- If ⑪ fails after ⑩, the message names the stored file and asks to set the counter by hand; the
  duplicate number check in ⑩ catches a forgotten counter later.
- A dry run is chosen on the command line, not in the dialog. It is a separate method of the service and
  of the archive rather than a flag, so that a real run cannot skip ⑪ by mistake.

**⑦ and ⑧ are separate** (unlike the usual single Mustang call): Mustang creates the XML on its own
(`ZUGFeRD2PullProvider`) and embeds a finished XML (`setXML`); the embedded XML is byte-identical. So ⑦
can be tested without a PDF (e.g. the dates in the XML), and a pure XML format would only need ⑦. The
ZUGFeRD profile (EN 16931) is one shared constant for ⑦ and ⑧.

## Reading stored invoices

A cancellation (issue #45) takes the data of the original invoice from the XML embedded in the stored
e-invoice instead of entering it again. Every invoice the tool has created contains its XML, so this also
works for earlier invoices. Reading is not one of the steps ①–⑪:

| Interface (implementation) | Input | Output |
|---|---|---|
| `InvoiceArchive.load` (file system) | invoice number | `StoredFile` (location and bytes) |
| `InvoiceArchive.find` (file system) | customer and billing period, or billing period | locations of the stored files |
| `InvoiceArchive.read` (file system) | location | `StoredFile` |
| `EInvoiceReader` (Mustang `ZUGFeRDInvoiceImporter`) | e-invoice | `StoredInvoice` |

`InvoiceService.loadInvoice` runs both and checks that the number in the XML is the requested one, so a file
that matches only by its name is an error. All errors are `IOException`s whose message names the file.

- **Finding the file:** `load` matches the file names against the file name template with
  `patternForNumber`, like the duplicate number check of ⑩, and ignores dry runs. No match is a
  `NoSuchInvoiceException` (an `IOException`, so that the dialog can ask again) that says that only files
  matching the current template are found; more than one match names all of them.
- **`StoredInvoice`** (`model`) holds only what the XML says about the invoice: type code, number, invoice
  date, billing period, hours, hourly rate, VAT rate, currency, net, VAT and gross amount, the references,
  buyer name and address, and the preceding invoice (`PrecedingInvoice`, BT-25 and BT-26) or `null`. Due
  date, payment note, item text, seller and the buyer's VAT ID and e-mail are not included; a cancellation
  takes them from the current configuration. Quantity, price and VAT rate are read without trailing zeros
  (the XML has `37.5000`, `95.0000`, `19.00`).
- **Checks:** the constructor of `StoredInvoice` checks the calculation rule of `Totals.calculate` (net =
  hours × hourly rate and VAT = net × VAT rate / 100, both rounded half up to two decimals; gross = net + VAT;
  all amounts with exactly two decimals). The reader checks that the XML fits the invoices of the tool: a
  readable PDF with CII XML, type code 380 without preceding invoice and with hours greater than 0, or type
  code 384 with exactly one preceding invoice (BT-25 and BT-26) and hours less than 0 (a cancellation, so that
  a cancellation of a cancellation can be refused with a clear message), exactly one line item in hours (`HUR`) with the price per hour, exactly one VAT category `S`, no
  rounding amount, amount due = gross and an hourly rate with at most two decimals. `StoredInvoice` allows
  negative amounts; its calculation checks are the same for both type codes. Mustang's own check of the totals stays on; its runtime exceptions (e.g.
  `ArithmeticException` for wrong totals) are wrapped.
- **No validation:** step ⑨ is not run again when loading; the file was validated when it was created.

## Cancellations

A wrong invoice is cancelled completely ("Stornorechnung", issue #45); the correct invoice is then created with
the normal dialog. There are no partial or difference corrections. (Own technical assessment, no legal or tax
advice.)

- **Type code 384 with negative amounts:** the cancellation repeats the original with the negated quantity, so
  net, VAT and gross are the negated amounts of the original, and original plus cancellation is 0. The hourly
  rate stays positive (BR-27). PDF and XML show the same amounts, with a minus sign. An experiment with Mustang
  and KoSIT (EN 16931 CII) showed that 381 with positive amounts, 380 with negative amounts and 384 with
  negative amounts are all valid without errors and warnings, with and without due date and bank details. 384
  was chosen over the credit note 381 because viewers (e.g. the KoSIT visualization) show 381 as "Gutschrift",
  which in German VAT law means self-billing, and because PDF and XML then have identical amounts. Even 381
  with negative amounts is accepted, so the validators do not catch a wrong sign: tests check it.
- **XML:** BT-25 and BT-26 refer to the original, the optional reason is an invoice note (BT-22). There is no
  due date (BT-9) and there are no bank details (BG-16), which would ask for a transfer to the seller's
  account; the IBAN in the footer of the PDF stays (letterhead, not a payment instruction). The payment note
  (BT-20) is `cancellationNote` from `settings.yaml`, because Mustang needs a text (see Mustang). No timesheets
  (BG-24).
- **Model:** `Invoice` has a type (`InvoiceType`: `INVOICE` 380, `CANCELLATION` 384), the preceding invoice
  and the optional reason (both only for cancellations); its due date is `null` exactly for cancellations, and
  its hours and amounts are negative exactly for cancellations. `InvoiceCalculator.calculateCancellation`
  takes billing period, hours (negated), hourly rate, VAT rate, currency and references from the read original
  (`StoredInvoice`), even if `settings.yaml` has changed since, and customer and seller from the current
  configuration. It recalculates the amounts with the same rules and checks that they are the negated amounts
  of the original; rounding half up is symmetric (`BigDecimal` rounds away from zero). The cancellation date
  must not be before the date of the original, and an original that is itself a cancellation is refused.
- **Steps:** the same as for an invoice; ⑤ is skipped and not reported. Timesheets with a cancellation are an
  `IllegalArgumentException`. The text check ④ also expects the number of the original and finds the negative
  gross amount; an own template without a part for cancellations fails there, and the message hints at it.
- **Template:** one shared template with `<#if invoice.cancellation>` for the differences (title
  "Stornorechnung", also in `<title>` and the subject of the metadata; the sentence that cancels the original;
  the reason; no "Vielen Dank"), so that the layout exists only once. FreeMarker exposes `isCancellation()` of
  the record as `invoice.cancellation`.
- **File name:** a separate setting `cancellationFileName` with the same rules as `fileName` (see Storage and
  numbering), so that "Rechnung" and "Stornorechnung" are only defaults of the configuration, not fixed in the
  code.

### Command and dialog

- **Command line:** `e-invoice-generator cancel [<number>]` (issue #76); without a subcommand the invoice
  dialog starts. `App.parse` parses it by hand (whether to switch to a library such as picocli is left to issue
  #29): options may come before or after `cancel`, the only further word is the number (digits only), anything
  else is an error with the usage text. `--config`, `--dry-run`, `--help` and `--version` work as before.
- **`CancellationDialog`** (`cli`) asks for the number unless it was given, loads and shows the original and
  stops (exit code 1) if it is not found (given on the command line; entered in the dialog it is asked again,
  probably a typo, which `NoSuchInvoiceException` tells apart from other errors), if it is itself a cancellation
  or if it was already cancelled. Then it finds the customer, asks for date and reason, shows a summary and
  generates after confirmation; declining or Ctrl+C is exit code 2. The invoice dialog and the cancellation
  dialog share questions and outputs through the package-private `DialogSupport`.
- **Customer:** the buyer name (BT-44) is compared exactly, after trimming, with the names in
  `customers.yaml`; exactly one match is used, otherwise the customer is chosen (no default, after showing name
  and address of the original). An address that differs from the original (compared exactly) has to be
  confirmed: declined for a matched customer, the dialog aborts; declined for a chosen one, the customer is
  chosen again. The cancellation always gets the address from `customers.yaml`, as all other customer data.
- **Date:** today by default; another date has to be confirmed as for invoices; a date before the original is
  asked again (the calculator would refuse it).
- **Dry run:** the cancellation is created with `generateDryRun`; an earlier cancellation of the invoice is only
  a note (like the invoice dry run, which skips the warning about double billing), and unreadable files are only
  a warning. "Is itself a cancellation" stops in a dry run too.

### Double billing

The archive returns all stored files that match a pattern, not only the first one, with both file name
templates (`InvoiceArchive.find`), and the service reads each of them with `EInvoiceReader` to get type code,
number and preceding invoice. A file that cannot be read (also one that disappears or was not created by the
tool) becomes an `UnreadableFile` with its location and reason instead of an error, because one foreign file in
the output directory must not block the tool; the dialogs name it in a warning and ask whether to continue,
because it could be the invoice or cancellation that is looked for. Dry runs are never read.

- **New invoice** (`findExisting`): the files for this customer and month. The cancellation of an invoice has the
  same customer and period as the invoice (both come from the original), so the same lookup finds it. Only
  invoices without a cancellation among these files are warned about, with all their file names; a cancelled
  invoice is a note ("Invoice 302 for 10/2026 was cancelled by 303.").
- **Already cancelled** (`findCancellation`): the files of the invoice's month, of **all customers** (pattern
  with only `{period}` fixed, `FileNameTemplate.patternFor(BillingPeriod)`), and a cancellation whose BT-25 is
  the invoice number. Looking by month only also finds the cancellation if the customer's short name has
  changed since or another customer was chosen in the dialog. A template without `{period}` matches all files,
  so all of them are read.
- Reading every file of a month with Mustang takes a moment per file, but there are only a few invoices per
  month; an index file would be another source of truth next to the stored invoices.

## Invoice model and interface (`api`)

The tool is being rebuilt in three layers (#82): an XML layer (`xml`, model ↔ CII XML), a ZUGFeRD layer
(`zugferd`, additionally PDF/A-3 with embedded XML) and a business layer (`business`). They exchange the invoice
model in `api` through one interface. `api` is the contract only and depends on no other package; the layers
know `api`, not each other. Until the layers exist (#82, sub-issues 2 to 4), the old code above keeps working
and shares `Address`, `Seller`, `BillingPeriod`, `PrecedingInvoice`, `Checks` and the calculation rule with
the new model.

### Model

```java
record Invoice(InvoiceType type, String invoiceNumber, LocalDate invoiceDate, LocalDate dueDate,
               BillingPeriod period, Seller seller, Buyer buyer, References references,
               LineItem item, String currency, Totals totals, String paymentTerms,
               PrecedingInvoice precedingInvoice, String cancellationReason,
               List<Attachment> attachments)
record LineItem(String name, BigDecimal quantity, Unit unit, BigDecimal unitPrice, BigDecimal vatRate)
record Totals(BigDecimal netAmount, BigDecimal vatAmount, BigDecimal grossAmount)
record Buyer(String name, Address address, String customerNumber, String email, String contact)
record Attachment(String fileName, String description, byte[] content)
```

- **Rule:** the XML is determined by the model alone. Every value in it is a value of the model, including
  the texts built from the configuration (payment terms BT-20, description of an attachment BT-123), or
  follows from the model by a fixed rule of the format (codes such as `380` or `HUR`, the seller as contact,
  the line net amount BT-131 and its sum BT-106, the last day of the billing period as delivery date BT-72, no
  bank details for a cancellation). The configuration of the layers is layout only
  (template, logo, number and date formats, producer), so the XML layer needs no configuration and a round
  trip gives back the complete model.
- **Texts in the model:** payment terms and attachment descriptions are business content like the item name
  (BT-153). The business layer builds them once from the configured templates, so PDF and XML cannot differ.
  The cost: the due date is in the model twice (BT-9 and inside the text), which cannot be checked. The
  payment terms are required for cancellations too (e.g. "Wird mit der korrigierten Rechnung verrechnet."):
  useful for the recipient, and the rule is simpler. Texts that are only in the PDF are part of the template,
  e.g. the sentence about the cancelled invoice: it is built from the preceding invoice (BT-25, BT-26), which
  the XML holds as structured values, not as a sentence.
- **No redundant fields while there is one line item:** no line net amount (it equals the net amount of
  `Totals`), no line period (BG-26; the billing period of the invoice, BG-14, is the period of the service) and
  no delivery date (BT-72 follows from the billing period; the XML needs it, because an empty delivery element
  is reported by the validator). With several line items, a line net amount and an optional line period become
  fields of `LineItem`.
- **References are not part of `Buyer`:** they are values of the invoice, which the dialog may change for each
  invoice, and a cancellation takes them from its original, while buyer and seller come from the current
  configuration. BT-12 is free text, e.g. "Vertrag vom 15.01.2026".
- **Seller:** the BIC (BT-86) is optional, because an IBAN is enough for SEPA; its format is checked. There is
  no bank name: EN 16931 has no field for it, so it is display-only in the template.
- **Bank details only for an invoice:** IBAN and BIC are the payment instructions (BG-16) of an invoice. A
  cancellation has none in the XML, because they would ask for a transfer to the seller's account (#45), so
  its seller has none in the model either (`Seller.withoutBankDetails()`, built by the business layer):
  otherwise the IBAN could not be read back and the round trip of a cancellation would be impossible (#86).
  Therefore `Seller.iban` is optional in the model (the BIC only with an IBAN), and `Settings` checks that the
  configured seller has one. From sub-issue 3 on, the footer of a cancellation PDF has no IBAN, unless the
  template writes it as fixed text.
- **One record with a type**, not a sealed interface with one record per type: only three fields differ
  (due date; preceding invoice and reason), Java 17 has no pattern matching in `switch`, and one record is
  simpler for the template. `InvoiceType` and `Unit` have no codes (380/384, `HUR`); they are details of the
  CII mapping.
- **Line item and totals as records of their own,** so that the old `InvoiceCalculator` and `StoredInvoice`
  can use `Totals.calculate` before a complete `Invoice` can be built. There is exactly one line item; going
  from one to n items later is a compatible extension, but brings another unit, VAT category, calculation and
  reading rule, so it waits for a real case. The VAT rate is part of the line item, as in EN 16931 (BT-152),
  so the line item holds all inputs of the calculation. With the general names `quantity` and `unitPrice`
  ("amount" means money in EN 16931) the unit is explicit; another unit is a new constant of `Unit`.
- **Amounts are fields,** not computed: what the invoice says is what the model says, and a later change of
  the calculation rule cannot change the amounts of old invoices.
- **Buyer:** name, address and customer number (BT-46) are required, invoice e-mail address (BT-49) and
  contact (BT-56) optional. No VAT ID: it is required only for VAT categories the tool does not support
  (only `S`); adding it later as an optional field is compatible. The seller keeps `taxNumber`, so freelancers
  without a VAT ID can use the tool.
- **Attachments** (BG-24) instead of timesheets: file name (BT-125-2, mandatory for an embedded attachment),
  description and content. Always PDF for now, so there is no MIME type; adding one later is compatible. The
  model does not check the content; an unusable PDF is a validation error when a ZUGFeRD invoice is written.
  `equals` and `hashCode` compare the content (records compare arrays by reference), and the array is copied
  in and out.
- **References** (BT-10, BT-12, BT-13, BT-29) are the values on the invoice; the `<ask>` of the configured
  values is a concept of the configuration and the dialog and stays in `model.References`.

### Checks and normalization

The canonical constructors check the business rules, so every instance, whether built by the business layer or
read from a document, is an invoice the tool can have written:

- Required values must not be `null` or blank (`references` is `References.NONE` and `attachments` an empty
  list when there are none); blank optional texts become `null`.
- **Invoice:** due date not before the invoice date, quantity greater than 0, a seller with IBAN, no preceding
  invoice, no cancellation reason. **Cancellation:** no due date, preceding invoice required and not after the
  cancellation, quantity less than 0, no attachments, no bank details of the seller.
- Quantity and unit price with at most two decimals (quarter hours, whole cents), unit price greater than 0,
  VAT rate greater than 0 and less than 100 with at most two decimals, currency a known ISO 4217 code with
  two decimals: so the value in the XML is exactly the one shown in the PDF. These checks are in the public
  `Checks`, which the configuration types of the other packages use too (e.g. `Settings` for VAT rate and
  currency).
- The totals are exactly those calculated from the line item; the file names of the attachments are unique.
- **Normalization:** records compare `BigDecimal` with `equals`, which includes the scale (`37.5` ≠ `37.50`).
  So the constructors normalize: quantity, unit price and amounts get two decimals, the VAT rate loses its
  trailing zeros (`19`, not `19.00`; `20`, not `2E+1`). A value that would lose decimals is rejected. A round
  trip therefore gives an equal model.

### Calculation rule

`Totals.calculate(quantity, unitPrice, vatRate)` (or `Totals.calculate(LineItem)`): net = quantity × unit
price, VAT = net × VAT rate / 100, each rounded half up to two decimals, gross = net + VAT. It exists only
here: the business layer uses it to build an invoice, the constructor of `Invoice` checks against it, and the
old `InvoiceCalculator` and `StoredInvoice` use it too. Amounts of cancellations are negative (#45); rounding
half up is symmetric, so a cancellation has exactly the negated amounts of its original.

### Interface

```java
public interface InvoiceCodec {
    byte[] writeInvoice(InvoiceWithFormat invoiceWithFormat) throws InvoiceValidationException;
    InvoiceWithFormat readInvoice(byte[] input) throws InvoiceValidationException;
}
record InvoiceWithFormat(Invoice invoice, InvoiceFormat format) {}
enum InvoiceFormat { CII, ZUGFERD }
```

- **`byte[]` instead of streams,** as everywhere else in the tool: invoices are small, PDFBox needs the whole
  document anyway, the format detection looks into the data, validation works on the finished invoice, and
  nothing is written before all checks have passed.
- **`InvoiceFormat`** names the format only; version and profile are details of the layers. A format an
  implementation does not support (e.g. `ZUGFERD` for the XML layer) is an `IllegalArgumentException`. The
  number and date formats of the PDF are therefore called `DisplayFormat` (`displayFormat` in
  `settings.yaml`): they concern only the display, while CII and ZUGFeRD are formats of the invoice.
- **No file I/O in the interface:** the layers get their configuration and load template, logo and fonts in
  their constructors, so a missing file is noticed at start-up. The XML layer needs no configuration; the
  ZUGFeRD layer gets template, logo, `DisplayFormat` and producer.
- **`InvoiceValidationException`:** input that cannot be processed (an unreadable invoice when reading, an
  attachment that is not a usable PDF when writing) is a checked exception of its own, not an `IOException`,
  because no real I/O happens. It has a message only, no list of problems: reading stops at the first
  violation; writing puts all findings of the validators into the message, one per line, so they need not be
  fixed one run at a time. The message does not name a file; the caller adds it. Only an unexpected internal
  `IOException` is an `UncheckedIOException`.
- **`format` does not depend on `api`:** `CancellationNote.format` takes number and date of the preceding
  invoice instead of a `PrecedingInvoice`.

## XML layer (`xml`)

`XmlInvoiceCodec` implements `InvoiceCodec` for `InvoiceFormat.CII`: UN/CEFACT Cross Industry Invoice (CII D16B)
according to EN 16931, specification identifier `urn:cen.eu:en16931:2017`, which is also the ZUGFeRD profile
EN 16931 (#86). It writes and reads the XML with own code; Mustang only embeds and validates (#82). It needs no
configuration, knows only `api` and is not yet used by the application (sub-issue 3 of #82).

- **Own code instead of Mustang:** Mustang's generator and importer caused the problems described under
  Mustang: `java.util.Date` in the default time zone, own content (an English payment note, an empty delivery
  element) and the mapping of Mustang's object model in both directions.
- **Writing** with the FreeMarker template `cii.ftlx` (in the resources next to the classes, part of the tool,
  not of the configuration): it looks almost like the finished XML, and `.ftlx` escapes every value for XML.
  The data model is the invoice and `cii` (`CiiValues`), which formats the values in Java: dates in format
  102 from `LocalDate` (no time, so no time zone), decimals as the model normalized them (quantity, prices and
  amounts with two decimals, the VAT rate without trailing zeros, e.g. `19`), attachments in Base64 in one line.
  The codes are mapped in `Cii`, not in the model: `InvoiceType` to 380/384, `Unit.HOUR` to `HUR`. Fixed values
  (VAT category `S`, payment means `58`, `application/pdf`, ...) are written literally in the template.
- **No XSLT:** writing would first need an XML representation of the model, and reading would produce XML that
  still has to be mapped in Java.
- **Content:** what Mustang wrote, without its own content: no payment means text (BT-82, "SEPA credit
  transfer"), no allowance, charge and prepaid totals of 0.00, no price base quantity, no "generated by"
  comment. New from the model: customer number (BT-46, `ram:BuyerTradeParty/ram:ID` without scheme, which
  KoSIT accepts), invoice e-mail address (BT-49), contact (BT-56), item name (BT-153), payment terms (BT-20).
  Fixed rules of the format: the seller is the contact (BG-6), the line net amount (BT-131) and the sums
  (BT-106, BT-109, BT-116) are the net amount, the amount due (BT-115) is the gross amount, the delivery date
  (BT-72) is the last day of the billing period, the ID of an attachment (BT-122) is its file name, and only
  an invoice has bank details (BG-16).
- **Read-back check:** `writeInvoice` reads every written XML back and compares it with the invoice; a
  difference is an `InvoiceValidationException` that names the first differing field. This finds at runtime
  what the tests cannot: characters that XML 1.0 does not allow (control characters in free texts), carriage
  returns, which the XML parser turns into line feeds, and any asymmetry between template and reader (e.g. a
  fixed value changed only in the template). It takes a few milliseconds. The validation against EN 16931 is
  done by the ZUGFeRD layer (Mustang validator) and by the tests (KoSIT).
- **Reading** with XPath in Java (`CiiReader`); the checks of the values are in the constructors of the model.
  The parser allows no DTD, so no external entities and no entity expansion. The first violation is an
  `InvoiceValidationException` whose message names the business term (e.g. "the unit (BT-130) is "DAY" instead
  of "HUR"") and, for a check of the model, the part (e.g. "seller: iban has wrong check digits: ..."). The
  rules (#82):
  1. **Values that are read are checked:** each occurs exactly once (an optional one at most once), dates have
     format 102, decimals have no exponent, and the constructors of the model check the rest (e.g. the
     calculation rule, invoice or cancellation). Values are taken exactly as written, not trimmed. Values that
     the writer derives by a fixed rule (see Content) must be the derived ones.
  2. **Fixed values of the template on which the meaning depends** are checked: specification identifier
     (format detection; anything else, e.g. XRechnung or another ZUGFeRD profile, is not supported), type code
     380 or 384, unit `HUR`, tax type `VAT` and category `S` (line and breakdown), payment means `58`, scheme
     `EM` of the e-mail addresses, attachments as supporting documents (916) of type `application/pdf`.
  3. **Elements the tool never writes and that change the meaning** are errors by their mere presence: a second
     line item, VAT breakdown or payment instruction, allowances and charges (also sums of 0.00), a rounding
     amount, a price base quantity, prepaid amounts and advance payments, a payee other than the seller and a
     VAT accounting currency (BT-6).
  4. **Everything else is ignored,** e.g. the line ID, the ID of an attachment, a business process, unknown
     elements and comments; the namespace prefixes may differ.

  Payment terms (BT-20), item name (BT-153) and the descriptions of the attachments (BT-123) are read into the
  model like every other value.

### Tests of the XML layer

- **Round trip** model → CII → model with several models (with and without references, contact and e-mail of
  the buyer, none, one and several attachments, tax number instead of VAT ID, another currency and VAT rate,
  special characters, cancellations with and without reason): `XmlInvoiceCodecTest`.
- **XPath checks against the specification:** a round trip proves only symmetry, so `CiiWriterTest` checks every
  business term at its place in the CII syntax binding, with its own XPath helper (`CiiXPath`), and that there
  are no empty elements and nothing the model does not say.
- **Reading:** `CiiReaderTest` has one case per violated rule, each a hard error, and checks that what is not
  interpreted is ignored.
- **Validation:** `CiiValidationTest` validates the XML of all round trip models and every golden file with KoSIT
  and with the Mustang validator; errors and warnings fail the test. Several attachments give two false warnings
  (CII-SR-475, CII-SR-476): the CEN Schematron 1.3.16 checks the description and content of a supporting document
  in the wrong context, among all of them instead of per document
  ([eInvoicing-EN16931#508](https://github.com/ConnectingEurope/eInvoicing-EN16931/issues/508)). The XRechnung
  scenarios of KoSIT lower them to notices, the scenario EN16931 (CII) and Mustang do not. The test expects exactly
  these two warnings, so it notices when the rules are fixed. Until then the ZUGFeRD layer cannot write an invoice
  with several attachments; the dialog asks for exactly one.
- **Golden files** (`CiiGoldenFileTest`, `src/test/resources/golden/cii/`): see below.

### Golden files

From the first real invoice on (e.g. release 1.0), every invoice the tool has created must stay readable
(#82). Golden files keep the output of earlier versions in the tests:

- One series per kind of invoice: `invoice-01.xml`, `invoice-02.xml`, ..., `cancellation-01.xml`, ...; the
  highest number is the newest. The models are fixed code in the test, not the shared test data, so that a
  change of the test data cannot change what a golden file is expected to contain; they set (almost) every
  optional value (only one attachment, see the false warnings above).
- **Guard:** the XML of the fixed model must be exactly the newest golden file of its kind. If the output
  changes, the test fails and writes the output to `target/golden-candidates/cii/`; if the change is intended,
  it is added as the next golden file (the message names the `cp` command). **A golden file is never changed or
  deleted,** so that every output the tool has ever written stays in the tests.
- **Reading:** every golden file must read back to the fixed model of its kind, and every golden file must pass
  KoSIT and Mustang without errors and warnings.
- Golden files are compared and read byte for byte (`-text` in `.gitattributes`).
- Before 1.0 model, XML and golden files may still change freely (#82); a change of the model that makes an old
  golden file read differently is then decided case by case (e.g. an expected model per golden file).
- The ZUGFeRD layer adds golden files of complete PDFs (sub-issue 3).

## Packages

```
de.steffendingel.einvoicegenerator
├── App, AppInfo                # entry point, wiring; name and version from pom.xml
├── InvoiceService, Step, ...   # process ①–⑪, knows only the interfaces
├── InvoiceCalculator           # ① pure calculation
├── api/                        # invoice model and InvoiceCodec (see below); Address, Seller,
│                               # BillingPeriod, PrecedingInvoice and Checks are shared with the old code
├── xml/                        # XML layer: XmlInvoiceCodec (CII), not yet used by the application
├── model/                      # records of the old code: Customer, References, InvoiceRequest, Invoice,
│                               # Timesheet, ValidationResult, StoredInvoice, InvoiceType
├── config/                     # Settings, ConfigLoader (YAML)
├── format/                     # DisplayFormat, PaymentNote, CancellationNote, TimesheetLabel, TextTemplate
├── html/                       # ②
├── pdf/                        # ③–⑥
├── einvoice/                   # ⑦–⑨ and reading stored invoices (format-neutral interfaces, ZUGFeRD
│                               # implementations)
├── archive/                    # ⑩ and loading stored invoices
├── numbering/                  # ① number, ⑪
└── cli/                        # invoice and cancellation dialogs (JLine)
```

- **Every interface lives next to its implementation**, so everything about one topic (e.g. PDF) is in
  one package.
- `Seller` (`api`) and `Customer` (`model`) are domain terms, although they are read from the
  configuration; `config` holds only pure configuration.
- Dependencies:
  - `api` and `format` depend on no other package; `model` depends only on `api`.
  - `config`, `html`, `pdf`, `einvoice`, `archive` and `numbering` depend only on `model` and `api` (and
    `config` and `html` on `format`), not on each other.
  - `InvoiceService` and `InvoiceCalculator` know `model`, `format` and the interfaces of the step
    packages, not their implementations.
  - `cli` and `App` know everything and connect it.
- `App` and `InvoiceService` are separate so that the process can be tested with stand-ins (e.g. an
  archive in memory); `InvoiceCalculator` is separate so that the calculation (rounding, due date) can be
  tested without any other dependency.

Further design decisions:

- **`byte[]` instead of files:** invoices and timesheets are small (a few 100 KB), so the steps are easy
  to chain and test in memory. Only `InvoiceArchive`, `InvoiceNumberSource` and `ConfigLoader` work with
  files.
- **Invoice number as `String`**, because it goes into the XML and the file name like that; the counter
  itself is numeric.
- **Errors:** technical errors are `IOException`s, check results are `ValidationResult`s.
- **Configuration:** Jackson reads the YAML files directly into the records (no annotations).
  `FAIL_ON_UNKNOWN_PROPERTIES` reports typos with their path; numbers where text is expected (e.g. a
  postcode with a leading zero written without quotes) and floating-point numbers where an integer is
  expected (e.g. `paymentTermDays: 14.7`) are rejected. Value rules (e.g. at most two decimals for the
  hourly rate, the format of customer IDs, IBAN check digits) are checked in the record constructors,
  so they also hold for values from the dialog.
- **Paths with "~":** `HomePaths` in `config` resolves `~`, `~/` and `~\` on every system, for the
  paths in `settings.yaml`, the timesheet in the dialog and `--config`.
- **Display formats, no locale:** `DisplayFormat` in `format` holds the number and date formats from
  `displayFormat` in `settings.yaml` (the defaults give German formats). One instance is created at
  start-up and passed to the calculator (payment note), the template (`format`), the service (expected
  texts of ④) and the dialog, so all of them format the same way. The locale plays no role anywhere:
  the separators come from the configuration (`DecimalFormatSymbols` of `Locale.ROOT` with the configured
  separators), date patterns may contain only the numeric fields `d`, `M` and `y` (parsed by
  `DisplayFormat` itself and built with `DateTimeFormatterBuilder`), `¤` is rejected, FreeMarker has a
  fixed locale, and `toLowerCase` and `String.format` use `Locale.ROOT`. The language of the invoice comes
  only from the template and the texts in the configuration.
- **One VAT rate:** `vatRate` in `settings.yaml` (default 19) is validated by `Settings` (greater than 0,
  less than 100, at most two decimals) and passed to `InvoiceCalculator`; everything downstream (XML,
  template, dialog) takes it from `Invoice.vatRate()`. The category is always `S`. `ConfigLoader` formats
  the rate once with `displayFormat.vatRate`, so a pattern that cannot show it fails at start-up, not
  when an invoice is generated.
- **One currency:** `currency` in `settings.yaml` (default EUR) is validated by `Settings` (three
  uppercase letters, known to `java.util.Currency`, exactly two decimals) and passed to
  `InvoiceCalculator`; the XML (BT-5) and the template take it from `Invoice.currency()`. Only currencies
  with two decimals are accepted because the amounts are always rounded to two decimals (in
  `InvoiceCalculator` and in Mustang) and `money` has exactly two decimals; rounding to other minor units
  would make our totals differ from Mustang's. The currency symbol comes only from the `money` pattern and
  is not checked against the currency. There is no VAT accounting currency (BT-6).
- **No rounding when formatting:** a format that rounded would make the PDF show another value than the
  XML. `money` must have exactly two decimals (checked at start-up); formatting hours or a VAT rate with
  more decimals than the pattern shows is an `IllegalArgumentException` (and `RoundingMode.UNNECESSARY` is
  set as a safety net). The dialog limits the hours to the decimals of the hours format. All patterns are
  checked at start-up, also by formatting sample values.
- **Number patterns are not localized:** in the `DecimalFormat` patterns, `,` and `.` always mean grouping
  and decimal separator; the output characters are `decimalSeparator` and `groupingSeparator`. A pattern
  with grouping that is not by three digits (e.g. `0,00`, a swapped pattern) is rejected.
- **Text templates:** `TextTemplate` parses, checks and fills the texts with placeholders
  (`paymentNote` and `timesheetLabel`); `PaymentNote` and `TimesheetLabel` name the allowed placeholders
  and format their values. Placeholders never take a pattern: the format always comes from
  `DisplayFormat`. They are checked when the configuration is loaded; the file name template
  (`FileNameTemplate` in `archive`) is separate and stays ISO, so that the archive keeps recognizing earlier
  invoices.
- **Payment note:** `InvoiceCalculator` formats it into `Invoice.paymentNote`, like the references, so the
  template and ⑦ (BT-20) read the same text.
- **References** (contract, order number, buyer reference, supplier number): `Customer.references` holds
  the configured values, which are only defaults for the dialog and may be `<ask>`; `InvoiceRequest` and
  `Invoice` hold the values actually used (never `<ask>`). The template and ⑦ both read
  `invoice.references`, so PDF and XML cannot disagree.
- **No prefilled input in the dialog:** JLine can prefill the input line with a default (`readLine` with a
  buffer), but with piped input (no terminal, e.g. `ExecutableJarIT`) typed characters are only appended
  to it, and Backspace or Ctrl+U have no effect. Defaults are therefore shown in brackets: Enter keeps
  the default, `-` leaves an optional value out.
- **Plausibility of invoice date and billing period:** only warnings, because a different date can be
  intended (e.g. a late invoice). Declining asks for the value again instead of aborting. The limits are
  fixed constants in `InteractiveDialog`, not settings: invoice date other than today; billing period ending
  after the invoice date; billing period starting more than 50 days before the invoice date (invoices are
  normally created at the start of the following month, so this catches a wrongly chosen month).
- **Unexpected exceptions** (bugs) are caught in `App` and reported with type, message and stack trace
  (exit code 1); input errors are reported without a stack trace.

## Libraries and their pitfalls

| Area | Library |
|---|---|
| ZUGFeRD XML, embedding, validation | [Mustang](https://github.com/ZUGFeRD/mustangproject) (`library`, `validator`) |
| Template, CII XML (XML layer) | [FreeMarker](https://freemarker.apache.org/) |
| XHTML → PDF/A | [openhtmltopdf](https://github.com/openhtmltopdf/openhtmltopdf) (fork `io.github.openhtmltopdf`) |
| PDF manipulation, text check | [PDFBox](https://pdfbox.apache.org/) |
| PDF/A check | [veraPDF](https://verapdf.org/) |
| Configuration | Jackson with `jackson-dataformat-yaml` |
| Console | [JLine](https://jline.org/) |
| Reference validation in Germany (tests only) | [KoSIT validator](https://github.com/itplr-kosit/validator) |

### PDFBox version

Mustang and openhtmltopdf both use PDFBox 3. The old `com.openhtmltopdf` (last release 2021) still uses
PDFBox 2, hence the fork. PDFBox is a direct dependency (the code uses its API) and so sets the version
for all. The `maven-enforcer-plugin` checks on every build:

- `requireMavenVersion` and `requireJavaVersion`
- `requireUpperBoundDeps`: no library in an older version than required anywhere. It found
  `commons-logging` 1.3.0 (Mustang → FOP) instead of 1.4.0 (PDFBox), which is therefore pinned in
  `dependencyManagement`. The other entry there is `slf4j-api` (see Dependency updates).
- `dependencyConvergence`, limited to `org.apache.pdfbox`: for all dependencies it fails on Mustang's own
  tree (slf4j, ph-commons, Saxon and others in slightly different versions).

The enforcer also checks the test dependencies. The KoSIT validator requires Saxon-HE 12.9 and gets 12.10
from Mustang, which `requireUpperBoundDeps` allows.

### FreeMarker

- `Configuration.VERSION_2_3_35`: record components can be read as `${customer.name}` only from
  `incompatible_improvements` 2.3.33.
- Templates end in `.ftlh`, and standard file extensions are recognized, so FreeMarker escapes `&`, `<`
  and `>`. Without that, the XHTML would be invalid and openhtmltopdf would fail. The CII template of the XML
  layer ends in `.ftlx` and is escaped for XML (also `"` and `'`).
- Amounts and dates are formatted in Java (`DisplayFormat`, available in the template as `format`, an
  instance whose methods are called as `${format.money(...)}`).
- Fixed locale (`Locale.ROOT`) and `number_format` `c`: a number printed without `format` (e.g.
  `${invoice.hours}`) is `37.5` on every system, never `37,5` because of the system language.

### openhtmltopdf

- **Missing fonts give empty pages:** in PDF/A mode, text in a font family that is not registered is
  left out silently (also for `sans-serif` or without any `font-family`), and veraPDF still reports the
  page as compliant. Therefore:
  - Carlito is registered as "Carlito", "Calibri" and "SansSerif" (openhtmltopdf's internal name for
    `sans-serif`); there are no other fonts.
  - Missing font files are an error when the converter is created.
  - Step ④ reads the text back and requires invoice number and total amount.
- Without PDF/A mode, openhtmltopdf would fall back to a non-embedded Times-Roman; it never uses system
  fonts.
- The sRGB color profile comes from the JDK (`ICC_Profile.getInstance(ColorSpace.CS_sRGB)`).
- Content outside the page box is cut off, so the left and right page margins are padding of `body`.
- The logo is PDF (stays vector, no extra library), PNG or JPEG. SVG would need Batik and is not
  supported.

### Timesheets (PDFBox, veraPDF)

- A timesheet does not have to be PDF/A itself: an Excel export without PDF/A identification and
  without color profile, appended to the invoice, gives valid PDF/A-3b, because the output intent and the
  identification of the invoice apply to the whole document.
- Pages are imported one by one (size and orientation are kept); metadata and color profile of the
  invoice apply to the whole document, those of the timesheet are dropped.
- Typical problems found by ⑥: fonts not embedded, CMYK colors (only one output intent, sRGB, is
  allowed), encryption. Password-protected or damaged files give a clear error.
- veraPDF always checks against PDF/A-3b, not against the level a file declares.
- The timesheet is both visible pages and BG-24 in the XML ("additional supporting documents", type code
  916), so it also reaches recipients that only process the XML. It is in the file twice (e.g. 26 KB
  timesheet → 41 KB XML), which was accepted (see issue #31 for making it configurable).

### Mustang

- **Conformance level:** Mustang declares PDF/A-3**u** by default. That failed in veraPDF (rule
  6.2.11.7.2, missing Unicode mapping of single characters), although Mustang's own validator reported
  "valid". The embedder sets `PDFAConformanceLevel.BASIC` → 3b.
- **Dates:** Mustang takes `java.util.Date` and formats it with the time zone that was the default when
  its formatter was created, once per thread. Midnight in another zone shifts every date in the XML by
  a day without any validator noticing. Dates are therefore passed as noon in the default zone
  (`Zugferd.date`); a test checks the dates in the XML with several time zones.
- **Dates when reading:** `ZUGFeRDInvoiceImporter` parses the invoice date and the due date with a new
  `SimpleDateFormat` (the default zone at the time of reading), but the billing period and BT-26 with the
  per-thread formatter used for writing (the zone that was the default when it was created), both as
  midnight. If the default zone changes in between, some dates shift by a day and others do not; a date that
  cannot be parsed silently becomes `null`. The reader therefore reads the dates itself from the XML (format
  102, `yyyyMMdd`, as `LocalDate`, without any time zone); everything else comes from Mustang. A test reads
  the dates with several time zones and after a change of the zone at runtime.
- **Reading a damaged file:** the importer ignores a PDF it cannot load (it only logs the error) and takes any
  file that does not start with `%PDF` for XML. The reader therefore checks first that the file is a PDF and
  that PDFBox can load it, so that a damaged file, a PDF without XML and other content give different
  messages.
- **Delivery date (BT-72)** is set to the last day of the billing period: it is optional, but without it
  Mustang writes an empty element, which gives warning PEPPOL-EN16931-R008.
- **Payment note (BT-20)** cannot be left out: without a text, Mustang writes its own "Please remit until
  02.12.2026", and an empty text gives an empty element and warning PEPPOL-EN16931-R008. A blank
  `paymentNote` is therefore rejected.
- **References:** contract (BT-12, `ContractReferencedDocument`), order number (BT-13,
  `BuyerOrderReferencedDocument`), buyer reference (BT-10, `BuyerReference`, Mustang's `referenceNumber`)
  and supplier number (BT-29, `SellerTradeParty/ID`) are written only if present. None is mandatory in
  EN 16931; the XML with and without them is valid without warnings.
- **Seller contact (BG-6)** is always written: for a freelancer, the contact is the seller, so name
  (BT-41) and email (BT-43) are the seller's, the phone (BT-42) is written only if `phone` is set. BG-6
  is optional in EN 16931 and mandatory in XRechnung. Without a phone Mustang writes no empty element;
  the XML with and without phone is valid without warnings.
- **Totals:** Mustang calculates the totals itself; ⑦ compares them with the `Invoice`, so PDF and XML
  cannot disagree.
- **Expected XML:** two tests compare the XML as text with files in `src/test/resources/expected-xml/`,
  so that a change by our code or by a Mustang update shows up as a concrete diff:
  `invoice-without-references.xml` (`ZugferdXmlGeneratorTest`, XML of ⑦, timesheet of fixed example bytes),
  `cancellation.xml` (`ZugferdXmlGeneratorTest`, XML of ⑦ for a cancellation with reason) and `einvoice-chain.xml` (`EInvoiceChainTest`, XML extracted from the finished e-invoice, all references).
  The complete files are compared as one string, with line endings normalized to LF on both sides, so
  the result does not depend on how Git checks them out; IDEs show the difference as a diff. Every run writes the actual XML to `target/actual-xml/`; an intended change is accepted by
  copying it over the expected file. The XML contains no timestamps, only the dates of the invoice;
  timestamps exist only in the PDF metadata, which is not compared. A timesheet PDF, however, contains its
  creation date and a random document ID and is embedded as Base64, so the chain test uses a checked-in
  example timesheet (`src/test/resources/timesheet/`) instead of creating one.
- **Validation:** warnings count as errors; notices (e.g. XRechnung rules such as buyer reference or
  electronic address) are ignored, they do not apply to ZUGFeRD EN 16931.
- **Metadata:** producer and creator name the tool and version, the creator and the XMP creator tool also
  the project URL. Mustang 2.26.0 appends "(via mustangproject.org ${project.version})" to the producer
  in the document information with an unreplaced placeholder; the embedder fills in the Mustang version
  from `pom.xml`. That producer differs from the XMP producer, which PDF/A-3 allows.
  Title, author and subject come only from the template (`<title>`, `<meta name="author">`,
  `<meta name="subject">`); openhtmltopdf writes them into the document information and Mustang leaves
  them unchanged. Mustang would write new XMP metadata without a title and with the tool as `dc:creator`,
  so the embedder overrides `writeDublinCoreSchema` and copies them as `dc:title`, `dc:creator` and
  `dc:description`. A value the template does not set (or sets empty) is left out of both, never replaced
  by the tool name; this keeps the Java code free of invoice text and the two metadata sets equal.

### KoSIT validator (tests only)

Step ⑨ validates with Mustang. The reference in Germany is the KoSIT validator; it is used only in tests
(`KositValidationTest` and `CiiValidationTest` of the XML layer, through the shared helper `KositValidator`,
which loads the configuration once), so the delivered tool does not grow (`org.kosit:validator`, scope `test`,
from Maven Central).

- **Test:** runs in `mvn test` (not against the JAR). It creates a complete e-invoice with `InvoiceService`
  (all references, seller contact, timesheet), extracts the XML from the PDF as a receiving system would and
  validates it. As in ⑨, errors and warnings fail the test, notices are ignored. The test also checks that
  the scenario "EN16931 (CII)" was applied and that a manipulated total is rejected, so that it cannot pass
  without validating anything. A cancellation (XML of ⑦) is validated as well, and its negative amounts are
  checked, because KoSIT would also accept a wrong sign.
- **Configuration:** the validator needs a configuration of scenarios, schemas and Schematron rules. The
  configuration for Germany (validator-configuration-xrechnung) exists only as a GitHub release; it is
  checked in unchanged in a directory named after the release asset
  (`src/test/resources/kosit/xrechnung-<version>-validator-configuration-<date>/`), so that the build
  works without network access (also in cloud sessions, where github.com is usually blocked). Its scenario "EN16931 (CII)"
  matches the profile the tool writes (`urn:cen.eu:en16931:2017`) and applies the CII D16B schema and the
  CEN rules of EN 16931; the XRechnung rules do not apply.
- **Source, licenses and update:** `src/test/resources/kosit/README.md` names the release with its
  checksum, the licenses (Apache 2.0 for the configuration, EUPL 1.2 for the CEN rules, copyright notices
  of UN/CEFACT and OASIS in the schemas) and the steps to update it. Validator and configuration are
  updated together: the configuration's changelog names the validator version it was built for.

### Dependency updates

Dependabot (`.github/dependabot.yml`) proposes version updates every Monday: one pull request for all
minor and patch updates of the libraries, one for the Maven plugins (`org.apache.maven.plugins`,
`org.codehaus.mojo`), one per major update of a library, and one for the GitHub Actions. Commit subjects
start with `[deps]`. Security updates are switched on in the repository settings and come independently
of the schedule. How these pull requests fit the workflow is described in `CLAUDE.md`.

- **veraPDF** is excluded: it always has the version Mustang brings in, because Mustang's validator uses
  it internally, its API changes in minor versions, and no enforcer rule detects a mismatch.
- **Jackson** is updated like every other library, also beyond Mustang's version (within 2.x). Its known
  vulnerabilities (polymorphic typing, deeply nested input) are not critical here, because only our own
  YAML files are read into records. Jackson 3 has a different group ID and is not proposed.
- **slf4j:** `slf4j-api` comes only from Mustang. It is in `dependencyManagement` with the same version
  property as `slf4j-nop`, so that both are updated together; an update of `slf4j-nop` alone would fail
  `requireUpperBoundDeps` against Mustang's older `slf4j-api`. slf4j 2.x is compatible.
- **KoSIT validator:** validator and configuration are updated together (see KoSIT validator above).

**Updating Mustang** needs a closer look:

- Set `verapdf.version` by hand to the version Mustang brings in (`mvn dependency:tree
  -Dincludes=org.verapdf`). A Mustang version that raises veraPDF, Jackson or slf4j beyond ours shows up
  as a failing `requireUpperBoundDeps`.
- `ZugferdXmlEmbedder` overrides the protected `writeDocumentInformation()` and uses the protected fields
  `doc` and `creatorTool` (see Metadata under Mustang). Changes there show up as compile errors or in
  `EInvoiceChainTest`; check whether the unreplaced placeholder in the producer is still there.
- A change of the XML output fails the expected XML tests; review the difference and accept it if it is
  intended (see Expected XML under Mustang).

## Storage and numbering

- The counter file holds the **next** number. It is increased only after the invoice was stored, and
  written via a temporary file. A missing file is an error (no silent start at 1); it is checked at
  start-up, not after all questions.
- Stored invoices are never overwritten: written to a temporary file, then moved without replacing
  (`ATOMIC_MOVE` would replace on Linux).
- File names come from a template, one for invoices (`fileName`) and one for cancellations
  (`cancellationFileName`). The archive finds earlier invoices by matching file names against the templates,
  always with both, as invoices and cancellations share the numbers and periods: same number → error (e.g.
  after resetting the counter); loading by number; all files of a customer and month or of a month for the
  checks for double billing and earlier cancellations (see Double billing). After a change of a template, older
  files are no longer recognized.
- Dry runs get the suffix `-dry-run` before the extension (keeping its case) and replace an earlier dry
  run of the same name (`REPLACE_EXISTING`). Both checks skip files ending in `-dry-run.pdf` (in any case)
  before matching: the patterns alone would match them, because a placeholder such as `{period}` may have
  any value. Loading an invoice by its number skips them the same way. In a dry run both checks are off, so a dry run can be repeated after the real invoice. A file
  name template ending in `-dry-run.pdf` is rejected, so that no invoice is taken for a dry run. Sending
  invoices (issue #29) must never pick up dry run files.
- Non-ASCII file names need a UTF-8 locale; without it there is a clear error (tests set
  `LC_ALL=C.UTF-8`).

## Build and packaging

- Java 17 is the minimum version (compiler `release` 17, enforcer, CI). JLine is used in its `jdk11`
  variant, without the FFM terminal classes for Java 22, so every class in the JAR runs on Java 17.
- Name, version and project URL are defined only in `pom.xml`. Maven filters them into
  `app.properties` (own directory `src/main/resources-filtered/`, because filtering would damage the
  fonts and the `${…}` expressions of the templates); `AppInfo` reads them. The manifest is not used,
  because it exists only in the finished JAR, not in tests or `exec:java`.
- The JAR contains only the tool's own classes and resources (`maven-jar-plugin`). It is named like an
  artifact from a Maven repository (`e-invoice-generator-<version>.jar`) and lies in `lib/` together
  with the libraries, which are copied there unchanged (`maven-dependency-plugin`, runtime scope). The
  manifest lists them as `Class-Path` without a directory; `java -jar` resolves these entries relative
  to the JAR, so the start scripts need no class path.
- The start scripts lie next to `lib/` and are filtered by Maven, which writes the version into the
  name of the JAR. Only `@…@` is replaced, because the bash script uses `${…}` itself. A wildcard was
  not used, so that a JAR of another version left in `lib/` cannot be started by mistake.
- Unchanged library JARs keep their license and notice files, their signatures (e.g. Saxon-HE) and
  their service registrations, and a single library can be replaced by swapping its JAR (e.g. openhtmltopdf, LGPL). A fat JAR (`maven-shade-plugin`) was used before; it had
  to merge about 86 libraries, strip their signatures and merge `META-INF/services`, and it silently
  dropped overlapping files such as all but one `NOTICE`.
- The library JARs keep their Maven file names (`artifactId-version.jar`). There are no collisions at
  present; if one appears, both plugins have to prepend the group ID.
- Uses of deprecated APIs are reported with file and line (`showDeprecation` of the compiler plugin), as
  warnings and not as errors, so that a library update does not break the build at once.
- Library logging is switched off (`slf4j-nop`, `XRLog`, java.util.logging at `SEVERE`); the tool reports
  problems itself. `App` does this at start, so the tests get the same with
  `src/test/resources/logging.properties` (set by Surefire and Failsafe).
- `*IT` tests (Failsafe) run against the finished JAR: help, version, the start script of the current
  system, a complete run to a valid e-invoice, and that every `Class-Path` entry exists in `lib/`. The start script test also covers the filtered JAR name.
