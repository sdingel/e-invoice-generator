<?xml version="1.0" encoding="UTF-8"?>
<#--
  Example of an own invoice template (FreeMarker, output: XHTML for openhtmltopdf).

  Like the built-in template, but the contract is part of the intro sentence: with the contract
  "Vertrag vom 15.01.2026" it reads "gemäß unserem Vertrag vom 15.01.2026 erlaube ich mir, ...",
  without a contract "hiermit erlaube ich mir, ...". So write the contract in customers.yaml in a form
  that fits after "gemäß unserem". The other references are shown below the invoice date.

  To use it: copy this file to your configuration directory, adjust it and set "template: invoice.ftlh"
  in settings.yaml.

  IMPORTANT: PDF and XML must not contradict each other. Everything that is also in the e-invoice XML
  must come from the variables below, never typed in: seller name, address, e-mail, phone, VAT ID / tax
  number, IBAN, BIC; all customer and invoice data. Only details that are NOT in the XML may be written
  directly into the template: job title, mobile, website, bank name (marked "display only" below).

  Variables:
    invoice      number, invoiceDate, dueDate (missing for a cancellation), period.from/to, hours,
                 hourlyRate, netAmount, vatRate (in percent, e.g. 19), vatAmount, grossAmount,
                 paymentNote (formatted, e.g. "Zahlbar bis 02.12.2026 ohne Abzug."; also in the XML),
                 references.contract/orderNumber/buyerReference/supplierNumber (the references on this
                 invoice as confirmed in the dialog, each may be missing; also in the XML),
                 cancellation (true for a cancellation, see below)

  Cancellations ("Stornorechnung"): the same template is used, with <#if invoice.cancellation> for the
  differences, so that the layout exists only once. A cancellation repeats the cancelled invoice with
  negative hours and amounts (the hourly rate stays positive); its paymentNote is the cancellation note
  from settings.yaml. Additional variables:
    invoice      precedingInvoice.invoiceNumber/invoiceDate (the cancelled invoice),
                 cancellationReason (may be missing)
  The text check after rendering expects the number of the cancelled invoice and the negative total.
  Never call a cancellation "Gutschrift" (in German VAT law that means self-billing).
    seller       name, address.street/zip/city/country, vatId, taxNumber, iban, bic, email,
                 phone (may be missing)
    customer     name, address.street/zip/city/country, vatId, email, itemText,
                 fields.<key> (free placeholders from customers.yaml, may be missing)
                 (customer.references are only the configured defaults: use invoice.references)
    attachments  list of attachment labels, e.g. "Tätigkeitsnachweis 10/2026"
    logo         file URI of the logo (missing if no logo is configured)
    format       formatting helpers; the formats come from "displayFormat" in settings.yaml:
                 money(amount)    e.g. "3.562,50 €" (with the currency symbol)
                 hours(hours)     e.g. "37,50"
                 vatRate(rate)    e.g. "19 %" (with the percent sign)
                 date(date)       e.g. "02.11.2026"
                 shortDate(date)  e.g. "02.11.26"
                 month(date)      e.g. "10/2026"
                 iban(iban)       e.g. "DE89 3704 0044 0532 0130 00" (groups of four)
                 Always print amounts, hours and dates with these helpers. A number without a helper
                 (e.g. ${invoice.hours}) is printed as "37.5", whatever the configuration says.

  Fonts: only "Carlito" is available (also under the names "Calibri" and "sans-serif"). Text in any
  other font family is left out of the PDF (the invoice is then rejected as incomplete).
  Logo: PDF (vector) or PNG/JPEG; SVG is not supported.

  Missing optional values: ${x!} prints nothing, <#if x??>...</#if> tests for presence.
  Text is escaped automatically (.ftlh), e.g. "&" becomes "&amp;".
-->
<#assign documentTitle = invoice.cancellation?then("Stornorechnung", "Rechnung")>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" lang="de">
<head>
<meta charset="UTF-8"/>
<title>${documentTitle} Nr. ${invoice.number}</title>
<meta name="author" content="${seller.name}"/>
<meta name="subject" content="${documentTitle} Nr. ${invoice.number}"/>
<style>
  @page {
    size: A4;
    /* Left/right page margins are implemented as body padding: openhtmltopdf clips everything
       outside the page content area, but the letterhead sits in the top margin.
       Margins as in the Word template: left 2.5 cm, right 2 cm. */
    margin: 1cm 0 3.8cm 0;
    @bottom-center { content: element(footer); vertical-align: top; }
  }
  body { font-family: 'Carlito'; font-size: 12pt; line-height: 1.15; margin: 0;
         padding: 0 2cm 0 2.5cm; }
  p { margin: 0 0 10pt 0; }

  /* Letterhead top right: logo + sender */
  .letterhead { position: absolute; top: 0.45cm; right: 2cm; }
  .letterhead td { vertical-align: top; padding: 0; }
  .letterhead .logo { padding-right: 0.25cm; }
  /* Only the height is fixed; the width follows the aspect ratio of the logo */
  .letterhead .logo img { height: 1.9cm; }
  .letterhead .sender { font-size: 10.5pt; line-height: 1.3; }

  /* Address field */
  .address-block { position: absolute; top: 4.3cm; left: 2.5cm; width: 8.5cm; }
  .return-address { font-size: 7pt; text-decoration: underline; margin-bottom: 8pt; }
  .recipient { line-height: 1.4; }
  .recipient .city { margin-top: 6pt; }

  .content { padding-top: 8.9cm; }
  .invoice-details { text-align: right; margin-bottom: 14pt; }
  .title { font-weight: bold; }

  /* Line items table */
  table.items { width: 100%; border-collapse: collapse; margin: 14pt 0 12pt 0; }
  table.items th { font-weight: normal; font-style: italic; text-align: left;
                   border-top: 0.75pt solid #000000; border-bottom: 0.75pt solid #000000;
                   padding: 4pt 0 4pt 0; }
  table.items td { vertical-align: top; padding: 6pt 0 4pt 0; }
  table.items .num { text-align: right; }
  table.items .center { text-align: center; }
  table.items tr.item td { border-bottom: 0.75pt solid #000000; }
  table.items tr.total td { font-weight: bold; }
  table.items tr.total td.amount { border-top: 0.75pt solid #000000; }

  .attachments { margin-top: 1.5cm; }
  .attachments .label { font-weight: bold; }

  /* Footer on every page */
  .footer { position: running(footer); width: 16.5cm; margin-left: 2.5cm; font-size: 10pt; line-height: 1.35;
            border-top: 0.5pt solid #808080; padding-top: 6pt; }
  .footer table { width: 100%; border-collapse: collapse; }
  .footer td { vertical-align: top; padding: 0; }
  .footer .mark { vertical-align: bottom; text-align: right; width: 0.5cm; }
  .footer .mark div { width: 0.33cm; height: 0.33cm; background: #e2231a; margin-left: auto; }
</style>
</head>
<#-- Postal code with the "D-" prefix of the original layout for German addresses -->
<#function cityLine address><#return (address.country == "DE")?then("D-", "") + address.zip + " " + address.city></#function>
<body>

<div class="footer">
  <table>
    <tr>
      <td style="width: 5.2cm">
        ${seller.name}<br/>
        ${seller.address.street}<br/>
        ${cityLine(seller.address)}<br/>
        <#if seller.vatId??>USt-IdNr.: ${seller.vatId}<#else>Steuernummer: ${seller.taxNumber}</#if>
      </td>
      <td style="width: 5.5cm">
        <#if seller.phone??>Tel. ${seller.phone}<br/></#if>
        <#-- display only (not in the XML, which has only one phone number): -->
        Mobil +49 000 1111111<br/>
        ${seller.email}<br/>
        www.example.com
      </td>
      <td>
        Bankverbindung:<br/>
        <#-- display only (not in the XML): -->
        Beispielbank Musterstadt<br/>
        IBAN: ${format.iban(seller.iban)}<br/>
        <#if seller.bic??>BIC: ${seller.bic}</#if>
      </td>
      <td class="mark"><div></div></td>
    </tr>
  </table>
</div>

<table class="letterhead">
  <tr>
    <#if logo??>
    <td class="logo"><img src="${logo}" alt="Logo"/></td>
    </#if>
    <td class="sender">
      ${seller.name}<br/>
      <#-- display only (not in the XML): -->
      Freiberuflicher Beispiel-Berater<br/>
      ${seller.address.street}<br/>
      ${cityLine(seller.address)}
    </td>
  </tr>
</table>

<div class="address-block">
  <div class="return-address">${seller.name}, ${seller.address.street}, ${cityLine(seller.address)}</div>
  <div class="recipient">
    ${customer.name}<br/>
    <#if customer.fields.ansprechpartner??>${customer.fields.ansprechpartner}<br/></#if>
    ${customer.address.street}
    <div class="city">${customer.address.zip} ${customer.address.city}</div>
  </div>
</div>

<div class="content">
  <#assign references = invoice.references>
  <div class="invoice-details">
    <div>Rechnungsdatum: ${format.date(invoice.invoiceDate)}</div>
    <#if references.orderNumber??><div>Ihre Bestellnummer: ${references.orderNumber}</div></#if>
    <#if references.buyerReference??><div>Ihre Referenz: ${references.buyerReference}</div></#if>
    <#if references.supplierNumber??><div>Unsere Lieferantennummer: ${references.supplierNumber}</div></#if>
  </div>

  <p class="title">${documentTitle} Nr. ${invoice.number}</p>

  <p>Sehr geehrte Damen und Herren,</p>

  <#if invoice.cancellation>
  <p>hiermit storniere ich meine Rechnung Nr. ${invoice.precedingInvoice.invoiceNumber} vom ${format.date(invoice.precedingInvoice.invoiceDate)} vollständig.</p>
  <#if invoice.cancellationReason??><p>Grund der Stornierung: ${invoice.cancellationReason}</p></#if>
  <#else>
  <p><#if references.contract??>gemäß unserem ${references.contract} erlaube<#else>hiermit erlaube</#if> ich mir, folgende Leistungen zu berechnen:</p>
  </#if>

  <table class="items">
    <thead>
      <tr>
        <th style="width: 5.0cm">Leistung</th>
        <th style="width: 3.75cm" class="center">Leistungszeitraum</th>
        <th style="width: 1.75cm" class="center">Einheit</th>
        <th style="width: 1.5cm" class="center">Menge</th>
        <th style="width: 2.25cm" class="num">Einzelpreis</th>
        <th style="width: 2.25cm" class="num">Gesamtpreis</th>
      </tr>
    </thead>
    <tbody>
      <tr class="item">
        <td>${customer.itemText}</td>
        <td class="center">${format.shortDate(invoice.period.from)} – ${format.shortDate(invoice.period.to)}</td>
        <td class="center">Stunden</td>
        <td class="center">${format.hours(invoice.hours)}</td>
        <td class="num">${format.money(invoice.hourlyRate)}</td>
        <td class="num">${format.money(invoice.netAmount)}</td>
      </tr>
      <tr>
        <td colspan="5">Summe (netto)</td>
        <td class="num">${format.money(invoice.netAmount)}</td>
      </tr>
      <tr>
        <td colspan="5">Umsatzsteuer ${format.vatRate(invoice.vatRate)}</td>
        <td class="num">${format.money(invoice.vatAmount)}</td>
      </tr>
      <tr class="total">
        <td colspan="5">Rechnungsbetrag</td>
        <td class="num amount">${format.money(invoice.grossAmount)}</td>
      </tr>
    </tbody>
  </table>

  <#if invoice.cancellation>
  <p>${invoice.paymentNote}</p>
  <#else>
  <p>${invoice.paymentNote}<br/>
  Vielen Dank für Ihren Auftrag!</p>
  </#if>

  <p>Mit freundlichen Grüßen</p>

  <#if attachments?has_content>
  <div class="attachments">
    <div class="label">Anlagen</div>
    <#list attachments as attachment>
    <div>${attachment}</div>
    </#list>
  </div>
  </#if>
</div>

</body>
</html>
