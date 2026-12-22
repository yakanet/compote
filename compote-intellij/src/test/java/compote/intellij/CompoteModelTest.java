package compote.intellij;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CompoteModelTest {

    /** What compote model prints for a module with one library and one problem, shortened. */
    private static final String JSON = """
            {
              "version": 1,
              "root": "/work/app",
              "modules": [
                {
                  "name": "demo.app",
                  "root": "/work/app",
                  "mainJava": "/work/app/src/main/java",
                  "mainResources": "/work/app/src/main/resources",
                  "testJava": "/work/app/src/test/java",
                  "testResources": "/work/app/src/test/resources",
                  "buildDir": "/work/app/build",
                  "classes": "/work/app/build/classes",
                  "testClasses": "/work/app/build/test-classes",
                  "generatedClasses": "/work/app/build/generated-classes",
                  "projectModules": [],
                  "testProjectModules": [],
                  "libraries": [
                    {
                      "module": "compote.api",
                      "path": "/compote/lib/compote.api.jar",
                      "origin": "compote",
                      "main": ["compile"],
                      "test": []
                    }
                  ]
                }
              ],
              "problems": [
                {"severity": "error", "file": "/work/app/src/main/java/module-info.java", "line": 2,
                 "message": "cannot resolve org.example:nope:1.0",
                 "text": "src/main/java/module-info.java:2: error: cannot resolve org.example:nope:1.0"}
              ]
            }
            """;

    @Test
    void readsWhatCompoteModelPrints() {
        var model = CompoteModel.parse(JSON);

        var module = model.modules().getFirst();
        assertEquals("demo.app", module.name());
        assertEquals("/work/app/build/generated-classes", module.generatedClasses());
        assertEquals(new CompoteModel.Library("compote.api", "/compote/lib/compote.api.jar", "compote",
                List.of("compile"), List.of()), module.libraries().getFirst());
        var problem = model.problems().getFirst();
        assertTrue(problem.isError());
        assertEquals("src/main/java/module-info.java:2: error: cannot resolve org.example:nope:1.0", problem.text());
    }

    @Test
    void refusesAnotherVersionOfTheFormat() {
        var error = assertThrows(CompoteException.class,
                () -> CompoteModel.parse(JSON.replace("\"version\": 1", "\"version\": 2")));

        assertTrue(error.getMessage().contains("printed version 2 of its format, this plugin reads version 1"),
                error.getMessage());
    }

    @Test
    void refusesWhatIsNotJson() {
        assertThrows(CompoteException.class, () -> CompoteModel.parse("build failed: 1 error(s)"));
        assertThrows(CompoteException.class, () -> CompoteModel.parse(""));
    }
}
