package compote.core.pom;

import compote.core.SourceLocation;
import compote.core.repository.ResolutionException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.Locator;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Reads an XML file into {@link XmlElement}s that remember their line.
 *
 * <p>The files come from remote repositories: document types and external entities are refused.
 */
final class XmlReader {

    private XmlReader() {
    }

    static XmlElement read(Path file) {
        var builder = new Builder();
        try {
            var factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.newSAXParser().parse(file.toFile(), builder);
        } catch (SAXParseException e) {
            throw new ResolutionException("invalid XML: " + e.getMessage(),
                    new SourceLocation(file, Math.max(e.getLineNumber(), 0), Math.max(e.getColumnNumber(), 0)), e);
        } catch (SAXException | ParserConfigurationException e) {
            throw new ResolutionException("invalid XML: " + e.getMessage(), SourceLocation.ofFile(file), e);
        } catch (IOException e) {
            throw new ResolutionException("cannot read " + file + ": " + e.getMessage(), SourceLocation.ofFile(file), e);
        }
        return builder.root;
    }

    /** Collects elements while SAX walks the document. */
    private static final class Builder extends DefaultHandler {

        private final Deque<Node> open = new ArrayDeque<>();
        private Locator locator;
        private XmlElement root;

        @Override
        public void setDocumentLocator(Locator documentLocator) {
            this.locator = documentLocator;
        }

        @Override
        public void startElement(String uri, String localName, String qualifiedName, Attributes attributes) {
            var name = localName;
            if (name.isEmpty()) {
                name = qualifiedName;
            }
            open.push(new Node(name, locator.getLineNumber()));
        }

        @Override
        public void characters(char[] characters, int start, int length) {
            open.peek().text.append(characters, start, length);
        }

        @Override
        public void endElement(String uri, String localName, String qualifiedName) {
            var node = open.pop();
            var element = new XmlElement(node.name, node.text.toString().strip(), node.line, node.children);
            if (open.isEmpty()) {
                root = element;
            } else {
                open.peek().children.add(element);
            }
        }
    }

    private static final class Node {

        final String name;
        final int line;
        final StringBuilder text = new StringBuilder();
        final List<XmlElement> children = new ArrayList<>();

        Node(String name, int line) {
            this.name = name;
            this.line = line;
        }
    }
}
