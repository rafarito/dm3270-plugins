# dm3270 Plugins

This repository contains a collection of plugins for the **dm3270** mainframe terminal emulator. These plugins are designed to automate interactions, manipulate screens, and extract information from the terminal sessions.

## Project Structure

Each plugin resides in its own directory, and each is a Maven module listed in the root
`pom.xml`. There are **six**:

| Plugin | What it does | Tests |
|---|---|---:|
| **DownloadDataset** | Reads an ISPF EDIT session page by page and reassembles the dataset locally | 4 |
| **UploadDataset** | Sends a local file back into an ISPF EDIT session, block by block | 3 |
| **ShowDataset** | Captures and displays mainframe dataset information | 3 |
| **ShowFields** | Shows and debugs screen fields (includes debugging stages and tables) | 0 |
| **FanLogon** | Automates the logon process to a TSO/ISPF session (configured for "FanDeZhi" environments) | 2 |
| **FanLogoff** | Automates the logoff process | 2 |

Each directory contains a `src` folder with the Java source code for the plugin, following the
`com.bytezone.plugins` package structure, and a `test` folder where there are tests.

**`Document.java`, `DocumentPage.java` and `ScreenBuilder.java` are duplicated across modules
on purpose.** Each plugin is independent and implements the same idea in a different way. Do
not extract a shared module — see the notes at the end of this file.

## Dependencies

The plugins depend on the core `dm3270` emulator classes, and on JavaFX for alerts and stages.

`maven.compiler.release` is **21**, so build with JDK 21 or newer. JavaFX arrives as a
transitive Maven dependency of `dm3270` — you do **not** need a JDK that bundles it, and the
older advice in this file about using JDK 8 no longer applies.

The recommended way to get the `dm3270` classes is to build them from the sibling checkout, as
described below. The fat JAR that older versions of this file pointed at,
`dm3270-1.0.0-SNAPSHOT-all.jar`, is **not committed** — `*.jar` is in `.gitignore`. Download it
from the dm3270 releases page if you want the manual route.

## Build with Maven (recommended)

The repository is a Maven multi-module project — one module per plugin. It needs the
`dm3270` artifact in your local repository first:

```bash
# once, from the dm3270 checkout
mvn install -DskipTests

# then, from this repository
mvn package        # builds DownloadDataset/target/DownloadDataset.jar and friends
mvn test           # runs the unit tests
```

If you only have the released fat JAR (and not the `dm3270` sources), install it under the
coordinates the poms expect:

```bash
mvn install:install-file -Dfile=dm3270-1.0.0-SNAPSHOT-all.jar \
    -DgroupId=com.bytezone -DartifactId=dm3270 -Dversion=1.0.0-SNAPSHOT -Dpackaging=jar
```

See [TESTING.md](../dm3270/TESTING.md) in the `dm3270` repository for the module map and
the test strategy covering both projects.

## How to Build a Plugin manually

The manual route below still works and needs no Maven. To build a plugin, you must compile
its `.java` files using the `dm3270` JAR file in your classpath, and then package the
resulting `.class` files into a `.jar` archive.

Here is a step-by-step example of how to build the `ShowFields` plugin using standard `javac` and `jar` tools from the command line:

### 1. Compile the source code

Navigate to the root directory of this repository and run `javac`, setting the classpath (`-cp`) to include the `dm3270` jar file. Output the compiled classes to an `out` directory inside the plugin's folder.

```bash
# Create an output directory for the compiled classes
mkdir -p ShowFields/out

# Compile the java files
javac -cp "dm3270-1.0.0-SNAPSHOT-all.jar" -d ShowFields/out ShowFields/src/com/bytezone/plugins/*.java
```

*(Note: If you are using Java 11 or higher, you may need to add JavaFX to the module path during compilation: `--module-path /path/to/javafx/lib --add-modules javafx.controls`)*

### 2. Package the Plugin into a JAR

Once compiled, use the `jar` command to create the plugin JAR file:

```bash
# Package the contents of the 'out' directory into a .jar file
jar cvf ShowFields.jar -C ShowFields/out .
```

This will create `ShowFields.jar` in the current directory.

### 3. Install the Plugin

To use the plugin, place the generated `.jar` file (e.g., `ShowFields.jar`) into the appropriate `plugins` directory of your `dm3270` emulator installation, or load it according to the emulator's instructions.

## Notes for anyone changing these plugins

* **The duplication between modules is intentional.** `Document.java`, `DocumentPage.java` and
  `ScreenBuilder.java` exist in more than one module and diverge on purpose: each plugin is
  independent and already implements the same idea differently. Do not extract a common module.
* **The plugin API must stay backwards compatible.** Third-party JARs already compiled against
  `Plugin` have to keep loading. Plugins may import only `application.Parameters`,
  `commands.AIDCommand`, `plugins.*` and `utilities.WindowSaver` from `dm3270` — never
  `display` or `screen`.
* **CI builds `dm3270` from source**, using the same branch name when it exists there and
  falling back to `main` when it does not. An API change in `dm3270` therefore breaks this
  build immediately, which is the point.
* **`UploadDataset` is not published by `release.yml`.** The release job loops over five
  plugins and omits it, even though it is the module with the best test coverage here. This is
  a known, deliberately unfixed defect — item 8 of `BACKLOG-DEFEITOS.md` in the `dm3270`
  repository.
* The `dm3270` repository is being refactored on the `refactor/solid-architecture` branch, and
  this repository tracks a branch of the same name. The full context lives in `CLAUDE.md` and
  `RELATORIO-REFATORACAO.md` over there; both are deliberately **not versioned**, so ask for
  them rather than looking for them in a checkout.
