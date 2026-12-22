package compote.intellij;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ProblemFilterTest {

    @Test
    void findsTheFileAndLineOfAProblem() {
        var line = "src/main/java/demo/App.java:12: error: cannot find symbol";

        var link = ProblemFilter.link(line).orElseThrow();

        assertEquals(new ProblemFilter.Link("src/main/java/demo/App.java", 12, 30), link);
        assertEquals("src/main/java/demo/App.java:12", line.substring(0, link.end()));
    }

    @Test
    void findsAnAbsolutePath() {
        var link = ProblemFilter.link("/work/app/module-info.java:3: warning: unused").orElseThrow();

        assertEquals("/work/app/module-info.java", link.file());
        assertEquals(3, link.line());
    }

    @Test
    void ignoresOtherLines() {
        assertTrue(ProblemFilter.link("compiled demo.app: 3 source files -> build/classes").isEmpty());
        assertTrue(ProblemFilter.link("error: no main class in demo.app").isEmpty());
        assertTrue(ProblemFilter.link("    at demo.App.main(App.java:5)").isEmpty());
    }
}
