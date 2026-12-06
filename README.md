# E-Invoice Generator

[![Build](https://github.com/sdingel/e-invoice-generator/actions/workflows/build.yml/badge.svg)](https://github.com/sdingel/e-invoice-generator/actions/workflows/build.yml)

Command-line tool for freelancers that creates monthly invoices as hybrid **ZUGFeRD e-invoices**
(PDF/A-3 with embedded XML, profile EN16931), including a timesheet.

> **Status:** usable from the command line (dialog), steps ① to ⑪ implemented. Planning happens in
> [GitHub issues](https://github.com/sdingel/e-invoice-generator/issues); how the tool is built and why:
> [`docs/architecture.md`](docs/architecture.md).

## Scope and limitations

The tool is made for one use case: a freelancer in Germany who bills German business customers by the
hour, once a month.

- **Customers:** German B2B customers only; no public sector customers (XRechnung), no customers abroad.
- **Format:** ZUGFeRD, profile **EN 16931** (Comfort). Anyone who only wants a PDF can ignore the
  embedded XML.
- **VAT:** one rate for all invoices, **19 %** by default (configurable as [`vatRate`](#vat-rate)),
  category `S` (no small business exemption, no reverse charge, no 0 %).
- **Currency:** one currency for all invoices, **EUR** by default (configurable as
  [`currency`](#currency)); only currencies with two decimals.
- **One line item** per invoice: quantity = hours (unit `HUR`), price = the customer's hourly rate, a
  fixed text per customer. Hours and hourly rate have at most two decimals (e.g. quarter hours, whole
  cents), so the PDF and the XML show exactly the same values.
- **Billing period:** one month, by default the month before the invoice date; it is required on the
  invoice and in the XML.
- **Invoice numbers:** purely numeric and consecutive across years (e.g. `302`).
- **Payment:** SEPA credit transfer (code `58`) with IBAN and BIC; due date = invoice date + payment
  term in days (not moved to a working day).
- **Amounts:** rounded commercially to two decimals.
- **Seller:** needs a VAT ID or a tax number (at least one).
- **Language:** the console dialog is English. The invoice is German by default; its language comes
  only from the template, the texts in `settings.yaml` (payment note, timesheet label) and the configured
  [number and date formats](#display-formats), not from a locale. The default file name is German.

## How an invoice is generated

Each numbered processing step has one interface with a defined input and output (details in
[`docs/architecture.md`](docs/architecture.md)). The diagram shows the data flow; `InvoiceService` runs
the steps.

Legend: blue parallelograms are inputs, grey parallelograms are intermediate results and output,
rectangles are processing steps, hexagons are checks that abort on failure.

```mermaid
flowchart TD
    %% Inputs
    request[/"Invoice request<br/>customer, period, hours, date"/]
    number[/"Next invoice number<br/>counter file"/]
    template[/"FreeMarker template<br/>invoice.ftlh"/]
    fonts[/"Fonts (Carlito TTF)<br/>sRGB color profile"/]
    timesheet[/"Timesheet PDF<br/>PDF/A or plain PDF"/]

    %% Steps and results
    s1["① Calculate invoice"]
    invoice[/"Invoice"/]
    s2["② Fill template"]
    xhtml[/"XHTML"/]
    s3["③ Render to PDF/A"]
    invoicePdf[/"Invoice PDF<br/>PDF/A-3b"/]
    s4{{"④ Read text back"}}
    s5["⑤ Append timesheet pages"]
    mergedPdf[/"Invoice + timesheet<br/>PDF/A-3b"/]
    s6{{"⑥ Check PDF/A"}}
    s7["⑦ Create XML"]
    xml[/"CII XML (EN16931)<br/>timesheet as BG-24"/]
    s8["⑧ Embed XML"]
    hybrid[/"Hybrid e-invoice<br/>PDF/A-3b + factur-x.xml"/]
    s9{{"⑨ Validate e-invoice"}}
    s10["⑩ Store invoice"]
    file[/"2026-11-02 Max Mustermann Beispielkunde<br/>Rechnung 302 für 2026-10.pdf"/]
    s11["⑪ Increment invoice number"]

    request --> s1
    number --> s1
    s1 --> invoice

    invoice --> s2
    template --> s2
    s2 --> xhtml --> s3
    fonts --> s3
    s3 --> invoicePdf --> s4

    s4 --> s5
    timesheet --> s5
    s5 --> mergedPdf --> s6

    invoice --> s7
    timesheet --> s7
    s7 --> xml

    s6 --> s8
    xml --> s8
    s8 --> hybrid --> s9 --> s10 --> file
    s10 --> s11

    %% Styles
    classDef input fill:#e8f1fb,stroke:#4a7ab5,color:#000
    classDef artifact fill:#f4f4f4,stroke:#888,color:#000
    classDef check fill:#fff4e0,stroke:#c98a1b,color:#000
    class request,number,template,fonts,timesheet input
    class invoice,xhtml,invoicePdf,mergedPdf,xml,hybrid,file artifact
    class s4,s6,s9 check
```

| Step | Interface | Library | Input → output |
|---|---|---|---|
| ① Calculate invoice | – (class `InvoiceCalculator`) | – | invoice request, invoice number → invoice |
| ② Fill template | `InvoiceHtmlRenderer` | [FreeMarker](https://github.com/apache/freemarker) | invoice, attachment labels → XHTML |
| ③ Render to PDF/A | `HtmlToPdfConverter` | [openhtmltopdf](https://github.com/openhtmltopdf/openhtmltopdf) | XHTML → invoice PDF (PDF/A-3b, fonts embedded) |
| ④ Read text back | `PdfTextVerifier` | [PDFBox](https://github.com/apache/pdfbox) | PDF, expected texts → valid / problems |
| ⑤ Append timesheet pages | `PdfPageAppender` | [PDFBox](https://github.com/apache/pdfbox) | invoice PDF, timesheet PDFs → merged PDF |
| ⑥ Check PDF/A | `PdfAValidator` | [veraPDF](https://github.com/veraPDF/veraPDF-library) | PDF → valid / problems |
| ⑦ Create XML | `EInvoiceXmlGenerator` | [Mustang](https://github.com/ZUGFeRD/mustangproject) | invoice, timesheets → CII XML |
| ⑧ Embed XML | `EInvoiceXmlEmbedder` | [Mustang](https://github.com/ZUGFeRD/mustangproject) | merged PDF, XML → hybrid e-invoice |
| ⑨ Validate e-invoice | `EInvoiceValidator` | [Mustang](https://github.com/ZUGFeRD/mustangproject) validator (incl. veraPDF) | e-invoice → valid / problems |
| ⑩ Store invoice | `InvoiceArchive` | – | invoice, e-invoice → file in the output directory |
| ⑪ Increment invoice number | `InvoiceNumberSource` | – | used number → counter file |

`InvoiceService` runs the steps in this order and aborts at the first failed check. A
[dry run](#dry-run) runs the same steps, but stores the file as a dry run in ⑩ and skips ⑪. A
[cancellation](#cancelling-an-invoice) runs the same steps without ⑤.

Notes:

- The timesheet does **not** have to be PDF/A itself; what counts is the merged PDF (⑥). Right after
  the timesheet is entered, ⑤ and ⑥ run on trial to report problems early.
- The timesheet appears twice: as visible pages (⑤) and as an attachment in the XML (⑦, BG-24), so it
  also reaches recipients that only process the XML.
- ④ exists because openhtmltopdf silently drops all text in PDF/A mode when no font is available, and
  veraPDF still reports the empty page as compliant.
- ⑤ must run before ⑧: appending pages after embedding the XML would break the PDF/A metadata.

## Installation

Requirements: Java 17 or newer.

1. Download the latest build: on the [Actions page](https://github.com/sdingel/e-invoice-generator/actions/workflows/build.yml),
   open a successful run of `main` and download the artifact **e-invoice-generator** (a ZIP file), or build it
   yourself (see below).
2. Unpack it into a directory of your choice. It contains the start scripts `e-invoice-generator` (Linux,
   WSL, macOS) and `e-invoice-generator.cmd` (Windows) and the directory `lib/` with the JAR of the tool
   (`e-invoice-generator-<version>.jar`) and the libraries. The scripts and `lib/` must stay in the same
   directory, and the JARs must stay together in `lib/`: the tool finds its libraries only next to its own JAR.
3. On Linux/WSL/macOS make the script executable: `chmod +x e-invoice-generator` (ZIP files do not keep this
   permission). Optionally put the directory on your `PATH`.
4. Create the configuration in `~/rechnungen/config` (see [Configuration](#configuration)).

```sh
e-invoice-generator                       # Linux, WSL, macOS
e-invoice-generator.cmd                   # Windows
java -jar lib/e-invoice-generator-<version>.jar   # without the scripts
e-invoice-generator --config ~/my-config  # other configuration directory
e-invoice-generator --dry-run             # test run, see Dry run below
e-invoice-generator cancel 304            # cancel invoice 304, see Cancelling an invoice below
e-invoice-generator --version             # show the version
```

The dialog asks for customer, invoice date, billing period (month), hours, the timesheet (Tab completes
file names) and the references configured for the customer, shows a summary and creates the e-invoice after
confirmation, reporting each step ① to ⑪:

```
Customer:
  1) beispiel     Beispiel GmbH
  2) muster       Muster AG
Choice [1]:
Invoice date [14.11.2026]:
Billing period [10/2026]:
Hours: 37,5
Timesheet (PDF): ~/Downloads/Tätigkeitsnachweis 2026-10.pdf
✔ Timesheet is suitable
References (Enter keeps the value in brackets, - leaves the reference out):
Contract [Vertrag vom 15.01.2026]:
Order number: 4500012345
Buyer reference [ABC-123]:
Supplier number [70001234]:
────────────────────────────────────────────────────
Invoice no. 302 to Beispiel GmbH
Invoice date             14.11.2026
Billing period           01.10.2026 – 31.10.2026
37,50 h × 95,00 €        =    3.562,50 €
plus 19 % VAT            =      676,88 €
Total                    =    4.239,38 €
Due date                 14.12.2026
Payment note             Zahlbar bis 14.12.2026 ohne Abzug.
Contract                 Vertrag vom 15.01.2026
Order number             4500012345
Buyer reference          ABC-123
Supplier number          70001234
Attachment               Tätigkeitsnachweis 10/2026 (Tätigkeitsnachweis 2026-10.pdf)
────────────────────────────────────────────────────
Create the invoice? [Y/n]:
✔ ① Invoice number checked
…
✔ ⑪ Invoice number incremented

Invoice created: /home/max/rechnungen/2026-11-14 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf
```

- Dates, the billing period, hours and amounts are shown and entered in the [formats of the
  invoice](#display-formats); by default dates as `09.11.2026` (leading zeros optional: `9.11.2026`), the
  billing period as `10/2026`. Hours take the configured decimal separator (by default a comma: `37,5`;
  `37.5` is then rejected, never misread) and at most two decimals, fewer if the hours format shows fewer;
  no grouping separators, signs or exponents.
- The customer can be chosen by its number in the list or by its ID (in any case).
- Exactly one timesheet per invoice. It is labelled "Tätigkeitsnachweis MM/YYYY" on the invoice (can be
  changed) and is checked right after it is entered (see [Timesheet](#timesheet)). Paths may start with
  `~/` or `~\` (home directory); a missing, empty or unreadable file is reported and asked for again.
- An implausible invoice date or billing period is warned about with the question whether to continue
  (default: no, which asks for the value again): an invoice date other than today, a billing period that
  ends after the invoice date (the service is not complete yet) and a billing period that starts more than
  50 days before the invoice date (probably the wrong month).
- If there is already an invoice for the same customer and month that was not cancelled, the dialog warns,
  names all such files and asks whether to continue (default: no). An invoice that was
  [cancelled](#cancelling-an-invoice) is only a note, e.g. "ℹ Invoice 302 for 10/2026 was cancelled by 303.".
  For this check the tool reads every stored invoice and cancellation for the customer and month (see
  [Storage and file names](#storage-and-file-names)); a file that cannot be read (e.g. one that was not
  created by the tool) is named in a warning, followed by the same question, as it could be such an invoice.
- Only the references configured for the customer are asked (see [References](#references)): Enter keeps
  the configured value in brackets, another text replaces it for this invoice, `-` leaves it off the
  invoice. A reference configured as `<ask>` is asked without a default; empty leaves it off.

Exit code: 0 invoice or cancellation created (or dry run created, help or version shown), 1 error, 2
aborted. An unexpected error (a bug) is reported with its type, message and stack trace.

Each invoice names the tool with its version in the PDF metadata: Producer, and Creator (shown in the
document properties of PDF viewers) and XMP CreatorTool with the project URL. Title, author and subject
are taken from the template (`<title>`, `<meta name="author">`, `<meta name="subject">`) and written both
into the document information and the XMP metadata; a value the template does not set is left out.

### Dry run

`--dry-run` creates exactly the invoice that the next real run would create, e.g. to test an own
[template](#invoice-template) or new settings on the finished PDF, without using up the invoice number:

- The dialog runs as usual and says at the start that this is a dry run; all steps up to ⑨ run with all
  checks. The invoice gets the next invoice number, the same content and metadata; nothing in the PDF marks
  it as a dry run.
- ⑩ stores the file in the output directory with the suffix `-dry-run` before the extension, e.g.
  `2026-11-09 Max Mustermann Beispielkunde Rechnung 304 für 2026-10-dry-run.pdf`. A dry run file of the same
  name from an earlier dry run is replaced.
- ⑪ is skipped: the invoice counter is not changed, so the next real invoice gets the same number.
- There is no warning about an existing invoice for the customer and month, and no check whether the
  invoice number is already used. In a real run, dry run files are ignored by both checks.
- Dry run files are not invoices: do not send them. Delete them when they are no longer needed.
- `--dry-run` also works with [`cancel`](#cancelling-an-invoice): the cancellation is stored as a dry run,
  and an earlier cancellation of the same invoice is only a note.

### Cancelling an invoice

A wrong invoice is not changed or deleted: it is cancelled completely with a cancellation ("Stornorechnung"),
and the correct invoice is created anew. The procedure:

1. Cancel the wrong invoice: `e-invoice-generator cancel 302` (or `e-invoice-generator cancel`, which asks for
   the number).
2. Create the correct invoice with the normal dialog (`e-invoice-generator` without `cancel`), for the same
   month. It gets a new number; the cancelled invoice is not warned about as double billing.
3. Send both to the customer, the cancellation and the correct invoice.

There are no partial corrections: the cancellation always repeats the whole invoice with negative amounts, so
that invoice and cancellation add up to 0. It is a hybrid e-invoice like an invoice (type code 384, "corrected
invoice", with a reference to the cancelled invoice); it gets the next number from the same counter, has no
due date and no timesheet. (Own technical assessment, no legal or tax advice; ask your tax advisor how to handle
corrections in your case.)

```
$ e-invoice-generator cancel 302
────────────────────────────────────────────────────
Invoice no. 302 of 14.11.2026 to Beispiel GmbH
Billing period           01.10.2026 – 31.10.2026
37,50 h × 95,00 €        =    3.562,50 €
plus 19 % VAT            =      676,88 €
Total                    =    4.239,38 €
────────────────────────────────────────────────────
Customer                 beispiel (Beispiel GmbH)
Cancellation date [01.12.2026]:
Reason (optional, - leaves it out): Falscher Stundensatz
────────────────────────────────────────────────────
Cancellation no. 303 to Beispiel GmbH
Cancels invoice          302 of 14.11.2026
Cancellation date        01.12.2026
Billing period           01.10.2026 – 31.10.2026
-37,50 h × 95,00 €       =   -3.562,50 €
plus 19 % VAT            =     -676,88 €
Total                    =   -4.239,38 €
Payment note             Wird mit der korrigierten Rechnung verrechnet.
Reason                   Falscher Stundensatz
Contract                 Vertrag vom 15.01.2026
Order number             4500012345
Buyer reference          ABC-123
Supplier number          70001234
────────────────────────────────────────────────────
Create the cancellation? [Y/n]:
✔ ① Invoice number checked
…
✔ ⑩ Cancellation stored
✔ ⑪ Invoice number incremented

Cancellation created: /home/max/rechnungen/2026-12-01 Max Mustermann Beispielkunde Stornorechnung 303 für 2026-10.pdf
Create the corrected invoice, if needed, with e-invoice-generator (without cancel), and send both to the customer.
```

- The invoice is found by its number in the output directory (only files whose names match the current
  [file name templates](#storage-and-file-names); dry runs are ignored), and its data is read from the XML
  embedded in it: billing period, hours, hourly rate, VAT rate, currency and references come from the invoice,
  even if the configuration has changed since. Seller, customer address and line item text come from the
  current configuration.
- A number given on the command line that is not found is an error; a number entered in the dialog is asked
  for again.
- The dialog stops with an error if the invoice is itself a cancellation, or if it was already cancelled (a
  stored cancellation refers to it). To find such a cancellation, all stored files of the invoice's month are
  read, of all customers; a file that cannot be read is named in a warning with the question whether to
  continue (default: no).
- The customer is found in `customers.yaml` by the buyer name on the invoice (exact match, apart from leading
  and trailing spaces). If no customer or more than one has this name, the dialog shows name and address from
  the invoice and asks for the customer. If the address in `customers.yaml` differs from the invoice, the
  dialog warns and asks whether to continue (default: no); the cancellation gets the address from
  `customers.yaml`.
- The cancellation date is today by default; another date has to be confirmed, and a date before the date of
  the invoice is asked for again. The reason is optional (Enter or `-` leaves it out); it appears on the
  cancellation and in the XML.
- In the configuration, `cancellationNote` (see [Payment note](#payment-note)) is the note on the cancellation
  in place of the payment note, and `cancellationFileName` (see [Storage and file names](#storage-and-file-names))
  its file name. An own [template](#invoice-template) needs a part for cancellations, like the built-in one
  (`<#if invoice.cancellation>`); otherwise the text check ④ fails with a hint.

## Build

Requirements: Java 17 or newer, Maven 3.9.

```sh
mvn verify    # build, run the tests and create target/lib/ (JAR and libraries) and the start scripts in target/

# run without building the JAR
mvn -q compile exec:java -Dexec.mainClass=de.steffendingel.einvoicegenerator.App
mvn -q compile exec:java -Dexec.mainClass=de.steffendingel.einvoicegenerator.App -Dexec.args="--config ~/my-config"
```

Tests named `*IT` run against the finished JAR after packaging (`mvn verify`, not `mvn test`).

Two tests compare the generated XML with checked-in files in `src/test/resources/expected-xml/`, so every
change to the XML shows up as a diff. Every run writes the actual XML to `target/actual-xml/` under the same
file name. If a change is intended, copy the actual file over the expected one (the failure message names
the command), review it with `git diff` and commit it.

## Configuration

The configuration directory (default `~/rechnungen/config`, another one with `--config`) contains three
files. Commented examples with fictitious data are in [`examples/config/`](examples/config/).

- **`settings.yaml`:** seller data, output directory, optional logo, template, file name template,
  [VAT rate](#vat-rate), [currency](#currency), [number and date formats](#display-formats), [payment note](#payment-note)
  (and the note of a cancellation) and timesheet label. It contains only seller data that is also needed in the XML (name, address, VAT ID or
  tax number, IBAN, optional BIC, email, optional phone). The IBAN may contain spaces; its format and check digits are
  checked. The BIC is optional (an IBAN is enough for SEPA) and may contain spaces too; its format is checked.
  Name, email and phone (`phone`, free text without format check) are written into the XML as the
  seller's contact (BG-6); the phone only if set. Display-only details such as job title, mobile number,
  website or bank name belong in the template.
- **`customers.yaml`:** the customers with ID, name, optional short name (for file names), address,
  optional VAT ID and email, hourly rate (net, in the configured [currency](#currency), at most two decimals), payment term in days (a whole
  number, at least 1), line item text, optional [references](#references) (`references`) and optional free
  placeholders for the template (`fields`).
  The ID consists of lowercase letters (umlauts allowed), digits and hyphens and contains at least one
  letter, e.g. `beispiel` or `muster-ag`; it must be unique.
- **`invoice-counter`:** the next invoice number, e.g. `302`. It must exist; it is increased only after
  an invoice was stored (not in a [dry run](#dry-run)).

Notes:

- Write postcodes in quotes (`zip: "01067"`), otherwise YAML drops leading zeros; the tool rejects
  unquoted postcodes.
- Unknown keys (typos) are reported with their path.
- Paths: `~/` (or `~\` on Windows) is the home directory, relative paths are relative to the
  configuration file. A bare `~` means "empty" in YAML.

**Free placeholders (`fields`):** any key-value pairs (text) that the template uses as
`customer.fields.<key>`, e.g. `${customer.fields.ansprechpartner!}` (prints nothing if the value is missing)
or `<#if customer.fields.ansprechpartner??>…</#if>`. The values are used
as they are, so write dates already in the desired format. They appear only in the PDF, not in the XML.

### VAT rate

The VAT rate in percent is set in `settings.yaml` with `vatRate` (optional, default `19`). It applies to
all invoices; there is no rate per customer.

```yaml
vatRate: 19                 # e.g. 7 or 7.5
```

The rate must be greater than 0 and less than 100 and have at most two decimals, with `.` as decimal
separator. The category is always `S` (standard rate); 0 % would need another category and an exemption
reason and is not supported. `vatRate` is the rate itself; how it is printed is set by the pattern
`displayFormat.vatRate` (see below). At start-up the tool checks that the pattern can show the rate, e.g.
`vatRate: 7.5` needs a pattern with a decimal like the default `0.## %` ("7,5 %"), not `0 %`.

### Currency

The currency of all invoices is set in `settings.yaml` with `currency` (optional, default `EUR`), as an
ISO 4217 code. There is no currency per customer; the hourly rates in `customers.yaml` are in this currency.

```yaml
currency: DKK               # Danish kroner
displayFormat:
  money: "#,##0.00 kr."     # the symbol in the pattern is not adjusted automatically
```

- The code is three uppercase letters (`DKK`, not `dkk`) and must be known to Java.
- Only currencies with exactly two decimals are supported, because all amounts are rounded to two
  decimals: currencies without minor units (e.g. `JPY`, `ISK`), with three decimals (e.g. `KWD`, which
  EN 16931 cannot represent) and codes that are not currencies (e.g. `XAU`) are rejected at start-up.
  Historical codes (e.g. `DEM`) are only reported by the e-invoice validation when an invoice is
  generated.
- The currency is written into the XML (BT-5); it is the seller's own currency, the one the VAT is
  declared in. There is no separate VAT accounting currency and no exchange rate, so invoices in a
  foreign currency with domestic VAT (e.g. USD with German VAT) are not supported.
- **The currency symbol on the invoice comes only from the pattern `displayFormat.money`** (see below):
  when you change `currency`, adjust `money` yourself (e.g. `#,##0.00 kr.` or `DKK #,##0.00`). The tool
  does not check that the symbol matches the currency. In an own template, the code is available as
  `${invoice.currency}`, e.g. for "Alle Beträge in DKK".
- Whether a ZUGFeRD invoice (CII, EN 16931) is accepted outside Germany depends on the country and on
  the customer.

### Display formats

The number and date formats of the invoice are set in `settings.yaml` under `displayFormat` (optional;
each key is optional, the defaults give German formats). They are used in the template (`format`), in the
payment note and the timesheet label, and in the dialog.

```yaml
displayFormat:
  date: "dd.MM.yyyy"        # invoice date, {dueDate}, {invoiceDate}, dates in the dialog
  shortDate: "dd.MM.yy"     # e.g. the billing period in the built-in template
  month: "MM/yyyy"          # {period}, the billing period in the dialog
  money: "#,##0.00 €"       # amounts, with the currency symbol
  hours: "#,##0.00"
  vatRate: "0.## %"         # with the percent sign
  decimalSeparator: ","
  groupingSeparator: "."    # "" for none
```

Always write the values in quotes: unquoted, YAML reads `#` as the start of a comment, and `,` cannot
start an unquoted value.

**Date patterns** (`date`, `shortDate`, `month`) consist of the fields `d`/`dd` (day), `M`/`MM` (month,
`MM` with a leading zero) and `yy`/`yyyy` (year) and any other text, e.g. `dd.MM.yyyy`, `yyyy-MM-dd` or
`MM/dd/yyyy`. Letters as text must be in single quotes (`'Monat' MM/yyyy`). Month names and other fields
are not allowed, because they would depend on a language. `date` and `shortDate` need day, month and
year; `month` needs month and year and no day. In the dialog, leading zeros are optional where the fields
are separated by text.

**Number patterns** (`money`, `hours`, `vatRate`) are
[`DecimalFormat`](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/text/DecimalFormat.html)
patterns: `0` is a digit, `#` a digit that is left out if it is a leading zero (before the decimal point)
or a trailing zero (after it), everything before and after the number is printed as it is.

- **In the pattern, `,` always means grouping and `.` always means decimal separator**, whatever the
  invoice shows. Which characters the invoice shows is set with `decimalSeparator` and
  `groupingSeparator`. So the German "3.562,50 €" is also written `#,##0.00 €`, with `decimalSeparator:
  ","` and `groupingSeparator: "."`; the English "€3,562.50" is `€#,##0.00` with `"."` and `","`. A
  pattern written the other way round (`#.##0,00`) is rejected; grouping is always by three digits.
- Write symbols directly into the pattern, e.g. `€` or `EUR`. `¤` (the currency sign of a locale) is not
  allowed. The symbol must match the [currency](#currency); it is not adjusted automatically.
- `vatRate` (the pattern for the [VAT rate](#vat-rate)) must contain `%` (it multiplies the rate, which is passed as a fraction, by 100):
  `0.## %` gives "19 %", `0.0 %` gives "19,0 %". `%` and `‰` are not allowed in `money` and `hours`.
- **No format rounds**, otherwise the PDF would show another value than the XML: `money` must have exactly
  two decimals (`#,##0 €` is rejected), and printing hours or a VAT rate with more decimals than the
  pattern shows is an error (e.g. 37.25 hours with `#,##0.0`). In the dialog, hours are limited to the
  decimals of `hours`.
- Separators: one character each, not a digit, different from each other; `groupingSeparator: ""` for no
  grouping, `" "` for a space.

All patterns are checked at start-up. The file name template is not affected: `{invoiceDate}` and
`{period}` stay `2026-11-09` and `2026-10` there.

### Payment note

The payment note appears on the invoice (built-in template: below the line items) and in the XML (BT-20,
payment terms). Default: `paymentNote: "Zahlbar bis {dueDate} ohne Abzug."` → "Zahlbar bis 02.12.2026 ohne
Abzug.".

- Placeholders: `{dueDate}` and `{invoiceDate}` (in the format `date`), `{paymentTermDays}` (the payment
  term of the customer in days). Placeholders take no format of their own; unknown placeholders and a blank
  note are an error at start-up.
- It cannot be left out: without a text, the XML library would write its own English text, and an empty
  text gives a warning in the validation.

A [cancellation](#cancelling-an-invoice) has no due date; in place of the payment note it has
`cancellationNote`, on the cancellation and in the XML. Default:
`cancellationNote: "Wird mit der korrigierten Rechnung verrechnet."`. Placeholders: `{invoiceDate}` (the date
of the cancellation), `{precedingInvoiceNumber}` and `{precedingInvoiceDate}` (number and date of the cancelled
invoice); dates in the format `date`. The same rules as for the payment note apply.

### References

Some receiving systems, mostly of larger companies, assign incoming invoices by a reference, e.g. the order
number. For such customers, `customers.yaml` takes an optional block `references`; each entry is optional:

```yaml
    references:
      contract: "Vertrag vom 15.01.2026"   # contract reference
      orderNumber: "4500012345"            # the customer's order number
      buyerReference: "ABC-123"            # buyer reference, e.g. a cost centre
      supplierNumber: "70001234"           # your supplier number at the customer
```

| Key | Dialog | Built-in template | XML (EN 16931) |
|---|---|---|---|
| `contract` | Contract | Gemäß unserem … werden folgende Leistungen in Rechnung gestellt: | BT-12, `ContractReferencedDocument` |
| `orderNumber` | Order number | Ihre Bestellnummer: … | BT-13, `BuyerOrderReferencedDocument` |
| `buyerReference` | Buyer reference | Ihre Referenz: … | BT-10, `BuyerReference` |
| `supplierNumber` | Supplier number | Lieferantennummer: … | BT-29, `SellerTradeParty/ID` |

- The values are free text without format checks; leading and trailing spaces are removed. Write them in
  quotes: unquoted, YAML would read `0070001234` as a number (the tool rejects that).
- `<ask>` (e.g. `orderNumber: "<ask>"`): the reference is asked for each invoice, without a default; useful
  if a customer issues a new order number for every invoice.
- The dialog asks every configured reference; the values confirmed there appear on the invoice and in the
  XML. References that are not configured are neither asked nor on the invoice.
- **None of these references is mandatory in EN 16931** (only XRechnung requires the buyer reference,
  Peppol BIS the buyer reference or the order number); invoices without them are accepted, e.g. by DATEV.
  Recommendation: before the first real invoice,
  send each customer a sample invoice and ask which references their system requires.
  (Own technical assessment, no legal or tax advice.)

## Invoice template

The built-in template (`src/main/resources/templates/invoice.ftlh`) contains only example data. For your
own invoices, copy it into the configuration directory, adjust it and set `template:` in
`settings.yaml`; no new build is needed. Test it with a [dry run](#dry-run) (`--dry-run`), which creates
the next invoice without using up its number.

- It is a [FreeMarker](https://freemarker.apache.org/) template that produces XHTML (file extension
  `.ftlh`, so `&`, `<` and `>` in data are escaped).
- Available data: `invoice` (including the formatted `invoice.paymentNote` and the ISO code of the
  [currency](#currency) `invoice.currency`, e.g. "EUR"), `seller`, `customer`
  (including `customer.fields`), `attachments` (labels of the timesheets), `logo` (only if set) and
  `format` for amounts, hours and dates in the [formats of the invoice](#display-formats):
  `format.money()` ("3.562,50 €", with the symbol), `format.hours()` ("37,50"), `format.vatRate()`
  ("19 %", for `invoice.vatRate`, which is in percent), `format.date()` ("02.11.2026"),
  `format.shortDate()` ("02.11.26"), `format.month()` ("10/2026") and `format.iban()` (groups of four),
  e.g. `${format.money(invoice.grossAmount)}`. The template writes no symbols itself. A number printed
  without `format` (e.g. `${invoice.hours}`) is "37.5", independent of the configuration and of the
  system.
- The [references](#references) on the invoice are `invoice.references.contract`, `.orderNumber`,
  `.buyerReference` and `.supplierNumber`, each only if present (`<#if invoice.references.orderNumber??>`).
  `customer.references` are only the configured defaults.
- **Rule:** everything that is also in the XML (names, addresses, email, phone, VAT ID, tax number,
  IBAN, BIC, invoice and customer data, references) comes from the data; only display-only details are
  fixed in the template. Then the PDF and the XML cannot disagree.
- Relative image paths in your own template are relative to the template's directory.
- The built-in `?new` is disabled: a template cannot create Java objects.

The built-in template has no salutation and no closing, as usual for invoices. It shows the order number,
buyer reference and supplier number below the invoice date; the contract is part of the intro sentence:
"Gemäß unserem Vertrag vom 15.01.2026 werden folgende Leistungen in Rechnung gestellt:" (with the contract
`Vertrag vom 15.01.2026`). So write the contract in `customers.yaml` in a form that fits after "unserem"
("Vertrag", "Rahmenvertrag", "Angebot", but not "Vereinbarung"). Without a contract there is no intro
sentence. A cancellation starts with "Die Rechnung Nr. 302 vom 02.11.2026 wird hiermit vollständig
storniert."

## Fonts and logo

The template uses [Carlito](https://github.com/googlefonts/carlito), which is metric-compatible with
Calibri and licensed under the SIL Open Font License (see
[`src/main/resources/fonts/OFL-Carlito.txt`](src/main/resources/fonts/OFL-Carlito.txt)).

Carlito is the only font available for templates; it is also registered under the names `Calibri` and
`sans-serif`. Text in any other font family would be left out of the PDF, so step ④ rejects the invoice
in that case.

A logo (optional, `logo:` in `settings.yaml`) can be a PDF (stays a vector graphic), PNG or JPEG; SVG is
not supported. The template fixes only its height; the width follows the aspect ratio. An EPS logo can be
converted to PDF first, e.g. with Ghostscript: `ps2pdf -dEPSCrop logo.eps logo.pdf` (use RGB colors,
not CMYK).

## Timesheet

The timesheet appears twice in the e-invoice: as pages appended to the invoice, and embedded in the XML
(BG-24, "additional supporting documents"), so it also reaches recipients that only process the XML.

- It does **not** have to be PDF/A. An Excel export, for example, works: appended to the invoice, the
  result is valid PDF/A-3b. A timesheet in PDF/A (e.g. via a PDF/A printer driver) is still recommended,
  because the copy in the XML is then archivable on its own.
- Right after it is entered, the tool appends it on trial and checks the result. Typical problems: fonts
  not embedded, CMYK colors (export in RGB instead), password protection. Then the dialog shows the
  problems and asks for another file.
- The hours in the timesheet must match the invoice; the tool does not check that.
- What the customer sees of it: the **file name** goes unchanged into the XML (attribute `filename` of
  the attachment), and the PDF is embedded unchanged, **including its metadata** (title, author, …). So
  name the file deliberately (e.g. `Tätigkeitsnachweis 2026-10.pdf` instead of `export (3).pdf`) and
  check its document properties before exporting.

The timesheet is labelled "Tätigkeitsnachweis 10/2026" by default, in the "Anlagen" section of the
invoice and as the description of the attachment in the XML (BT-123). The label can be changed with
`timesheetLabel:` in `settings.yaml`, e.g. `timesheetLabel: "Stundennachweis {period}"` →
"Stundennachweis 10/2026".

- The only placeholder is `{period}`, the month in which the billing period starts, in the format `month`
  of the [display formats](#display-formats). It takes no format of its own.
- Default: `Tätigkeitsnachweis {period}`. Unknown placeholders and a blank label are an error at
  start-up.

## Storage and file names

Invoices are stored in the output directory (`outputDir`), without subdirectories. Existing invoices are
never overwritten, and a stored invoice is never created again from the current configuration. A
[dry run](#dry-run) is stored there too, with the suffix `-dry-run` before the extension, and replaces an
earlier dry run of the same name.

The file name comes from a template (`fileName:` in `settings.yaml`). Default:
`{invoiceDate} {sellerName} {customerShortName} Rechnung {number} für {period}.pdf`, e.g.
`2026-11-09 Max Mustermann Beispielkunde Rechnung 304 für 2026-10.pdf`.

| Placeholder | Value |
|---|---|
| `{invoiceDate}` | invoice date, `YYYY-MM-DD` |
| `{period}` | start of the billing period, `YYYY-MM` |
| `{number}` | invoice number (required) |
| `{sellerName}` | seller name |
| `{customerShortName}` | `shortName` of the customer, otherwise its name |
| `{customerName}`, `{customerId}` | customer name and ID |

[Cancellations](#cancelling-an-invoice) have a template of their own (`cancellationFileName:`), with the same
placeholders and rules. Default: `{invoiceDate} {sellerName} {customerShortName} Stornorechnung {number} für
{period}.pdf`, e.g. `2026-12-01 Max Mustermann Beispielkunde Stornorechnung 310 für 2026-10.pdf`. `{invoiceDate}`
is the date of the cancellation, `{period}` the billing period of the cancelled invoice.

- Unknown placeholders are an error at start-up, and so are characters that are not allowed in file
  names (`/ \ : * ? " < > |`) in the fixed text of the template: there are no subdirectories. In the
  values of the placeholders such characters are replaced by `-`. Non-ASCII characters (e.g. "ü") need a UTF-8 locale.
- The default name contains an umlaut ("für") and spaces; umlauts can also come from the names in the
  placeholders. Mail gateways and upload portals occasionally mangle such names when the invoice is sent.
  If a customer's system has problems with them, set an own template with ASCII characters only, e.g.
  `fileName: "{invoiceDate}_Rechnung_{number}_{period}.pdf"`; names with umlauts in the placeholders
  are then better left out (e.g. use a `shortName` without umlauts).
- The tool recognizes earlier invoices and cancellations by their file names, with both templates: same
  invoice number → error (e.g. after the counter file was reset by mistake). For the warning about double
  billing it reads all files for the same customer and month and warns about invoices that were not
  cancelled; to find an earlier cancellation of an invoice it reads all files of the invoice's month. With a
  template without `{period}`, all files are read. After a change of a template, older files are no longer
  recognized. Dry run files (ending in `-dry-run.pdf`, in any
  case) are ignored, and a file name template must not end in `-dry-run.pdf`, so that no invoice is taken
  for a dry run.

**Retention:** The stored PDF is the e-invoice; the embedded XML is part of it. Keep the file unchanged in
its original form for the statutory retention period, e.g. do not edit it, re-save it from a PDF viewer or
"print" it to a new PDF, as that can remove the XML. Retention is the user's responsibility. This is a
technical note, not legal or tax advice.
