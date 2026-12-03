package github.anandb.netbeans.support;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

/**
 * Reads the JUnit XML that PHPUnit writes with {@code --log-junit} into a compact summary.
 *
 * <p>Counts are taken from the {@code <testcase>} elements rather than the aggregate attributes,
 * which are unreliable when suites are nested or the run was interrupted. Only one root shape is
 * accepted ({@code <testsuites>} or a bare {@code <testsuite>}); a project file is untrusted input,
 * so DOCTYPE declarations and external entities are refused.</p>
 */
public final class JUnitXmlReport {

    /** One failing or erroring test, with as much location detail as the report carries. */
    public record Failure(String kind, String test, String type, String message, String file,
            Integer line, String trace) {
    }

    /** What the report says: counts plus the failures, in document order. */
    public record Summary(int tests, int failures, int errors, int skipped, double timeSeconds,
            List<Failure> failing) {
    }

    /** Per-failure trace cap; a single stack trace must not flood a tool result. */
    static final int MAX_TRACE_CHARS = 1200;

    private static final Logger LOG = Logger.from(JUnitXmlReport.class);

    private JUnitXmlReport() {
    }

    /** Parses {@code file}, or empty when it is not a readable JUnit XML report. */
    public static Optional<Summary> parse(File file) {
        Document document;
        try {
            document = newBuilder().parse(file);
        } catch (IOException | SAXException | ParserConfigurationException e) {
            LOG.log(Level.FINE, "Not a JUnit XML report: {0}", file);
            return Optional.empty();
        }
        Element root = document.getDocumentElement();
        if (root == null || !isSuiteElement(root.getTagName())) {
            LOG.log(Level.FINE, "Unexpected JUnit XML root {0} in {1}", root == null ? "" : root.getTagName(), file);
            return Optional.empty();
        }
        return Optional.of(summarize(document));
    }

    private static Summary summarize(Document document) {
        NodeList testcases = document.getElementsByTagName("testcase");
        List<Failure> failing = new ArrayList<>();
        double time = 0.0;
        int failures = 0;
        int errors = 0;
        int skipped = 0;
        for (int i = 0; i < testcases.getLength(); i++) {
            Element testcase = (Element) testcases.item(i);
            time += number(testcase.getAttribute("time"));
            Element problem = child(testcase, "failure");
            String kind = "failure";
            if (problem == null) {
                problem = child(testcase, "error");
                kind = "error";
            }
            if (problem != null) {
                if ("failure".equals(kind)) {
                    failures++;
                } else {
                    errors++;
                }
                failing.add(failure(kind, testcase, problem));
            } else if (child(testcase, "skipped") != null) {
                skipped++;
            }
        }
        return new Summary(testcases.getLength(), failures, errors, skipped, round(time), List.copyOf(failing));
    }

    private static Failure failure(String kind, Element testcase, Element problem) {
        return new Failure(
                kind,
                testName(testcase),
                attribute(problem, "type"),
                attribute(problem, "message"),
                attribute(testcase, "file"),
                integerAttribute(testcase, "line"),
                trace(problem.getTextContent()));
    }

    private static String testName(Element testcase) {
        String name = attribute(testcase, "name");
        String owner = attribute(testcase, "class");
        if (owner.isEmpty()) {
            owner = attribute(testcase, "classname");
        }
        if (name.isEmpty()) {
            return owner.isEmpty() ? "(unnamed)" : owner;
        }
        return owner.isEmpty() ? name : owner + "::" + name;
    }

    private static String trace(String text) {
        String trimmed = text == null ? "" : text.strip();
        if (trimmed.length() <= MAX_TRACE_CHARS) {
            return trimmed;
        }
        return trimmed.substring(0, MAX_TRACE_CHARS) + "\n… (truncated)";
    }

    private static Element child(Element parent, String name) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node instanceof Element element && name.equals(element.getTagName())) {
                return element;
            }
        }
        return null;
    }

    private static boolean isSuiteElement(String tag) {
        return "testsuites".equals(tag) || "testsuite".equals(tag);
    }

    private static String attribute(Element element, String name) {
        String value = element.getAttribute(name);
        return value == null ? "" : value.strip();
    }

    private static Integer integerAttribute(Element element, String name) {
        try {
            return Integer.valueOf(attribute(element, name));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static double number(String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    /** A parser with entity expansion and external access disabled. */
    private static DocumentBuilder newBuilder() throws ParserConfigurationException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        DocumentBuilder builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new ErrorHandler() {
            @Override
            public void warning(SAXParseException exception) {
                // Parsing either succeeds or is reported as "not a JUnit XML report".
            }

            @Override
            public void error(SAXParseException exception) throws SAXException {
                throw exception;
            }

            @Override
            public void fatalError(SAXParseException exception) throws SAXException {
                throw exception;
            }
        });
        return builder;
    }
}
