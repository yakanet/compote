# Company repositories: mirrors, credentials, proxies

Today Compote downloads from Maven Central only, without proxy or authentication
(`ResolverSettings.defaults()`, D7). That is enough for open source projects and fails at the first
company project: a Nexus or Artifactory mirror in front of Central, private artifacts behind a
login, an HTTP proxy on the way out.

## The question: does Compote read `settings.xml`?

What a build needs falls in two kinds of facts:

- **Facts of the project**, the same on every machine: which repositories hold its artifacts
  (Central, the company's releases repository). They belong in the project, committed.
- **Facts of the machine**, never committed: credentials, the mirror the company imposes, the
  proxy, the local repository, offline mode.

Maven keeps the second kind in `~/.m2/settings.xml`. On a company machine, that file already
exists, already holds the credentials, and the CI already writes it (often with `${env.X}` for
secrets). Any other file would make users copy their secrets twice and keep both in step.

**Recommended: read a subset of `~/.m2/settings.xml` for machine facts, and declare project
repositories in `module-info.java`.** Still no XML written by Compote users: the file is Maven's
and already there. The reason D7 gave for not reading it (`maven-settings-builder` and its
dependencies) is gone since D8: `compote.core.pom` already reads XML safely with `java.xml`.
Rule of D8 kept: an element Compote does not handle is an error naming the file and line, never
silently ignored, except elements that only matter to Maven plugins (`pluginGroups`).

## What to read

| Element | Use in Compote |
|---------|----------------|
| `localRepository` | replaces `~/.m2/repository` (`-Dmaven.repo.local` still wins) |
| `offline` | no download; a missing artifact is an error saying so |
| `servers/server` (`id`, `username`, `password`) | Basic authentication for the repository or mirror with that id |
| `servers/server/configuration/httpHeaders` | headers sent to that repository (tokens: `Authorization: Bearer`, `Private-Token`) |
| `mirrors/mirror` (`id`, `url`, `mirrorOf`) | `mirrorOf` as Maven reads it: `*`, `external:*`, `a,b`, `!a`; credentials come from the server with the mirror's id |
| `proxies/proxy` (`active`, `protocol`, `host`, `port`, `username`, `password`, `nonProxyHosts`) | a `ProxySelector` and an `Authenticator` for `java.net.http` |
| `profiles/profile/repositories`, `activeProfiles` | repositories added by the machine (common in companies instead of a mirror) |
| `${env.X}`, `${user.home}`, system properties | interpolated, as Maven does; an unknown one is an error |

Not read, an error if present: `privateKey`/`passphrase` (SSH or certificate authentication),
profile activation other than `activeProfiles` and `activeByDefault`, `pluginRepositories` (no
Maven plugin in Compote: ignored rather than refused, to be decided).

Also read: `$MAVEN_HOME/conf/settings.xml` when that variable is set (global settings, merged
below the user's; Compote has no Maven installation of its own to look into), and a
`--settings <file>` option for CI, as `mvn -s`.

## Project repositories

A new repeatable annotation in `compote.api`, a literal string like the others (D1):

```java
@Repository("company-releases=https://nexus.example.com/repository/releases/")
```

The id matches a `server` of `settings.xml`, as in Maven. Central stays implicit unless a mirror
replaces it. Repositories declared in the POMs of dependencies are ignored, as Gradle does
(today they already are, silently): a library must not choose where the build downloads from.
To decide: whether a module's repositories apply to the whole build or to that module only
(Maven: the whole reactor sees them through the parent POM; one list for the build is simpler).

## Security

- Plain `http:` is refused, for repositories and mirrors alike (Maven 3.8.1 blocks it with a
  default mirror). An explicit way to allow one stays possible later.
- Credentials are sent only to the host of the repository they are declared for, never to a
  redirect towards another host.
- Downloads keep their SHA-1 check; SHA-256 and SHA-512 when the repository provides them
  (Nexus and Artifactory do), checked first.
- No credential in a message or a log: errors name the repository id and URL only.

## Open questions

- **Encrypted passwords.** Maven 3 encrypts `{...}` passwords with a master password from
  `~/.m2/settings-security.xml`; Maven 4 changed the format. Supporting Maven 3's is a few lines
  of `javax.crypto`; until then, an encrypted password is an error that suggests `${env.X}`.
- **SNAPSHOT versions.** D8 refuses them. Company repositories hold many; reading
  `maven-metadata.xml` for the timestamped version and an update policy (daily, as Maven) is
  a step of its own.
- **Maven 4's `.mvn/maven.config` and `settings.xml` in the project.** Not read: a project fact
  goes in `module-info.java`.

## Steps

1. `SettingsReader` in `compote.core.repository` (or a `settings` package below it): parse,
   interpolate, report unsupported elements with file and line. `ResolverSettings` gains mirrors,
   servers, proxies, offline. Tests with settings files on disk.
2. `ArtifactStore`: mirror selection, authentication and headers per repository, proxy, no
   credential across redirects, `http:` refused. Tests against a small `HttpServer` of the JDK
   (authentication required, redirect to another host, proxy).
3. `@Repository` in `compote.api`, `ModuleInfoReader` role table, `DependencyParityTest` aware of
   it. Tests: an artifact found only in a declared repository, an unknown server id.
4. `compote model` and the IntelliJ plugin pass along the same settings, so the IDE never
   resolves differently.
