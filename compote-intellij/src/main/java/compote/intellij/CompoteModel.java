package compote.intellij;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.util.List;

/**
 * The project as {@code compote model} prints it, in the version of the format this plugin reads.
 * Paths are absolute; a library's uses list what it is on the module path for, {@code compile}
 * and {@code runtime}, for the module's own code and for its tests.
 */
record CompoteModel(int version, String root, List<Module> modules, List<Problem> problems) {

    /** The version of the format this plugin reads. */
    static final int VERSION = 2;

    record Module(String name, String root, String mainJava, String mainResources, String testJava,
                  String testResources, String buildDir, String classes, String testClasses, String generatedSources,
                  List<String> projectModules, List<String> testProjectModules, List<Library> libraries) {
    }

    record Library(String module, String path, String origin, List<String> main, List<String> test) {
    }

    /** A problem Compote found while resolving; {@code text} is how Compote prints it. */
    record Problem(String severity, String file, Long line, String message, String text) {

        boolean isError() {
            return "error".equals(severity);
        }
    }

    /**
     * Reads the output of {@code compote model}.
     *
     * @throws CompoteException when it is not JSON, or another version of the format
     */
    static CompoteModel parse(String json) {
        CompoteModel model;
        try {
            model = new Gson().fromJson(json, CompoteModel.class);
        } catch (JsonParseException e) {
            throw new CompoteException("compote model did not print JSON: " + e.getMessage());
        }
        if (model == null) {
            throw new CompoteException("compote model printed nothing");
        }
        if (model.version() != VERSION) {
            throw new CompoteException("compote model printed version " + model.version() + " of its format, this plugin"
                    + " reads version " + VERSION + ": update the plugin or Compote");
        }
        return model;
    }
}
