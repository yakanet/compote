# Compote : plan et décisions d'architecture

Statut : validé le 2026-12-21. Étapes 1 à 4 faites.

## 0. Vision

Java et javac suffisent pour construire du Java : pas de XML, de Groovy, de Kotlin ni de YAML. Tout ce qui se fait aujourd'hui dans un autre langage ou par réflexion au runtime passe dans du Java exécuté au build. Trois piliers :

1. **Configuration = déclarations Java.** `module-info.java` annoté, parsé sans être exécuté.
2. **Comptime sur le programme (métaprogrammation).** Du Java qui lit le modèle typé du code (`javax.lang.model`, `com.sun.source`) pendant la compilation, valide et génère du code. Pas besoin d'exécuter le code utilisateur : une seule passe javac. Exemples : `@Indexed`, et surtout un **conteneur d'injection de dépendances calculé à la compilation** (graphe résolu, erreurs d'injection en erreurs de compilation, câblage généré en `new` simples, ni réflexion ni scan au démarrage).
3. **Comptime sur les valeurs.** Du Java du projet exécuté au build, dont seul le résultat est embarqué (D13). Exemples : tables précalculées, configuration parsée au build et passée aux beans.

Le pilier 2 est déjà ce que permettent les annotation processors. Ce qu'apporte Compote : le rendre de premier ordre (API simple, chargement sans configuration, erreurs avec fichier et ligne) et, à terme, permettre d'écrire ce code comptime **dans le projet lui-même**, comme un module Java ordinaire compilé avant ceux qui l'utilisent (D15).

## 1. Ce que font les autres

| Outil | Configuration | Dépendances | Résolution |
|-------|---------------|-------------|------------|
| JeKa  | `jeka.properties` + classes Java (KBean) compilées puis exécutées | `@JkDep("g:a:v")` sur une classe de build, ou `dependencies.txt` par module | Apache Ivy embarqué dans un classloader isolé, cache `~/.jeka/cache` |
| bld   | Une classe Java `src/bld/java/...Build` qui étend `Project`, compilée puis exécutée | Code impératif : `scope(compile).include(dependency("g:a:v"))` | Résolveur maison, intégré au JAR de bld |
| Mill  | `build.mill` en Scala 3 (code exécuté), ou `build.mill.yaml` déclaratif depuis 1.1 | `mvnDeps` en Scala ou en YAML | Coursier |

Ce que Compote fait différemment :
- **La config n'est jamais exécutée.** JeKa, bld et Mill (mode Scala) compilent puis lancent du code de build. Compote se contente de parser `module-info.java` : il n'y a pas de deuxième classpath « de build », pas de bootstrap du script, et la config reste analysable sans rien exécuter (IDE, outils).
- **Un seul fichier fait foi.** Le descripteur de module JPMS sert déjà à déclarer les `requires`. Compote y ajoute les coordonnées Maven et peut vérifier que les deux restent cohérents (dépendance déclarée mais jamais requise, `requires` sans JAR qui le fournit).
- **Le module path d'abord.** Les trois outils compilent par défaut sur le classpath, et le support JPMS y est optionnel. Compote compile toujours sur le module path.
- **L'extensibilité passe par javac** (processors et `TaskListener` sur le code utilisateur), pas par des plugins qui s'exécutent dans le build.
- Pour la résolution, Maven Resolver (comme Maven) plutôt qu'Ivy, Coursier ou un résolveur maison.

## 2. Vérifications déjà faites

- JDK 25 présent (GraalVM 25.0.5.1, Temurin 25.0.5.1).
- `JAVA_HOME` pointe vers `/opt/homebrew/opt/openjdk@25`, qui n'existe pas : `mvn` refuse de démarrer. À corriger dans le shell. `bootstrap.sh` détectera le JDK et échouera avec un message clair.
- `~/.m2/settings.xml` ne déclare aucun miroir : Maven Central est accessible directement.
- Sonde javac (scratchpad) : un `module-info.java` qui fait `import compote.api.Dependency;`, porte deux `@Dependency` (annotation `@Repeatable`, `@Target(MODULE)`, rétention CLASS) et contient `requires static compote.api` compile sans avertissement avec `-Xlint:all`. Le module se lance ensuite sans `compote.api` sur le module path. Les annotations sont stockées en `RuntimeInvisibleAnnotations` dans `module-info.class`.

## 3. Décisions ouvertes (recommandation en gras)

### D1. Forme des annotations de configuration
- a) Une seule annotation `@Dependency(value = "...", scope = Scope.TEST)`. Au parse sans résolution de types, il faudrait reconnaître `Scope.TEST` de façon purement syntaxique.
- **b) Une annotation par rôle, avec des chaînes littérales seulement** : `@Dependency`, `@TestDependency`, `@Extension` (JAR d'extension, placé sur le processor path), plus `@MainClass` (optionnelle, étape 5). Toutes `@Repeatable` quand c'est pertinent. La validation reste triviale (le seul cas accepté est un littéral `String`) et les messages d'erreur sont simples.

### D2. Rétention des annotations
- SOURCE : rien dans le binaire.
- **CLASS** : la config se retrouve dans `module-info.class` sans coût au runtime (vérifié ci-dessus). Un futur outil incrémental ou IDE pourra lire les dépendances d'un module compilé.

### D3. Disposition d'un projet
- **Convention Maven** : `src/main/java/module-info.java`, `src/main/resources`, `src/test/java`, `src/test/resources`. Elle coexiste avec les `pom.xml` de Compote pendant le bootstrap.
- Dossier de sortie : **`build/`** plutôt que `target/`, pour ne pas se marcher dessus avec Maven (`mvn clean` effacerait sinon la sortie de Compote, et inversement). Sous-dossiers : `build/classes`, `build/generated-sources`, `build/test-classes`, `build/libs`, `build/dist`.

### D4. Détection des modules (multi-module, étape 6)
- **Le répertoire courant est un module s'il contient `src/main/java/module-info.java`. Sinon, Compote cherche récursivement les sous-dossiers qui en contiennent un**, en ignorant les dossiers cachés, `build/`, `target/`, `node_modules/` et `src/`, sans descendre dans un module ni à plus de 4 niveaux (lancé dans le mauvais dossier, Compote ne parcourt pas tout un disque). On n'ajoute aucun fichier de config racine. Déjà en place avant l'étape 6 : `ProjectLayout.modules()`, et une erreur qui nomme les modules d'un dossier qui n'en est pas un.
- Le graphe vient des `requires` lus au parse. Un `requires` qui vise un module du projet crée une arête interne, les autres sont résolus via `@Dependency`. Tri topologique, et en cas de cycle, erreur qui donne le chemin complet `a -> b -> c -> a` avec fichier et ligne de chaque `requires`.

### D5. Une `JavacTask` par module, ou le mode multi-module de javac
- javac `--module-source-path` : une seule tâche, mais les dépendances et les processors sont alors communs à tous les modules.
- **Une `JavacTask` par module, dans l'ordre topologique**, chaque module voyant les sorties des modules dont il dépend sur son module path. Chaque module garde ses propres dépendances et extensions, et l'unité de travail est déjà celle d'un futur build incrémental.

### D6. Chargement des extensions (étapes 3 et 4)
- a) Laisser javac les découvrir (`--processor-module-path`, `-Xplugin` pour les `TaskListener`).
- **b) Compote charge les JAR déclarés par `@Extension` dans une `ModuleLayer` dédiée, trouve les implémentations de `compote.api.spi.CompoteExtension` par `ServiceLoader`, puis les branche avec `JavacTask.setProcessors(...)` et `addTaskListener(...)`.** On obtient un seul point d'entrée, une API à nous, des erreurs maîtrisées et aucune dépendance au comportement de `-Xplugin` sur le module path.
- Conséquence : `compote.api` fait `requires java.compiler` et `requires jdk.compiler` (modules du JDK, pas de dépendance tierce, et sans `transitive`). Le code utilisateur, en `requires static compote.api`, n'en hérite pas au runtime.
- DÉCIDÉ le 2026-12-22 : une extension a deux modules, comme Dagger ou MapStruct. Le module d'annotations (sans dépendance) est celui que le projet requiert, en général avec `requires static`. Le module de l'extension (`provides compote.api.spi.CompoteExtension`) est chargé dans Compote seulement : ses dépendances ne touchent jamais le module path du projet. Exemple : `compote.indexed` (annotation `@Indexed`) et `compote.indexed.processor`.
- DÉCIDÉ le 2026-12-22 : une extension livrée avec Compote s'active par le seul `requires` de son module d'annotations (`CompoteExtension.annotationModule()`), sans `@Extension` ni version : sa version est celle de Compote. `@Extension("g:a:v")` sert aux extensions tierces.

### D7. Cache et dépôts
- **Réutiliser `~/.m2/repository`** (pas de re-téléchargement, cohérent avec le bootstrap Maven), avec Maven Central comme seul dépôt distant en v1.
- Pas de lecture de `settings.xml` en v1 (miroirs, proxy, auth) : il faudrait `maven-settings-builder` et ses dépendances. À ajouter si un miroir d'entreprise devient nécessaire.
- Revu le 2026-12-22 : la raison ne tient plus depuis D8 (`compote.core.pom` lit déjà du XML avec `java.xml`). Recommandé : lire un sous-ensemble de `~/.m2/settings.xml` pour ce qui relève de la machine (miroirs, identifiants, proxys, dépôt local, mode hors ligne) et déclarer les dépôts du projet dans `module-info.java` (`@Repository`). Détail et étapes : `.claude/plans/2026-12-22-repositories.md`.

### D8. DÉCIDÉ : résolveur maison, sans Maven Resolver (option D)

Contrainte d'origine « Maven Resolver, ne pas réécrire d'algorithme de résolution » levée par l'utilisateur le 2026-12-21, après les sondes :
- Maven Resolver 2.0.27 avec `supplier-mvn3` (27 JAR) ou `supplier-mvn4` (37 JAR, Maven 4.0.0-rc-7) : split packages (`org.apache.maven.model.merge`, `org.apache.maven.artifact.repository.metadata`), la pile ne se résout pas sur le module path. MIMA : mêmes JAR, même échec.
- Le coeur de Maven Resolver seul (12 JAR) passe, mais il faudrait écrire la lecture des POM ; jresolve passe mais ne vérifie pas les checksums et ne garantit pas les choix de version de Maven.

Ce que Compote fait, avec le JDK seul (`java.net.http`, `java.xml`, virtual threads) :
- disposition des dépôts Maven, cache partagé `~/.m2/repository` (ou `-Dmaven.repo.local`), Maven Central comme dépôt distant ; téléchargements vérifiés par SHA-1, écriture atomique ;
- lecture pragmatique des POM, comme Gradle : parents, propriétés, `dependencyManagement` et import de BOM, scopes, dépendances optionnelles, exclusions, profils actifs par défaut ou activés par JDK ou par propriété ; tout ce qui n'est pas géré (intervalles de versions, SNAPSHOT, relocations, propriétés inconnues) est une erreur avec le POM et la ligne. Amendé le 2026-12-22 pour Quarkus : une propriété inconnue dans la version d'une dépendance reste telle quelle, comme chez Maven, et n'est une erreur que là où la version sert (dépendance suivie, BOM importé) ;
- **règle de conflit : la version la plus haute l'emporte, et une déclaration directe (`@Dependency`) l'emporte toujours** ; comparaison des versions selon les règles de Maven (`ComparableVersion`).
- Plus tard : tests différentiels contre Maven Resolver (en scope test seulement) sur un corpus d'artefacts populaires ; écarts voulus documentés.

### D9. Exécution (`compote run`) et tests (`compote test`)
- **`run` dans une JVM séparée** (`java --module-path ... -m module/Main`) : `System.exit`, stdin, options JVM et fuites de threads restent isolés. Une `ModuleLayer` in-process serait plus rapide mais fuirait.
- Classe principale : `@MainClass` si elle est présente. Sinon, un `TaskListener` après `ANALYZE` cherche les `public static void main(String[])`, et une erreur claire signale 0 ou plusieurs candidats. Les « instance main » de Java 25 sont ignorés en v1.
- **Tests** : compilés avec `--patch-module <module>=src/test/java` puis lancés dans une JVM séparée par le JUnit Platform Console Launcher, en `--patch-module`, `--add-reads <module>=org.junit.jupiter.api` et `--add-opens` limité aux packages de test du module vers `org.junit.platform.commons`. **À trancher par toi : je lis la contrainte « pas de `--add-opens` » comme portant sur l'accès de Compote aux internes du JDK, pas sur la JVM de test de l'utilisateur.** Si elle s'applique aussi aux tests, l'alternative est de lancer les tests sur le classpath (module-info ignoré pendant les tests), ou d'imposer des classes et méthodes de test `public` dans un module de test séparé.

### D10. Écriture des JAR et reproductibilité
- **Writer maison** sur `java.util.jar` : entrées triées, répertoires explicites, horodatage fixe (défaut `1980-02-01T00:00:00Z`, surchargeable par `SOURCE_DATE_EPOCH`), manifeste au contenu figé (sans `Created-By` lié au JDK). Les attributs `ModuleMainClass` et `ModulePackages` sont ajoutés à `module-info.class` avec l'API ClassFile (`java.lang.classfile`, publique depuis le JDK 24).
- Écarté : l'outil `jar` via `ToolProvider`, car l'ordre des entrées y dépend du parcours du système de fichiers.

### D11. Embarquer les dépendances (étape 5)
Il ne s'agit encore que d'une proposition, détaillée à l'étape 5.
- **Par défaut, une distribution en dossier** : `build/dist/{bin/<app>, lib/*.jar}`, avec un script `--module-path lib -m ...`. On conserve les modules, les signatures et `META-INF/services` sans fusion.
- En option plus tard, `jlink` si toutes les dépendances sont des modules explicites (jlink refuse les automatic modules).
- Écarté par défaut : le fat jar aplati, qui détruit les `module-info` et oblige à fusionner les services. Un jar-in-jar avec launcher reste envisageable mais demande un `ModuleReader` maison.

### D12. CLI et dépendances de Compote
- Parsing des arguments à la main, sans picocli. Le CLI fait quatre commandes.
- Dépendances : Maven Resolver et sa pile (`compote-core` seulement), `slf4j-nop`. En test, JUnit Jupiter seulement, sans AssertJ.
- groupId `compote`, version `0.1.0-SNAPSHOT`, modules `compote.api`, `compote.core`, `compote.cli`, `compote.indexed`. Le nom est centralisé (préfixe de package, constante `Compote.NAME`, script `bin/compote`) pour qu'un renommage se fasse par un simple remplacement textuel.

### D13. Comptime sur les valeurs : `@Comptime` et swap de bytecode

La modification de l'AST n'est pas nécessaire (sondes `probe4` à `probe7`).

Deux formes pour l'utilisateur. **Forme méthode**, une méthode statique sans paramètre annotée :

```java
@Comptime
static int[] table() {
    int[] t = new int[256];
    // calcul arbitraire, peut utiliser les dépendances du module
    return t;
}
```

Les appelants écrivent simplement `table()`. `@Comptime` a une rétention CLASS et vit dans `compote.api` (`requires static`). Sans Compote (javac seul, IDE), la méthode s'exécute normalement au runtime : le code reste correct.

**Forme champ**, un champ `static final` de type `Supplier<T>` annoté, initialisé par un lambda ou une classe anonyme :

```java
@Comptime
static final Supplier<int[]> TABLE = () -> {
    int[] t = new int[256];
    return t;
};
```

Les appelants écrivent `TABLE.get()`. Le type est `java.util.function.Supplier` et non un type de `compote.api` : avec `requires static compote.api`, le module est absent au runtime, et un champ typé par une de ses classes provoquerait un `NoClassDefFoundError`. L'annotation, elle, ne pose pas de problème (rétention CLASS, retirée du binaire).

Pour la forme champ, Compote retrouve dans `<clinit>` l'instruction qui précède le `putstatic` du champ :
- `invokedynamic` vers `LambdaMetafactory` : l'implémentation est la méthode désignée par le deuxième argument de bootstrap, ce que la spécification de `LambdaMetafactory` garantit ;
- `invokespecial <init>` d'une classe anonyme : l'implémentation est sa méthode `get` (hors méthode bridge) ;
- référence de méthode vers une méthode statique sans paramètre du même module : traitée comme un `@Comptime` sur cette méthode ;
- toute autre forme : erreur avec fichier et ligne, détectée en amont par le processor (lecture seule de l'arbre via `com.sun.source`).
La valeur est obtenue au build par `TABLE.get()`, puis le corps de l'implémentation est remplacé par le chargement de la valeur, exactement comme pour la forme méthode. Le `Supplier` reste dans le binaire, mais il ne contient plus le calcul.

Vérifié par `probe7` : un champ initialisé par un lambda et un autre par une classe anonyme ; `lambda$static$0` et `Tables$1.get` deviennent `ldc; areturn`, et la classe tourne sans `compote.api`. Évaluer la forme champ initialise la classe hôte, comme au premier accès au runtime.

Pipeline, en une seule passe javac suivie d'un post-traitement :
1. **Validation dans le processor** : méthode statique sans paramètre, ou champ `static final Supplier<T>` initialisé par une forme supportée ; type de valeur supporté. Sinon, erreur avec fichier et ligne via `Messager`.
2. **Compilation normale.**
3. **Évaluation au build** de chaque méthode annotée, repérée dans le bytecode par son annotation (`RuntimeInvisibleAnnotations`), dans un environnement isolé. Comme au runtime, l'appel initialise la classe hôte.
4. **Swap du corps de la méthode** avec l'API ClassFile : le corps devient « charger la valeur, la retourner ». Le bytecode est vérifié par `ClassFile.verify`, et l'annotation est retirée du binaire.

Vérifié par `probe6` : le corps de `squares()` devient `ldc "0,1,4,9,16,"; areturn`, le calcul s'exécute une seule fois au build, et la classe tourne sans `compote.api` sur le classpath.

Pourquoi `@Comptime` plutôt que le bloc inline `Comptime.of(() -> ...)` (testé par `probe4`) :
- le swap porte sur une méthode entière, une unité définie par le format class. Le bloc inline dépend de la façon dont javac compile les lambdas (nom `lambda$...`, forme de l'`invokedynamic`), qui est un détail d'implémentation non spécifié et pourrait changer ;
- l'évaluation est simple : on appelle une méthode. Avec le bloc inline, la méthode synthétique se trouvait dans un initialiseur statique, qui s'exécutait au build ;
- c'est déclaratif, dans l'esprit de la config par annotations : la valeur a un nom et une documentation, elle est réutilisable depuis plusieurs endroits et se repère avec `javap` ;
- pas de captures de variables locales à interdire.
Le bloc inline reste une extension possible plus tard, si le besoin d'écrire une valeur au milieu d'une expression se confirme.

Sémantique, DÉCIDÉ : **la valeur est construite une fois et la même instance est renvoyée à chaque appel**, tableaux compris : pas de copie. Pour la forme champ, le `Supplier` se comporte comme un « `Supplier.of(value)` » (cette méthode n'existe pas dans le JDK ; l'effet est obtenu en remplaçant le corps de l'implémentation par le chargement de la valeur). Différence assumée avec une compilation par javac seul, où chaque appel recalcule et renvoie une nouvelle instance : un appelant qui modifie un tableau renvoyé le modifie pour tous. À documenter.

Chargement de la valeur selon son type :
- primitifs, `String`, `Class` : `ldc` direct ;
- tableaux, records, `List`, `Set`, `Map` immuables : `ldc` d'une constante dynamique (`ConstantDynamic`) dont la méthode de bootstrap, générée dans une classe annexe, reconstruit la valeur à partir de littéraux. La construction est paresseuse et n'a lieu qu'une fois. Gros tableaux encodés en constantes `String` découpées (limite de 64 Ko par méthode).

Comptime pour les constantes du langage (labels de `case`, valeurs d'annotations, constantes inlinées par javac) : javac doit connaître la valeur pendant l'analyse, ce que le swap ne permet pas. Solution par étages, vérifiée par `probe5` : une valeur calculée par du code compilé *avant* (un autre module, ou une extension locale D15) est écrite au round 1 par un processor, via `Filer.createClassFile`, sous forme de champ `static final` avec attribut `ConstantValue`. javac la traite alors comme une vraie constante : elle sert de label de `case`, et `K.ANSWER + 1` est replié en `43`.

Ce qui exigerait vraiment de modifier l'AST, et reste exclu :
- utiliser comme constante du langage une valeur calculée par du code *du même module* ;
- ajouter des membres aux classes de l'utilisateur, visibles du reste de la compilation (à la Lombok).
Les deux supposent les API internes de javac (`JCTree`, `TreeMaker`, `--add-exports`), cassent à chaque version du JDK et restent invisibles des IDE.

Choix à trancher :
- **D13a. Forme. DÉCIDÉ : les deux formes**, méthode statique sans paramètre et champ `static final Supplier<T>`, avec swap du corps de l'implémentation. Bloc inline `Comptime.of` plus tard si besoin.
- **D13b. Isolation de l'évaluation. DÉCIDÉ le 2026-12-22 : JVM séparée**, avec le module path d'exécution du module ; l'évaluateur (compote.comptime.evaluator, sur le class path, packages des classes concernées ouverts) réécrit lui-même les `.class` : aucun format de sérialisation entre les deux JVM.
- **D13e. DÉCIDÉ le 2026-12-22 : `@Comptime` dans compote.api** ; le comptime est une extension livrée dont le module d'annotations est compote.api, donc active dès `requires static compote.api`.
- **D13c. Types supportés en v1.** Primitifs, `String`, enums, `Class`, tableaux de ceux-ci (instance partagée), `List`, `Set`, `Map` immuables, records composés de ces types.
- **D13d. Déterminisme.** Règle documentée, et les écarts sont détectés par le bootstrap (stages 2 et 3).
- **D13e. Planning.** Étape 4 bis, juste après l'API d'extension.

Coût et impact : une passe javac et un post-traitement par module qui utilise `@Comptime`. Le bytecode final diffère de la sortie de javac pour les seules méthodes annotées ; le comportement observable est le même que sans Compote, aux nuances d'identité ci-dessus près.

### D14. Injection de dépendances au comptime (`compote.inject`)

Même famille que Dagger, avaje-inject ou Quarkus ArC (CDI Lite a d'ailleurs été défini par Jakarta pour être implémentable au build) : tout le travail se fait à la compilation, le runtime ne contient que du code généré lisible.

Fonctionnement, en une seule passe javac (pilier 2) :
1. Un processor collecte les beans du module et leurs points d'injection.
2. Il résout le graphe et signale en erreur de compilation, avec fichier et ligne : dépendance non satisfaite, ambiguïté, cycle par constructeur (avec le chemin complet), bean non instanciable.
3. Il génère une classe conteneur qui instancie les beans par des `new` dans l'ordre topologique, ainsi que les `Provider` nécessaires.

Choix à trancher :
- **D14a. Annotations. DÉCIDÉ : `jakarta.inject`** (JSR-330 : `@Inject`, `@Singleton`, `@Named`, `@Qualifier`, `Provider`), qui est la référence. Vérifié : `jakarta.inject-api:2.0.1` est un module explicite `jakarta.inject` (`exports jakarta.inject`, ne requiert que `java.base`). CDI Lite complet reste hors v1.
- **D14b. Périmètre v1.** **Injection par constructeur, scopes singleton et dépendant, qualifiers, `Provider<T>`, méthodes de fabrique (`@Produces`-like) dans une classe de configuration, liaison implicite interface vers implémentation unique (recommandé).** Hors v1 : injection par champ ou setter (elle exigerait d'accéder à des membres non publics depuis le code généré), intercepteurs, événements, scopes contextuels (requête, session).
- **D14c. Beans répartis sur plusieurs modules.** C'est le point dur avec JPMS : le code généré dans le module applicatif doit pouvoir appeler les constructeurs des beans des autres modules, alors qu'un processor ne peut pas modifier `module-info.java` (pas d'`exports` ni de `provides` ajoutés). **Recommandé :**
  - découverte par `javax.lang.model` dans le processor du module applicatif : `Elements.getModuleElement(m).getEnclosedElements()`, puis les types de chaque package, avec leurs annotations. Vérifié par une sonde (scratchpad `probe2`) : pour un module explicite, seuls les packages exportés sont listés ; pour un automatic module, tous les packages le sont. On ne parcourt que les modules qui lisent `jakarta.inject` (directives `requires` des modules explicites) ainsi que les automatic modules. Le coût est payé à la compilation, jamais au runtime. À mesurer à l'étape 6 bis ;
  - conséquence de la sonde : un bean dans un package non exporté est invisible, et non signalé. Le message « aucun bean pour le type X » indiquera donc qu'un bean existe peut-être dans un package non exporté ;
  - Jandex (`io.smallrye:jandex`, sans dépendance, module `org.jboss.jandex` depuis la 3.3.1) n'est pas retenu en v1 : il indexe du bytecode, donc rien pour le module en cours de compilation, et il doublerait le modèle de types que javac fournit déjà. À reconsidérer pour (1) lire les `META-INF/jandex.idx` de bibliothèques tierces quand la découverte par javac est trop lente, (2) des analyses après compilation, à l'étape `package` ;
  - les beans d'un autre module doivent être publics dans un package exporté. Sinon, erreur de compilation qui dit exactement quel `exports` ajouter et où ;
  - le conteneur complet est généré dans le module qui contient la classe principale.
  - Alternative : chaque module génère sa propre fabrique publique, mais il faudrait que l'utilisateur exporte le package généré, ce qui l'expose à un nom de package qu'il n'a pas écrit.
- **D14e. DÉCIDÉ : génération du conteneur en bytecode**, avec l'API ClassFile du JDK (`java.lang.classfile`, dans `java.base`, finale depuis le JDK 24), **depuis le processor, dans la même passe javac**, via `Filer.createClassFile`. Vérifié par une sonde (scratchpad `probe3`, en mode module) :
  - la classe écrite au round 1 est prise en compte par javac au round 2 : le code utilisateur peut la nommer et javac vérifie son usage contre ce bytecode (`incompatible types: int cannot be converted to String` sur un mauvais usage) ;
  - `ClassFile.of().verify(bytes)` vérifie le bytecode au build : une erreur du générateur devient une erreur de build, pas un `VerifyError` au runtime ;
  - pas de stub, pas de post-traitement, une seule passe.
  Reste à traiter : lisibilité pour le débogage (écrire à côté un listing lisible, par exemple `build/generated/<module>/AppContainer.txt`), et comportement des IDE (hors périmètre, à signaler). Analyse d'origine conservée ci-dessous.
- Analyse avant décision, source Java ou bytecode :
  - Au runtime (définir les classes au démarrage via `MethodHandles.Lookup`) : écarté, car on ramènerait du travail au démarrage, à l'inverse de la vision.
  - Bytecode au build, après compilation, avec l'API ClassFile du JDK (`java.lang.classfile`, pur Java, sans dépendance) : possible. Elle sait aussi *lire* les `.class` des dépendances, ce qui rend Jandex et tout fichier d'index inutiles. Mais :
    - le code utilisateur ne peut pas nommer une classe qui n'existe pas encore à la compilation. Il faudrait une recherche dynamique au runtime, ou un stub généré en source puis remplacé ;
    - aucune vérification par javac : une erreur du générateur devient un `VerifyError` au runtime au lieu d'une erreur de compilation ;
    - le code produit est illisible, impossible à déboguer pas à pas, et invisible pour un IDE ;
    - aucun gain d'accès : le bytecode est soumis aux mêmes règles (membres privés, packages non exportés) que le source.
  - **Source Java générée par le processor, dans la même passe javac (recommandé)** : typée et vérifiée par javac, lisible, déboguable, visible par un IDE qui lance le processor. Elle voit déjà les beans des dépendances (sonde `probe2`).
  - L'API ClassFile reste l'outil pour ce que le source ne sait pas exprimer : attributs de `module-info.class` (D10), et plus tard les cas où le source est impossible.
- **D14d. Lien avec D13.** Une méthode `@Comptime` peut fournir une valeur (par exemple une configuration parsée depuis une ressource) que le conteneur injecte comme un bean, sans relecture au démarrage. **Instancier des beans au build et embarquer leur état** (à la manière de l'initialisation au build de Quarkus ou de GraalVM native-image) **est hors v1** : trop de risques (ressources ouvertes, état non sérialisable, non-déterminisme).

### D15. Code comptime écrit dans le projet lui-même

Pour aller au bout de la vision, un projet doit pouvoir contenir ses propres extensions comptime en Java, sans les publier. **Recommandé :** un module du projet déclaré comme extension par un autre (`@Extension` avec un nom de module au lieu de coordonnées Maven). Compote le compile en premier grâce à l'ordre multi-module (étape 6), puis le charge comme une extension externe (D6). Pas de script de build exécuté : on reste sur des extensions qui agissent sur la compilation. À faire après l'étape 6.
Fait le 2026-12-22 (pendant l'absence de l'utilisateur, à revoir) : `@Extension("demo.ext")`, une valeur sans `:` qui est un nom de module, désigne un module du projet. `ModuleGraph` en fait une arête d'ordre de build (et de cycle), jamais de module path : le module d'extension n'atteint pas le module path de l'application. Il est chargé, comme une extension Maven, dans une couche fille de celle de Compote, depuis le module path d'exécution pour lequel il a été compilé (ses classes puis ses dépendances). Erreurs : module absent du projet, module qui ne fournit aucune `CompoteExtension`, cycle (un module qui se déclare lui-même, par exemple).

### D16. DÉCIDÉ : Compote impose JPMS

Décidé par l'utilisateur le 2026-12-22. Un projet Compote est fait de modules nommés et se compile, se lance et se teste toujours sur le module path. Il n'y a pas de mode classpath, pas même en échappatoire : la configuration est `module-info.java`, et les `requires` sont ce que Compote vérifie contre les dépendances résolues.

Conséquences assumées :
- Une dépendance sans `module-info` devient un module automatique, nommé par `Automatic-Module-Name` ou, à défaut, par le nom du JAR. Un nom tiré du JAR est instable ; le signaler par un avertissement qui le dit, sans le refuser.
- Deux JAR qui contiennent le même package (split package) ne peuvent pas cohabiter sur le module path. Certaines bibliothèques anciennes sont donc inutilisables telles quelles. Aujourd'hui, c'est javac ou la JVM qui le signale, sans nommer la déclaration `@Dependency` en cause : à vérifier, puis rendre l'erreur aussi précise que celle d'un module fourni deux fois (les deux JAR, le package, les `@Dependency` qui les amènent).
- Pistes écartées pour l'instant, à rouvrir seulement sur un cas réel : fusionner deux JAR en un module (`--patch-module`), ou un module automatique « fourre-tout ».
- Le positionnement est clair : Compote s'adresse aux projets prêts pour JPMS ou qui veulent l'être. C'est à écrire dans la documentation utilisateur.

### D17. DÉCIDÉ : les extensions produisent du bytecode, jamais de proxys

Décidé par l'utilisateur le 2026-12-22, dans la suite de D13 et D14e. Un annotation processor qui génère du source Java ne peut qu'ajouter des classes, pas modifier celles du projet. Pour changer le comportement d'une méthode du projet (le corps d'une méthode `@Comptime` remplacé par `ldc`), il faudrait alors passer par des classes générées qui l'enveloppent : sous-classes, délégués ou proxys, et un code utilisateur écrit pour les appeler. Compote réécrit le bytecode en place (`java.lang.classfile`) : le code du projet reste du Java ordinaire, sans indirection au runtime, et le même projet compilé par javac seul calcule au runtime.

Coût, à traiter sans revenir sur la décision :
- **IDE** : les classes générées (`Beans`, `IndexedClasses`) n'existent qu'après un build ; `build/generated-sources` les donne à l'IDE comme sources qui déclarent leur API, corps qui lèvent une exception (`SourceStubs`, plan `.claude/plans/2026-12-22-intellij.md`).
- **Débogueur** : une méthode `@Comptime` réécrite n'a plus de table de lignes (le `Rewriter` n'en écrit pas). Donner à son `ldc` le numéro de ligne de la déclaration dans le `LineNumberTable`, pour qu'un point d'arrêt et la pile d'appels pointent au bon endroit.
- **Lisibilité** : le listing lisible du conteneur (D14e) reste à écrire. Piste : un `.java` de lecture seule à côté du bytecode, jamais compilé, que l'IDE peut ouvrir à la place du décompilé. À n'écrire que s'il est produit à partir du même modèle que le bytecode, sinon les deux divergeront.

## 4. Points qui gêneraient la compilation incrémentale ou l'intégration IDE

- Le conteneur d'injection est un processor agrégeant sur tout le programme, et même sur plusieurs modules (D14c) : modifier un bean d'un module dépendant impose de régénérer le conteneur du module applicatif. Les index par module limitent ce qui doit être relu.

- Comptime ajoute une dépendance « valeur calculée -> tout ce que la méthode a lu » (classes, ressources, dépendances). Un build incrémental devra la tracer pour savoir quand recalculer. En v1 : recalcul complet à chaque build du module.

- `@Indexed` est un processor agrégeant : sa sortie dépend de toutes les classes du module, donc tout changement impose de régénérer. C'est le cas classique ; à documenter dans l'API d'extension, avec un moyen pour l'extension de se déclarer « isolating » ou « aggregating » plus tard.
- La config dans `module-info.java` impose à un IDE d'avoir `compote.api` sur son module path. Sans intégration, l'IDE souligne les annotations en rouge. Pour Compote lui-même, les `pom.xml` couvrent ce besoin.
- La validation par `TaskListener` doit rester locale à chaque unité de compilation quand c'est possible, et ne rien agréger dans des statiques entre deux `JavacTask`.
- Garder séparés `build/generated-sources` et `build/classes` de chaque module, pour qu'un build incrémental puisse nettoyer module par module.

## 5. Découpage du dépôt

```
compote/
  pom.xml                     parent Maven (bootstrap uniquement)
  compote-api/                annotations + SPI d'extension, zéro dépendance tierce
  compote-core/               lecture config, résolution, compilation, packaging
  compote-cli/                commande `compote`, distribution
  compote-indexed/            extension d'exemple @Indexed
  examples/guava-indexed/     projet d'exemple (Guava + @Indexed)
  bootstrap.sh
  CLAUDE.md
```

Chaque module Compote a son `pom.xml` et son `module-info.java` portant les `@Dependency`. Un test (dans `compote-cli`, qui voit tout le dépôt) parse les `pom.xml` avec `java.xml` et les `module-info.java` avec le lecteur de config de Compote, puis compare les dépendances directes hors scope `test`.

Les tests d'intégration créent de petits projets dans `@TempDir`, appellent l'API de `compote-core` (et le CLI pour quelques cas de bout en bout) et vérifient les sorties ou les messages d'erreur. Ils trouvent `compote.api` via le `CodeSource` d'une de ses classes, ce qui marche en dossier comme en JAR, sur le module path comme sur le classpath.

## 6. Étapes

1. **`compote compile` sans dépendance.** Squelette Maven des quatre modules, lecteur de config (`JavacTask.parse`, positions via `SourcePositions` et `LineMap`), compilation dans une nouvelle `JavacTask`, diagnostics `fichier:ligne: cause`. Tests : compilation OK, erreur de syntaxe, `module-info.java` absent, valeur non littérale.
2. **`@Dependency` et résolution.** Maven Resolver, puis vérification sur le module path (D8). Contrôle de cohérence entre `requires` et dépendances. Tests : Guava se résout et compile, dépendance introuvable. Ajout du test de parité pom/module-info. Reporté de la revue de l'étape 1 : `ModuleCompiler` reçoit une spec de compilation (entrées du module path dont `compote.api`, sources, sorties) au lieu de construire ses entrées ; un collecteur de problèmes tenu par `ProjectBuild` remplace le paramètre `extraProblems` ; une table « annotation -> rôle » quand `@TestDependency` arrive ; réécrire le test qui attend l'avertissement « résolution non implémentée ». Pour D9 : les tests de Compote lisent `java.xml` (test de parité), à exprimer sans drapeaux Maven.
3. **`@Indexed`.** Processor qui génère une classe listant des littéraux `Foo.class`, sans `Class.forName`. Un `TaskListener` d'exemple valide les cibles (classe concrète, non anonyme).
   Choix faits à l'étape 3 : l'index est la classe `<nom du module>.IndexedClasses` (méthode `classes()`, littéraux de classe triés par nom) ; une extension livrée avec Compote est un service `Processor` sur le module path de Compote, actif dans un module qui `requires` le module de l'extension ; le processor installe lui-même son `TaskListener` via `JavacTask.instance(...)`. L'étape 4 remplace ce contrat implicite par une API explicite.
4. **API d'extension.** Extraction de `CompoteExtension` depuis l'étape 3, chargement par `ModuleLayer` (D6), `@Extension`.
   Choix faits à l'étape 4 : `CompoteExtension` a deux méthodes, `annotationModule()` et `install(Compilation)` ; `Compilation` donne le nom du module, la `JavacTask` (listeners, `Trees`) et `addProcessor`, car la tâche n'accepte qu'une liste de processors. Les extensions tierces et leurs dépendances vont dans une `ModuleLayer` fille de celle de Compote ; un module que Compote contient déjà (compote.api par exemple) est pris chez Compote, pour que tous partagent la même interface de service. `ModuleInfoReader` est le seul à valider les déclarations (forme, version, doublons), pour tous les rôles ; une bibliothèque se déclare une seule fois, quel que soit son rôle, et `DependencyResolver` reçoit des racines déjà vérifiées. `compote.core.resolve` est exporté à `compote.cli` seulement, car `ModuleConfig.Declaration` expose `Coordinates`.
   Reporté : une exception levée par une extension (dans `install`, un listener ou un processor) fait échouer la tâche javac sans fichier ni ligne, il faudra la rattacher à la déclaration de l'extension ; avertir quand le module d'annotations d'une extension tierce n'est pas requis ; résoudre les dépendances et les extensions en parallèle (aujourd'hui l'une après l'autre, chacune parallélise ses téléchargements) ; traiter les modules de Compote (compote.api) comme fournis pendant la résolution d'une extension, pour ne pas les télécharger avant de les écarter ; garder la `ModuleLayer` d'une extension pour toute la session de build quand il y aura plusieurs modules (étape 6).
Reporté de la revue de l'étape 2 (à traiter quand l'étape concernée arrive) :
- étape 4 (fait) : coordonnées validées dans `ModuleInfoReader` et table « annotation -> rôle » (`@TestDependency` s'y ajoutera à l'étape 8). Les modules d'extension n'entrent plus dans le `ModulePath` depuis le découpage en deux modules ; seuls les modules d'annotations livrés y entrent, comme compote.api.
- étape 5 (fait au découpage en packages du 2026-12-22) : `Parallel`, `Memo` et `FileTrees` sont dans `compote.core.internal`, pour toute I/O concurrente (copie des ressources, processus).
- étape 6 : une unité « module » extraite de `ProjectBuild` ; `ArtifactStore` et `PomResolver` partagés par toute la session de build ; un `Problems` par module pour que les modules indépendants continuent ; décider comment se règlent deux déclarations directes contradictoires venant de deux modules ; ne plus mémoriser les échecs d'I/O une fois le store partagé.
- étape 8 : rôle « test » des racines dans le même graphe que le main, pour que test et main aient les mêmes versions.
- plus tard : release cible passée au résolveur (activation des profils) plutôt que la constante globale ; cache de la résolution dans `build/` ; dépendance de management copiée par POM effectif (mémoire sur les gros BOM) ; nombre de connexions par hôte (8 aujourd'hui, 16 à 32 possible avec HTTP/2, question de politesse envers Maven Central).

4 bis. **Comptime.** Premier lot fait le 2026-12-22 : les deux formes ; primitifs, boîtes, `String`, `Class`, constantes d'enum et tableaux de ceux-ci (`ConstantDynamic` par une méthode de bootstrap privée ajoutée à la classe hôte). Le SPI gagne `Compilation.whenCompiled(Consumer<CompiledModule>)` : une extension agit sur les `.class` une fois javac réussi ; le comptime passe par là (son processor connaît les classes concernées, le cœur ne lit aucun `.class` et ne sait rien de l'évaluateur), et les extensions tierces (D15) en profiteront. Second lot fait le 2026-12-22 : `List`, `Set`, `Map` (embarqués immuables ; éléments d'ensemble et clés émis dans un ordre canonique, pour des `.class` reproductibles malgré l'ordre aléatoire de `Set.of`) et records ; tableaux de primitifs de toute taille (encodés en constantes `String`, décodés par `ByteBuffer`) ; accès de la classe hôte à chaque classe embarquée vérifié au build ; erreurs rattachées à la ligne de la déclaration (positions venues du processor). Troisième lot fait le 2026-12-22 : plus de limite de 64 Ko de code par méthode. Le Rewriter borne par excès le code de chaque partie de valeur ; une partie trop grosse est construite par une méthode privée à elle, et un grand tableau est rempli par plusieurs (au plus 32 Ko de code chacune). Les éléments `null` et `false` ne sont pas stockés. Reste la limite du format : 65535 constantes par classe (environ 32 000 chaînes distinctes), signalée clairement au build.
   Plan d'origine : `@Comptime`, validation dans le processor, évaluation isolée, swap du corps de méthode (D13). Tests (pour chacune des deux formes) : valeur présente dans le bytecode, calcul absent du binaire, initialiseur de champ non supporté, classe exécutable sans `compote.api`, méthode non statique ou avec paramètres, même instance renvoyée à chaque appel, type de retour non supporté, méthode comptime qui lève une exception (erreur avec fichier et ligne), même projet compilé par javac seul (calcul au runtime).
5. **`run` et `package`.** Copie des ressources (dont `META-INF/services`), JAR reproductible (D10), `@MainClass` ou détection, distribution en dossier (D11).
   Premier lot fait le 2026-12-22 : ressources copiées dans `build/classes` avant javac (un calcul comptime peut les lire) ; `compote package` écrit `build/<module>.jar` (entrées triées, répertoires explicites, horodatage 1980-02-01 ou `SOURCE_DATE_EPOCH`, manifeste écrit à la main avec `Main-Class`, `ModuleMainClass` et `ModulePackages` ajoutés au `module-info.class`, paquets de ressources compris) ; `compote run -- args` lance `java --module-path ... -m module/Main` sur les flux de Compote et rend son code de sortie ; classe principale : `@MainClass` (vérifiée) ou la seule classe ayant une méthode `main` statique et non privée (`main(String[])` ou `main()`, comme le lanceur du JDK 25), repérée par un `TaskListener` après `ANALYZE`. Un `META-INF/MANIFEST.MF` dans les ressources est refusé. Second lot fait le 2026-12-22 : `compote dist` écrit `build/dist/` à côté du module principal (`lib/` avec son JAR, ceux des modules du projet qu'il requiert et de ses dépendances, sans fusion ; `bin/<module>`, script `java --module-path lib -m module/Main` qui lit `JAVA_OPTS`). Reste : options JVM de `run`, `jlink` quand toutes les dépendances sont des modules explicites.
6. **Multi-module.** Détection (D4), tri topologique, cycles, une tâche par module (D5).
   Fait le 2026-12-22 (choix pris pendant l'absence de l'utilisateur, à revoir) : `compote.core.project` (`ModuleGraph`, `ModuleBuilder`), une `ArtifactStore` pour tout le build. Un module est compilé et lancé avec les modules du projet qu'il requiert, directement ou non ; leurs `@Dependency` sont résolues avec les siennes dans un seul graphe, comme racines indirectes : ses propres déclarations gardent leur version, sinon la plus haute gagne (règle D8). Un seul `DependencyResolver` pour tout le build (chaque POM lu une fois). Un module du projet remplace le module livré du même nom (compote.api quand Compote se construit). `examples/` est exclu de la détection depuis la racine : les exemples sont des projets à part. `run` dans un projet de plusieurs modules prend le seul module qui a une classe principale, ou `--module`. La détection de la classe principale suit le lanceur du JDK 25 (`main` statique non privée, avec ou sans `String[]`). Le premier module en échec arrête le build (pas encore de `Problems` par module).
6 bis. **Injection comptime** (D14). D'abord dans un seul module, puis entre modules avec les index. Tests : graphe valide compilé et lancé, dépendance non satisfaite, ambiguïté, cycle, bean d'un package non exporté. Ensuite, extensions locales au projet (D15).
   Premier lot fait le 2026-12-22 (pendant l'absence de l'utilisateur, à revoir) : extension livrée `compote-inject`, active dans tout module qui requiert `jakarta.inject` (le module d'annotations vient des dépendances du projet, Compote ne le livre pas). Le processor résout au round 1 les beans du module : classes `@Singleton` ou à constructeur `@Inject`, injection par constructeur, paramètres de type bean ou `Provider<T>`, qualifiers (`@Named` et annotations `@Qualifier`, comparés à l'identique), correspondance par `Types.isAssignable` (donc génériques compris). Erreurs à l'élément : bean manquant ou ambigu, cycle de constructeurs (chemin complet, un `Provider` le casse), injection par champ ou méthode, portée autre que singleton, classe non publique, abstraite ou générique, constructeur non public. Le conteneur `<module>.Beans` est écrit en bytecode : une méthode privée `bean$i` par bean (`new` avec ses dépendances ; un singleton est créé par l'initialisation d'une classe holder imbriquée `Beans$Singleton<i>`, nestmate du conteneur : paresseux, unique et sans verrou une fois créé, plutôt qu'un ordre topologique au chargement), un `Provider` est une lambda (`invokedynamic` vers `bean$j`), `public static <T> T get(Class<T>)` répond aux types qu'un seul bean sans qualifier implémente. Un `TaskListener` vérifie après `ANALYZE` chaque `Beans.get(X.class)` : un bean absent ou ambigu est une erreur de compilation, pas une exception au runtime. L'exemple `rest-server` crée ses services par le conteneur, sans réflexion. Second lot, le même jour : une méthode publique et statique annotée `@Singleton` est une fabrique (D14b ; marqueur à revoir : `@Singleton` fait à la fois office de portée et de marqueur, donc pas de fabrique « dépendante ». L'alternative est une annotation dédiée, `@Provides` dans compote.api, avec la portée en plus ; la fabrique peut être déclarée sur le type qu'elle rend, comme `Catalog.load()`) ; ses paramètres sont des points d'injection, et son résultat est un bean singleton de son type de retour. Avec `@Comptime`, la valeur est calculée au build, embarquée par `ldc`, puis injectée (D14d) : le catalogue de `rest-server` est un tel bean. Reste : beans des autres modules (D14c), listing lisible du conteneur (D14e).
7. **`bootstrap.sh`.** Stages 1 à 3, `cmp` des JAR des stages 2 et 3, échec explicite en cas de différence.
   Fait le 2026-12-22 : Compote se construit lui-même (6 modules, environ 1 s) et les JAR des stages 2 et 3 sont identiques octet pour octet.

Exemples (2026-12-22, pendant l'absence de l'utilisateur) : `examples/guava-indexed` (Guava, `@Indexed`, `@Comptime`) et `examples/rest-server` (Helidon SE 4.5.8, services `@Indexed`, catalogue CSV analysé au build). Helidon 27 est compilé pour Java 27 (classes en version 71), inutilisable sur JDK 25 : le message d'erreur donne désormais la cause. La résolution de Quarkus 4 a demandé une interpolation paresseuse (`${maven.version}` dans des BOM). Analyse d'une intégration avec Quarkus : `.claude/plans/2026-12-22-quarkus.md`.
8. **`compote test`** avec JUnit (D9), puis un plan pour retirer Maven.
   Premier lot fait le 2026-12-22 (pendant l'absence de l'utilisateur, à revoir ; D9 tranché provisoirement selon la lecture recommandée, `--add-opens` limité aux packages de test vers `org.junit.platform.commons`, qu'une sonde a montré nécessaire pour des tests à visibilité de package) : `@TestDependency` (compote.api, rôle de plus dans la table de `ModuleInfoReader`). `src/test/java` est compilé dans le module (`--patch-module`) vers `build/test-classes`, ressources de test copiées d'abord, sans extension active. Les dépendances de test sont résolues avec les `@Dependency` du module dans un seul graphe, ce qui donne les mêmes versions qu'au build, et les racines indirectes des modules amont s'y ajoutent. Les tests tournent dans une JVM à part, par le lanceur console de JUnit, ajouté à la version du `junit-platform-engine` résolu sauf déclaration explicite. `compote test` échoue si un module échoue. Pas de moteur de test : erreur à la déclaration. L'exemple `guava-indexed` a des tests. Second lot, le même jour : un `@TestDependency` peut nommer un module du projet (les tests tournent avec lui et les modules qu'il requiert) ou un module du JDK que le module ne requiert pas (`java.xml` pour les tests de la CLI). Les tests sont construits une fois tous les modules construits, ce qui évite de faux cycles, et tournent dans le dossier du module, comme avec surefire. `bin/compote test` fait tourner les tests de Compote lui-même : 98 + 10 tests, environ 20 s. Reste : filtrer les tests à lancer, rapport XML, JVM de test en parallèle, puis retirer Maven (il ne sert plus qu'au stage 1 du bootstrap et aux IDE).

À chaque étape : coder, lancer `mvn verify` (puis Compote quand ce sera possible), résumer, et s'arrêter pour relecture. `CLAUDE.md` est créé à l'étape 1 et tenu à jour ensuite.
