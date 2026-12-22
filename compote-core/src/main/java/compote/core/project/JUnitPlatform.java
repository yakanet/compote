package compote.core.project;

import compote.core.BuildException;
import compote.core.Problem;
import compote.core.SourceLocation;
import compote.core.config.Coordinates;
import compote.core.resolve.DependencyResolver.Resolution;
import compote.core.resolve.DependencyResolver.ResolvedArtifact;
import compote.core.resolve.DependencyResolver.Root;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * What {@code compote test} knows of JUnit: a test engine runs on the JUnit Platform, and the
 * platform's console launcher runs the tests of a module in a JVM of its own.
 */
final class JUnitPlatform {

    private static final String GROUP = "org.junit.platform";
    private static final String ENGINE_ARTIFACT = "junit-platform-engine";
    private static final String CONSOLE_ARTIFACT = "junit-platform-console";
    private static final String CONSOLE_MODULE = "org.junit.platform.console";
    /** The module that creates test classes and calls their methods by reflection. */
    private static final String REFLECTING_MODULE = "org.junit.platform.commons";

    private JUnitPlatform() {
    }

    /**
     * The console launcher to add to the test libraries, at the version of the platform their
     * engine runs on, unless they hold it already.
     *
     * @throws BuildException at {@code location} when no test engine was resolved
     */
    static Optional<Root> missingLauncher(Resolution resolution, String moduleName, SourceLocation location) {
        var engine = find(resolution, ENGINE_ARTIFACT).orElseThrow(() -> new BuildException(Problem.error(location,
                "no JUnit test engine among the test dependencies of " + moduleName
                        + ": declare one, such as @TestDependency(\"org.junit.jupiter:junit-jupiter:6.1.3\")")));
        if (find(resolution, CONSOLE_ARTIFACT).isPresent()) {
            return Optional.empty();
        }
        var version = engine.coordinates().version();
        return Optional.of(new Root(new Coordinates(GROUP, CONSOLE_ARTIFACT, version), location, false));
    }

    /**
     * The JVM arguments, after the module path and the patch, that run every test of
     * {@code moduleName}; each package of {@code testPackages} is opened to JUnit, since test
     * classes and methods may be package-private.
     */
    static List<String> launcherArguments(String moduleName, Collection<String> testPackages) {
        var arguments = new ArrayList<String>();
        for (var testPackage : testPackages) {
            arguments.addAll(List.of("--add-opens", moduleName + "/" + testPackage + "=" + REFLECTING_MODULE));
        }
        arguments.addAll(List.of("-m", CONSOLE_MODULE, "execute", "--select-module", moduleName, "--disable-banner",
                "--details=tree"));
        return arguments;
    }

    private static Optional<ResolvedArtifact> find(Resolution resolution, String artifactId) {
        return resolution.artifacts().stream()
                .filter(artifact -> artifact.coordinates().groupId().equals(GROUP)
                        && artifact.coordinates().artifactId().equals(artifactId))
                .findFirst();
    }
}
