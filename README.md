<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/logo-dark.svg">
    <img src="docs/logo.svg" alt="Compote logo: an apple drawn by two braces" width="140">
  </picture>
</p>

<h1 align="center">Compote</h1>

<p align="center">
  <b>Your POM, stewed down to a <code>module-info.java</code>.</b><br>
  A Java build tool configured in Java, whose extensions run inside javac.
</p>

---

This is a complete build file:

```java
@Dependency("com.google.guava:guava:33.5.0-jre")
@TestDependency("org.junit.jupiter:junit-jupiter:6.1.3")
module demo.tools {
    requires static compote.api;
    requires com.google.common;
}
```

No `pom.xml`, no `build.gradle`, no YAML, no build script. Compote reads these annotations
without executing anything, resolves the dependencies from Maven Central, checks every `requires`
against them, and compiles on the module path.

```sh
compote run       # compile and run the main class
compote test      # JUnit, with the tests compiled into the module
compote dist      # build/dist: every module in lib/, a launcher in bin/
```

## Move work from runtime to build time

Annotate a method with `@Comptime` and Compote calls it while it builds your module. The method's
body is then replaced by its result, embedded in the class file as a constant.

```java
@Comptime
static int[] table() {
    return IntStream.iterate(2, n -> n + 1).filter(IntMath::isPrime).limit(10_000).toArray();
}
```

The class file holds the 10,000 primes as one constant, and Guava's `isPrime` never runs in
production. Compile the same source with plain javac and it still works, computing at runtime.

Read a resource at build time and a mistake in it becomes a compilation error. The
[`typed-config`](examples/typed-config) example binds `application.properties` to a record in a
`@Comptime` method. A typo in a key fails the build, with the line of the file:

```
Settings.java:28: error: @Comptime load failed: demo.greeter.ConfigException:
  demo/greeter/application.properties:3: server.port: "eighty" is not an integer;
  demo/greeter/application.properties: missing key greeting.style;
  demo/greeter/application.properties:7: unknown key greeting.styel
```

## Dependency injection, checked by the compiler

Require `jakarta.inject` and write ordinary constructors:

```java
@Singleton
public class BookService implements HttpService {

    @Inject
    public BookService(Catalog catalog, Statistics statistics) { ... }
}
```

Compote resolves the bean graph while javac runs. A missing bean, an ambiguous one or a cycle is
a compilation error, with its file and line:

```
BookService.java:22: error: no bean of type demo.rest.Statistics; a bean is a class annotated
  @Singleton or with an @Inject constructor, or what a static @Singleton method returns
```

The container is generated as bytecode that calls your constructors directly: no reflection, no
proxies, no class path scanning at startup. A `@Comptime` factory method can even inject a value
computed at build time, such as a catalog parsed from a CSV file
([`rest-server`](examples/rest-server)).

## Your own compile-time rules, in your own project

A Compote extension is an ordinary module of your project. Declare it with
`@Extension("demo.checks")` and Compote builds it first, then runs it inside javac while it
compiles your other modules. It never ends up on their module path or in their distribution.

The [`checked-regex`](examples/checked-regex) example uses one to compile every constant regular
expression at build time:

```
Request.java:24: error: invalid regular expression "?.*": Dangling meta character '?' at index 0
```

Extensions get the real compiler: `javax.lang.model`, `com.sun.source` trees, javac's
`TaskListener`s, and a hook on the compiled classes. No plugin to publish and no annotation
processor jar to install.

## A build you can trust

- **Errors name a file, a line and a cause**, from dependency resolution to javac.
- **Reproducible jars**: sorted entries, fixed timestamps (or `SOURCE_DATE_EPOCH`), a manifest
  written by hand. Compote builds itself twice and checks that both jars are byte for byte
  identical.
- **Modules all the way**: Compote compiles, runs and tests on the module path. Your `requires`
  are checked against what is resolved.
- **Its own resolver, on the JDK alone**: Maven's version order, BOMs, profiles and exclusions.
  It reports any POM construct it does not handle, with the POM and the line, instead of guessing.
- **Self-hosted**: Compote is built and tested by Compote.

## IntelliJ IDEA

The plugin in [`compote-intellij`](compote-intellij) opens a Compote project as IntelliJ modules
with their libraries, and runs Compote commands in a console where each `file:line` is a link.

## Try it

You need a JDK 25 and, for the first build only, Maven.

```sh
mvn -B -q compile                                         # once: bin/compote runs from target/classes
bin/compote run -C examples/guava-indexed -- primes 12
bin/compote run -C examples/rest-server                   # then: curl localhost:8080/books
bin/compote test -C examples/checked-regex
```

[`examples/`](examples) describes the four example projects in detail.

| Command | What it does |
|---------|--------------|
| `compote compile` | Resolves, runs the extensions, compiles every module of the project |
| `compote test` | Compiles `src/test/java` into each module and runs it with JUnit |
| `compote run -- <args>` | Runs the main class in a JVM of its own |
| `compote package` | Writes `build/<module>.jar`, a reproducible modular jar |
| `compote dist` | Writes `build/dist/`: every module in `lib/`, a launcher script in `bin/` |
| `compote model` | Prints the project as JSON, for IDEs, without compiling it |

## Status

Compote is young and opinionated:

- It requires JDK 25 and named modules: there is no class path mode.
- Dependencies come from Maven Central only. Company mirrors, credentials and proxies
  (`settings.xml`) are planned; SNAPSHOT versions and version ranges are refused.
- Every build compiles every module: there is no incremental build yet.
- "Compote" is a code name.

## Why "Compote"?

Because that is what you get when you cook down a pom.
