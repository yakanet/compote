# Aller plus loin avec le concept de compilateur

Note du 2026-12-22, écrite pendant l'absence de l'utilisateur. Rien n'est décidé : ce sont des pistes,
classées, avec ce que chacune demanderait. État de départ : Compote compile, résout, package et
distribue ; il se construit lui-même. Trois extensions tournent dans javac : `@Indexed`, `@Comptime`
et l'injection jakarta.inject. Un projet peut aussi écrire ses propres extensions dans un de ses
modules (D15).

## Le fil conducteur

Chaque piste suit le même schéma, celui des trois extensions déjà faites :

1. lire le programme avec `javax.lang.model` et `com.sun.source`, dans javac ;
2. signaler toute incohérence comme une erreur de compilation, avec le fichier et la ligne ;
3. produire du bytecode (API ClassFile) qui remplace un travail fait d'habitude au démarrage :
   réflexion, scan du class path, parsing.

Une piste vaut d'être suivie quand elle déplace une erreur du runtime vers la compilation, ou
qu'elle retire du travail au démarrage.

## Pistes à court terme (quelques heures chacune)

### 1. Accesseurs typés dans le conteneur d'injection

Aujourd'hui, `Beans.get(BookService.class)` est vérifié à la compilation par un `TaskListener`
(`LookupValidator`). Variante : générer en plus `Beans.bookService()` pour chaque type qu'un seul
bean implémente. javac vérifie alors l'appel sans aide, et l'IDE le complète.
- Coût : choisir une règle de nommage (nom simple en camelCase, qualifié en cas de collision).
- On garde `get(Class)` pour les recherches dynamiques, comme `Server.services`.

### 2. Valeurs `@Comptime` injectées comme beans (D14d), fait le 2026-12-22

Une méthode `@Comptime static Catalog catalog()` deviendrait un bean singleton : la valeur est
calculée au build, embarquée par `ldc`, et injectée sans rien relire au démarrage.
- Il faut que le processor d'injection reconnaisse les méthodes `@Comptime` sans paramètre comme
  des fabriques.
- Le conteneur appelle simplement la méthode réécrite.
- L'exemple `rest-server` s'y prête : `BookService(Catalog catalog)`.

### 3. Méthodes de fabrique (D14b), fait le 2026-12-22

Des méthodes statiques annotées dans une classe de configuration fournissent des beans de types
qu'on ne contrôle pas, par exemple un `HttpClient` du JDK. C'est le complément naturel de la
piste 2, avec le même code de génération.

### 4. Beans répartis entre les modules du projet (D14c)

Le processor du module principal lit les beans des modules qu'il requiert par `javax.lang.model`.
Une sonde a montré que seuls les packages exportés sont visibles, ce qui donne la règle
d'erreur : un bean dans un package non exporté produit un message qui dit quel `exports` ajouter.

## Pistes à moyen terme (une journée ou plus)

### 5. Sérialisation JSON des records, générée au build

`@Json record Book(...)` déclencherait la génération de `BookJson.write(Book, Appendable)` et
`read`, en bytecode, sans réflexion.
- Les erreurs (type non supporté, cycle de records) tombent à la compilation.
- L'exemple REST supprimerait son `toJson` écrit à la main.
- Même famille que les codecs générés de Micronaut Serde ou d'avaje-jsonb.

### 6. Routes HTTP compilées

Des méthodes annotées `@Get("/books/{id}")` dont les paramètres de chemin sont vérifiés contre le
gabarit à la compilation : un `{id}` sans paramètre `id` est une erreur. Le routage serait
généré pour Helidon SE, sans réflexion. Cette piste dépend d'un serveur : c'est une extension
tierce, pas une extension livrée.

### 7. Vérifications de littéraux

Un `TaskListener` vérifie, dans le code de l'utilisateur, les littéraux que le JDK interprète au
runtime :
- `Pattern.compile("...")` : la regex est compilée au build et l'erreur est donnée à la ligne. On
  pourrait même embarquer le `Pattern`, mais il n'est pas une constante : cela supposerait une
  fabrique paresseuse ;
- `String.format` et `formatted` : nombre et types des arguments ;
- `LocalDate.parse("...")`, `URI.create("...")`.

Avec D15, un projet peut écrire ses propres règles de ce genre, à la manière d'ArchUnit ou
d'Error Prone, dans un module à lui.

### 8. Configuration typée liée au build

Un `record` décrit la configuration. Un fichier `src/main/resources/application.properties` est
lu et validé au build : clé inconnue, valeur mal typée ou clé obligatoire absente sont des
erreurs qui donnent la ligne du fichier de propriétés. La valeur par défaut est embarquée par
`@Comptime`. Au runtime, seules les surcharges (variables d'environnement) sont lues. C'est le
`@ConfigMapping` de Quarkus, déplacé dans javac.

## Pistes d'outillage

### 9. `compote test` (étape 8 du plan)

C'est la dernière dépendance à Maven pour développer Compote. La question des `--add-opens` pour
la JVM de test est toujours ouverte (D9).

### 10. Build incrémental et cache

Les sorties sont reproductibles, donc un module dont les entrées n'ont pas changé peut être sauté.
Les entrées sont `module-info.java`, les sources, les ressources, les JAR résolus, les modules
amont et la version de Compote. On peut les hacher dans `build/.compote-state`. Le gain est fort
sur un projet de plusieurs modules, et le risque faible grâce à la reproductibilité vérifiée par
`bootstrap.sh`.

### 11. `jlink` et image native

Une fois la réflexion retirée (index, conteneur, valeurs comptime), une application dont toutes
les dépendances sont des modules explicites peut passer par `jlink`, avec une petite image et un
démarrage rapide. L'exemple `rest-server` est un bon candidat : ses 35 dépendances Helidon sont des
modules. GraalVM native-image n'aurait presque plus de configuration de réflexion à recevoir.

### 12. Les IDE

C'est le vrai risque de l'approche. `Beans`, `IndexedClasses` et `BuildInfo` sont produits dans
javac par les processors de Compote. Un IDE qui ne les lance pas ne voit pas ces classes et
souligne leurs usages. Pistes :
- exposer un `--processor-path` équivalent pour l'IDE ;
- écrire un `.classpath` ou un `.iml` ;
- un mode `compote ide` qui génère la configuration d'annotation processing d'IntelliJ.

À explorer avant de multiplier les classes générées.

## Recommandation

Dans l'ordre :
- 2 et 3 (faits le 2026-12-22) : la vision « CDI calculé au comptime » prend tout son sens quand
  des valeurs comptime deviennent des beans ;
- puis 9 : retirer Maven ;
- puis 10 : le confort au quotidien ;
- 5 et 8 font de bons exemples de ce qu'un compilateur extensible apporte. La piste 12 doit être
  traitée avant de les livrer.
