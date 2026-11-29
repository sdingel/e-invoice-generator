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
- **VAT:** always **19 %**, category `S` (no small business exemption, no reverse charge).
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
- **Language:** the invoice is German (template, file name, amounts and dates); the console dialog is
  English.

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
    xhtml[/"XHTML<br/>(also the HTML preview)"/]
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

`InvoiceService` runs the steps in this order and aborts at the first failed check.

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

- Dates are entered as `DD.MM.YYYY`, the billing period as `MM/YYYY`; hours take a comma or a point and
  at most two decimals (`37,5`, `37.25`; no thousands separators, signs or exponents).
- The customer can be chosen by its number in the list or by its ID (in any case).
- Exactly one timesheet per invoice. It is labelled "Tätigkeitsnachweis MM/YYYY" on the invoice (can be
  changed) and is checked right after it is entered (see [Timesheet](#timesheet)). Paths may start with
  `~/` or `~\` (home directory); a missing, empty or unreadable file is reported and asked for again.
- If there is already an invoice for the same customer and month, the dialog warns and asks whether to
  continue (default: no).
- Only the references configured for the customer are asked (see [References](#references)): Enter keeps
  the configured value in brackets, another text replaces it for this invoice, `-` leaves it off the
  invoice. A reference configured as `<ask>` is asked without a default; empty leaves it off.

Exit code: 0 invoice created, 1 error, 2 aborted. An unexpected error (a bug) is reported with its type,
message and stack trace.

Each invoice names the tool with its version in the PDF metadata: Producer, and Creator (shown in the
document properties of PDF viewers) and XMP CreatorTool with the project URL. Title, author and subject
are taken from the template (`<title>`, `<meta name="author">`, `<meta name="subject">`) and written both
into the document information and the XMP metadata; a value the template does not set is left out.

## Build

Requirements: Java 17 or newer, Maven 3.9.

```sh
mvn verify    # build, run the tests and create target/lib/ (JAR and libraries) and the start scripts in target/

# run without building the JAR
mvn -q compile exec:java -Dexec.mainClass=de.steffendingel.einvoicegenerator.App
mvn -q compile exec:java -Dexec.mainClass=de.steffendingel.einvoicegenerator.App -Dexec.args="--config ~/my-config"
```

Tests named `*IT` run against the finished JAR after packaging (`mvn verify`, not `mvn test`).

## Configuration

The configuration directory (default `~/rechnungen/config`, another one with `--config`) contains three
files. Commented examples with fictitious data are in [`examples/config/`](examples/config/).

- **`settings.yaml`:** seller data, output directory, optional logo, template, file name template and
  timesheet label. It contains only seller data that is also needed in the XML (name, address, VAT ID or
  tax number, IBAN, BIC, email, optional phone). The IBAN may contain spaces; its format and check digits are checked.
  Name, email and phone (`phone`, free text without format check) are written into the XML as the
  seller's contact (BG-6); the phone only if set. Display-only details such as job title, mobile number,
  website or bank name belong in the template.
- **`customers.yaml`:** the customers with ID, name, optional short name (for file names), address,
  optional VAT ID and email, hourly rate (net, EUR, at most two decimals), payment term in days (a whole
  number, at least 1), line item text, optional [references](#references) (`references`) and optional free
  placeholders for the template (`fields`).
  The ID consists of lowercase letters (umlauts allowed), digits and hyphens and contains at least one
  letter, e.g. `beispiel` or `muster-ag`; it must be unique.
- **`invoice-counter`:** the next invoice number, e.g. `302`. It must exist; it is increased only after
  an invoice was stored.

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
| `contract` | Contract | Vertrag: … | BT-12, `ContractReferencedDocument` |
| `orderNumber` | Order number | Ihre Bestellnummer: … | BT-13, `BuyerOrderReferencedDocument` |
| `buyerReference` | Buyer reference | Ihre Referenz: … | BT-10, `BuyerReference` |
| `supplierNumber` | Supplier number | Unsere Lieferantennummer: … | BT-29, `SellerTradeParty/ID` |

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
`settings.yaml`; no new build is needed.

- It is a [FreeMarker](https://freemarker.apache.org/) template that produces XHTML (file extension
  `.ftlh`, so `&`, `<` and `>` in data are escaped).
- Available data: `invoice`, `seller`, `customer` (including `customer.fields`), `attachments` (labels
  of the timesheets), `logo` (only if set) and `format` for amounts and dates in German format, e.g.
  `${format.money(invoice.grossAmount)}`.
- The [references](#references) on the invoice are `invoice.references.contract`, `.orderNumber`,
  `.buyerReference` and `.supplierNumber`, each only if present (`<#if invoice.references.orderNumber??>`).
  `customer.references` are only the configured defaults.
- **Rule:** everything that is also in the XML (names, addresses, email, phone, VAT ID, tax number,
  IBAN, BIC, invoice and customer data, references) comes from the data; only display-only details are
  fixed in the template. Then the PDF and the XML cannot disagree.
- Relative image paths in your own template are relative to the template's directory.

The built-in template shows the references below the invoice date and starts with "hiermit erlaube ich
mir, …". The example in [`examples/templates/`](examples/templates/) puts the contract into the intro
sentence instead: "gemäß unserem Vertrag vom 15.01.2026 erlaube ich mir, …" (with the contract
`Vertrag vom 15.01.2026`), otherwise "hiermit erlaube ich mir, …".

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
`timesheetLabel:` in `settings.yaml`, e.g. `timesheetLabel: "Stundennachweis {period:MMMM yyyy}"` →
"Stundennachweis Oktober 2026".

- The only placeholder is `{period}`, the month in which the billing period starts. After a colon, a
  [date pattern](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/format/DateTimeFormatter.html#patterns)
  can follow: `{period:MM/yyyy}` → `10/2026`, `{period:yyyy-MM}` → `2026-10`, `{period:MMMM yyyy}` →
  `Oktober 2026`. Without a pattern, `{period}` is `2026-10`, the same as in the file name. Month names are
  German.
- Default: `Tätigkeitsnachweis {period:MM/yyyy}`. Unknown placeholders, invalid patterns and a blank
  label are an error at start-up.

## Storage and file names

Invoices are stored in the output directory (`outputDir`), without subdirectories. Existing files are
never overwritten, and a stored invoice is never created again from the current configuration.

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

- Unknown placeholders are an error at start-up, and so are characters that are not allowed in file
  names (`/ \ : * ? " < > |`) in the fixed text of the template: there are no subdirectories. In the
  values of the placeholders such characters are replaced by `-`. Non-ASCII characters (e.g. "ü") need a UTF-8 locale.
- The default name contains an umlaut ("für") and spaces; umlauts can also come from the names in the
  placeholders. Mail gateways and upload portals occasionally mangle such names when the invoice is sent.
  If a customer's system has problems with them, set an own template with ASCII characters only, e.g.
  `fileName: "{invoiceDate}_Rechnung_{number}_{period}.pdf"`; names with umlauts in the placeholders
  are then better left out (e.g. use a `shortName` without umlauts).
- The tool recognizes earlier invoices by their file names: same customer and month → warning in the
  dialog; same invoice number → error (e.g. after the counter file was reset by mistake). After a change
  of the template, older files are no longer recognized.
