<?xml version="1.0" encoding="UTF-8"?>
<#--
  Built-in invoice template (FreeMarker, output: XHTML for openhtmltopdf).

  To use your own data and layout: copy this file to your configuration directory, adjust it and set
  "template:" in settings.yaml.

  IMPORTANT: PDF and XML must not contradict each other. Everything that is also in the e-invoice XML
  must come from the variables below, never typed in: seller name, address, e-mail, phone, VAT ID / tax
  number, IBAN, BIC (from bankAccount); all buyer and invoice data. Only details that are NOT in the XML
  may be written directly into the template: job title, mobile, website, bank name (marked "display only"
  below).

  Variables:
    invoice      the invoice (the same data as in the XML):
                 invoiceNumber, invoiceDate, dueDate (missing for a cancellation), period.from/to,
                 item.name/quantity/unitPrice/vatRate (the single line item; quantity in hours,
                   vatRate in percent, e.g. 19),
                 totals.netAmount/vatAmount/grossAmount, currency (ISO code, e.g. "EUR"),
                 paymentTerms (e.g. "Ich bitte um Überweisung des Betrags bis zum 02.12.2026 auf das
                   angegebene Konto."),
                 paymentReference (the remittance information of the transfer, e.g. "Rechnung 302 vom
                   02.11.2026"; not shown by this template; missing for a cancellation and for invoices
                   created before it existed),
                 references.contract/orderNumber/buyerReference/supplierNumber (the references on this
                   invoice as confirmed in the dialog, each may be missing; the contract is used in the
                   intro sentence "Gemäß unserem ${references.contract} werden ...", so it must fit after
                   "unserem", e.g. "Vertrag vom 15.01.2026"),
                 seller.name/address.street/zip/city/country/vatId/taxNumber/iban/bic/email/phone
                   (vatId or taxNumber, bic and phone may be missing; iban and bic are the payment
                   instructions in the XML and missing for a cancellation: to show the bank details, use
                   bankAccount),
                 buyer.name/address.street/zip/city/country/customerNumber/email/contact
                   (email and contact may be missing; this template shows neither the customer number nor
                   the e-mail address, see "Customer number" below),
                 attachments (list, each with fileName and description, e.g. "Tätigkeitsbericht 10/2026"),
                 precedingInvoice.invoiceNumber/invoiceDate and note (only for a replacement invoice or a
                   cancellation, see below),
                 cancellation (true for a cancellation, see below)
    bankAccount  iban/bic of the seller configured in settings.yaml (bic may be missing), for display, e.g. in
                 the footer: present for invoices and cancellations alike, so that the letterhead of a
                 cancellation is the same as that of an invoice. For an invoice, these are the bank details in
                 the XML (invoice.seller.iban/bic); the invoice is rejected if they differ.
    logo         URI of the logo (missing if no logo is configured)
    format       formatting helpers; the formats come from "displayFormat" in settings.yaml:
                 money(amount)    e.g. "3.562,50 €" (with the currency symbol)
                 hours(hours)     e.g. "37,50"
                 vatRate(rate)    e.g. "19 %" (with the percent sign)
                 date(date)       e.g. "02.11.2026"
                 shortDate(date)  e.g. "02.11.26"
                 month(date)      e.g. "10/2026"
                 iban(iban)       e.g. "DE89 3704 0044 0532 0130 00" (groups of four)
                 Always print amounts, hours and dates with these helpers. A number without a helper
                 (e.g. ${invoice.item.quantity}) is printed as "37.5", whatever the configuration says.

  Cancellations ("Stornorechnung"): the same template is used, with <#if invoice.cancellation> for the
  differences, so that the layout exists only once. A cancellation repeats the cancelled invoice with
  negative quantity and amounts (the unit price stays positive); its paymentTerms are the cancellation
  note from settings.yaml. It has no bank details in the XML (invoice.seller.iban is missing), but the footer
  shows them from bankAccount like that of an invoice: there, they belong to the letterhead and ask for no
  transfer. It has no attachments. Additional variables:
    invoice      precedingInvoice.invoiceNumber/invoiceDate (the cancelled invoice),
                 note (may be missing)
  The text check after rendering expects the number of the cancelled invoice and the negative total.
  Never call a cancellation "Gutschrift" (in German VAT law that means self-billing).

  Replacement invoices: an invoice created after a cancellation can replace the cancelled invoice. It is a
  normal invoice with these additional variables:
    invoice      precedingInvoice.invoiceNumber/invoiceDate (the cancelled invoice it replaces),
                 note (the sentence about the replaced invoice and its cancellation, "replacementNote" in
                   settings.yaml, e.g. "Diese Rechnung ersetzt Rechnung 301 vom 03.11.2026, die mit
                   Stornorechnung 303 vom 10.11.2026 storniert wurde."; it is also in the XML)
  Number and date of the cancellation are only available within the note. The text check after rendering
  also expects the number of the replaced invoice, so the template has to show the note.

  Fonts: only "Carlito" is available (also under the names "Calibri" and "sans-serif"). Text in any
  other font family is left out of the PDF (the invoice is then rejected as incomplete).
  Images: the logo and the images (PDF as vector graphic, PNG, JPEG; not SVG) in the directory of an
  own template, e.g. <img src="signature.png"/>. They are read at start-up; other files, URLs and
  style sheets cannot be used.

  Layout: DIN 5008 form B, so that the recipient fits the window of a window envelope (DL or C6/5, the page
  folded at 105 mm and 210 mm). Measures from the top left corner of the page: address field 20 mm from the
  left and 45 mm from the top, 85 x 45 mm; its upper 17.7 mm (additional and remark zone) stay empty, the
  recipient starts at 62.7 mm (address zone of 27.3 mm: 4 lines at 12 pt with line height 1.4, the 6
  lines of DIN 5008 only with a smaller font and line height). Text starts at 25 mm from the left (left
  margin), the right margin is 20 mm. The information block starts at 62.7 mm like the recipient (DIN 5008:
  50 mm; aligned with the recipient, because the zone above it stays empty), right-aligned (its longest line
  ends at the right margin) and within the zone from 125 mm from the left. The letterhead (logo and sender)
  starts at 17 mm (the top page margin) and is right-aligned too, independently of the information block.
  The title starts at about 104.5 mm, one empty line below the address field; the attachments follow the text. The footer
  ends 12 mm above the bottom edge of the page and is repeated on every page; a longer invoice continues on
  the next page, whose text starts at 17 mm.
  Because of the top page margin of 17 mm, "top" of absolutely positioned elements is 17 mm less than the
  position on the page (e.g. top: 45.7mm for 62.7 mm).

  Customer number: the customer number (buyer.customerNumber, BT-46) is always in the XML, but this template
  does not show it: it is a technical key for reading invoices. To show it, add a row to the information
  block, e.g.:
    <tr><td class="label">Kundennummer:</td><td>${buyer.customerNumber}</td></tr>

  Missing optional values: ${x!} prints nothing, <#if x??>...</#if> tests for presence.
  Text is escaped automatically (.ftlh), e.g. "&" becomes "&amp;".
-->
<#assign documentTitle = invoice.cancellation?then("Stornorechnung", "Rechnung")>
<#assign seller = invoice.seller>
<#assign buyer = invoice.buyer>
<#assign references = invoice.references>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" lang="de">
<head>
<meta charset="UTF-8"/>
<title>${documentTitle} Nr. ${invoice.invoiceNumber}</title>
<meta name="author" content="${seller.name}"/>
<meta name="subject" content="${documentTitle} Nr. ${invoice.invoiceNumber}"/>
<style>
  @page {
    size: A4;
    /* Left/right page margins are implemented as body padding: openhtmltopdf clips everything
       outside the page content area, but the letterhead sits in the top margin. */
    margin: 17mm 0 35mm 0;
    /* the footer ends 12 mm above the bottom edge of the page and grows upwards */
    @bottom-center { content: element(footer); vertical-align: bottom; padding-bottom: 12mm; }
  }
  body { font-family: 'Carlito'; font-size: 12pt; line-height: 1.4; color: #000000; margin: 0;
         padding: 0 20mm 0 25mm; }
  p { margin: 0 0 10pt 0; }
  /* Typography: two sizes, 12 pt for the text and 10 pt for the sender in the letterhead, the table headings and
     the footer; line height 1.4 everywhere (the font's own line spacing is 1.22; 1.4 corresponds to "multiple
     1.15" in Word). Bold only for the title, the table headings, the total and the heading of the attachments.
     All text black, all lines 0.75 pt in grey (#b3b3b3). */

  /* Letterhead: logo and sender, right-aligned (the longest line of the sender ends at the right margin) */
  table.letterhead { position: absolute; top: 0; right: 20mm; border-collapse: collapse; font-size: 10pt; }
  table.letterhead td { vertical-align: top; padding: 0; }
  table.letterhead td.logo { padding-right: 4mm; }
  /* Only the height is fixed; the width follows the aspect ratio of the logo. The logo reaches from the top of the
     capitals of the first line of the sender to the baseline of the last one: the first baseline is 10.42 pt below
     the top of the line box (half leading 0.0895 em plus the ascent of Carlito, 0.952 em), the capitals are
     6.42 pt high (0.6416 em), the lines 14 pt apart; so 4 pt from the top and 3 x 14 pt + 6.42 pt high. */
  table.letterhead td.logo img { display: block; margin-top: 4pt; height: 48.42pt; }

  /* Recipient in the address zone of the address field (page: 25 mm from the left, 62.7 mm from the top) */
  .recipient { position: absolute; top: 45.7mm; left: 25mm; width: 80mm; }

  /* Information block, only as wide as needed and right-aligned; its top is aligned with the recipient (page:
     62.7 mm from the top) */
  table.info { position: absolute; top: 45.7mm; right: 20mm; border-collapse: collapse; }
  table.info td { padding: 0; vertical-align: top; }
  table.info td.label { padding-right: 2mm; white-space: nowrap; }

  /* Title and text below the address field (page: about 104.5 mm from the top; one empty line of 12 pt x 1.4
     more than the end of the address field) */
  .content { padding-top: 84.4mm; }
  .title { font-weight: bold; margin-bottom: 8pt; }

  /* Line items. Widths of the columns (without the left padding of 2 mm of all but the first, 4 mm of the unit):
     each the width of a typical content at 12 pt, plus an equal share (1.24 mm) of the space left of the 165 mm:
       Leistung           "bei der Softwareentwicklung"     49.42 mm
       Leistungszeitraum  "01.10.26 – 31.10.26"             34.04 mm
       Menge              "999,99"                          11.79 mm
       Einheit            "Stunden"                         14.36 mm
       Einzelpreis        the heading (10 pt bold)          15.72 mm
       Gesamtpreis        "99.999,99 €"                     20.25 mm */
  table.items { width: 100%; border-collapse: collapse; margin: 16pt 0 0 0; }
  table.items th { font-size: 10pt; font-weight: bold; text-align: left;
                   padding: 0 0 4pt 2mm; border-bottom: 0.75pt solid #b3b3b3; }
  table.items td { vertical-align: top; padding: 6pt 0 6pt 2mm; border-bottom: 0.75pt solid #b3b3b3; }
  table.items th.first, table.items td.first { padding-left: 0; }
  table.items th.unit, table.items td.unit { padding-left: 4mm; }
  table.items .num { text-align: right; white-space: nowrap; }

  /* Totals, right-aligned below the amount columns; 85 mm wide, so that they start at about the middle of the end
     date of the billing period (page: 105 mm from the left) */
  .totals-block { margin: 4pt 0 0 80mm; }
  table.totals { width: 100%; border-collapse: collapse; }
  table.totals td { padding: 3pt 0 3pt 0; }
  table.totals td.num { width: 35mm; text-align: right; white-space: nowrap; }
  table.totals tr.total td { font-weight: bold; padding-top: 6pt;
                             border-top: 0.75pt solid #b3b3b3; }

  .payment { margin-top: 18pt; }

  /* Attachments below the text, in the flow, so that a longer invoice continues on the next page; one empty
     line (12 pt x 1.4) more than the space before the payment terms */
  .attachments { margin-top: 34.8pt; }
  .attachments .label { font-weight: bold; }

  /* Footer on every page: three blocks of three lines (sender, contact, tax and bank details) without headings,
     each only as wide as its longest line. The space left is shared by the gaps between them (2 parts each) and
     the gap before the green square (1 part), which ends at the right margin. */
  .footer { position: running(footer); width: 165mm; margin-left: 25mm; font-size: 10pt;
            border-top: 0.75pt solid #b3b3b3; padding-top: 6pt; }
  .footer table { width: 100%; border-collapse: collapse; }
  .footer td { vertical-align: top; padding: 0; white-space: nowrap; }
  .footer td.gap { width: 40%; }
  .footer td.gap-mark { width: 20%; }
  /* the green square stands on the baseline of the last line: the baseline is 0.3585 em above the bottom of the
     line box (half leading 0.0895 em plus the descent of Carlito, 0.269 em); its side is the height of the capitals
     of the footer text (0.6416 em of 10 pt) */
  .footer .mark { vertical-align: bottom; }
  .footer .mark div { width: 6.42pt; height: 6.42pt; background: #1aa02e; margin-left: auto;
                      margin-bottom: 3.585pt; }
</style>
</head>
<body>

<div class="footer">
  <#-- one div per line: with <br/>, the space before </td> would count in the width of the column -->
  <table>
    <tr>
      <td>
        <div>${seller.name}</div>
        <div>${seller.address.street}</div>
        <div>${seller.address.zip} ${seller.address.city}</div>
      </td>
      <td class="gap"></td>
      <td>
        <#if seller.phone??><div>Tel.: ${seller.phone}</div></#if>
        <#-- display only (not in the XML, which has only one phone number): -->
        <div>Mobil: +49 000 1111111</div>
        <div>${seller.email}</div>
      </td>
      <td class="gap"></td>
      <td>
        <div><#if seller.vatId??>USt-IdNr.: ${seller.vatId}<#else>Steuernummer: ${seller.taxNumber}</#if></div>
        <#-- bankAccount, not seller.iban: a cancellation shows them too (letterhead, no payment request) -->
        <#-- display only (not in the XML): -->
        <div>Beispielbank Musterstadt</div>
        <#-- the BIC (bankAccount.bic) is not shown: an IBAN is enough for SEPA transfers -->
        <div>IBAN: ${format.iban(bankAccount.iban)}</div>
      </td>
      <td class="gap-mark"></td>
      <td class="mark"><div></div></td>
    </tr>
  </table>
</div>

<table class="letterhead">
  <tr>
    <#if logo??>
    <td class="logo"><img src="${logo}" alt="Logo"/></td>
    </#if>
    <td>
      <div>${seller.name}</div>
      <#-- display only (not in the XML): -->
      <div>Freiberuflicher Beispiel-Berater</div>
      <div>${seller.address.street}</div>
      <div>${seller.address.zip} ${seller.address.city}</div>
    </td>
  </tr>
</table>

<#-- no sender line above the recipient: the invoice is not sent in a paper envelope -->
<div class="recipient">
  ${buyer.name}<br/>
  <#-- contact person (BT-56) on a line of its own, without "z. Hd." (DIN 5008) -->
  <#if buyer.contact??>${buyer.contact}<br/></#if>
  ${buyer.address.street}<br/>
  ${buyer.address.zip} ${buyer.address.city}
</div>

<table class="info">
  <#if references.orderNumber??>
  <tr><td class="label">Bestellnummer:</td><td>${references.orderNumber}</td></tr>
  </#if>
  <#if references.buyerReference??>
  <tr><td class="label">Referenz:</td><td>${references.buyerReference}</td></tr>
  </#if>
  <#if references.supplierNumber??>
  <tr><td class="label">Lieferantennummer:</td><td>${references.supplierNumber}</td></tr>
  </#if>
  <#-- the date is the last line of the information block (DIN 5008) -->
  <tr><td class="label">Rechnungsdatum:</td><td>${format.date(invoice.invoiceDate)}</td></tr>
</table>

<div class="content">
  <p class="title">${documentTitle} Nr. ${invoice.invoiceNumber}</p>

  <#if invoice.cancellation>
  <p>Die Rechnung Nr. ${invoice.precedingInvoice.invoiceNumber} vom ${format.date(invoice.precedingInvoice.invoiceDate)} wird hiermit vollständig storniert.</p>
  <#if invoice.note??><p>Grund der Stornierung: ${invoice.note}</p></#if>
  <#else>
  <#if invoice.precedingInvoice??><p>${invoice.note}</p></#if>
  <#if references.contract??>
  <p>Gemäß unserem ${references.contract} werden folgende Leistungen in Rechnung gestellt:</p>
  </#if>
  </#if>

  <table class="items">
    <thead>
      <tr>
        <th style="width: 50.66mm" class="first">Leistung</th>
        <th style="width: 35.28mm">Leistungszeitraum</th>
        <th style="width: 13.03mm" class="num">Menge</th>
        <th style="width: 15.60mm" class="unit">Einheit</th>
        <th style="width: 16.96mm" class="num">Einzelpreis</th>
        <th style="width: 21.49mm" class="num">Gesamtpreis</th>
      </tr>
    </thead>
    <tbody>
      <tr>
        <td class="first">${invoice.item.name}</td>
        <td>${format.shortDate(invoice.period.from)} – ${format.shortDate(invoice.period.to)}</td>
        <td class="num">${format.hours(invoice.item.quantity)}</td>
        <td class="unit">Stunden</td>
        <td class="num">${format.money(invoice.item.unitPrice)}</td>
        <td class="num">${format.money(invoice.totals.netAmount)}</td>
      </tr>
    </tbody>
  </table>

  <div class="totals-block">
  <table class="totals">
    <tr>
      <td>Summe (netto)</td>
      <td class="num">${format.money(invoice.totals.netAmount)}</td>
    </tr>
    <tr>
      <td>Umsatzsteuer ${format.vatRate(invoice.item.vatRate)}</td>
      <td class="num">${format.money(invoice.totals.vatAmount)}</td>
    </tr>
    <tr class="total">
      <td>Rechnungsbetrag</td>
      <td class="num">${format.money(invoice.totals.grossAmount)}</td>
    </tr>
  </table>
  </div>

  <#if invoice.cancellation>
  <p class="payment">${invoice.paymentTerms}</p>
  <#else>
  <p class="payment">${invoice.paymentTerms}<br/>
  Vielen Dank für den Auftrag!</p>
  </#if>

  <#if invoice.attachments?has_content>
  <div class="attachments">
    <div class="label">Anlagen</div>
    <#list invoice.attachments as attachment>
    <div>${attachment.description}</div>
    </#list>
  </div>
  </#if>
</div>

</body>
</html>
