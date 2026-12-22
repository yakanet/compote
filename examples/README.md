# Examples

Each directory is a project of its own, built with Compote: the only build file is
`src/main/java/module-info.java`. They are not modules of the Compote repository; build them from
their directory. Dependencies come from Maven Central into `~/.m2/repository`.

From the root of the repository, with a JDK 25:

```sh
mvn -B -q compile                                    # the development launcher runs from target/classes
bin/compote run -C examples/guava-indexed -- primes 12
bin/compote run -C examples/rest-server              # then: curl localhost:8080/books
bin/compote run -C examples/checked-regex -- examples/checked-regex/access.log
bin/compote run -C examples/typed-config           # then: curl 'localhost:8080/hello?name=you'
```

`bin/compote package -C <example>` writes `build/<module>.jar`, a reproducible modular jar;
`bin/compote dist -C <example>` writes `build/dist/`, with every module in `lib/` and a launcher
script in `bin/` (`examples/guava-indexed/build/dist/bin/demo.tools primes 5`).

## guava-indexed

A command line tool, `demo.tools`.

- A dependency: `@Dependency("com.google.guava:guava:...")` and `requires com.google.common`.
  Compote resolves Guava and its dependencies, checks the `requires` against them, and puts them
  on the module path.
- `@Indexed` (an extension shipped with Compote, active because the module
  `requires static compote.indexed`): the commands are listed at compile time in
  `demo.tools.IndexedClasses`, as class literals. Nothing scans the class path at runtime.
- Tests: `@TestDependency("org.junit.jupiter:junit-jupiter:...")`, and `src/test/java` compiled into
  the module, so `PrimesTest` calls the package-private `Primes.table()` without any `exports`.
- `@Comptime`: `Primes.table()` computes the first 10,000 primes with Guava's `IntMath.isPrime`
  while the module is built. The method body is replaced by a single `ldc` of a dynamic constant;
  no prime test runs at runtime (`javap -c -p -cp build/classes demo.tools.Primes`).

```sh
bin/compote run -C examples/guava-indexed                       # commands: case, primes
bin/compote run -C examples/guava-indexed -- case hello_world   # helloWorld
bin/compote test -C examples/guava-indexed                      # JUnit tests compiled into the module
```

## rest-server

A REST server on Helidon SE 4 (`io.helidon.webserver`, virtual threads, JPMS modules), `demo.rest`.

- 35 libraries resolved from two `@Dependency`.
- The HTTP services are `@Indexed`: `Server` registers every class of the index, found at compile
  time.
- They are jakarta.inject beans (`@Singleton`, `@Inject` constructor), sharing a `Statistics`
  singleton. Compote resolves the graph while compiling (a missing or ambiguous bean, or a cycle,
  is a compilation error with file and line) and writes the container `demo.rest.Beans` as
  bytecode: `Server` gets each service with `Beans.get(type)`, which calls the constructors
  directly. No reflection, no proxy, no scanning at startup (`javap -c -p -cp build/classes
  demo.rest.Beans`).
- The catalog is read from `src/main/resources/demo/rest/books.csv` and parsed while the module
  is built, by `Catalog.load()`, a `@Comptime` method: resources are copied before javac, so the
  computation can read them. The result, a record holding a `Map` of the books by id and the JSON
  of the whole catalog, is embedded in the class file (`load()` becomes a single `ldc`). `load()`
  is also `@Singleton`, a factory method: the container injects that value into `BookService`.
  At runtime the server neither reads the file, nor parses CSV, nor builds the catalog's JSON.

```sh
bin/compote run -C examples/rest-server -- 8080
curl localhost:8080/health          # ok, and the number of book requests served
curl localhost:8080/books           # the catalog, as JSON
curl localhost:8080/books/2         # one book; an unknown id gives 404
```

## checked-regex

A project of two modules whose compile-time check is written in the project itself, in Java: no
plugin to publish, no annotation processor jar to install.

- `checks/`, module `demo.checks`: a Compote extension (`provides compote.api.spi.CompoteExtension`).
  `RegexCheck`, a javac `TaskListener`, looks at each class once analyzed and compiles every regular
  expression given as a constant to `Pattern.compile`, `Pattern.matches` or a regex method of
  `String` (`matches`, `replaceAll`, `replaceFirst`, `split`, `splitWithDelimiters`). A constant is
  a literal, a `static final` constant, `+` of constants, and `|` of constant flags, so a pattern
  assembled from named parts is checked whole, with its flags (`Pattern.LITERAL` accepts `"("`).
  Anything else is only known at runtime and left alone. Its tests run the check in a javac of
  their own, on sources held in memory.
- `logs/`, module `demo.logs`: summarizes access logs (Common Log Format). It declares
  `@Extension("demo.checks")`: Compote builds `demo.checks` first, loads it into javac while
  compiling `demo.logs`, and keeps it out of `demo.logs`'s module path and distribution
  (`build/dist/lib` holds `demo.logs.jar` alone).

An invalid expression fails the build at its line, instead of the program at runtime. With a
missing `)` in `Request.STATUS` and `replaceFirst("?.*", "")`:

```
examples/checked-regex/logs/src/main/java/demo/logs/Request.java:16: error: invalid regular expression "(?<address>\d{1,3}(?:\.\d{1,3}){3}) \S+ \S+ \[[^\]]+\] "(?<method>[A-Z]+) (?<path>\S+) HTTP/[\d.]+" (?<status>\d{3} (?:\d+|-)": Unclosed group at index 125
examples/checked-regex/logs/src/main/java/demo/logs/Request.java:24: error: invalid regular expression "?.*": Dangling meta character '?' at index 0
```

```sh
bin/compote run -C examples/checked-regex -- examples/checked-regex/access.log   # requests by status class, top paths
bin/compote test -C examples/checked-regex      # the tests of both modules, the extension's included
```

## typed-config

A greeting server on the JDK's HTTP server (`jdk.httpserver`), `demo.greeter`, whose settings
come from `src/main/resources/demo/greeter/application.properties` and are checked while the
module is built.

- `Settings` is a record with one component per key, nested records for the prefixes
  (`greeting.max-name-length` is `greeting().maxNameLength()`): the file's types are Java's.
- `Settings.load()` is `@Comptime` and `@Singleton`: while the module is built, it reads the file
  and fills the record by reflection (`Binder`); the class file holds the result, a single `ldc`
  (`javap -c -p -cp build/classes demo.greeter.Settings`), and the jakarta.inject container gives
  it to `Greeter`. At runtime nothing reads the file, parses it or reflects on the record.
- A value of the wrong type, a missing key or an unknown key (a typo) fails the build, every
  problem of the file at once. The error sits at `Settings.load()`; its message names the line of
  the file for each problem. With `server.port=eighty` and
  `greeting.styel=plain`:

```
examples/typed-config/src/main/java/demo/greeter/Settings.java:28: error: @Comptime load failed: demo.greeter.ConfigException: demo/greeter/application.properties:3: server.port: "eighty" is not an integer; demo/greeter/application.properties: missing key greeting.style; demo/greeter/application.properties:7: unknown key greeting.styel
```

The values are fixed when the module is built: changing them means building again, which is the
point (a wrong file never reaches a running server), and the limit (no per-environment value at
runtime without code of your own).

```sh
bin/compote run -C examples/typed-config
curl 'localhost:8080/hello?name=Ada'      # Hello, Ada!
bin/compote test -C examples/typed-config  # the settings, the greeter, and what a wrong file reports
```
