package compote.intellij.sync;

import com.intellij.openapi.roots.DependencyScope;

/**
 * Maps what Compote says a library is for to the closest IntelliJ scope. IntelliJ cannot say
 * "compiled against by the tests, run with by the module": such a library gets COMPILE, the
 * module's {@code module-info.java} still deciding what its code may read.
 */
final class Scopes {

    private Scopes() {
    }

    static DependencyScope of(CompoteModel.Library library) {
        var mainCompile = library.main().contains("compile");
        var mainRuntime = library.main().contains("runtime");
        if (mainCompile && mainRuntime) {
            return DependencyScope.COMPILE;
        }
        if (mainCompile) {
            return DependencyScope.PROVIDED;
        }
        if (mainRuntime) {
            return runtimeOnly(library);
        }
        return DependencyScope.TEST;
    }

    private static DependencyScope runtimeOnly(CompoteModel.Library library) {
        if (library.test().contains("compile")) {
            return DependencyScope.COMPILE;
        }
        return DependencyScope.RUNTIME;
    }
}
