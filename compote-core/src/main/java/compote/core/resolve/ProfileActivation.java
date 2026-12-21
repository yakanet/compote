package compote.core.resolve;

import compote.core.Compote;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides which profiles of a dependency's POM are active.
 *
 * <p>The answer must not depend on the machine running the build, so that every build resolves
 * the same graph:
 * <ul>
 *   <li>{@code <jdk>} is matched against {@link Compote#JAVA_RELEASE}, the release projects are
 *       compiled for, not against the running JVM;</li>
 *   <li>no property is defined, so {@code <property><name>!x</name>} holds and {@code x} does not;</li>
 *   <li>{@code <os>} and {@code <file>} conditions never hold;</li>
 *   <li>as in Maven, {@code activeByDefault} profiles apply only when no other profile of the same
 *       POM is active.</li>
 * </ul>
 */
final class ProfileActivation {

    private static final Pattern RANGE = Pattern.compile("([\\[(])([^,\\])]*),?([^\\])]*)([\\])])");
    private static final String JDK = String.valueOf(Compote.JAVA_RELEASE);
    private static final MavenVersion JDK_VERSION = MavenVersion.of(JDK);

    private ProfileActivation() {
    }

    static List<Pom.Profile> activeProfiles(Pom pom) {
        List<Pom.Profile> active = pom.profiles().stream()
                .filter(profile -> profile.activation() != null && holds(profile.activation()))
                .toList();
        if (!active.isEmpty()) {
            return active;
        }
        return pom.profiles().stream()
                .filter(profile -> profile.activation() != null && profile.activation().activeByDefault())
                .toList();
    }

    private static boolean holds(Pom.Activation activation) {
        if (activation.osOrFile()) {
            return false;
        }
        boolean hasCondition = false;
        if (activation.jdk() != null) {
            hasCondition = true;
            if (!jdkMatches(activation.jdk())) {
                return false;
            }
        }
        if (activation.property() != null) {
            hasCondition = true;
            if (!propertyMatches(activation.property(), activation.propertyValue())) {
                return false;
            }
        }
        return hasCondition;
    }

    /** {@code 25}, {@code !1.8}, or ranges such as {@code [11,)} or {@code [1.8,11),[17,)}. */
    static boolean jdkMatches(String condition) {
        String spec = condition.strip();
        if (spec.startsWith("!")) {
            return !jdkMatches(spec.substring(1));
        }
        if (!spec.startsWith("[") && !spec.startsWith("(")) {
            return JDK.startsWith(spec);
        }
        Matcher range = RANGE.matcher(spec);
        while (range.find()) {
            if (inRange(range)) {
                return true;
            }
        }
        return false;
    }

    private static boolean inRange(Matcher range) {
        String lower = range.group(2).strip();
        String upper = range.group(3).strip();
        boolean singleVersion = !range.group(0).contains(",");
        if (singleVersion) {
            return JDK_VERSION.equals(MavenVersion.of(lower));
        }
        if (!lower.isEmpty()) {
            int compared = JDK_VERSION.compareTo(MavenVersion.of(lower));
            if (compared < 0 || (compared == 0 && range.group(1).equals("("))) {
                return false;
            }
        }
        if (!upper.isEmpty()) {
            int compared = JDK_VERSION.compareTo(MavenVersion.of(upper));
            if (compared > 0 || (compared == 0 && range.group(4).equals(")"))) {
                return false;
            }
        }
        return true;
    }

    /** No property is defined during resolution. */
    private static boolean propertyMatches(String name, String value) {
        if (name.startsWith("!")) {
            return true;
        }
        return value != null && value.startsWith("!");
    }
}
