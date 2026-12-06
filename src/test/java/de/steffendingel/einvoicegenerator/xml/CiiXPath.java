package de.steffendingel.einvoicegenerator.xml;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;

import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

/**
 * XPath on CII XML for tests, with complete paths and the prefixes of the CII syntax binding of EN 16931 (rsm, ram,
 * udt, qdt), so that a test names the exact place of a business term. Independent of the reader's own code, so
 * that a mistake there does not hide the same mistake here.
 */
final class CiiXPath {

    static final String ROOT = "/rsm:CrossIndustryInvoice";
    static final String DOCUMENT = ROOT + "/rsm:ExchangedDocument";
    static final String TRANSACTION = ROOT + "/rsm:SupplyChainTradeTransaction";
    static final String LINE = TRANSACTION + "/ram:IncludedSupplyChainTradeLineItem";
    static final String AGREEMENT = TRANSACTION + "/ram:ApplicableHeaderTradeAgreement";
    static final String SELLER = AGREEMENT + "/ram:SellerTradeParty";
    static final String BUYER = AGREEMENT + "/ram:BuyerTradeParty";
    static final String DELIVERY = TRANSACTION + "/ram:ApplicableHeaderTradeDelivery";
    static final String SETTLEMENT = TRANSACTION + "/ram:ApplicableHeaderTradeSettlement";
    static final String SUMMATION = SETTLEMENT + "/ram:SpecifiedTradeSettlementHeaderMonetarySummation";

    private static final Map<String, String> NAMESPACES = Map.of(
            "rsm", "urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100",
            "ram", "urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100",
            "udt", "urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100",
            "qdt", "urn:un:unece:uncefact:data:standard:QualifiedDataType:100");

    private final Document document;
    private final XPath xpath;

    CiiXPath(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
        xpath = XPathFactory.newInstance().newXPath();
        xpath.setNamespaceContext(new NamespaceContext() {
            @Override
            public String getNamespaceURI(String prefix) {
                return NAMESPACES.getOrDefault(prefix, XMLConstants.NULL_NS_URI);
            }

            @Override
            public String getPrefix(String namespaceURI) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Iterator<String> getPrefixes(String namespaceURI) {
                throw new UnsupportedOperationException();
            }
        });
    }

    /** The texts of all elements or attributes at the path. */
    List<String> values(String path) throws Exception {
        NodeList nodes = (NodeList) xpath.evaluate(path, document, XPathConstants.NODESET);
        List<String> values = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            values.add(nodes.item(i).getTextContent());
        }
        return values;
    }

    /** The text of the element or attribute at the path, which must occur exactly once. */
    String value(String path) throws Exception {
        List<String> values = values(path);
        assertThat(values).as(path).hasSize(1);
        return values.get(0);
    }

    int count(String path) throws Exception {
        return values(path).size();
    }
}
