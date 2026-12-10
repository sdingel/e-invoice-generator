# E-Invoice Generator

[![Build](https://github.com/sdingel/e-invoice-generator/actions/workflows/build.yml/badge.svg)](https://github.com/sdingel/e-invoice-generator/actions/workflows/build.yml)

Command-line tool for freelancers that creates monthly invoices as hybrid **ZUGFeRD e-invoices**
(PDF/A-3 with embedded XML, profile EN16931), including a timesheet.

> **Status:** usable from the command line (dialog), for invoices and cancellations. Planning happens in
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
  fixed name per customer. Hours and hourly rate have at most two decimals (e.g. quarter hours, whole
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
  [number and date formats](#display-formats), not from a locale (only the check of the timesheet uses
  one, for month names, see [Timesheet](#choosing-and-checking-the-timesheet)). The default file name is German.

## How an invoice is generated

The tool is built in layers that exchange one invoice model (details in
[`docs/architecture.md`](docs/architecture.md)): the **business side** asks the questions, builds the complete
invoice (amounts and texts), stores it and counts the numbers; the **ZUGFeRD layer** turns the invoice into a
PDF/A-3b with embedded XML and gets the XML from the **XML layer**. The diagram shows the data flow.

Legend: blue parallelograms are inputs, grey parallelograms are intermediate results and output,
rectangles are processing steps, hexagons are checks that abort on failure.

```mermaid
flowchart TD
    %% Inputs
    request[/"Dialog: customer, date, period,<br/>timesheet PDF, hours, references"/]
    config[/"settings.yaml, customers.yaml"/]
    number[/"Next invoice number<br/>counter file"/]
    layout[/"Template invoice.ftlh, logo,<br/>fonts (Carlito), sRGB profile"/]

    subgraph business ["Business side"]
        calculate["Calculate invoice"]
        invoice[/"Invoice model<br/>amounts, texts, timesheet as attachment"/]
        store["Store invoice"]
        file[/"2026-11-02 Max Mustermann Beispielkunde<br/>Rechnung 302 für 2026-10.pdf"/]
        increment["Increment invoice number"]
    end

    subgraph zugferd ["ZUGFeRD layer"]
        html["1 Create HTML<br/>fill the template"]
        pdf["2 Create PDF<br/>render PDF/A-3b, append timesheet pages"]
        pdfChecks{{"2 Read text back,<br/>check PDF/A (veraPDF)"}}
        embed["3 Embed XML"]
        validate{{"4 Validate e-invoice (Mustang)"}}
        hybrid[/"Hybrid e-invoice<br/>PDF/A-3b + factur-x.xml"/]
    end

    subgraph xmlLayer ["XML layer"]
        writeXml["Write CII XML"]
        readBack{{"Read back and compare"}}
        xml[/"CII XML (EN 16931)<br/>timesheet as BG-24"/]
    end

    request --> calculate
    config --> calculate
    number --> calculate
    calculate --> invoice

    invoice --> html
    layout --> html
    html --> pdf --> pdfChecks --> embed

    invoice --> writeXml --> readBack --> xml --> embed
    embed --> validate --> hybrid

    hybrid --> store --> file
    store --> increment

    %% Styles
    classDef input fill:#e8f1fb,stroke:#4a7ab5,color:#000
    classDef artifact fill:#f4f4f4,stroke:#888,color:#000
    classDef check fill:#fff4e0,stroke:#c98a1b,color:#000
    class request,config,number,layout input
    class invoice,file,hybrid,xml artifact
    class pdfChecks,validate,readBack check
```

| Layer | Step | Library |
|---|---|---|
| Business side | calculate the invoice (amounts, payment terms, timesheet label), store it, increment the number | – |
| ZUGFeRD layer | 1 create HTML: fill the template | [FreeMarker](https://github.com/apache/freemarker) |
| | 2 create PDF: render PDF/A-3b, read the text back, append the timesheet pages, check PDF/A-3b | [openhtmltopdf](https://github.com/openhtmltopdf/openhtmltopdf), [PDFBox](https://github.com/apache/pdfbox), [veraPDF](https://github.com/veraPDF/veraPDF-library) |
| | 3 embed the XML of the XML layer | [Mustang](https://github.com/ZUGFeRD/mustangproject) |
| | 4 validate the e-invoice | [Mustang](https://github.com/ZUGFeRD/mustangproject) validator (incl. veraPDF) |
| XML layer | write the CII XML and read it back | [FreeMarker](https://github.com/apache/freemarker), Java XPath |

Every check aborts: nothing is stored and the invoice number stays free. The dialog then lists all findings,
one per line. A [dry run](#dry-run) runs the same steps, but stores the file as a dry run and does not
increment the number. A [cancellation](#cancelling-an-invoice) runs the same steps without a timesheet.

Notes:

- The timesheet does **not** have to be PDF/A itself; what counts is the merged PDF (step 2). The dialog checks
  only that it is a PDF; anything else that is wrong with it is reported when the invoice is created.
- The timesheet appears twice: as visible pages (step 2) and as an attachment in the XML (BG-24), so it
  also reaches recipients that only process the XML.
- The text is read back because openhtmltopdf silently drops all text in PDF/A mode when no font is
  available, and veraPDF still reports the empty page as compliant.
- The timesheet pages are appended before the XML is embedded: appending pages afterwards would break the
  PDF/A metadata.
- Stored invoices are read back from their embedded XML (to cancel an invoice and to warn about double
  billing), through the same layers.

## Installation

Requirements: Java 17 or newer.

1. Download **`e-invoice-generator-<version>.zip`** of the latest release from the
   [Releases page](https://github.com/sdingel/e-invoice-generator/releases/latest) (e.g.
   `e-invoice-generator-1.0.0.zip`). The second file of the release, `e-invoice-generator-<version>-third-party-sources.zip`,
   is not needed to run the tool: it contains the source code of the bundled LGPL and GPL components (see
   [Licenses](#licenses)). The latest development state is on the
   [Actions page](https://github.com/sdingel/e-invoice-generator/actions/workflows/build.yml): open a successful run
   of `main` and download the artifact `e-invoice-generator-<version>-SNAPSHOT.zip` (kept for 90 days). Or build it
   yourself (see below).
2. Unpack it where you want to keep the tool. The ZIP contains one directory named like the ZIP,
   `e-invoice-generator-<version>/`. On Windows, "Extract All" in the Explorer proposes a folder named like the
   ZIP as target, so the result is the same name twice
   (`e-invoice-generator-<version>\e-invoice-generator-<version>\`); remove the last part of the proposed path
   to avoid this. The directory contains the start scripts `e-invoice-generator` (Linux,
   WSL, macOS) and `e-invoice-generator.cmd` (Windows) and the directory `lib/` with the JAR of the tool
   (`e-invoice-generator-<version>.jar`) and the libraries. The scripts and `lib/` must stay in the same
   directory, and the JARs must stay together in `lib/`: the tool finds its libraries only next to its own JAR.
   Next to them are a short `README.txt`, the examples in `examples/` (the example configuration in
   `examples/config/`, the built-in invoice template in `examples/templates/`) and the license files (see
   [Licenses](#licenses)).
3. Optionally put the directory on your `PATH`. On Linux/WSL/macOS the start script is executable after
   unpacking.
4. Create the configuration in `~/invoices/config`: copy the files from `examples/config/` of the download,
   adjust them and create the file `invoice-counter` (see [Configuration](#configuration)).

```sh
e-invoice-generator                       # Linux, WSL, macOS
e-invoice-generator.cmd                   # Windows
java -jar lib/e-invoice-generator-<version>.jar   # without the scripts
e-invoice-generator --config ~/my-config  # other configuration directory
e-invoice-generator --dry-run             # test run, see Dry run below
e-invoice-generator cancel 304            # cancel invoice 304, see Cancelling an invoice below
e-invoice-generator --version             # show the version
```

The dialog asks for customer, invoice date, billing period (month), the timesheet (chosen from a list of the
newest files of a [configured directory](#choosing-and-checking-the-timesheet), or by its path; Tab completes
file names), hours and the references configured for the customer, shows a summary and creates the e-invoice
after confirmation:

```
Customer:
  1) beispiel     Beispiel GmbH
  2) muster       Muster AG
Choice [1]:
Invoice date [14.11.2026]:
Billing period [10/2026]:
Timesheet (~/Downloads, newest first):
  1  Tätigkeitsbericht 2026-10.pdf       07.11.2026 14:32
  2  Tätigkeitsbericht 2026-10 (1).pdf   06.11.2026 09:10
Number or path [1]:
ℹ Hours in the timesheet: 37,5 ("Insgesamt Gebucht: 37.5")
Hours [37,5]:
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
Payment note             Ich bitte um Überweisung des Betrags bis zum 14.12.2026 auf das angegebene Konto.
Payment reference        Rechnung 302 vom 14.11.2026
Contract                 Vertrag vom 15.01.2026
Order number             4500012345
Buyer reference          ABC-123
Supplier number          70001234
Attachment               Tätigkeitsbericht 10/2026 (Tätigkeitsbericht 2026-10.pdf)
────────────────────────────────────────────────────
Create the invoice? [Y/n]:
Creating the invoice …

Invoice created: /home/max/invoices/2026-11-14 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf
```

- Dates, the billing period, hours and amounts are shown and entered in the [formats of the
  invoice](#display-formats); by default dates as `09.11.2026` (leading zeros optional: `9.11.2026`), the
  billing period as `10/2026`. Hours take the configured decimal separator (by default a comma: `37,5`;
  `37.5` is then rejected, never misread) and at most two decimals, fewer if the hours format shows fewer;
  no grouping separators, signs or exponents.
- The customer can be chosen by its number in the list or by its ID (in any case).
- Exactly one timesheet per invoice. It is labelled "Tätigkeitsbericht MM/YYYY" on the invoice (can be
  changed). It is asked before the hours, so that it can be looked at while entering them. With a
  [timesheet directory](#choosing-and-checking-the-timesheet), the newest matching PDF files are listed: Enter
  takes the newest, a number another one, and a path can still be entered. Without a directory the path is
  asked. Paths may start with `~/` or `~\` (home directory); a missing, empty or unreadable file, or one
  that is not a PDF, is reported and asked for again. A file name or content that does not fit the
  configuration of the customer is a warning. Everything else is checked when the invoice is created
  (see [Timesheet](#timesheet)).
- If configured for the customer, the hours are [read from the timesheet](#reading-the-hours-from-the-timesheet)
  and are the default of the hours (in brackets, Enter takes them; they are never used silently).
- If the invoice cannot be created, e.g. because the timesheet is not suitable, the dialog lists all
  findings and stores nothing; the invoice number is still free:

  ```
  Creating the invoice …
  ✘ The invoice cannot be created:
    - not PDF/A-3b: rule 6.2.4.3-4: DeviceCMYK …
  No invoice was stored; the invoice number is still free.
  ```
- An implausible invoice date, billing period or number of hours is warned about with the question whether
  to continue (default: no, which asks for the value again): an invoice date other than today, a billing
  period that ends after the invoice date (the service is not complete yet), a billing period that starts more
  than 50 days before the invoice date (probably the wrong month) and more than 200 hours (probably a typo).
- The dates of invoices and cancellations must follow the order of their numbers (they share the counter): an
  invoice date before the date of the stored invoice or cancellation with the previous number is warned about
  in the same way. If that file does not exist (e.g. for the first invoice created with the tool) or cannot be
  read, the date is not checked; a file that cannot be read is mentioned. Several warnings about one date are
  confirmed with one question.
- If there is already an invoice for the same customer and month that was not cancelled, the dialog warns,
  names all such files and asks whether to continue (default: no). For this check the tool reads every stored
  invoice and cancellation of the month (see [Storage and file names](#storage-and-file-names)) and keeps those
  with the customer number of the customer, so an invoice is also found after the customer's name has changed;
  a file that cannot be read (e.g. one that was not created by the tool) is named in a warning, followed by the
  same question, as it could be such an invoice.
- An invoice of the customer and month that was [cancelled](#cancelling-an-invoice) is not warned about.
  If it was not replaced yet, the dialog asks whether the new invoice replaces it (see
  [Replacing a cancelled invoice](#replacing-a-cancelled-invoice)); if it was already replaced, it is only a
  note, e.g. "ℹ Invoice 302 for 10/2026 was cancelled by 303 and replaced by 304.".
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

`--dry-run` creates the invoice that the next real run would create, e.g. to test an own
[template](#invoice-template) or new settings on the finished PDF, without using up the invoice number:

- The dialog runs as usual and says at the start that this is a dry run; the invoice is created with all
  checks. The invoice has the same content and metadata as the next real invoice, except for its number: the
  next invoice number with the prefix `dryRunPrefix` from `settings.yaml` (default `ENTWURF-`), e.g.
  "ENTWURF-304", on the PDF, in the XML, in the payment reference and in the file name. So a dry run sent by
  mistake can never be taken for the real invoice. The prefix must not be empty; the separator is part of it
  (it cannot be a space, as values are trimmed).
- It is stored in the output directory with the suffix `-dry-run` before the extension, e.g.
  `2026-11-09 Max Mustermann Beispielkunde Rechnung ENTWURF-304 für 2026-10-dry-run.pdf`. A dry run file of the
  same name from an earlier dry run is replaced.
- The invoice counter is not changed, so the next real invoice gets the same number (without the prefix).
- A dry run shows what a real run would do now, so it makes the same checks: the warning about an existing
  invoice for the customer and month (with "Continue anyway?"), the question whether the invoice
  [replaces a cancelled invoice](#replacing-a-cancelled-invoice), and whether the invoice number (without the
  prefix) is already used by a stored invoice or cancellation. Dry run files are ignored by all checks, in
  dry runs and in real runs.
- So a dry run after the real invoice (e.g. to test a template change) gets the warning about the existing
  invoice and has to be confirmed, and a replacement that was already created cannot be repeated as a dry run,
  as its cancelled invoice is no longer offered.
- Dry run files are not invoices: do not send them. Delete them when they are no longer needed.
- `--dry-run` also works with [`cancel`](#cancelling-an-invoice): the cancellation is stored as a dry run,
  with the same checks as a real cancellation. An invoice that was already cancelled stops a dry run too, so
  to test a template change on a cancellation, use an invoice that was not cancelled.

### Cancelling an invoice

A wrong invoice is not changed or deleted: it is cancelled completely with a cancellation ("Stornorechnung"),
and the correct invoice is created anew. The procedure:

1. Cancel the wrong invoice: `e-invoice-generator cancel 302` (or `e-invoice-generator cancel`, which asks for
   the number).
2. Create the correct invoice with the normal dialog (`e-invoice-generator` without `cancel`), for the same
   month. It gets a new number; the cancelled invoice is not warned about as double billing, and the dialog asks
   whether the new invoice replaces it (see [Replacing a cancelled invoice](#replacing-a-cancelled-invoice)).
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
Creating the cancellation …

Cancellation created: /home/max/invoices/2026-12-01 Max Mustermann Beispielkunde Stornorechnung 303 für 2026-10.pdf
Create the corrected invoice, if needed, with e-invoice-generator (without cancel): it asks whether the new invoice replaces invoice 302. Send both to the customer.
```

- The invoice is found by its number in the output directory (only files whose names match the current
  [file name templates](#storage-and-file-names); dry runs are ignored), and its data is read from the XML
  embedded in it: billing period, hours, hourly rate, VAT rate, line item name, currency and references come
  from the invoice, even if the configuration has changed since. Seller and customer data (name, address,
  customer number, contact, e-mail) come from the current configuration. The cancellation has no bank details
  in the XML (the PDF shows them in the footer, like an invoice) and no timesheet. Invoices created with a version before the customer number was introduced cannot be read
  and therefore not cancelled.
- A number given on the command line that is not found is an error; a number entered in the dialog is asked
  for again.
- The dialog stops with an error if the invoice is itself a cancellation, or if it was already cancelled (a
  stored cancellation refers to it). To find such a cancellation, all stored files of the invoice's month are
  read, of all customers; a file that cannot be read is named in a warning with the question whether to
  continue (default: no).
- The customer is found in `customers.yaml` by the customer number on the invoice. If no customer has this
  number, the dialog stops with an error: the customer number must not be changed once it was used on an
  invoice (see [Configuration](#configuration)). If the buyer (name, address, contact, e-mail) or the seller
  (name, address, VAT ID, tax number, e-mail, phone) in the configuration differs from the invoice, the dialog shows all differences
  together and asks whether to continue (default: no); the cancellation gets them from the configuration.
- The cancellation date is today by default; another date, or a date before the date of the invoice or
  cancellation with the previous number (as for invoices), has to be confirmed, and a date before the date of
  the invoice to cancel is asked for again. The reason is optional (Enter or `-` leaves it out); it appears on the
  cancellation and in the XML.
- In the configuration, `cancellationNote` (see [Payment note](#payment-note)) is the note on the cancellation
  in place of the payment note, and `cancellationFileName` (see [Storage and file names](#storage-and-file-names))
  its file name. An own [template](#invoice-template) needs a part for cancellations, like the built-in one
  (`<#if invoice.cancellation>`); otherwise the text check fails with a hint.

### Replacing a cancelled invoice

The correct invoice that is created after a cancellation refers to the cancelled invoice and to its
cancellation, e.g. "Diese Rechnung ersetzt Rechnung 302 vom 14.11.2026, die mit Stornorechnung 303 vom
01.12.2026 storniert wurde." It stays a normal invoice (type code 380) with due date, bank details, timesheet
and everything else. When the dialog has found cancelled invoices of the customer and month that were not
replaced yet, it asks after the warning about double billing:

```
Does this invoice replace a cancelled invoice?
  1) 302 of 14.11.2026, cancelled by 303 of 01.12.2026
  2) No, a new independent invoice
Choice: 1
```

- The question comes whenever there is at least one such invoice, also with only one. There is no default: the
  choice ends up permanently in the invoice, which can then only be cancelled.
- The invoice date must not be before the date of the chosen cancellation. Otherwise the dialog says so, e.g.
  "✘ The invoice date 28.11.2026 is before cancellation 303 of 01.12.2026.", asks for the invoice date again and
  then asks the question again.
- A cancelled invoice that was already replaced (a stored invoice refers to it) is not offered, only noted,
  e.g. "ℹ Invoice 302 for 10/2026 was cancelled by 303 and replaced by 304."; the replacement itself is a normal
  invoice and is warned about as double billing. If the replacement is cancelled later, it is offered in turn.
- The summary shows the reference and the text, e.g. "Replaces 302 of 14.11.2026 (cancelled by 303 of
  01.12.2026)" and "Note Diese Rechnung ersetzt …".
- In the XML the invoice refers to the cancelled invoice (BG-3, preceding invoice: BT-25 number, BT-26 date),
  like the cancellation does, so all documents of a case are found by the number of the cancelled invoice. The
  text is the invoice note (BT-22). The built-in template shows the text above the line items, before the
  sentence about the contract.
- The text is `replacementNote` in `settings.yaml` (see [Payment note](#payment-note)). An own
  [template](#invoice-template) has to show it (`invoice.note` for an invoice with `invoice.precedingInvoice`);
  otherwise the text check fails with a hint.
- Only invoices of the same customer and month are offered. An invoice for another month or customer cannot be
  referred to; the new invoice is then simply an independent invoice.

## Build

Requirements: Java 17 or newer, Maven 3.9.

```sh
mvn verify    # build, run the tests and create the download: target/dist/ (lib/ with JAR and libraries, start scripts, license files), target/e-invoice-generator-<version>.zip and target/e-invoice-generator-<version>-third-party-sources.zip

# run without building the JAR
mvn -q compile exec:java -Dexec.mainClass=de.steffendingel.einvoicegenerator.app.App
mvn -q compile exec:java -Dexec.mainClass=de.steffendingel.einvoicegenerator.app.App -Dexec.args="--config ~/my-config"
```

Tests named `*IT` run against the finished JAR after packaging (`mvn verify`, not `mvn test`).

The build fails if a library has a license that is not on the allow list in `pom.xml` (see
[Licenses](#licenses)), or if `src/dist/NOTICE` lacks the NOTICE file of a library (e.g. after an update);
the failure message names what to change.

The build downloads two files with a fixed SHA-256: the configuration of the KoSIT validator for the tests and
the GNU FreeFont sources for the third-party sources ZIP. The Maven plugin keeps them in its cache in `~/.m2`.

Golden files in `src/test/resources/golden/` keep invoices of earlier versions in the tests: the CII XML
(`golden/cii/`) and complete ZUGFeRD invoices (`golden/zugferd/`, compared by their embedded XML). Every golden
file must still be read correctly, and the newest one of each kind must match what the tool writes now. If the
output changes, the test fails and writes the new output to `target/golden-candidates/`; if the change is
intended, add it as the next golden file (the failure message names the `cp` command). A golden file is never
changed or deleted.

## Releasing

Releases are built and published by the workflow [`build.yml`](.github/workflows/build.yml) when a tag `vX.Y.Z`
is pushed; the files of a release stay available permanently. The changes of each release are collected in
[`CHANGELOG.md`](CHANGELOG.md), whose section "Unreleased" becomes the release notes.

1. Everything for the release is merged.
2. Check the section "Unreleased" of `CHANGELOG.md` on `main`. Download the snapshot of that `main` commit from
   the [Actions page](https://github.com/sdingel/e-invoice-generator/actions/workflows/build.yml) and test it,
   also on Windows (see "Windows" in [`docs/architecture.md`](docs/architecture.md#windows)).
3. Tag exactly this commit `vX.Y.Z` (the version in `pom.xml` without `-SNAPSHOT`) and push the tag, e.g.
   `git tag v1.0.0 <commit> && git push origin v1.0.0`. The workflow checks the tag, builds and tests the
   release with this version and publishes it on the
   [Releases page](https://github.com/sdingel/e-invoice-generator/releases) with the application ZIP and the
   third-party sources ZIP.
4. Pull request without issue: raise the version in `pom.xml` to the next snapshot (e.g. `1.1.0-SNAPSHOT`), and
   in `CHANGELOG.md` rename "Unreleased" to the version with its date (e.g. `## 1.0.0 (2027-01-15)`, including
   the line "Updated libraries" if the release notes have it) and start a new, empty "Unreleased". Until then
   every build fails, so this cannot be forgotten.

If the workflow fails before the release is published, nothing is published: delete the tag
(`git push origin :refs/tags/vX.Y.Z` and `git tag -d vX.Y.Z`), fix the error in a pull request and set the tag
again. A published release cannot be changed (immutable releases); a broken release is replaced by the next
patch version.

## Configuration

The configuration directory (default `~/invoices/config`, another one with `--config`) contains three
files. Commented examples with fictitious data are in [`examples/config/`](examples/config/) (in the
repository and in the download). Earlier versions used
`~/rechnungen/config` as the default; there is no fallback to the old directory: move it (and adjust `outputDir` in
`settings.yaml` if you like) or start the tool with `--config ~/rechnungen/config`.

- **`settings.yaml`:** seller data, output directory, optional logo, template, file name template,
  [VAT rate](#vat-rate), [currency](#currency), [number and date formats](#display-formats), [payment note](#payment-note)
  (and the notes of a cancellation and a replacement invoice), payment reference, timesheet label, the
  optional [directory of the timesheets](#choosing-and-checking-the-timesheet) (`timesheetDir`) and the
  prefix of the invoice number in a [dry run](#dry-run). It contains only seller data that is also needed in the XML (name, address, VAT ID or
  tax number, IBAN, optional BIC, email, optional phone). The IBAN may contain spaces; its format and check digits are
  checked. The BIC is optional (an IBAN is enough for SEPA) and may contain spaces too; its format is checked.
  It is only in the XML: the built-in template does not show it.
  E-mail addresses (of the seller and of the customers) are checked for plausibility: exactly one `@`, a domain
  with a dot, no spaces. Name, email and phone (`phone`, free text without format check) are written into the XML as the
  seller's contact (BG-6); the phone only if set. Display-only details such as job title, mobile number,
  website or bank name belong in the template.
- **`customers.yaml`:** the customers with ID, name, optional short name (for file names), address,
  customer number, optional contact person and invoice e-mail address, hourly rate (net, in the configured
  [currency](#currency), at most two decimals), payment term in days (a whole number, at least 1), the name of
  the line item (`itemName`), optional [references](#references) (`references`) and the optional
  [selection and check of the timesheet](#choosing-and-checking-the-timesheet) (`timesheet`).
  The ID consists of lowercase letters (umlauts allowed), digits and hyphens and contains at least one
  letter, e.g. `beispiel` or `muster-ag`; it must be unique.
  The **customer number** (`customerNumber`, text in quotes) is your number for the customer. It is always in
  the XML (BT-46), where it identifies the customer when invoices are read; the built-in template does not
  show it (see [Invoice template](#invoice-template)). Choose it freely, e.g. with several digits and not
  consecutive, so that it does not tell how many customers you have. It must be unique and must not be changed
  once it was used on an invoice.
  The **contact person** (`contact`, optional) is in the XML (BT-56) and in the PDF as a line of its own below
  the company name (without "z. Hd.", as in DIN 5008); without it, it is in neither. Usually no contact person
  is needed: configure one only if the customer asks for it.
  The **invoice e-mail address** (`email`, optional) is only in the XML (BT-49), not in the PDF. Use a function
  address of the customer (e.g. `rechnung@example.com`), a personal address only if the customer asks for it.
  It is not required for sending the e-invoice by e-mail.
- **`invoice-counter`:** the next invoice number, e.g. `302`. It must exist; it is increased only after
  an invoice was stored (not in a [dry run](#dry-run)).

Notes:

- Write postcodes in quotes (`zip: "01067"`), otherwise YAML drops leading zeros; the tool rejects
  unquoted postcodes.
- Unknown keys (typos) are reported with their path.
- Paths: `~/` (or `~\` on Windows) is the home directory, relative paths are relative to the
  configuration file. A bare `~` means "empty" in YAML.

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
payment terms). Default: `paymentNote: "Ich bitte um Überweisung des Betrags bis zum {dueDate} auf das
angegebene Konto."` → "Ich bitte um Überweisung des Betrags bis zum 02.12.2026 auf das angegebene Konto."
The default addresses nobody directly, so that it fits customers addressed with "Sie" as well as with "du".

- Placeholders: `{dueDate}` and `{invoiceDate}` (in the format `date`), `{paymentTermDays}` (the payment
  term of the customer in days). Placeholders take no format of their own; unknown placeholders and a blank
  note are an error at start-up.
- It cannot be left out: without a text, the XML library would write its own English text, and an empty
  text gives a warning in the validation.

The payment reference is the remittance information ("Verwendungszweck") of the transfer, in the XML only
(BT-83): banking software of the customer can fill it in, so that the payment can be matched to the invoice
automatically. Default: `paymentReference: "Rechnung {invoiceNumber} vom {invoiceDate}"` → "Rechnung 302 vom
02.11.2026".

- Placeholders: `{invoiceNumber}` and `{invoiceDate}` (in the format `date`); the same rules as for the
  payment note apply.
- At most 140 characters after the placeholders are filled in (the limit of the SEPA remittance information);
  a longer one is reported when the invoice is created, and nothing is stored.
- The built-in template does not show it; an [own template](#invoice-template) may
  (`invoice.paymentReference`). The dialog shows it in the summary.
- A cancellation has none, as it does not ask for a transfer. Invoices created with earlier versions have none
  either.

A [cancellation](#cancelling-an-invoice) has no due date; in place of the payment note it has
`cancellationNote`, on the cancellation and in the XML. Default:
`cancellationNote: "Wird mit der korrigierten Rechnung verrechnet."`. Placeholders: `{invoiceDate}` (the date
of the cancellation), `{precedingInvoiceNumber}` and `{precedingInvoiceDate}` (number and date of the cancelled
invoice); dates in the format `date`. The same rules as for the payment note apply.

An invoice that [replaces a cancelled invoice](#replacing-a-cancelled-invoice) has a text about it,
`replacementNote`, on the invoice and in the XML (BT-22, invoice note). Default:
`replacementNote: "Diese Rechnung ersetzt Rechnung {precedingInvoiceNumber} vom {precedingInvoiceDate}, die mit
Stornorechnung {cancellationNumber} vom {cancellationDate} storniert wurde."`. Placeholders:
`{precedingInvoiceNumber}` and `{precedingInvoiceDate}` (number and date of the replaced invoice),
`{cancellationNumber}` and `{cancellationDate}` (number and date of its cancellation); dates in the format
`date`. The same rules as for the payment note apply.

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
| `orderNumber` | Order number | Bestellnummer: … (information block) | BT-13, `BuyerOrderReferencedDocument` |
| `buyerReference` | Buyer reference | Referenz: … (information block) | BT-10, `BuyerReference` |
| `supplierNumber` | Supplier number | Lieferantennummer: … (information block) | BT-29, `SellerTradeParty/ID` |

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

The built-in template contains only example data. It is in the download as
`examples/templates/invoice.ftlh` (in the repository: `src/main/resources/templates/invoice.ftlh`). For your
own invoices, copy it into the configuration directory, adjust it and set `template:` in
`settings.yaml`; no new build is needed. Test it with a [dry run](#dry-run) (`--dry-run`), which creates
the next invoice (with the prefix of a dry run before its number) without using up the number.

- It is a [FreeMarker](https://freemarker.apache.org/) template that produces XHTML (file extension
  `.ftlh`, so `&`, `<` and `>` in data are escaped).
- Available data: only four variables. `invoice` is the invoice with exactly the data of the XML: number,
  dates, billing period, `invoice.seller`, `invoice.buyer` (with customer number and the optional contact
  and e-mail), the line item `invoice.item` (name, quantity in hours, unit price, VAT rate in percent), the
  totals `invoice.totals`, the ISO code of the [currency](#currency) `invoice.currency` (e.g. "EUR"), the
  formatted `invoice.paymentTerms`, the [payment reference](#payment-note) `invoice.paymentReference` (missing
  for a cancellation), the references and the attachments (file name and description, e.g.
  "Tätigkeitsbericht 10/2026"). An invoice that [replaces a cancelled invoice](#replacing-a-cancelled-invoice)
  and a cancellation also have `invoice.precedingInvoice` (number and date) and `invoice.note` (for the
  replacement its text, for a cancellation the optional reason). `bankAccount` holds the bank details of the seller from `settings.yaml`
  (`bankAccount.iban`, `bankAccount.bic`, the BIC only if set), for display, e.g. in the footer.
  `logo` is the logo (only if set). `format` formats amounts, hours and dates
  in the [formats of the invoice](#display-formats): `format.money()` ("3.562,50 €", with the symbol),
  `format.hours()` ("37,50"), `format.vatRate()` ("19 %"), `format.date()` ("02.11.2026"),
  `format.shortDate()` ("02.11.26"), `format.month()` ("10/2026") and `format.iban()` (groups of four),
  e.g. `${format.money(invoice.totals.grossAmount)}`. The template writes no symbols itself. A number
  printed without `format` (e.g. `${invoice.item.quantity}`) is "37.5", independent of the configuration and
  of the system. The comment at the top of the built-in template lists all values.
- The unit is fixed in the template ("Stunden"); all invoices are billed by the hour.
- The [references](#references) on the invoice are `invoice.references.contract`, `.orderNumber`,
  `.buyerReference` and `.supplierNumber`, each only if present (`<#if invoice.references.orderNumber??>`).
- **Rule:** everything that is also in the XML (names, addresses, email, phone, VAT ID, tax number,
  IBAN, BIC, invoice and customer data, references) comes from the data; only display-only details are
  fixed in the template. Then the PDF and the XML cannot disagree.
- **Images:** besides the logo, your own template can use every image (PDF, PNG, JPEG) in its own directory
  (not in subdirectories), by its file name, e.g. `<img src="signature.png"/>`. The images are read at
  start-up. Other files, URLs and style sheets cannot be used; the invoice is then rejected, because the
  resource would otherwise be left out silently.
- A cancellation has no bank details in the XML (`invoice.seller.iban` is missing), but its footer shows them
  like that of an invoice: there they belong to the letterhead and ask for no transfer. Therefore the built-in
  template shows `bankAccount`, not `invoice.seller.iban`. For an invoice, both are the same; an invoice whose
  bank details differ from `bankAccount` is rejected.
- The built-in `?new` is disabled: a template cannot create Java objects.

The built-in template follows DIN 5008 form B where it matters: the recipient is in the address field, so
that it fits the window of a window envelope (DL or C6/5), without a sender line above it and without "D-"
before the postal code. To the right of it, the information block shows the order number, buyer reference and
supplier number (if present) and, as its last line, the invoice date; it is only as wide as needed and
right-aligned, as is the letterhead with logo and sender. The exact measures are in the comment at the top of
the template. The PDF has no hint on the electronic invoice (it would no longer be true on a printout). The
customer number and the invoice e-mail address of the customer are only in the XML; the comment at the top of
the template shows how to add the customer number to the information block in an own template.

The built-in template has no salutation and no closing, as usual for invoices. The contract is part of the
intro sentence:
"Gemäß unserem Vertrag vom 15.01.2026 werden folgende Leistungen in Rechnung gestellt:" (with the contract
`Vertrag vom 15.01.2026`). So write the contract in `customers.yaml` in a form that fits after "unserem"
("Vertrag", "Rahmenvertrag", "Angebot", but not "Vereinbarung"). Without a contract there is no intro
sentence. A cancellation starts with "Die Rechnung Nr. 302 vom 02.11.2026 wird hiermit vollständig
storniert.", an invoice that replaces a cancelled invoice with the text about it (before the intro sentence).

## Fonts and logo

The template uses [Carlito](https://github.com/googlefonts/carlito), which is metric-compatible with
Calibri and licensed under the SIL Open Font License (see
[`src/main/resources/fonts/OFL-Carlito.txt`](src/main/resources/fonts/OFL-Carlito.txt) and
[Licenses](#licenses)).

Carlito is the only font available for templates; it is also registered under the names `Calibri` and
`sans-serif`. Text in any other font family would be left out of the PDF, so the text check rejects the
invoice in that case.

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
- The dialog checks that it is a PDF and, if configured, its file name and content (see below). Everything
  else is checked when the invoice is created, with
  the appended pages. Typical problems: fonts not embedded, CMYK colors (export in RGB instead), password
  protection. Then the dialog shows the problems, nothing is stored and the invoice number stays free;
  create the invoice again with a corrected timesheet.
- The hours in the timesheet must match the invoice. The tool checks that only if it
  [reads the hours from the timesheet](#reading-the-hours-from-the-timesheet).
- What the customer sees of it: the **file name** goes unchanged into the XML (attribute `filename` of
  the attachment), and the PDF is embedded unchanged, **including its metadata** (title, author, …). So
  name the file deliberately (e.g. `Tätigkeitsbericht 2026-10.pdf` instead of `export (3).pdf`) and
  check its document properties before exporting.

The timesheet is labelled "Tätigkeitsbericht 10/2026" by default, in the "Anlagen" section of the
invoice and as the description of the attachment in the XML (BT-123). The label can be changed with
`timesheetLabel:` in `settings.yaml`, e.g. `timesheetLabel: "Stundennachweis {period}"` →
"Stundennachweis 10/2026".

- The only placeholder is `{period}`, the month in which the billing period starts, in the format `month`
  of the [display formats](#display-formats). It takes no format of its own.
- Default: `Tätigkeitsbericht {period}`. Unknown placeholders and a blank label are an error at
  start-up.

### Choosing and checking the timesheet

Timesheets usually end up in one directory, e.g. as downloads. If it is configured, the dialog lists the PDF
files there, newest first (last modified), so that the newest one is chosen with Enter:

```yaml
# settings.yaml
timesheetDir: ~/Downloads     # optional: directory of the timesheets
```

```yaml
# customers.yaml, per customer, all optional
    timesheet:
      directory: ~/Timesheets/beispiel          # overrides timesheetDir of settings.yaml
      fileNamePattern: "Tätigkeitsbericht*{from:yyyy-MM}*.pdf"
      mustContain:
        - "Beispiel GmbH"
        - "{from:MMMM yyyy}"                    # "Oktober 2026"
        # e.g. Jira: "Zeitraum: {from:dd/MMM/yy} - {to:dd/MMM/yy}" → "Zeitraum: 01/Okt./26 - 31/Okt./26"
      hoursPattern: "Insgesamt Gebucht: {hours}"   # see Reading the hours from the timesheet
      locale: de                                # language of month names in the patterns, default de
      monthAbbreviations: [Jan., Feb., März, Apr., Mai, Juni, Juli, Aug., Sep., Okt., Nov., Dez.]  # for MMM
```

- **Directory:** paths as in `settings.yaml` (`~/`, or relative to the configuration file). Only the files
  directly in the directory are listed, not those in subdirectories, and at most the 10 newest; hidden files
  (starting with `.`) are left out. A directory that does not exist is a note, and the path is asked.
- **`fileNamePattern`:** only files that match it are listed, so that the timesheet of another customer or month is
  not taken by mistake. `*` stands for any text and `?` for exactly one character, as in the shell; case is
  ignored, and only the file name is matched (no directories). Umlauts match however the file system stores
  them (macOS stores them decomposed). Without `fileNamePattern`, all PDF files of the directory are listed. If no
  file matches, the dialog says so and asks for the path. A path entered by hand that does not match is a
  warning that has to be confirmed (otherwise the timesheet is asked again).
- **`mustContain`:** every text must occur in the text of the chosen PDF, from the list or entered by hand.
  Whitespace (including line breaks and non-breaking spaces) counts as a single space, and case is ignored. A
  missing text is a
  warning that names it and has to be confirmed (otherwise the timesheet is asked again); so is a PDF without
  text that can be read (e.g. a scan).
- **Placeholders** in `fileNamePattern` and `mustContain`: `{from:<pattern>}` and `{to:<pattern>}` are the first and
  the last day of the billing period, formatted with a date pattern of Java (`java.time.format.DateTimeFormatter`,
  e.g. `yyyy-MM` → "2026-10", `MMMM` → "Oktober", `MMM` → "Okt.", `dd` → "01"). Text in single quotes is
  taken literally. Unknown placeholders and patterns that cannot format a date (e.g. with hours) are an
  error at start-up.
- **`locale`:** the language of month and day names in the patterns, a language tag such as `de` or `en`
  (default `de`); an unknown tag is an error at start-up. It is used only here: the
  [display formats](#display-formats) of the invoice do not depend on a language. Java abbreviates German
  months as Jan., Feb., März, Apr., Mai, Juni, Juli, Aug., Sept., Okt., Nov., Dez.; another program may
  abbreviate them differently (Jira writes "Okt.", but for other months check a real timesheet).
- **`monthAbbreviations`:** the abbreviated month names for `MMM` and `LLL`, exactly 12 entries from January to
  December, if another program abbreviates differently than Java. Example: a timesheet says
  `Zeitraum: 01/Sep./26 - 30/Sep./26`, because the program that writes it uses older locale data of Java, which
  abbreviates September as "Sep."; Java 17 and newer write "Sept.". With the pattern
  `Zeitraum: {from:dd/MMM/yy} - {to:dd/MMM/yy}` every month except September matches; with the list in the
  example above, all months match. The list replaces only the abbreviations (in `fileNamePattern` and `mustContain`);
  full month names (`MMMM`, `LLLL`) and day names still come from `locale`. Without it, `locale` provides all
  names. Fewer or more than 12 entries, or an empty one, are an error at start-up.
- The same applies to a [dry run](#dry-run).
- Earlier versions called `fileNamePattern` `fileName`. A configuration with the old name is an error at
  start-up (unknown key); rename the key.

### Reading the hours from the timesheet

With `hoursPattern`, the dialog reads the total hours from the text of the chosen timesheet and offers them as
the default of the hours:

```
ℹ Hours in the timesheet: 37,5 ("Insgesamt Gebucht: 37.5")
Hours [37,5]:
```

- **`hoursPattern`:** where the total is in the timesheet, with the placeholder `{hours}` exactly once and
  text around it, e.g. `"Insgesamt Gebucht: {hours}"` or `"Summe {hours}"`. The text is compared like
  `mustContain` (whitespace including line breaks counts as a single space, case is ignored), so a total that
  the PDF puts on a line of its own is found too. Choose enough text: "Summe" alone may also occur in an
  entry ("Seitensummen"), and a bare `{hours}` would match every number (an error at start-up, as are a
  missing or second `{hours}` and any other placeholder).
- **`{hours}`** reads decimal hours with a point or a comma (`37`, `37.5`, `37,5`), independently of the
  [display formats](#display-formats), and hours with minutes (`37:30` = 37,5 hours; minutes always two
  digits). There is no thousands separator.
- The default is shown in brackets in the input format (decimal separator of the hours format, no grouping).
  Enter takes it; it is never used silently. Hours that differ from it are a warning that names both values
  and has to be confirmed (otherwise the hours are asked again); so are more than 200 hours, also when taken
  with Enter. If both apply, they are confirmed together.
- Several matches with the same value are fine (e.g. a total repeated on every page, also `37.5` and `37:30`).
  There is no default, only a note, and the hours are asked as without `hoursPattern`, if
  - nothing is found,
  - different values are found (the note names them),
  - the value could not be typed in the dialog: more decimals than the hours accept (it is never rounded,
    e.g. `37:10` = 37,1666… hours, or `37.25` with one decimal in the hours format), `0`, or minutes of 60 or
    more (`37:75`),
  - the text of the timesheet cannot be read (e.g. a scan); with `mustContain` this is already the warning
    about the content.
- The hours are read from the timesheet that is finally chosen. The text is extracted once, for
  `mustContain` and `hoursPattern`.
- Without `hoursPattern` the hours are asked without a default, as before. Leave it out for customers whose
  timesheets do not contain the total in a reliable form.
- The same applies to a [dry run](#dry-run).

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
  billing it reads all files of the month and warns about invoices for the same customer number that were not
  cancelled; to find an earlier cancellation of an invoice it reads all files of the invoice's month as well. With a
  template without `{period}`, all files are read. After a change of a template, older files are no longer
  recognized. Dry run files (ending in `-dry-run.pdf`, in any
  case) are ignored, and a file name template must not end in `-dry-run.pdf`, so that no invoice is taken
  for a dry run.

**Retention:** The stored PDF is the e-invoice; the embedded XML is part of it. Keep the file unchanged in
its original form for the statutory retention period, e.g. do not edit it, re-save it from a PDF viewer or
"print" it to a new PDF, as that can remove the XML. Retention is the user's responsibility. This is a
technical note, not legal or tax advice.

## Licenses

The E-Invoice Generator is licensed under the [Apache License 2.0](LICENSE).

The download bundles about 85 third-party libraries in `lib/`, unchanged as published on Maven Central. Most
are licensed under the Apache License 2.0; others under MIT, BSD-3-Clause and the Eclipse Distribution
License, the Mozilla Public License 2.0 (Saxon-HE, Rhino, veraPDF, which is also available under GPL-3.0) and
the GNU Lesser General Public License 2.1 or later (Openhtmltopdf). The Mustang library contains the font
FreeSans from GNU FreeFont (GPL-3.0 with font exception) and fonts under the SIL Open Font License. Next to
`lib/` the download contains:

- `LICENSE`: the license of the tool.
- `THIRD-PARTY.txt`: every library with version, license and project URL (generated by the build).
- `NOTICE`: the NOTICE files of the libraries.
- `licenses/`: the license texts, the license files of libraries whose JAR contains none, and where to get
  the source code of the MPL, LGPL and GPL components (`licenses/SOURCES.txt`). `licenses/README.txt`
  lists the files.

Every release has a second download, `e-invoice-generator-<version>-third-party-sources.zip`, with the source
code of the LGPL and GPL components in exactly the shipped versions: the sources JARs of Openhtmltopdf and the
GNU FreeFont sources of FreeSans.

A library can be replaced by a modified version by swapping its JAR in `lib/` (same file name).

The sources of these files are in [`src/dist/`](src/dist/); the license overview of the libraries is
compiled from their POMs and checked during the build (see "Licenses" in
[`docs/architecture.md`](docs/architecture.md#licenses)). This is our own reading of the licenses, not
legal advice.
