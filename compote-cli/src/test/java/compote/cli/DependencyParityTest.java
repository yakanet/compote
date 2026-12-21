package compote.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import compote.core.ModuleConfig;
import compote.core.ModuleInfoReader;
import compote.core.ProjectLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Each Compote module declares its direct dependencies twice: in its pom.xml, for the Maven
 * bootstrap, and with {@code @Dependency} in its module-info.java. Both lists must match, test
 * dependencies and dependencies between Compote's own modules excepted.
 *
 * <p>The pom side is read as written, with {@code ${...}} properties from the module and parent
 * poms. Versions must be declared on the dependency itself: a version that cannot be read this
 * way (managed by a BOM, or an unknown property) fails the test instead of being guessed.
 */
class DependencyParityTest {

    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^}]+)}");

    private final XPath xpath = XPathFactory.newInstance().newXPath();

    @Test
    void pomAndModuleInfoDeclareTheSameDirectDependencies() throws Exception {
        Path root = repositoryRoot();
        Document parent = parse(root.resolve("pom.xml"));
        String projectGroup = xpath.evaluate("/project/groupId", parent);
        List<String> modules = texts(parent, "/project/modules/module");
        assertTrue(modules.size() >= 3, "modules: " + modules);

        for (String module : modules) {
            Path moduleDir = root.resolve(module);
            Document pom = parse(moduleDir.resolve("pom.xml"));
            Map<String, String> properties = properties(parent, pom);
            Set<String> fromPom = new TreeSet<>();
            for (Element dependency : dependencies(parent, pom)) {
                String group = interpolate(child(dependency, "groupId"), properties);
                if (group.equals(projectGroup) || "test".equals(child(dependency, "scope"))) {
                    continue;
                }
                String artifact = interpolate(child(dependency, "artifactId"), properties);
                String version = interpolate(child(dependency, "version"), properties);
                assertFalse(version.isEmpty() || version.contains("${"),
                        module + ": declare a literal version or a known property for " + group + ":" + artifact);
                fromPom.add(group + ":" + artifact + ":" + version);
            }
            ModuleConfig config = new ModuleInfoReader().read(new ProjectLayout(moduleDir).moduleInfo());
            Set<String> fromModuleInfo = config.dependencies().stream()
                    .map(declaration -> declaration.coordinates().toString())
                    .collect(Collectors.toCollection(TreeSet::new));

            assertEquals(fromPom, fromModuleInfo, module + ": pom.xml and module-info.java disagree");
        }
    }

    /** Maven runs the tests of a module from the module's directory. */
    private static Path repositoryRoot() {
        Path root = Path.of("").toAbsolutePath().getParent();
        assertTrue(Files.isRegularFile(root.resolve("pom.xml")), "not a repository root: " + root);
        return root;
    }

    private List<Element> dependencies(Document parent, Document pom) throws XPathExpressionException {
        List<Element> dependencies = new ArrayList<>();
        for (Document document : List.of(parent, pom)) {
            dependencies.addAll(elements(document, "/project/dependencies/dependency"));
        }
        return dependencies;
    }

    private Map<String, String> properties(Document parent, Document pom) throws XPathExpressionException {
        Map<String, String> properties = new HashMap<>();
        properties.put("project.version", xpath.evaluate("/project/version", parent));
        for (Document document : List.of(parent, pom)) {
            for (Element property : elements(document, "/project/properties/*")) {
                properties.put(property.getTagName(), property.getTextContent().strip());
            }
        }
        return properties;
    }

    private String child(Element element, String name) throws XPathExpressionException {
        return xpath.evaluate(name, element).strip();
    }

    private static String interpolate(String value, Map<String, String> properties) {
        Matcher matcher = PROPERTY.matcher(value);
        return matcher.replaceAll(match -> Matcher.quoteReplacement(
                properties.getOrDefault(match.group(1), match.group())));
    }

    private List<String> texts(Document document, String expression) throws XPathExpressionException {
        return elements(document, expression).stream().map(Node::getTextContent).map(String::strip).toList();
    }

    private List<Element> elements(Document document, String expression) throws XPathExpressionException {
        NodeList nodes = (NodeList) xpath.evaluate(expression, document, XPathConstants.NODESET);
        assertNotNull(nodes);
        List<Element> elements = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            elements.add((Element) nodes.item(i));
        }
        return elements;
    }

    private static Document parse(Path file) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file.toFile());
    }
}
