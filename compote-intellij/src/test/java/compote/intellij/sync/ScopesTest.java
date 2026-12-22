package compote.intellij.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.intellij.openapi.roots.DependencyScope;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScopesTest {

    private static DependencyScope scope(List<String> main, List<String> test) {
        return Scopes.of(new CompoteModel.Library("demo.lib", "/lib.jar", "org.example:lib:1", main, test));
    }

    @Test
    void mapsWhatTheModuleUsesALibraryFor() {
        assertEquals(DependencyScope.COMPILE, scope(List.of("compile", "runtime"), List.of("compile", "runtime")));
        assertEquals(DependencyScope.PROVIDED, scope(List.of("compile"), List.of("compile")));
        assertEquals(DependencyScope.RUNTIME, scope(List.of("runtime"), List.of("runtime")));
        assertEquals(DependencyScope.TEST, scope(List.of(), List.of("compile", "runtime")));
    }

    @Test
    void compilesTestsAgainstWhatTheModuleOnlyRunsWith() {
        assertEquals(DependencyScope.COMPILE, scope(List.of("runtime"), List.of("compile", "runtime")));
    }
}
