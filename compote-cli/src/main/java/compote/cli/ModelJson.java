package compote.cli;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import compote.core.Problem;
import compote.core.ProjectModel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes a {@link ProjectModel} as JSON, for IDEs: absolute paths, and a {@code version} that
 * changes when a field changes meaning or goes away. The model is mapped to maps, lists, strings
 * and numbers, which Gson writes without reflecting on Compote's types.
 */
final class ModelJson {

    /** The version of the format. */
    static final int VERSION = 1;

    private ModelJson() {
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    static String write(ProjectModel model) {
        return GSON.toJson(project(model)) + "\n";
    }

    private static Map<String, Object> project(ProjectModel model) {
        var project = new LinkedHashMap<String, Object>();
        project.put("version", VERSION);
        project.put("root", model.root().toString());
        project.put("modules", model.modules().stream().map(ModelJson::module).toList());
        project.put("problems", model.problems().stream().map(problem -> problem(problem, model.root())).toList());
        return project;
    }

    private static Map<String, Object> module(ProjectModel.Module module) {
        var json = new LinkedHashMap<String, Object>();
        json.put("name", module.name());
        json.put("root", module.root().toString());
        json.put("mainJava", module.mainJava().toString());
        json.put("mainResources", module.mainResources().toString());
        json.put("testJava", module.testJava().toString());
        json.put("testResources", module.testResources().toString());
        json.put("buildDir", module.buildDir().toString());
        json.put("classes", module.classes().toString());
        json.put("testClasses", module.testClasses().toString());
        json.put("generatedClasses", module.generatedClasses().toString());
        json.put("projectModules", module.projectModules());
        json.put("testProjectModules", module.testProjectModules());
        json.put("libraries", module.libraries().stream().map(ModelJson::library).toList());
        return json;
    }

    private static Map<String, Object> library(ProjectModel.Library library) {
        var json = new LinkedHashMap<String, Object>();
        json.put("module", library.moduleName());
        json.put("path", library.path().toString());
        json.put("origin", library.origin());
        json.put("main", uses(library.main()));
        json.put("test", uses(library.test()));
        return json;
    }

    /** {@code use} as the list of what the library is on the path for: {@code compile}, {@code runtime}. */
    private static List<String> uses(ProjectModel.Use use) {
        var uses = new ArrayList<String>();
        if (use.compile()) {
            uses.add("compile");
        }
        if (use.runtime()) {
            uses.add("runtime");
        }
        return uses;
    }

    /** A problem, with {@code text} as Compote prints it, paths relative to {@code root}. */
    private static Map<String, Object> problem(Problem problem, Path root) {
        var json = new LinkedHashMap<String, Object>();
        json.put("severity", problem.severity().name().toLowerCase(Locale.ROOT));
        if (problem.location() != null) {
            json.put("file", problem.location().file().toString());
            if (problem.location().hasLine()) {
                json.put("line", problem.location().line());
            }
        }
        json.put("message", problem.message());
        json.put("text", problem.format(root));
        return json;
    }
}
