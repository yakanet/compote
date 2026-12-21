package compote.core.resolve;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Reads a POM file into a {@link Pom}, keeping values as written. */
final class PomParser {

    private PomParser() {
    }

    static Pom parse(Path file) {
        XmlElement project = XmlReader.read(file);
        XmlElement parent = project.child("parent");
        Pom.Parent parentRef = null;
        if (parent != null) {
            parentRef = new Pom.Parent(
                    parent.childText("groupId"), parent.childText("artifactId"), parent.childText("version"), parent.line());
        }
        String relocation = null;
        XmlElement distribution = project.child("distributionManagement");
        if (distribution != null && distribution.child("relocation") != null) {
            XmlElement moved = distribution.child("relocation");
            relocation = String.join(":",
                    Objects.requireNonNullElse(moved.childText("groupId"), "(same group)"),
                    Objects.requireNonNullElse(moved.childText("artifactId"), "(same artifact)"),
                    Objects.requireNonNullElse(moved.childText("version"), "(same version)"));
        }
        List<Pom.Profile> profiles = new ArrayList<>();
        for (XmlElement profile : project.grandChildren("profiles", "profile")) {
            profiles.add(new Pom.Profile(
                    activation(profile.child("activation")),
                    properties(profile),
                    dependencies(profile),
                    managedDependencies(profile)));
        }
        return new Pom(
                file,
                project.childText("groupId"),
                project.childText("artifactId"),
                project.childText("version"),
                parentRef,
                project.childText("packaging"),
                properties(project),
                dependencies(project),
                managedDependencies(project),
                profiles,
                relocation);
    }

    private static Pom.Activation activation(XmlElement activation) {
        if (activation == null) {
            return null;
        }
        XmlElement property = activation.child("property");
        String propertyName = null;
        String propertyValue = null;
        if (property != null) {
            propertyName = property.childText("name");
            propertyValue = property.childText("value");
        }
        return new Pom.Activation(
                "true".equals(activation.childText("activeByDefault")),
                activation.childText("jdk"),
                propertyName,
                propertyValue,
                activation.child("os") != null || activation.child("file") != null);
    }

    private static Map<String, String> properties(XmlElement owner) {
        Map<String, String> properties = new LinkedHashMap<>();
        XmlElement section = owner.child("properties");
        if (section != null) {
            for (XmlElement property : section.children()) {
                properties.put(property.name(), property.text());
            }
        }
        return properties;
    }

    private static List<Pom.Dependency> dependencies(XmlElement owner) {
        return owner.grandChildren("dependencies", "dependency").stream().map(PomParser::dependency).toList();
    }

    private static List<Pom.Dependency> managedDependencies(XmlElement owner) {
        XmlElement management = owner.child("dependencyManagement");
        if (management == null) {
            return List.of();
        }
        return dependencies(management);
    }

    private static Pom.Dependency dependency(XmlElement dependency) {
        List<String> exclusions = new ArrayList<>();
        for (XmlElement exclusion : dependency.grandChildren("exclusions", "exclusion")) {
            exclusions.add(Objects.requireNonNullElse(exclusion.childText("groupId"), "*") + ":"
                    + Objects.requireNonNullElse(exclusion.childText("artifactId"), "*"));
        }
        return new Pom.Dependency(
                dependency.childText("groupId"),
                dependency.childText("artifactId"),
                dependency.childText("version"),
                dependency.childText("type"),
                dependency.childText("classifier"),
                dependency.childText("scope"),
                dependency.childText("optional"),
                exclusions,
                dependency.line());
    }
}
