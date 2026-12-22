# Compote

A Java build tool whose configuration is `module-info.java` (annotations, parsed, never executed) and whose extensions run inside javac: compile-time code generation and validation, computed values embedded at build time (comptime), compile-time dependency injection. "Compote" is a code name: the tool name lives in `Compote.NAME` and the `compote` package prefix.

Plan, decisions and their rationale: `.claude/plans/2026-12-21-compote-plan.md` (read it before changing architecture; decisions are numbered D1 to D15).

## Commands

`JAVA_HOME` in the user's shell points to a missing JDK; prefix Maven with a JDK 25:

```sh
export JAVA_HOME=/Library/Java/JavaVirtualMachines/graalvm-25.jdk/Contents/Home
mvn -B verify                     # build and run every test
mvn -B -q compile && bin/compote compile -C <project-dir>   # dev launcher, runs from target/classes
bin/compote run -C <project-dir> -- <program arguments>     # also: package (build/<module>.jar), dist (build/dist)
./bootstrap.sh                    # Compote builds itself twice; stage 2 and 3 jars must be identical
```

Running one module's tests with `-pl` needs the other modules installed in `~/.m2`; prefer a full `mvn verify`.
`GuavaFromMavenCentralTest` (tag `network`) downloads from Maven Central into `~/.m2`; skip it offline with `-DexcludedGroups=network`. Every other resolution test uses a repository on disk (`TestRepository`, `file:` URI).

## Layout

- `compote-api`: annotations for users (`@Dependency`, `@Extension`) and the extension SPI (`compote.api.spi`: `CompoteExtension`, `Compilation`), JDK modules only. Users write `requires static compote.api`.
- `compote-core`, JDK dependencies only, one package per concern. Only `compote.core` is exported to everyone; a non-exported package stays internal however public its classes are, so cross-package access just needs `public`. Internal packages form an acyclic graph (`project` -> `compile`, `resolve`; `resolve` -> `pom` -> `repository` -> `config` -> `internal`, `compile` -> `resolve`, `config`; `archive` -> `internal`); all of them use the facade's shared types (`Problem`, `SourceLocation`, `BuildException`, `ResolverSettings`). Keep it acyclic when adding a type.
  - `compote.core`: the facade. `ProjectBuild` (`compileAll`, or `compile` for a directory holding one module, then `packageModule`, `runCommand` or `distribute` on a result; `distribute` writes `build/dist/{lib,bin}` with every module as is, nothing merged), `CompileResult`, `PackageResult`, `RunCommand` (a JVM of its own, on Compote's standard streams), `Problem`, `BuildException`, `ResolverSettings`. The main class is `@MainClass` when declared (checked to have a main method), otherwise the only class with a static main method, as JDK 25's launcher accepts (`static void main(String[])` or `static void main()`, not private; instance mains are ignored).
  - `compote.core.project`: `ModuleGraph` (modules of a project, build order from their `requires` and project `@Extension`s, cycles reported at every edge), `ModuleBuilder` (one module: resolution, extensions, module path, compilation; one `DependencyResolver` for the whole build). A module is compiled and run against the project modules it requires, directly or not; their `@Dependency` are resolved with its own in one graph, as indirect roots (its own declarations keep their version, otherwise the highest wins, as D8 says). A project module replaces the module of the same name shipped with Compote, which is how Compote builds itself.
  - `compote.core.config` (exported to compote.cli): `ModuleInfoReader` (parse only; annotation-to-role table, checks coordinates once for every role; `@MainClass`), `ModuleConfig`, `ProjectLayout`, `Coordinates`, `LibraryId`.
  - `compote.core.compile`: `ModuleCompiler` (fresh in-process `JavacTask` from a `CompileSpec`; copies `src/main/resources` first, so that processors and comptime see them), `MainMethods` (a `TaskListener` collecting the classes with a main method), `ModulePath` (a module provided twice is an error) and `ModulePathCheck` (`requires` against resolved modules), `Extensions`, `ShippedModule`.
  - `compote.core.resolve`: `DependencyResolver` (graph, highest version wins).
  - `compote.core.pom`: `PomResolver` (effective POMs), `PomParser`, `ProfileActivation`, `Interpolator`, XML reading.
  - `compote.core.repository`: `ArtifactStore` (local repository plus SHA-1 checked downloads), `RepositoryLayout`, `MavenVersion` (Maven's version order), `ResolutionException`.
  - `compote.core.archive`: `Distribution` (`build/dist`: `lib/` and a launcher script), `JarWriter` (reproducible jar: sorted entries, explicit directories, fixed timestamp or `SOURCE_DATE_EPOCH`, manifest written by hand), `ModuleDescriptorAttributes` (adds `ModuleMainClass` and `ModulePackages` to `module-info.class` with the ClassFile API, resource-only packages included).
  - `compote.core.internal`: `Problems`, `Javac`, `JavacDiagnostics`, `Parallel`, `Memo`, `FileTrees`, shared by every package.
- `compote-indexed` (annotations, zero dependency) and `compote-indexed-processor` (the extension): example extension shipped with Compote. `IndexedExtension` adds `IndexedProcessor`, which writes `<module>.IndexedClasses` as bytecode (ClassFile API, `Filer.createClassFile`) in the first round, and `IndexedValidator`, a `TaskListener` that checks classes after `ANALYZE`.
- `compote-comptime`: `@Comptime` (annotation in compote.api, so active wherever compote.api is required). `ComptimeExtension` adds `ComptimeProcessor`, which rejects unsupported declarations with file and line. The processor also records the classes holding `@Comptime` members; once javac succeeded, `ComptimeEvaluation` (through `Compilation.whenCompiled`) starts `compote.comptime.evaluator.Evaluator` in a separate JVM only when there are any (runtime module path of the module, evaluator on the class path, every package of the module opened to it). The evaluator calls each method or `Supplier`, checks the value (`SupportedValues`, shared with the processor), then `Rewriter` replaces the body of the method computing it by `ldc` (a `ConstantDynamic` built by a private bootstrap method for values made of parts) and removes the annotation. `Rewriter` bounds from above the code building each part: a large part gets a private method of its own and a large array is filled by several, so no value hits the 64 KiB of code of a method; primitive arrays are string constants decoded through `ByteBuffer`. The evaluator protocol (arguments, TAB report) stays inside compote-comptime.
- `compote-inject`: compile-time dependency injection on jakarta.inject, active in modules that require `jakarta.inject` (from the project's dependencies: an extension's annotation module need not ship with Compote). `InjectProcessor` resolves the module's beans in the first round (constructor injection, public static `@Singleton` factory methods, which with `@Comptime` inject values computed at build time, `Provider<T>`, qualifiers compared exactly, `Types.isAssignable`) and reports missing, ambiguous and cyclic dependencies at the element; `ContainerWriter` writes `<module>.Beans` as bytecode (`bean$i` per bean, each singleton in the final field of a nested holder class, created by its class initialization, Providers as lambdas, `get(Class)`); `LookupValidator`, a `TaskListener`, makes `Beans.get(X.class)` without a single unqualified bean a compilation error.
- `compote-cli`: `compote.cli.Main`, plus `DependencyParityTest`.
- `examples/`: projects built on their own with Compote (`guava-indexed`: a dependency, `@Indexed`, `@Comptime`; `rest-server`: Helidon SE, `@Indexed` services created by the jakarta.inject container, a catalog parsed from a resource at build time and injected as a bean). See `examples/README.md`; they need Maven Central.
- Extensions (`Extensions`): an extension module `provides compote.api.spi.CompoteExtension`; its annotations live in another module, the one projects require. A shipped extension sits in Compote's own layer and is active in a module that requires its `annotationModule()`, which `ShippedModule` then puts on the compile path (runtime path only without `static`) when Compote ships it; otherwise the project's dependencies provide it. A third-party one is declared with `@Extension("g:a:v")`, resolved, and loaded with its dependencies into a `ModuleLayer` child of Compote's; modules Compote already holds come from Compote. A module of the project is declared with `@Extension("module.name")`: `ModuleGraph` builds it first (an edge for build order and cycles, never for the module path) and it is loaded the same way from the runtime module path it was compiled for. Extension modules never reach the project's module path. `ModuleCompiler` calls `install(Compilation)` on each, then always passes the collected processors, possibly none, with `JavacTask.setProcessors`; once javac succeeded, it runs the actions extensions registered with `whenCompiled`, giving them a `CompiledModule` (classes, sources, runtime module path, problem reporting).
- Projects use Maven's source layout; Compote writes to `build/`, never `target/`, so Maven and Compote never clean each other's output. A project is a module directory, or the module directories below it (`examples/` excluded: example projects are built on their own).
- Self-hosting: `bootstrap.sh` compiles Compote with Maven (stage 1), packages Compote with it (stage 2), then with the stage 2 jars (stage 3), and fails unless both stages give identical jars. Maven stays for the tests until `compote test` exists.

## Rules

- Public JDK APIs only: no `com.sun.tools.javac.*`, no AST modification. Read trees with `com.sun.source`; change behaviour by generating bytecode with `java.lang.classfile` (the user prefers bytecode over generated Java source).
- Java style: prefer a `record` to a class whenever possible; declare local variables with `var` whenever possible.
- Every error names file, line and cause: throw `BuildException` with `Problem`s.
- Each module declares its external dependencies twice, in `pom.xml` and with `@Dependency` in `module-info.java`; `DependencyParityTest` fails when they differ (test scope and Compote's own modules excepted).
- Reproducible output: fixed, ordered javac options; sorted inputs.
- All I/O (downloads, file trees, processes) runs on virtual threads by default: `Executors.newVirtualThreadPerTaskExecutor()`, with a `Semaphore` to bound connections per remote host.
- Dependency resolution is Compote's own, JDK only (decision D8): highest version wins, a direct `@Dependency` always wins; any POM construct it does not handle is an error naming the POM and line, never a silent guess. An unknown property in the version of a dependency is left as is, as Maven does, and fails only where it is used (a followed dependency, an imported BOM): Quarkus BOMs refer to `${maven.version}` in entries nothing reads.
- When javac's behaviour is uncertain, write a small runnable probe in the scratchpad before relying on it, then record the finding below.
- Work one plan step at a time: code, run `mvn -B verify`, summarize, stop for the user's review.

## Verified javac behaviour

- Annotations on a module declaration may use types from a `requires static` module; with CLASS retention the module runs without that module present.
- javac's parser folds `"a" + "b"` into one string literal tree, but not `("a" + 1)` or `"a" + ("b" + "c")`. `ModuleInfoReader` therefore checks the source text to require a single literal token.
- A processor can list the packages and types of dependency modules through `javax.lang.model`: exported packages only for explicit modules, all packages for automatic modules.
- A class file written by a processor with `Filer.createClassFile` in round N is visible to the sources from round N+1; javac type-checks their use of it. `ClassFile.verify` checks generated bytecode at build time.
- A field with a `ConstantValue` attribute in such a generated class is a constant variable for javac: usable as a `case` label and folded into callers.
- `JavacTask.instance(processingEnvironment).addTaskListener(...)` from a processor's `init` registers a listener on Compote's in-process task; processors given with `setProcessors` run on JDK 25 without any `-proc` option.
- `JavacTask.setProcessors(List.of())` turns off processor discovery (module path and processor path alike), so no `-proc:none` is needed; `JavacTask.parse()` never runs processors.
- A `TaskListener` also gets an `ANALYZE` event for `module-info.java`: its type element is a pseudo class named `module-info`, for which `Trees.getTree` returns null.
- `ldc` of a `ConstantDynamic` whose bootstrap is a private static method added to the host class by the ClassFile API resolves once: every execution of that `ldc` returns the same instance, arrays included.
- A `private` nested class is package-private in its class file: any class of the package may name it (`ldc`, `Lookup.accessClass`), which is what access checks on embedded values must follow.
- With processors, javac reports some diagnostics of `module-info.java` (for example `exports ... to` a module not found) once per round of annotation processing; `ModuleCompiler` drops the repeats.
- `ClassFile` refuses a method whose code exceeds 65535 bytes with an `IllegalArgumentException` ("Code length ... is outside the allowed range"), at build time.
- Past 65535 constant pool entries, `ClassFile` writes truncated indexes without complaint and fails only when the method is finalized, with a dump of its code as message. `Rewriter` checks `constantPool().size()` at the end of each method body instead.
- A class generated with the ClassFile API may create lambdas with `invokedynamic` on `LambdaMetafactory.metafactory` targeting its own private static methods, as javac's lambdas do.
