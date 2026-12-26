package site.kdash.reader;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/** Small helpers over the built-in DOM parser. Never loads external DTDs or entities. */
final class Xml {
    private Xml() {}

    static Document parse(byte[] data) throws IOException {
        return parse(new InputSource(new ByteArrayInputStream(data)));
    }

    static Document parse(InputSource in) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setEntityResolver((pub, sys) -> new InputSource(new StringReader("")));
            b.setErrorHandler(null);
            return b.parse(in);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Could not read XML: " + e.getMessage(), e);
        }
    }

    static String name(Node n) {
        String l = n.getLocalName();
        return l != null ? l : n.getNodeName();
    }

    static List<Element> children(Node parent, String name) {
        List<Element> out = new ArrayList<>();
        if (parent == null) return out;
        for (Node c = parent.getFirstChild(); c != null; c = c.getNextSibling())
            if (c instanceof Element && (name == null || name.equals(name(c)))) out.add((Element) c);
        return out;
    }

    static Element child(Node parent, String name) {
        List<Element> l = children(parent, name);
        return l.isEmpty() ? null : l.get(0);
    }

    /** First descendant with this local name, in document order. */
    static Element find(Node parent, String name) {
        for (Element e : children(parent, null)) {
            if (name.equals(name(e))) return e;
            Element d = find(e, name);
            if (d != null) return d;
        }
        return null;
    }

    static String text(Node n) {
        return n == null ? "" : n.getTextContent().replaceAll("\\s+", " ").trim();
    }

    static byte[] readAll(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = i.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
