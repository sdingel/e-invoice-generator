# Architecture

How the E-Invoice Generator is built and why. For users, see the [README](../README.md); planning
happens in [GitHub issues](https://github.com/sdingel/e-invoice-generator/issues).

## Layers

The tool is built in layers (#82) that exchange the invoice model of `api` through one interface,
`InvoiceCodec` (see Invoice model and interface):

| Layer | Package | Task |
|---|---|---|
| XML layer | `xml` | invoice model ↔ CII XML (EN 16931); `XmlInvoiceCodec` for `InvoiceFormat.CII` |
| ZUGFeRD layer | `zugferd` | invoice model ↔ PDF/A-3b with embedded CII XML; `ZugferdInvoiceCodec` for `InvoiceFormat.ZUGFERD`, delegates the XML to any `InvoiceCodec` |
| Business layer | `business` | the business flow: builds the invoice model, numbering, storage; knows the layers only through `InvoiceCodec` |
| Application | `app` | entry point, configuration, dialogs; wires the business layer with the implementations of the layers |

- `api` is the contract only and depends on no other package. The layers know `api`, not each other: the
  ZUGFeRD layer gets its delegate through the constructor, and `App` wires `new ZugferdInvoiceCodec(new
  XmlInvoiceCodec(), configuration)`. Only `app` knows the implementations (see Packages for the dependency
  rules). So the ZUGFeRD layer can be tested with a stand-in delegate, and a
  further format (e.g. XRechnung) would be another implementation of the same interface.
- The business layer builds the complete invoice model, including all its texts (payment terms, description of
  the timesheet), and knows the layers only through `InvoiceCodec`. It never sees HTML, PDF pages or XML.
- The layers get their configuration (layout only) and read template, logo, images and fonts in their
  constructors, so writing and reading do no file I/O and a missing file is noticed at start-up.

## Business flow

`InvoiceService` (`business`) runs the process with stand-ins for its four collaborators: `InvoiceNumberSource`
(counter file), `InvoiceFactory` (builds the model, no other dependency), `InvoiceCodec` (the ZUGFeRD layer) and
`InvoiceArchive` (file system).

- `findExisting`: warning about double billing (same customer number and month): reads the stored files and
  sorts out cancelled invoices, and among them the ones that were already replaced (see Double billing); the
  others can be replaced by the new invoice (see Replacement invoices).
- `findCancellation`: looks for a stored cancellation of an invoice (see Double billing).
- `prepare`: takes the next number (`peekNext`, without using it up) and builds the invoice with the
  factory; the dialog shows it as summary. For a dry run the number gets the prefix `dryRunPrefix` (see below),
  so the service has to know already when preparing whether it is a dry run.
- `prepareCancellation`: the same for the full cancellation of a stored invoice (see Cancellations), with a
  number from the same counter.
- `generate`: after confirmation, checks that the number is still the next one, writes the invoice with the
  codec as ZUGFeRD, stores it and uses up the number (`markUsed`).
- `generateDryRun` (`--dry-run`): the same up to storing, then `InvoiceArchive.storeDryRun`; the number stays
  unused. The invoice is the one the next real run would create (same content and metadata), except for the
  prefix of its number, so a template can be tested on the finished PDF. Like `generate` when storing, it
  fails if the number without the prefix is already used by a stored invoice or cancellation
  (`InvoiceArchive.findNumber`, dry runs ignored), so that it fails where the real run would (#124).
- **Prefix of a dry run** (#107): `dryRunPrefix` in `settings.yaml` (default "ENTWURF-", the separator is part of
  it) comes before the number of a dry run, e.g. "ENTWURF-302": in the model and therefore in the PDF, in the XML
  (BT-1), in the payment reference and through `{number}` in the file name. A dry run is otherwise a valid
  e-invoice; with the next real number, one sent by mistake would make that number exist twice. The prefix must
  not be blank, so that a dry run is always recognizable; it is trimmed like every value of the configuration, so
  its separator cannot be a space. The check that the number is still the next one compares the number without
  the prefix (`numberWithoutDryRunPrefix`), and `generateDryRun` refuses an invoice without the prefix. The suffix
  `-dry-run` of the file name stays, so that the archive keeps recognizing dry runs by their names.
- `loadInvoice`: reads a stored invoice back by its number (see Reading stored invoices).
- `findPrevious`: loads the invoice or cancellation with the number before the next one (`loadInvoice`), for the
  check of the date order in the dialogs (#107). No such file (e.g. before the first invoice created with the
  tool) gives nothing; a file that cannot be read (or more than one with the number) gives the reason.

`prepare` and `prepareCancellation` return a `PreparedInvoice`: the invoice together with the configured
customer it is for. The archive needs the customer for the file name (`{customerShortName}`, `{customerId}`),
which the invoice model does not contain; the constructor checks that the customer number of the buyer is the
customer's.

Rules for the order and for failures:

- The number is used up last, so an abort or a failure loses no number. Another invoice may have been
  created between `prepare` and the confirmation, so the number is checked again before writing.
- Nothing is written before storing, after all checks; a failure leaves no file behind. The codec validates
  every invoice it writes: its findings are an `InvoiceValidationException`, nothing is stored and the number
  stays free. The dialogs show the findings one per line.
- If using up the number fails after storing, the message names the stored file and asks to set the counter
  by hand; the duplicate number check of the archive catches a forgotten counter later.
- A dry run is chosen on the command line, not in the dialog. It is a separate method of the service and of
  the archive rather than a flag, so that a real run cannot skip using up the number by mistake.
- **A dry run makes the same checks as a real run** (#124): it should show what a real run would do now. So
  the dialogs warn about double billing, ask whether the invoice replaces a cancelled invoice, stop at an
  invoice that was already cancelled and ask about unreadable files in a dry run too, and the number is checked
  (see `generateDryRun`). Dry run files are still ignored by all checks. Accepted consequences: a dry run after
  the real invoice (e.g. to test a template change) gets the double billing warning and has to be confirmed; a
  dry run of cancelling an invoice that is already cancelled is no longer possible (another invoice serves to
  test the template); a replacement that was already created cannot be repeated as a dry run, as its original
  is no longer offered.
- **No progress of single steps:** the service does not see the steps of the ZUGFeRD layer, so the dialogs
  show only "Creating the invoice …" and the result.
- **Timesheet:** the dialog checks that the file can be read and is a PDF (`%PDF-`), and warns about a file name
  or content that does not fit the configuration of the customer (see Choosing the timesheet). Everything else
  (damaged, encrypted, fonts not embedded, CMYK colors, see Timesheets) is found when the invoice is written,
  as findings of the ZUGFeRD layer; the dialog then aborts without storing anything and the invoice can be
  created again with a corrected timesheet.
- **Errors:** findings and invoices that cannot be read are `InvoiceValidationException`s, whose message names
  no file; the service adds the location. Real file I/O errors are `IOException`s. An unexpected internal
  `IOException` of a layer is an `UncheckedIOException`, which `App` reports as a bug.

## ZUGFeRD layer (`zugferd`)

`ZugferdInvoiceCodec` implements `InvoiceCodec` for `InvoiceFormat.ZUGFERD`: a PDF/A-3b invoice with the CII XML
embedded as `factur-x.xml`, ZUGFeRD profile EN 16931 (#87). All XML work is done by the delegate, any
`InvoiceCodec` for `InvoiceFormat.CII`; CII calls are passed through to it unchanged. Mustang is used only to
embed and to validate, not to create or read the XML.

**Configuration** (`ZugferdConfiguration`): template, logo, `DisplayFormat`, producer and creator, all layout.
`ConfigLoader` sets producer and creator from `AppInfo` (name, version, project URL); the layer reads the
version of Mustang itself. The XML is determined by the invoice alone.

**Writing** has four steps, one package-private class each, which the facade runs in this order:

1. **Create HTML** (`HtmlCreator`): fills the template with FreeMarker. The template gets only `invoice` (the
   model), `format` (`DisplayFormat`), `bankAccount` (`BankAccount`, the bank details of the configured seller,
   see Cancellation) and `logo` (only if configured). For an invoice, `bankAccount` must be the bank details of
   its seller, otherwise the invoice is rejected, so that PDF and XML cannot disagree (#120). The template is
   read and parsed in the constructor, so a syntax error is noticed at start-up; `?new` is disabled, so a
   template cannot create Java objects.
2. **Create PDF** (`PdfCreator`): renders the XHTML as PDF/A-3b (openhtmltopdf), reads the text back, appends
   the pages of the attachments (PDFBox) and checks PDF/A-3b (veraPDF). Each part is a method of its own and is
   tested directly.
3. **Create and embed XML** (`XmlEmbedder`): gets the CII XML from the delegate and embeds it with Mustang,
   with the ZUGFeRD and PDF/A metadata.
4. **Validate** (`ZugferdValidator`): Mustang's validator on the finished invoice.

- **Order:** the pages are appended (step 2) before the XML is embedded (step 3), because appending pages
  afterwards breaks the XMP metadata and the PDF/A conformance. The facade guarantees the order; it is no rule
  for the caller anymore.
- **Findings:** step 2 collects the findings of the text check and of veraPDF (e.g. fonts not embedded or CMYK
  colors in a timesheet) before it stops; an attachment that is not a readable PDF (damaged, password-protected)
  stops at once. Step 4 reports errors and warnings of the validator (notices, e.g. XRechnung rules, are
  ignored). Each finding becomes one line of the `InvoiceValidationException`, so that the problems can be fixed
  in one go.
- **Text check:** in PDF/A mode, openhtmltopdf silently drops text in a font family that is not registered,
  and veraPDF still reports the empty page as compliant. So step 2 looks for the invoice number and the gross
  amount (for a cancellation and a replacement invoice also the number of the preceding invoice), formatted with
  the `DisplayFormat`. An own template without a part for cancellations, or one that does not show the note of a
  replacement invoice, fails here, and the message hints at it.
- **Profile:** the layer writes the profile EN 16931, a fixed value, so the delegate must write exactly the
  specification identifier `urn:cen.eu:en16931:2017` (BT-24). Mustang neither checks this when embedding nor
  does its validator notice a mismatch between the XMP metadata and the XML, so step 3 checks it itself. The
  XML layer already reads every XML it writes back, so the ZUGFeRD layer does not repeat that.
- **Images:** the template may use the logo and every image (PDF, PNG, JPEG) in the directory of an own
  template, not in its subdirectories. They are read in the constructor (`Images`); the rendering gets
  resources only from there and reads no files and no URLs. Any other resource (another file, a URL, a style
  sheet) is a finding, because openhtmltopdf would leave it out silently. Data URIs are allowed.
- **Several attachments** cannot be written yet: the validator reports the two false warnings CII-SR-475 and
  CII-SR-476 (see Tests of the XML layer), and warnings are findings. They are not ignored at runtime; a test
  expects exactly these two warnings, so it notices when the rules are fixed. The dialog asks for exactly one
  timesheet.

**Text of a timesheet** (#116): `PdfTextExtractor` (interface) and `PdfBoxTextExtractor` extract the text of a PDF
for the content check of the dialog (see Choosing the timesheet). PDFBox may only be used in this layer, so `App`
wires the implementation into the dialog, and the dialog tests use a stand-in. A PDF that cannot be read (damaged,
password-protected) is an `InvoiceValidationException`; the text is returned as it is, normalized by the caller.

**Reading** a PDF extracts the embedded XML (`XmlExtractor`, own PDFBox code) and reads it with the delegate;
the facade returns the delegate's model with `InvoiceFormat.ZUGFERD`. The data come only from the XML, never from
the visible PDF. Anything that is not a PDF (`%PDF-`) goes to the delegate directly. The extraction is strict:
the PDF must contain exactly one embedded file `factur-x.xml`; older names such as `zugferd-invoice.xml` or
`xrechnung.xml` are not accepted, and everything else in the PDF (pages, XMP, other files) is ignored. There is
no validation when reading: the invoice was validated when it was written.

### Tests of the ZUGFeRD layer

- One test class per step (`HtmlCreatorTest`, `PdfCreatorTest`, `XmlEmbedderTest`, `ZugferdValidatorTest`) and
  for the extraction (`XmlExtractorTest`); they test the parts directly, e.g. veraPDF with a PDF that is not
  PDF/A or the embedding with a wrong specification identifier.
- **Round trip** model → ZUGFeRD → model with the real XML layer, with the models of the XML layer tests that
  have at most one attachment (`ZugferdInvoiceCodecTest`): every written invoice is validated, so writing needs
  real, valid CII. A stand-in delegate shows that CII calls and input that is not a PDF go through unchanged and
  that the data come only from the XML.
- `EInvoiceChainTest` checks the whole chain from the outside: Mustang's validator, Mustang's importer as a
  receiving system would use it, the pages and the read-back.
- **Golden files** (`ZugferdGoldenFileTest`, `src/test/resources/golden/zugferd/`), as for CII (see Golden
  files): `invoice-01.pdf` (with the checked-in one-page timesheet as attachment), `cancellation-01.pdf`,
  `replacement-01.pdf`, from
  fixed models in the test. The guard compares only the XML embedded in a newly written invoice with the XML
  embedded in the newest golden PDF of its kind; the PDFs themselves are never compared, because every PDF has
  its own timestamps and document ID, and its bytes depend on the versions of openhtmltopdf, PDFBox and
  Mustang. A change of the PDF alone (layout, metadata) therefore triggers nothing; a new golden PDF is added
  by hand when it seems useful. Every golden PDF must read back to its fixed model. A golden file is never
  changed or deleted.

## Reading stored invoices

A cancellation (issue #45) takes the data of the original invoice from the XML embedded in the stored invoice
instead of entering it again, and the checks for double billing read the stored invoices of a month. Reading
goes through the layers:

| Step | Interface (implementation) | Input | Output |
|---|---|---|---|
| Find | `InvoiceArchive.load` (file system) | invoice number | `StoredFile` (location and bytes) |
| Find | `InvoiceArchive.find` (file system) | billing period | locations of the stored files |
| Read the file | `InvoiceArchive.read` (file system) | location | `StoredFile` |
| Read the invoice | `InvoiceCodec.readInvoice` (ZUGFeRD layer → XML layer) | bytes | `InvoiceWithFormat` |

`InvoiceService.loadInvoice` runs them and checks that the file is a ZUGFeRD invoice (the codec would also read
plain CII) and that the number in the XML is the requested one, so a file that matches only by its name is an
error. An invoice that cannot be read is an `InvoiceValidationException` whose message names the file, also for
an unexpected `RuntimeException` while reading it (e.g. from PDFBox for a damaged PDF, #105).

- **Finding the file:** `load` matches the file names against the file name template with
  `patternForNumber`, like the duplicate number check when storing, and ignores dry runs. No match is a
  `NoSuchInvoiceException` (an `IOException`, so that the dialog can ask again) that says that only files
  matching the current template are found; more than one match names all of them.
- **What is read:** the complete invoice model, with all checks of the XML layer and of the model (see XML
  layer). A cancellation takes period, line item, currency and references from it, and buyer and seller from
  the current configuration.
- **Older invoices:** invoices created before #87 (with Mustang's generator) cannot be read, e.g. because the
  customer number (BT-46) is missing, so they cannot be cancelled. Accepted: before 1.0 there are no real
  invoices (#82). From 1.0 on, the golden files keep every written invoice readable.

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
  due date (BT-9), no payment reference (BT-83, #107) and there are no bank details (BG-16), which would ask for a transfer to the seller's
  account, and the seller has none in the model either (`Seller.withoutBankDetails()`). The PDF still shows
  the bank details in the footer, like an invoice: there they belong to the letterhead and are no payment
  request (#120). The template gets them as `bankAccount` from the configured seller, for invoices and
  cancellations alike, not from the model. The payment terms (BT-20) are `cancellationNote` from
  `settings.yaml`, because the model requires them for every invoice (see Texts in the model). No attachments
  (BG-24).
- **Model:** `Invoice` has a type (`InvoiceType`: `INVOICE` 380, `CANCELLATION` 384), the preceding invoice
  (required for a cancellation, see Replacement invoices for an invoice) and the note, for a cancellation the
  optional reason; its due date is `null` exactly for cancellations, and
  its quantity and amounts are negative exactly for cancellations. `InvoiceFactory.createCancellation`
  takes billing period, line item (quantity negated), currency and references from the read original, even if
  `settings.yaml` has changed since, and buyer and seller from the current configuration (#82), e.g. a new
  address. It recalculates the amounts with the same rules and checks that they are the negated amounts of the
  original; rounding half up is symmetric (`BigDecimal` rounds away from zero). The cancellation date
  must not be before the date of the original, and an original that is itself a cancellation is refused.
- **Writing:** the same as for an invoice, without attachments. The text check of the ZUGFeRD layer also
  expects the number of the original and finds the negative gross amount; an own template without a part for
  cancellations fails there, and the message hints at it.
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
- **`CancellationDialog`** (`app`) asks for the number unless it was given, loads and shows the original and
  stops (exit code 1) if it is not found (given on the command line; entered in the dialog it is asked again,
  probably a typo, which `NoSuchInvoiceException` tells apart from other errors), if it is itself a cancellation,
  if it was already cancelled or if its customer is not configured. Then it shows the differences to the
  configuration, asks for date and reason, shows a summary and
  generates after confirmation; declining or Ctrl+C is exit code 2. The invoice dialog and the cancellation
  dialog share questions, outputs and their frame (errors, abort, generating including the dry run, the
  `Outcome`) through the package-private `DialogSupport`.
- **Customer:** the customer number of the buyer (BT-46) identifies the customer in `customers.yaml`
  (`Customer.isBuyerOf`; numbers are unique there and must never change once used, #88). There is no matching
  by name and no choice of the customer: a name or address may change, the number may not. A number that is
  not configured stops the dialog with a message that hints at a changed customer number.
- **Differences:** buyer (name, address, contact, e-mail) and seller (name, address, VAT ID, tax number,
  e-mail, phone: everything of the seller in the XML of a cancellation, #107) of the original are compared
  exactly with `customers.yaml` and the seller of `settings.yaml` (`InvoiceService.seller()`); all differences
  are shown in one block right after the original and have to be confirmed ("Continue anyway?",
  default no). Without a difference nothing is asked. The cancellation takes buyer and seller from the
  configuration anyway, so the block says what will change on the cancellation.
- **Date:** today by default; another date, or a date before the invoice or cancellation with the previous
  number, has to be confirmed as for invoices; a date before the original is asked again (the factory would refuse
  it).
- **Dry run:** the cancellation is created with `generateDryRun`, with the same checks as a real cancellation
  (#124, see Business flow): an earlier cancellation of the invoice stops it, unreadable files have to be
  confirmed. Before #124 both were only a note or a warning in a dry run.
- **After the cancellation** the dialog points to the corrected invoice and says that its dialog asks whether it
  replaces the cancelled invoice.

### Replacement invoices

After a cancellation, the correct invoice is created with the normal dialog (#124). It refers to the cancelled
invoice and to its cancellation, e.g. "Diese Rechnung ersetzt Rechnung 301 vom 03.11.2026, die mit
Stornorechnung 303 vom 10.11.2026 storniert wurde." (recommended by a tax advisor). It stays a normal invoice
(380) with due date, bank details, payment reference and timesheet.

- **XML:** BG-3 (`InvoiceReferencedDocument`, BT-25 number, BT-26 date) refers to the **cancelled original
  invoice**, not to the cancellation, and the text is the invoice note (BT-22). BG-3 may occur only once in CII
  (EN 16931), so only one of the two can be referenced in a structured way. Reasons for the original: EN 16931
  names "a preceding invoice is corrected" as a use of BG-3, and it is the original that is corrected; the tax
  rules on corrected invoices require a specific and unambiguous reference to the original invoice (own
  assessment from secondary sources, no tax advice); a receiving system that matches documents by BG-3 would
  otherwise link a positive invoice to a negative cancellation; and cancellation and replacement both point to
  the original (a star instead of a chain), so all documents of the case are found by the original's number in
  BG-3, as `findCancellation` already does for cancellations. KoSIT accepts an invoice 380 with BG-3 and BT-22
  without errors and warnings (golden file `replacement-01`).
- **Text:** `replacementNote` in `settings.yaml` (`ReplacementNote`), like `cancellationNote`, with the
  placeholders `{precedingInvoiceNumber}`, `{precedingInvoiceDate}`, `{cancellationNumber}` and
  `{cancellationDate}`. The same text is in the PDF and in BT-22; the built-in template shows it at the place of
  the sentence of a cancellation about the cancelled invoice, before the sentence about the contract.
- **The model holds the finished text, not the cancellation.** Number and date of the cancellation are only input
  for the text, like the due date in the payment terms: the request (`InvoiceRequest.replaced`, a
  `CancelledInvoice` with the original and its cancellation) carries them, and `InvoiceFactory.create` builds the
  text and puts it into the model. The model has the original (`precedingInvoice`, BG-3) and the text (`note`,
  BT-22), so reading the XML restores the model completely and the round trip keeps working. A template can show
  number and date of the cancellation only within the text; another wording is a matter of `replacementNote`.
- **`note` instead of `cancellationReason`:** BT-22 is one field of the model, with a meaning that depends on the
  type like `paymentTerms`: for a cancellation the optional reason, for an invoice the text about the replaced
  invoice. `CiiReader` reads BT-22 into `note` without looking at the type.
- **Rules:** an invoice has `precedingInvoice` and `note` both or neither, and is not dated before the preceding
  invoice (see Model). The date of the replacement must not be before the date of the cancellation either: the
  model cannot check this (it does not know the cancellation), so the factory refuses it, and the dialog checks
  it before.
- **Dialog** (`InteractiveDialog`, after the billing period): first a note about originals that were already
  replaced, then the double billing warning with "Continue anyway?" as before (whoever stops there does not
  need the next question), then, if there is at least one cancelled invoice of the customer and month that was
  not replaced yet, the question which one the invoice replaces, with "No, a new independent invoice" as the
  last entry. There is no default, because a wrong choice ends up permanently in an invoice that can only be
  cancelled. An invoice date before the chosen cancellation is an error (not a warning, as the factory refuses
  it); the dialog then asks for the invoice date again and the question again (the billing period stays). The
  summary shows the reference and the text.
- **Already replaced:** an original that a stored invoice (380) of the customer and month refers to in BG-3 is
  not offered, only noted; the replacement itself is a normal invoice that is not cancelled and gets the usual
  double billing warning. If it is cancelled later, it is offered in turn.
- **Not supported:** an original in another month or for another customer is not found and cannot be referenced;
  the new invoice is then simply an independent invoice. A wrong customer does not need a reference (each
  customer gets a cancellation and a new invoice of their own), and a wrong month is very unlikely (the tool
  warns about an existing invoice and about an old billing period). If needed, a new issue (e.g. an option
  `--replaces <number>`).

### Double billing

The archive returns all stored files that match a pattern, not only the first one, with both file name
templates (`InvoiceArchive.find`), and the service reads each of them through the codec to get type, number
and preceding invoice. A file that cannot be read (also one that disappears or was not created by the
tool) becomes an `UnreadableFile` with its location and reason instead of an error, because one foreign file in
the output directory must not block the tool; the dialogs name it in a warning and ask whether to continue,
because it could be the invoice or cancellation that is looked for. For the same reason an unexpected
`RuntimeException` while reading a single file (e.g. from PDFBox for a damaged PDF) also makes it an
`UnreadableFile` (#105). Dry runs are never read.

- **New invoice** (`findExisting`): all files of the month (`find(period)`), of which those whose buyer has the
  customer number of the customer are kept, so an invoice is found even if the customer's name or short name has
  changed since (#88). The cancellation of an invoice has the same customer number and period as the invoice
  (both come from the original), so the same lookup finds it, and so does it find a replacement invoice (#124),
  which has the customer and month of the original too. Only invoices without a cancellation among these
  files are warned about, with all their file names. A cancelled invoice is either offered for replacement (see
  Replacement invoices) or, if an invoice of the customer refers to it in BG-3, noted as replaced ("Invoice 302
  for 10/2026 was cancelled by 303 and replaced by 304."); `findExisting` returns the dates of the cancelled
  invoices and of their cancellations for the question and the text. Files that cannot be read are reported for
  the whole month, as each of them could belong to the customer.
- **Already cancelled** (`findCancellation`): the files of the invoice's month, of **all customers** (pattern
  with only `{period}` fixed, `FileNameTemplate.patternFor(BillingPeriod)`), and a cancellation whose BT-25 is
  the invoice number. Looking by month only also finds the cancellation if the customer's short name has
  changed since. A template without `{period}` matches all files, so all of them are read.
- Reading every file of a month takes a moment per file, but there are only a few invoices per
  month; an index file would be another source of truth next to the stored invoices.

## Invoice model and interface (`api`)

The layers (see Layers) exchange the invoice model in `api` through one interface. `api` is the contract only
and depends on no other package; the business layer builds the model, the layers write and read it.

### Model

```java
record Invoice(InvoiceType type, String invoiceNumber, LocalDate invoiceDate, LocalDate dueDate,
               BillingPeriod period, Seller seller, Buyer buyer, References references,
               LineItem item, String currency, Totals totals, String paymentTerms,
               String paymentReference, PrecedingInvoice precedingInvoice, String note,
               List<Attachment> attachments)
record LineItem(String name, BigDecimal quantity, Unit unit, BigDecimal unitPrice, BigDecimal vatRate)
record Totals(BigDecimal netAmount, BigDecimal vatAmount, BigDecimal grossAmount)
record Buyer(String name, Address address, String customerNumber, String email, String contact)
record Attachment(String fileName, String description, byte[] content)
```

- **Rule:** the XML is determined by the model alone. Every value in it is a value of the model, including
  the texts built from the configuration (payment terms BT-20, payment reference BT-83, description of an
  attachment BT-123), or
  follows from the model by a fixed rule of the format (codes such as `380` or `HUR`, the seller as contact,
  the line net amount BT-131 and its sum BT-106, the last day of the billing period as delivery date BT-72, no
  bank details for a cancellation). The configuration of the layers is layout only
  (template, logo, number and date formats, the bank details for display, producer), so the XML layer needs no configuration and a round
  trip gives back the complete model.
- **Texts in the model:** payment terms and attachment descriptions are business content like the item name
  (BT-153). The business layer builds them once from the configured templates, so PDF and XML cannot differ.
  The cost: the due date is in the model twice (BT-9 and inside the text), which cannot be checked. The
  payment terms are required for cancellations too (e.g. "Wird mit der korrigierten Rechnung verrechnet."):
  useful for the recipient, and the rule is simpler. Texts that are only in the PDF are part of the template,
  e.g. the sentence of a cancellation about the cancelled invoice: it is built from the preceding invoice
  (BT-25, BT-26), which the XML holds as structured values, not as a sentence. The text of a replacement
  invoice (#124) is in the XML (BT-22) and therefore in the model (`note`), built by the business layer from
  `replacementNote`, because it also names the cancellation, which the XML holds nowhere else.
- **Payment reference** (BT-83, #107): the remittance information of the transfer, e.g. "Rechnung 302 vom
  02.11.2026", so that banking software of the buyer can fill it in and incoming payments can be matched
  automatically. The business layer formats it from `paymentReference` in `settings.yaml` like the payment
  terms. Only an invoice has one: a cancellation has no payment instructions (BG-16), so the model rejects a
  payment reference there. For an invoice it is optional in the model, because the invoices created before #107
  (and the golden file `invoice-01`) have none; every new invoice gets one. At most 140 characters (the limit of
  the SEPA remittance information), checked only by the model: a too long reference is reported by the dialog
  when the invoice is prepared, not when the configuration is loaded. The built-in template does not show it (it
  only helps automatic transfers); an own template may.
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
  Therefore `Seller.iban` is optional in the model (the BIC only with an IBAN), and `InvoiceFactory` checks that
  the configured seller has one. The footer of a cancellation PDF shows the bank details all the same: the
  template takes them from `bankAccount` (the configured seller), not from `invoice.seller` (#120).
- **One record with a type**, not a sealed interface with one record per type: only three fields differ
  (due date; preceding invoice and reason), Java 17 has no pattern matching in `switch`, and one record is
  simpler for the template. `InvoiceType` and `Unit` have no codes (380/384, `HUR`); they are details of the
  CII mapping.
- **Line item and totals as records of their own,** so that `InvoiceFactory` can use `Totals.calculate`
  before a complete `Invoice` can be built. There is exactly one line item; going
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
- **E-mail addresses** of seller and buyer are checked for plausibility only (`Checks.requireEmail`, #107):
  exactly one "@", at least one character before it, after it a domain with a dot, no whitespace. That catches
  typos such as a missing "@" or domain, but is no full check (RFC 5322). As a check of the model it applies to
  the configuration (the customer checks its e-mail the same way, so that a typo is reported when
  `customers.yaml` is loaded) and to reading stored invoices.
- **Attachments** (BG-24) instead of timesheets: file name (BT-125-2, mandatory for an embedded attachment),
  description and content. Always PDF for now, so there is no MIME type; adding one later is compatible. The
  model does not check the content; an unusable PDF is a validation error when a ZUGFeRD invoice is written.
  `equals` and `hashCode` compare the content (records compare arrays by reference), and the array is copied
  in and out.
- **References** (BT-10, BT-12, BT-13, BT-29) are the values on the invoice; the `<ask>` of the configured
  values is a concept of the configuration and the dialog and stays in `business.ConfiguredReferences`.

### Checks and normalization

The canonical constructors check the business rules, so every instance, whether built by the business layer or
read from a document, is an invoice the tool can have written:

- Required values must not be `null` or blank (`references` is `References.NONE` and `attachments` an empty
  list when there are none); blank optional texts become `null`.
- **Invoice:** due date not before the invoice date, quantity greater than 0, a seller with IBAN, preceding
  invoice and note both or neither (a replacement invoice, #124), not dated before the preceding invoice.
  **Cancellation:** no due date, preceding invoice required and not after the
  cancellation, quantity less than 0, no attachments, no bank details of the seller.
- Quantity and unit price with at most two decimals (quarter hours, whole cents), unit price greater than 0,
  VAT rate greater than 0 and less than 100 with at most two decimals, currency a known ISO 4217 code with
  two decimals: so the value in the XML is exactly the one shown in the PDF. These checks are in the public
  `Checks`, which the classes of the business layer use too (e.g. `InvoiceFactory` for VAT rate and
  currency).
- The totals are exactly those calculated from the line item; the file names of the attachments are unique.
- **Normalization:** records compare `BigDecimal` with `equals`, which includes the scale (`37.5` ≠ `37.50`).
  So the constructors normalize: quantity, unit price and amounts get two decimals, the VAT rate loses its
  trailing zeros (`19`, not `19.00`; `20`, not `2E+1`). A value that would lose decimals is rejected. A round
  trip therefore gives an equal model.

### Calculation rule

`Totals.calculate(quantity, unitPrice, vatRate)` (or `Totals.calculate(LineItem)`): net = quantity × unit
price, VAT = net × VAT rate / 100, each rounded half up to two decimals, gross = net + VAT. It exists only
here: the business layer (`InvoiceFactory`) uses it to build an invoice, and the constructor of `Invoice`
checks against it, also for every invoice that is read. Amounts of cancellations are negative (#45); rounding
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
- **No file I/O in the interface:** the layers get their configuration and load template, logo, images and
  fonts in their constructors, so a missing file is noticed at start-up. The XML layer needs no configuration;
  the ZUGFeRD layer gets template, logo, `DisplayFormat`, producer and creator.
- **`InvoiceValidationException`:** input that cannot be processed (an unreadable invoice when reading, an
  attachment that is not a usable PDF when writing) is a checked exception of its own, not an `IOException`,
  because no real I/O happens. It has a message only, no list of problems: reading stops at the first
  violation; writing puts all findings of the validators into the message, one per line, so they need not be
  fixed one run at a time. The message does not name a file; the caller adds it. Only an unexpected internal
  `IOException` is an `UncheckedIOException`.

## XML layer (`xml`)

`XmlInvoiceCodec` implements `InvoiceCodec` for `InvoiceFormat.CII`: UN/CEFACT Cross Industry Invoice (CII D16B)
according to EN 16931, specification identifier `urn:cen.eu:en16931:2017`, which is also the ZUGFeRD profile
EN 16931 (#86). It writes and reads the XML with own code; Mustang only embeds and validates (#82). It needs no
configuration, knows only `api` and is the delegate of the ZUGFeRD layer in the application.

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
  KoSIT accepts), invoice e-mail address (BT-49), contact (BT-56), item name (BT-153), payment terms (BT-20),
  payment reference (BT-83, only if present).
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
     the writer derives by a fixed rule (see Content) must be the derived ones. Values that the model requires
     depending on the type (the due date of an invoice, the preceding invoice of a cancellation) are checked by
     the reader, because the model rejects them with a `NullPointerException` (#105): reading never throws a
     `RuntimeException` for invalid input.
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

  Payment terms (BT-20), payment reference (BT-83), item name (BT-153) and the descriptions of the attachments
  (BT-123) are read into the model like every other value.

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
  with several attachments (see ZUGFeRD layer); the dialog asks for exactly one.
- **Golden files** (`CiiGoldenFileTest`, `src/test/resources/golden/cii/`): see below.

### Golden files

From the first real invoice on (e.g. release 1.0), every invoice the tool has created must stay readable
(#82). Golden files keep the output of earlier versions in the tests:

- One series per kind of invoice: `invoice-01.xml`, `invoice-02.xml`, ..., `cancellation-01.xml`, ...,
  `replacement-01.xml`, ... (#124); the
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
- **An expected model per golden file** where the model has grown: `invoice-01` has no payment reference (BT-83,
  added in #107 with `invoice-02`), so it reads back to the fixed model without one (`Kind.model(int)`). The
  same holds for the golden PDFs of the ZUGFeRD layer.
- The ZUGFeRD layer has golden files of complete PDFs, guarded by their embedded XML (see Tests of the ZUGFeRD
  layer).

## Packages

```
de.steffendingel.einvoicegenerator
├── api/          # invoice model and InvoiceCodec, the contract between the layers
├── format/       # DisplayFormat: number and date formats of invoice and dialog
├── xml/          # XML layer: XmlInvoiceCodec (CII)
├── zugferd/      # ZUGFeRD layer: ZugferdInvoiceCodec, delegates the XML
├── business/     # business layer: InvoiceService, InvoiceFactory, Customer, ConfiguredReferences (with <ask>),
│                 # InvoiceRequest, PreparedInvoice, archive (InvoiceArchive, FileInvoiceArchive,
│                 # FileNameTemplate), invoice number counter, PaymentNote, PaymentReference, CancellationNote,
│                 # TimesheetLabel, TextTemplate, TimesheetSelection (with PeriodPattern, HoursPattern)
└── app/          # App (wiring), AppInfo, invoice and cancellation dialogs, TimesheetQuestion, HoursQuestion,
                  # Console/JLineConsole, ConfigLoader with Settings, HomePaths, ConfigException
```

`business` and `app` are flat (#88): about 15 classes each, and package-private classes such as
`FileNameTemplate` and `DialogSupport` stay hidden. There is no root package; the main class is
`de.steffendingel.einvoicegenerator.app.App`.

- **Dependency rules:**
  - `api` and `format` depend on no other package.
  - `xml` knows only `api`; `zugferd` and `business` know `api` and `format`.
  - The layers (`xml`, `zugferd`, `business`) do not know each other: `business` knows the other layers only
    through `InvoiceCodec`.
  - Only `app` knows the implementations and connects them.

  - Libraries per package (besides the JDK, i.e. `java..` and its XML APIs `javax.xml..`, `org.w3c.dom..`,
    `org.xml.sax..`, which every package may use):

    | Package | Project packages | Libraries |
    |---|---|---|
    | `api` | – | – |
    | `format` | – | – |
    | `xml` | `api` | FreeMarker |
    | `zugferd` | `api`, `format` | FreeMarker, PDFBox (incl. XmpBox), openhtmltopdf, veraPDF, Mustang |
    | `business` | `api`, `format` | – |
    | `app` | all | Jackson, JLine, `com.openhtmltopdf.util` (only to quieten its logging) |

  `ArchitectureTest` checks these rules with ArchUnit (#95): a positive list per package, so a new library or
  package dependency fails until the rules and this table are changed. Every production class must be in one
  of the six packages. Only production code is checked; tests may use other packages (e.g. `EInvoiceChainTest`
  in `zugferd` uses `xml`).
- **Every interface lives next to its implementation**, so everything about one topic is in one package.
- `Seller` (`api`) and `Customer` (`business`) are domain terms, although they are read from the
  configuration; `app` holds only the configuration files and their loading.
- `App` and `InvoiceService` are separate so that the process can be tested with stand-ins (e.g. an
  archive and a codec in memory); `InvoiceFactory` is separate so that the calculation (rounding, due date,
  texts) can be tested without any other dependency.
- **Tests** are in the package of the class they test. Tests of the whole chain with the real layers
  (`InvoiceServiceIntegrationTest`, `KositValidationTest`) are in `app`, which wires the layers;
  `EInvoiceChainTest` (ZUGFeRD and XML layer only) is in `zugferd`, and the validators used by several tests
  (`KositValidator`, `MustangTestValidator`) are in `xml`. `ArchitectureTest` is in the root package
  (`de.steffendingel.einvoicegenerator`), the only test there, because it checks all packages. The test data
  of the business layer (`business.TestData`) takes seller, buyer and references from the test data of the model (`api.TestData`).

Further design decisions:

- **`byte[]` instead of files:** invoices and timesheets are small (a few 100 KB), so the steps are easy
  to chain and test in memory. Only `InvoiceArchive`, `InvoiceNumberSource` and `ConfigLoader` work with
  files.
- **Invoice number as `String`**, because it goes into the XML and the file name like that; the counter
  itself is numeric.
- **Errors:** file I/O errors are `IOException`s; findings of the layers and invoices that cannot be read are
  `InvoiceValidationException`s (see Interface).
- **Configuration:** Jackson reads the YAML files directly into the records (no annotations on them, so
  `business` does not depend on Jackson). `FAIL_ON_UNKNOWN_PROPERTIES` reports typos with their path; numbers where text is
  expected (e.g. a postcode with a leading zero written without quotes) and floating-point numbers where an
  integer is expected (e.g. `paymentTermDays: 14.7`) are rejected. `customers.yaml` is read directly into
  `Customer` (with `Address` and `ConfiguredReferences`). `ConfigLoader` passes the values of `settings.yaml` to
  the constructors of `InvoiceFactory`, `FileInvoiceArchive`, `FileInvoiceNumberSource` and
  `ZugferdConfiguration`; `Settings` holds these objects and the `DisplayFormat`, and `App` only wires them
  (#88). Value rules (e.g. at most two decimals for the hourly rate, the format of customer IDs, IBAN check
  digits, VAT rate and currency, the file name templates) are checked in the constructors of the classes that
  use them, so they also hold for values from the dialog and in tests; `ConfigLoader` turns their errors into a
  `ConfigException` that names the file. It checks itself only required keys, paths and what spans several
  keys (the VAT rate must fit `displayFormat.vatRate`; customer IDs and numbers are unique). A path that the
  file system rejects (e.g. `|` on Windows) is a `ConfigException` that names file and key, not an unexpected
  error (#105). The defaults of VAT rate and currency are in `InvoiceFactory`.
- **Trimming: always for input, never otherwise (#106):** values that the user enters are trimmed, the model
  and the reading of stored invoices never trim. The dialog trims every answer; `ConfigLoader` trims every text
  of `settings.yaml` and `customers.yaml` centrally with a Jackson deserializer for `String`, so the records need
  no trimming of their own (`Seller` is part of `api` and must not trim). Blank optional values still become
  `null` in the records. The only exceptions are `displayFormat.decimalSeparator` and
  `displayFormat.groupingSeparator`: a space is a valid grouping separator (e.g. `1 234,50`) and would
  otherwise silently become "no grouping". This matches the reading rule of the XML layer that values are
  taken exactly as written: an invoice reads back to the same values, and a cancellation finds its customer by
  the customer number exactly as it is on the invoice.
- **Paths with "~":** `HomePaths` in `app` resolves `~`, `~/` and `~\` on every system, for the
  paths in `settings.yaml` and `customers.yaml` (`timesheet.directory`), the timesheet in the dialog and `--config`. An invalid path for `--config` is a
  usage error that names the option (#105).
- **Display formats, no locale:** `DisplayFormat` in `format` holds the number and date formats from
  `displayFormat` in `settings.yaml` (the defaults give German formats). One instance is created at
  start-up and passed to the factory (payment terms, description of the timesheet), the ZUGFeRD layer
  (`format` in the template, expected texts of the text check) and the dialog, so all of them format the same
  way. The locale plays no role anywhere, with one exception (the patterns of the timesheet selection, see
  below):
  the separators come from the configuration (`DecimalFormatSymbols` of `Locale.ROOT` with the configured
  separators), date patterns may contain only the numeric fields `d`, `M` and `y` (parsed by
  `DisplayFormat` itself and built with `DateTimeFormatterBuilder`), `¤` is rejected, FreeMarker has a
  fixed locale, and `toLowerCase` and `String.format` use `Locale.ROOT`. The language of the invoice comes
  only from the template and the texts in the configuration.
- **One VAT rate:** `vatRate` in `settings.yaml` (default 19) is validated by `InvoiceFactory` (greater than 0,
  less than 100, at most two decimals); everything downstream (XML,
  template, dialog) takes it from the line item (`invoice.item.vatRate`). The category is always `S`. `ConfigLoader` formats
  the rate once with `displayFormat.vatRate`, so a pattern that cannot show it fails at start-up, not
  when an invoice is generated.
- **One currency:** `currency` in `settings.yaml` (default EUR) is validated by `InvoiceFactory` (three
  uppercase letters, known to `java.util.Currency`, exactly two decimals); the XML (BT-5) and the template take it from `Invoice.currency()`. Only currencies
  with two decimals are accepted because the amounts are always rounded to two decimals (`Totals.calculate`)
  and `money` has exactly two decimals; other minor units would need another calculation rule. The currency symbol comes only from the `money` pattern and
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
  (`paymentNote`, `paymentReference`, `cancellationNote` and `timesheetLabel`); `PaymentNote`,
  `PaymentReference`, `CancellationNote` and `TimesheetLabel` name the allowed placeholders and format their
  values. Placeholders never take a pattern: the format always comes from
  `DisplayFormat`. They are checked when the configuration is loaded; the file name template
  (`FileNameTemplate` in `business`) is separate and stays ISO, so that the archive keeps recognizing earlier
  invoices.
- **Payment note, payment reference and timesheet label:** `InvoiceFactory` formats them into the model
  (`Invoice.paymentTerms`, `Invoice.paymentReference`, the description of the attachment), so the template and
  the XML (BT-20, BT-83, BT-123) read the same text.
- **References** (contract, order number, buyer reference, supplier number): `Customer.references` holds
  the configured values, which are only defaults for the dialog and may be `<ask>`; `InvoiceRequest` and
  `Invoice` (`api.References`) hold the values actually used (never `<ask>`). The template and the XML layer
  both read `invoice.references`, so PDF and XML cannot disagree.
- **No prefilled input in the dialog:** JLine can prefill the input line with a default (`readLine` with a
  buffer), but with piped input (no terminal, e.g. `ExecutableJarIT`) typed characters are only appended
  to it, and Backspace or Ctrl+U have no effect. Defaults are therefore shown in brackets: Enter keeps
  the default, `-` leaves an optional value out.
- **Plausibility of invoice date, billing period and hours:** only warnings, because an unusual value can be
  intended (e.g. a late invoice). Declining asks for the value again instead of aborting. The limits are
  fixed constants in `InteractiveDialog` and `HoursQuestion`, not settings: invoice date other than today; billing period ending
  after the invoice date; billing period starting more than 50 days before the invoice date (invoices are
  normally created at the start of the following month, so this catches a wrongly chosen month); more than
  200 hours (#107; e.g. "375" typed for "37,5"; also for a default taken from the timesheet with Enter).
- **Dates in the order of the numbers** (#107): invoices and cancellations share the counter, so their dates must
  follow the order of the numbers. Both dialogs load the stored invoice or cancellation with the previous number
  (next number − 1, `InvoiceService.findPrevious`) before they ask for the date; a date before its date is a
  warning like the others. If there is no such file or it cannot be read, the check is skipped (an unreadable
  file is mentioned once, before the question). The same in a dry run. All warnings about one date are shown
  together and confirmed with one question.
- **Choosing the timesheet** (#116): the dialog asks for the timesheet before the hours, after the check for
  double billing and the question about a replacement, so that the billing period is known and the hours can be
  taken from the timesheet (#127). `TimesheetQuestion` (`app`) does the file system work: the
  directory is `timesheet.directory` of the customer or `timesheetDir` of `settings.yaml` (both resolved by
  `ConfigLoader`, not checked for existence: a missing directory, e.g. an unmounted drive, is only a note in the
  dialog). It lists the PDF files directly in it (by the extension `.pdf` in any case; no subdirectories, no
  hidden files such as macOS's `._` files) that match `timesheet.fileNamePattern`, newest first by last modification
  (in the time zone of the system), at most 10; Enter takes the newest, a number another one, and any other
  input is a path as before (with Tab completion). Without a directory or a matching file it asks for the path.
  A path entered by hand that does not match the pattern, a missing text of `timesheet.mustContain` and a PDF
  whose text cannot be checked (no text, e.g. a scan, or not readable) are warnings, shown together and
  confirmed with one question; declining asks for the timesheet again, with the list. The text is extracted only
  if `mustContain` or `hoursPattern` needs it, once per chosen file, and is passed on with the timesheet that is
  finally confirmed. The same in a dry run. The key was called `fileName` until #127; it was renamed to
  `fileNamePattern` (no special message for the old name, it is an unknown key) so that it is not confused with
  `fileName` of `settings.yaml`, the template of the invoice file name.
- **Hours from the timesheet** (#127): `timesheet.hoursPattern` (optional) locates the total in the text of the
  timesheet, e.g. `"Insgesamt Gebucht: {hours}"` (an export of a time tracking tool, decimal hours with a point)
  or `"Summe {hours}"` (hours:minutes). `HoursPattern` (`business`) checks it when `customers.yaml` is loaded
  (exactly one `{hours}`, no other placeholder, text besides it, because a bare `{hours}` would match every
  number) and finds every match: the text around `{hours}` is matched with whitespace as `\s+` (Unicode,
  including non-breaking spaces and line breaks; PDFBox may put the total on a line of its own), case-insensitive,
  on the NFC-normalized text, i.e. like `mustContain`, but as a regular expression, so that the text found can be
  shown as it is written. `{hours}` accepts `37`, `37.5`, `37,5` and `37:30`, independent of `displayFormat`
  (the timesheet is written by another program); without a thousands separator `.` and `,` are unambiguous. The
  number must not continue before or after the match (no "37" taken from "137" or "37.5.1"). `h:mm` is converted
  exactly (`BigDecimal` division without rounding; e.g. 37:10 has no finite decimal and is not used).
  `HoursQuestion` (`app`) makes it the default of the hours only if it could be typed in the dialog (at most the
  decimals of the hours input, positive, minutes below 60); several matches with the same value are one (the
  total is repeated on every page of a multi-page export), different values, nothing found or a text that
  cannot be read (only if `mustContain` has not already warned about it) are a note and there is no default. The
  default is never used silently: the line with the value and the text it was found in comes before the question,
  and hours that differ from it are a warning, confirmed together with the plausibility warning. The checked-in
  test timesheet got a total line for this, so `ExecutableJarIT` takes the default end to end; the older golden
  files still embed the timesheet without it (`stundennachweis-2026-10-without-total.pdf`), new golden files
  were added for the new one.
- **Patterns of the timesheet selection:** `TimesheetSelection` (`business`, part of `Customer`) holds and checks
  the configuration; `PeriodPattern` parses `{from:<pattern>}` and `{to:<pattern>}`, which, unlike the
  placeholders of `TextTemplate`, take a pattern: the texts must match what other programs write (e.g.
  "Oktober 2026", Jira's "01/Okt./26"), which a numeric `DisplayFormat` cannot express. The patterns are
  `DateTimeFormatter` patterns in the language of `timesheet.locale` (default `de`); this is **the only place
  where a locale is used**, and it affects only the comparison with the timesheet, never the invoice. Unknown
  language tags (not in `Locale.getAvailableLocales()`) and patterns that cannot format a date are errors when
  `customers.yaml` is loaded. The abbreviated month names depend on the CLDR data of the Java version (Java 17
  writes German "Sept.", older data "Sep."), and other programs may use other data; no Java option fixes this
  for one pattern (`java.locale.providers=COMPAT` gives yet other names and is removed in Java 23, a locale
  provider of our own would affect the whole JVM). So `timesheet.monthAbbreviations` (optional, exactly 12
  non-blank entries) replaces them: `PeriodPattern` splits the date pattern at every `MMM` and `LLL` outside of
  quoted text and builds the formatter with `DateTimeFormatterBuilder.appendPattern` for the rest and
  `appendText(MONTH_OF_YEAR, Map)` for the month; the builder keeps optional sections (`[...]`) across the calls.
  Full month names and day names still come from the locale. The file name pattern knows only `*` and `?` (no character classes), ignores case
  and compares NFC-normalized names, because macOS stores umlauts decomposed; the dates filled in are literal.
  The content check normalizes whitespace (including non-breaking spaces) to one space, ignores case
  (`Locale.ROOT`) and normalizes to NFC, like the text check of the ZUGFeRD layer does for whitespace.
- **Unexpected exceptions** (bugs) are caught in `App` and reported with type, message and stack trace
  (exit code 1); input errors are reported without a stack trace.

## Libraries and their pitfalls

| Area | Library |
|---|---|
| ZUGFeRD embedding, validation | [Mustang](https://github.com/ZUGFeRD/mustangproject) (`library`, `validator`) |
| Template, CII XML (XML layer) | [FreeMarker](https://freemarker.apache.org/) |
| XHTML → PDF/A | [openhtmltopdf](https://github.com/openhtmltopdf/openhtmltopdf) (fork `io.github.openhtmltopdf`) |
| PDF manipulation, text check | [PDFBox](https://pdfbox.apache.org/) |
| PDF/A check | [veraPDF](https://verapdf.org/) |
| Configuration | Jackson with `jackson-dataformat-yaml` |
| Console | [JLine](https://jline.org/) |
| Reference validation in Germany (tests only) | [KoSIT validator](https://github.com/itplr-kosit/validator) |
| Package and library dependencies (tests only) | [ArchUnit](https://www.archunit.org/) (core only, without its JUnit integration) |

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
  - The text check of the ZUGFeRD layer reads the text back and requires invoice number and total amount.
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
- Typical problems found by veraPDF: fonts not embedded, CMYK colors (only one output intent, sRGB, is
  allowed), encryption. Password-protected or damaged files give a clear error.
- veraPDF always checks against PDF/A-3b, not against the level a file declares.
- The timesheet is both visible pages and BG-24 in the XML ("additional supporting documents", type code
  916), so it also reaches recipients that only process the XML. It is in the file twice (e.g. 26 KB
  timesheet → 41 KB XML), which was accepted (see issue #31 for making it configurable).

### Mustang

Mustang is used only in the ZUGFeRD layer, to embed the XML (`ZUGFeRDExporterFromA3`) and to validate the
finished invoice (`ZUGFeRDValidator`). Its generator and importer were replaced by the XML layer (#86, #87):

- **Problems of the generator and importer** (the reasons for the XML layer): Mustang takes `java.util.Date`
  and formats it with the time zone that was the default when its per-thread formatter was created, so midnight
  in another zone shifted every date in the XML by a day without any validator noticing; the importer parsed
  some dates with another formatter, and a date it could not parse silently became `null`. Mustang wrote own
  content (without a payment note its English "Please remit until …", without a delivery date an empty element
  that gives warning PEPPOL-EN16931-R008), and its object model had to be mapped in both directions. The
  importer also ignores a PDF it cannot load (it only logs the error) and takes any file that does not start with
  `%PDF` for XML. The own extraction (`XmlExtractor`) and the XML layer avoid all of this.
- **Embedding a finished XML:** `setXML` accepts only an XML that contains `<rsm:CrossIndustry`; it does not
  check the profile against the specification identifier (BT-24), and neither does the validator, so the layer
  checks it (see ZUGFeRD layer).
- **Conformance level:** Mustang declares PDF/A-3**u** by default. That failed in veraPDF (rule
  6.2.11.7.2, missing Unicode mapping of single characters), although Mustang's own validator reported
  "valid". The embedder sets `PDFAConformanceLevel.BASIC` → 3b.
- **Validation:** warnings count as errors; notices (e.g. XRechnung rules such as buyer reference or
  electronic address) are ignored, they do not apply to ZUGFeRD EN 16931.
- **Metadata:** producer and creator come from the configuration of the layer (`App` sets the tool name and
  version, the creator also the project URL); the creator is also the XMP creator tool. Mustang 2.26.0 appends
  "(via mustangproject.org ${project.version})" to the producer in the document information with an
  unreplaced placeholder; the embedder fills in the version of the Mustang library, which it reads from the
  Maven properties in Mustang's JAR. That producer differs from the XMP producer, which PDF/A-3 allows.
  Title, author and subject come only from the template (`<title>`, `<meta name="author">`,
  `<meta name="subject">`); openhtmltopdf writes them into the document information and Mustang leaves
  them unchanged. Mustang would write new XMP metadata without a title and with the tool as `dc:creator`,
  so a subclass of the exporter overrides `writeDublinCoreSchema` and `writeDocumentInformation` (extension
  points Mustang provides; it has no setters for these) and copies them as `dc:title`, `dc:creator` and
  `dc:description`. A value the template does not set (or sets empty) is left out of both, never replaced
  by the tool name; this keeps the Java code free of invoice text and the two metadata sets equal.

### KoSIT validator (tests only)

The ZUGFeRD layer validates every invoice with Mustang. The reference in Germany is the KoSIT validator; it is used only in tests
(`KositValidationTest` and `CiiValidationTest` of the XML layer, through the shared helper `KositValidator`,
which loads the configuration once), so the delivered tool does not grow (`org.kosit:validator`, scope `test`,
from Maven Central).

- **Test:** runs in `mvn test` (not against the JAR). It creates a complete e-invoice with `InvoiceService`
  (all references, seller contact, timesheet), extracts the XML from the PDF as a receiving system would and
  validates it. As in the ZUGFeRD layer, errors and warnings fail the test, notices are ignored. The test also checks that
  the scenario "EN16931 (CII)" was applied and that a manipulated total is rejected, so that it cannot pass
  without validating anything. A cancellation (XML of the XML layer) is validated as well, and its negative amounts are
  checked, because KoSIT would also accept a wrong sign.
- **Configuration:** the validator needs a configuration of scenarios, schemas and Schematron rules. The
  configuration for Germany (validator-configuration-xrechnung) exists only as a GitHub release. The build
  downloads the release asset (`download-maven-plugin`, phase `generate-test-resources`), checks its SHA-256 and
  unpacks it unchanged into `target/test-classes/kosit/configuration/`, a fixed path, so that only the properties
  in `pom.xml` name the release (#133). The build needs network access to github.com (also allowed in cloud sessions) only
  once: the plugin caches the file in `~/.m2`, which the Maven cache of the CI covers. Checked in, the configuration made up more than half of the repository. A single test in the IDE
  without Maven needs one `mvn test-compile` first. Its scenario "EN16931 (CII)"
  matches the profile the tool writes (`urn:cen.eu:en16931:2017`) and applies the CII D16B schema and the
  CEN rules of EN 16931; the XRechnung rules do not apply.
- **Source, licenses and update:** `src/test/resources/kosit/README.md` names the properties in `pom.xml`
  for release and checksum, the licenses (Apache 2.0 for the configuration, EUPL 1.2 for the CEN rules, copyright notices
  of UN/CEFACT and OASIS in the schemas) and the steps to update it. Validator and configuration are
  updated together: the configuration's changelog names the validator version it was built for.

### Dependency updates

Dependabot (`.github/dependabot.yml`) proposes version updates every Monday: one pull request for all
minor and patch updates of the libraries, one for the Maven plugins (`org.apache.maven.plugins`,
`org.codehaus.mojo`, `io.github.download-maven-plugin`), one per major update of a library, and one for the GitHub Actions. Commit subjects
start with `[deps]`. Security updates are switched on in the repository settings and come independently
of the schedule. How these pull requests fit the workflow is described in `CLAUDE.md`.

- **veraPDF** is excluded: it always has the version Mustang brings in, because Mustang's validator uses
  it internally, its API changes in minor versions, and no enforcer rule detects a mismatch.
- **Jackson** is updated like every other library, also beyond Mustang's version (within 2.x). Its known
  vulnerabilities (polymorphic typing, deeply nested input) are not critical here, because only our own
  YAML files are read into records. Jackson 3 has a different group ID and is not proposed.
- **slf4j:** `slf4j-api` comes only from Mustang (and from ArchUnit in the tests). It is in
  `dependencyManagement` with the same version property as `slf4j-nop`, so that both are updated together; an
  update of `slf4j-nop` alone would fail `requireUpperBoundDeps` against Mustang's older `slf4j-api`. slf4j 2.x is compatible.
- **KoSIT validator:** validator and configuration are updated together (see KoSIT validator above).
- **Licenses:** an update that changes a NOTICE file, brings a library with a license that is not allowed or
  a POM license name that is not mapped yet fails the build (see Licenses below, also for new libraries).

**Updating Mustang** needs a closer look:

- Set `verapdf.version` by hand to the version Mustang brings in (`mvn dependency:tree
  -Dincludes=org.verapdf`). A Mustang version that raises veraPDF, Jackson or slf4j beyond ours shows up
  as a failing `requireUpperBoundDeps`.
- The subclass of the exporter in `XmlEmbedder` overrides the protected `writeDublinCoreSchema` and
  `writeDocumentInformation` and uses protected fields (see Metadata under Mustang). Changes there show up as
  compile errors or in `XmlEmbedderTest`; check whether the unreplaced placeholder in the producer is still
  there.
- Mustang no longer writes the XML, so its updates cannot change it; a change of the validator's rules shows up
  in `ZugferdValidatorTest`, `CiiValidationTest` and the round trip tests (e.g. when the false warnings for
  several attachments are fixed).

## Storage and numbering

- The counter file holds the **next** number. It is increased only after the invoice was stored, and
  written via a temporary file. A missing file is an error (no silent start at 1); it is checked at
  start-up, not after all questions.
- Stored invoices are never overwritten: written to a temporary file, then moved without replacing
  (`ATOMIC_MOVE` would replace on Linux).
- File names come from a template, one for invoices (`fileName`) and one for cancellations
  (`cancellationFileName`). The archive finds earlier invoices by matching file names against the templates,
  always with both, as invoices and cancellations share the numbers and periods: same number → error (e.g.
  after resetting the counter); loading by number; all files of a month for the checks for double billing and
  earlier cancellations (see Double billing), which then compare the customer number in the XML. After a change of a template, older
  files are no longer recognized.
- Dry runs get the suffix `-dry-run` before the extension (keeping its case) and replace an earlier dry
  run of the same name (`REPLACE_EXISTING`). Both checks skip files ending in `-dry-run.pdf` (in any case)
  before matching: the patterns alone would match them, because a placeholder such as `{period}` may have
  any value. Loading an invoice by its number skips them the same way. In a dry run both checks are off, so a dry run can be repeated after the real invoice. A file
  name template ending in `-dry-run.pdf` is rejected, so that no invoice is taken for a dry run. Sending
  invoices (issue #29) must never pick up dry run files.
- Non-ASCII file names need a UTF-8 locale; without it there is a clear error (tests set
  `LC_ALL=C.UTF-8`).

### Accepted technical risks (one user)

The tool is used by a single person on a single computer. Therefore (#105):

- **No forced write to disk:** invoices and the counter are written via a temporary file and renamed, but not
  forced to disk (`FileChannel.force`). A power failure or system crash right after writing could leave an
  empty file; this is accepted.
- **No lock against parallel runs:** two dialogs started at the same time almost always end with an error (the
  number check before writing and the duplicate number check of the archive); in a small window two invoices
  with the same number could be stored. This is accepted.

## Build and packaging

- Java 17 is the minimum version (compiler `release` 17, enforcer, CI). JLine is used in its `jdk11`
  variant, without the FFM terminal classes for Java 22, so every class in the JAR runs on Java 17.
- Name, version and project URL are defined only in `pom.xml`. The version is `${revision}` with the default
  `1.0.0-SNAPSHOT` in the properties (CI-friendly versions of Maven); a release build sets it with
  `-Drevision=1.0.0` (#27). The `flatten-maven-plugin`, which writes the resolved version into the installed POM,
  is not needed, because nothing is deployed to a Maven repository. Maven filters them into
  `app.properties` next to `AppInfo` in `app` (own directory `src/main/resources-filtered/`, because filtering would damage the
  fonts and the `${…}` expressions of the templates); `AppInfo` reads them. The file is written in
  ISO-8859-1 (`propertiesEncoding` of the `maven-resources-plugin`), the encoding that
  `Properties.load(InputStream)` expects. The manifest is not used,
  because it exists only in the finished JAR, not in tests or `exec:java`.
- The JAR contains only the tool's own classes and resources (`maven-jar-plugin`). It is named like an
  artifact from a Maven repository (`e-invoice-generator-<version>.jar`) and lies in `lib/` together
  with the libraries, which are copied there unchanged (`maven-dependency-plugin`, runtime scope). The
  manifest lists them as `Class-Path` without a directory; `java -jar` resolves these entries relative
  to the JAR, so the start scripts need no class path.
- The start scripts lie next to `lib/` and are filtered by Maven, which writes the version into the
  name of the JAR. Only `@…@` is replaced, because the bash script uses `${…}` itself. A wildcard was
  not used, so that a JAR of another version left in `lib/` cannot be started by mistake.
- **Staging directory and ZIP** (#132): all files of the download are written to `target/dist/` (property
  `dist.directory`; the JAR, the libraries, the resources and the license plugin write there instead of directly
  into `target/`). The path is fixed and without the version, so tests, scripts and documentation can name it:
  `target/dist/e-invoice-generator` starts the tool after `mvn verify`. The `maven-assembly-plugin` (package
  phase, declared after the other plugins of that phase, so that it runs last) packs all of `target/dist/` into
  `target/e-invoice-generator-<version>.zip` (`src/assembly/distribution.xml`), below the top-level directory
  `e-invoice-generator-<version>/` named like the ZIP. The list of files exists in one place only, what the
  plugins write to `target/dist/`; the descriptor takes the whole directory. The Linux start script gets mode
  0755 in the ZIP, so it needs no `chmod +x` after unpacking; the other files get 0644. The ZIP is not attached
  to the project (`attach` false), as nothing is deployed. The CI uploads the ZIP itself (`upload-artifact` with
  `archive: false`), so the download is named like the file and is not a ZIP in a ZIP; the release uses the
  same file (see Releases). "Extract All" in the Windows Explorer proposes a folder named like the ZIP, which leads to a nested
  directory of the same name; `README.md` points this out.
- The download (`target/dist/`, and the ZIP) contains next to `lib/`:
  the start scripts; `README.txt` (`src/dist/README.txt`, filtered with `@…@` for name, version and URL;
  short on purpose, with first steps and a link to `README.md`, so that it need not be kept in step with
  it); `examples/config/` (copied unchanged from `examples/config/`, the same path as in the repository, so
  that texts can name one path for both); `examples/templates/invoice.ftlh` (the built-in template, copied
  from `src/main/resources/templates/`, so there is one source); and the license files (see Licenses).
  `DistributionFilesIT` checks `README.txt` and that the examples match their sources.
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
  `LicenseFilesIT` checks the license files of the download (see Licenses), `DistributionFilesIT`
  `README.txt` and the examples, `DistributionZipIT` the ZIP: every entry lies below the top-level directory, it
  contains exactly the files of `target/dist/` (with the same content), and the start script is executable
  (read with the Unix permissions of zipfs, `enablePosixFileAttributes`). `ThirdPartySourcesZipIT` checks the
  third-party sources ZIP (see Licenses).

### Releases

A release is the build of a tagged commit of `main`, published on the Releases page of GitHub with two files:
the application ZIP and the third-party sources ZIP. GitHub deletes the artifacts of workflow runs after 90
days; releases stay. How to make one: "Releasing" in `README.md`.

- **Tags and versions:** tags are named `vX.Y.Z`, nothing else; the first release is `v1.0.0`. The owner sets
  the tag (or Claude on the owner's explicit request) on exactly the `main` commit whose snapshot was tested.
  The version of the release comes from the tag (`-Drevision=X.Y.Z`); `pom.xml` keeps the snapshot version.
- **One workflow** (`build.yml`), also triggered by tags `v*`. The job `build` is the same for snapshots and
  releases (`mvn verify`, upload of both ZIPs as artifacts); the only difference is `-Drevision`, so that the
  tested snapshot is as close to the release as possible. `.github/scripts/release.sh version` determines the
  version and checks it in every build: the revision in `pom.xml` is `X.Y.Z-SNAPSHOT`, and `X.Y.Z` is greater
  than the newest release tag, so that after a release every build fails until the version is raised. For a
  tag it also checks that the tag has the format `vX.Y.Z`, the tagged commit is on `main` and the tag is the
  version in `pom.xml` without `-SNAPSHOT`. The checkout has the whole history (`fetch-depth: 0`) for the tags
  and `main`.
- **Job `release`:** runs only for tags, after `build`, and is the only job with `contents: write`. It
  downloads the two ZIPs verified by `build` (`download-artifact` with `skip-decompress`, as it would otherwise
  unpack them),
  creates the release as a draft titled like the tag, uploads the files and then publishes it, so that a failure
  never leaves a half-published release; after a failure it deletes the draft. The tag stays, is deleted by
  hand and set again after the fix.
- **Release notes** come from the section "Unreleased" of `CHANGELOG.md` (`release.sh notes`); the job stops
  before publishing if it is empty. If a pull request from a `dependabot/*` branch was merged since the previous
  release tag (found by the subjects of the merge commits), it adds the line "Updated libraries". After the
  release, the pull request raising the version renames "Unreleased" to the version with its date, so that the
  file matches the published notes. Rules for the entries: `CLAUDE.md`.
- **Immutable releases** (repository setting): files and tag of a published release cannot be changed, and the
  tag name of a deleted release cannot be used again; a broken release is replaced by the next patch version.
- **Test of the job:** `workflow_dispatch` with the input `test-release` runs `build` as a snapshot and `release`
  up to the draft, under the name `test-release-<run id>`, which is not a release tag and creates no tag; the
  draft is deleted by hand afterwards.

### Windows

The tool runs on Windows in production. The CI builds and tests only on Linux; the Windows specific parts
(start script `e-invoice-generator.cmd`, paths with `~\` and drive letters, non-ASCII file names, the console)
are tested by hand on Windows, e.g. before a release (#105).

## Licenses

Own reading of the licenses, no legal advice. The tool is Apache 2.0; the libraries in `lib/` are
redistributed unchanged. The check behind this is documented in issue #35. Every license allows this together
with Apache 2.0 code: Apache 2.0, MIT, BSD-3-Clause, EDL 1.0 (BSD-3-Clause), MPL 2.0 (Saxon-HE, Rhino;
veraPDF, which is dual-licensed GPL-3.0 or MPL-2.0 and used under MPL-2.0) and LGPL 2.1 or later
(openhtmltopdf). The download contains, next to `lib/`:

- **`LICENSE`:** our license, copied from the project root by the `maven-resources-plugin`.
- **`THIRD-PARTY.txt`:** generated by `license-maven-plugin` (`add-third-party`, package phase) from the POMs
  of the runtime libraries; test libraries are not shipped and not listed. `licenseMerges` maps the many
  names of a license in the POMs to one SPDX identifier. A POM name that is not mapped yet shows up as a
  forbidden license; then add it to the matching `licenseMerge`.
- **`NOTICE`** (`src/dist/NOTICE`): the NOTICE files of all library JARs, unchanged (Apache 2.0 §4(d)
  requires them to be passed on; the others are included for completeness), grouped by identical text,
  each section headed by the libraries containing it. It is written by hand, because no plugin collects
  NOTICE files from JARs. `LicenseFilesIT` compares it with the JARs in `target/dist/lib/` (whitespace does not
  count): a NOTICE that is missing or changed by an update, a section that no JAR contains any more and a
  wrong list of libraries fail the build, and the message names the JAR entry to copy from.
- **`licenses/`** (`src/dist/licenses/`, not filtered): the full texts of the licenses that are referenced
  but not contained in all JARs (Apache 2.0, MPL 2.0, LGPL 2.1, GPL 3.0, OFL 1.1); the license texts with
  copyright notices of the libraries whose JAR contains no license file and which require them (BSD/MIT
  style and EDL: dom4j, JLine, StAX Utilities, istack, the Adobe XMP code in veraPDF's XMP library, the
  James Clark notice that Saxonica ships with Saxon-HE); the fonts and color profiles inside the Mustang
  JAR; and `SOURCES.txt`. `README.txt` lists every file; `LicenseFilesIT` checks that the list and the
  directory match. The Apache 2.0 libraries without license file need nothing beyond `Apache-2.0.txt`.

Details:

- **Allow list:** `includedLicenses` with `failOnBlacklist` and `failOnMissing`: a library with a license
  that is not on the list, or without a license in its POM, fails the build, also in Dependabot pull
  requests. A library with several licenses passes if one of them is allowed; GPL-3.0-or-later is not on
  the list, so veraPDF passes through MPL-2.0 only. A new license needs a decision (is it compatible, what
  must be shipped) before it is added.
- **Source code (MPL, LGPL, GPL):** `licenses/SOURCES.txt` names where the source code is: the project
  repositories, and the sources JAR of exactly the shipped version on Maven Central. MPL 2.0 allows this.
  For LGPL and GPL a link to a third-party server is weaker, because the distributor stays responsible for
  the availability. Therefore every release has a second file, `e-invoice-generator-<version>-third-party-sources.zip`
  (#27), named in `README.txt` and `SOURCES.txt` of the download. It is built in every `mvn verify` from the
  staging directory `target/third-party-sources/` (property `sources.directory`, descriptor
  `src/assembly/third-party-sources.xml`, top-level directory named like the ZIP) and uploaded as CI artifact
  like the application ZIP. It contains the sources JARs of the libraries licensed only under LGPL/GPL
  (`openhtmltopdf-core`, `openhtmltopdf-pdfbox`; `copy-dependencies` with `classifier` `sources`), the GNU
  FreeFont sources and a `README.txt` (`src/third-party-sources/`, filtered with `@…@`). Not the Mustang library:
  it is Apache 2.0, only FreeSans inside it is GPL, and the FreeFont archive covers it. The MPL components keep
  the link in `SOURCES.txt`. `ThirdPartySourcesZipIT` checks that every library of `THIRD-PARTY.txt` with only
  LGPL/GPL licenses has its sources JAR in the ZIP, that there are no others, and the README.
- **FreeFont sources:** the FreeSans.ttf in the Mustang JAR is byte for byte the one of GNU FreeFont 20100919
  (version 1.344, not the newer release 20120503), so the ZIP contains `freefont-sfd-20100919.tar.gz`, the FontForge
  sources of that release (signature checked with the GNU keyring when it was chosen). The
  `download-maven-plugin` downloads it from ftp.gnu.org with a fixed SHA-256 (properties `freefont.file`,
  `freefont.sha256`) and retries, because ftp.gnu.org often resets connections; it is cached in `~/.m2` like the
  KoSIT configuration. `ThirdPartySourcesZipIT` compares the SHA-256 of FreeSans.ttf in the Mustang JAR with that
  of the 20100919 release: if a Mustang update changes the font, it fails and names what to update.
- **Replacing a library (LGPL):** the JARs in `lib/` are unchanged and found by file name via the
  manifest `Class-Path`; a modified openhtmltopdf can be put in place of the original under the same name.
  Our own source code and build instructions are public.
- **FreeSans:** Mustang's JAR contains `FreeSans.ttf` from GNU FreeFont (GPL-3.0-or-later with font
  exception), next to Source Sans Pro and Source Serif Pro (OFL) and two ICC profiles. The font is a
  separate file in an unchanged JAR (mere aggregation); its license, the GPL text and the source location
  are shipped. Our templates use only Carlito (OFL, its license is in our JAR).
- **veraPDF XMP library:** its POM names BSD-3-Clause, but its source files are under GPL-3.0/MPL-2.0
  (veraPDF's changes) on top of the Adobe XMP Toolkit (BSD). The overview shows the POM's license;
  `licenses/verapdf-xmp-core.txt` explains this, and the library is listed with the other veraPDF libraries
  in `SOURCES.txt`.
- **When the libraries change:** after an update, `LicenseFilesIT` names changed NOTICE files. A new
  library whose JAR contains no license file: check whether its license requires a copyright notice to be
  passed on (BSD, MIT), and if so add its license file to `licenses/` and `README.txt`. A new MPL, LGPL or
  GPL library goes into `SOURCES.txt`.
