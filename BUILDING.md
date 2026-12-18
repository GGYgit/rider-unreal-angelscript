# Building from Source

## Prerequisites

- Java 21 for Gradle and Rider frontend compilation.
- Node.js 20 or newer and npm for bundling and the Node test runner.
- .NET SDK 8 and the dependencies restored by the solution. The backend projects target .NET Framework 4.7.2.
- Git with submodule support.

The configured SDK baseline is Rider 2025.2.5. Keep `productVersion` in `gradle.properties` and `SdkVersion` in `src/dotnet/Plugin.props` aligned when changing it. Native navigation has also been exercised in Rider 2026.2.1 on Windows; that does not establish compatibility with every newer Rider SDK.

## Initial Setup

Clone this fork with its pinned submodule:

```sh
git clone --recurse-submodules https://github.com/GGYgit/rider-unreal-angelscript.git
cd rider-unreal-angelscript
cp gradle.properties.template gradle.properties
```

In PowerShell, use `Copy-Item gradle.properties.template gradle.properties` for the final command. For an existing checkout, initialize the submodule with `git submodule update --init --recursive`.

Edit the ignored `gradle.properties`: set `org.gradle.java.home` to your Java 21 installation, or remove that property and use `JAVA_HOME`. The template's Java path is an example, not a portable default. Choose `pluginVersion` and `buildConfiguration` as needed; `9999.0.0` is a development version placeholder. Do not commit local installation paths or publishing credentials.

Commands below run from the repository root. On Windows PowerShell, replace `./gradlew` with `.\gradlew.bat`. Initial builds need network access to restore Gradle, Rider, NuGet, and npm dependencies; use `--offline` only after the required Gradle artifacts are cached.

## Build and Install

Build all components and the distribution:

```sh
./gradlew buildPlugin -PpluginVersion=0.9.13
```

The build installs npm dependencies, bundles the LSP and debug adapter, generates the parser and RD model, compiles the Kotlin and .NET components, and assembles the plugin. The ZIP is written to `build/distributions/` and copied to `output/` as `Scriptacus.RiderUnrealAngelscript-<version>.zip`.

Install that ZIP through Rider **Settings → Plugins → Install Plugin from Disk**, then restart Rider. The version is supplied by Gradle; the source `plugin.xml` is patched during the build.

For development, launch a separate Rider sandbox:

```sh
./gradlew runIde
```

`scripts/package-local.ps1` is an optional Windows packager for already-built artifacts. It reads a versioned composed JAR and Rider backend DLL/PDB, checks the JAR manifest, and refuses to overwrite an existing ZIP. Select the backend build with `-Configuration Debug` or `-Configuration Release`; the default is `Debug`. It does not build or test those artifacts. Prefer `buildPlugin` for a complete build.

## Component Tasks

| Task | Purpose |
| --- | --- |
| `./gradlew buildLsp` | Install npm dependencies and bundle LSP/DAP directly from the submodule's TypeScript sources. |
| `./gradlew :protocol:rdgen` | Regenerate the Kotlin/C# solution protocol from `protocol/src/main/kotlin/model/rider/`. |
| `./gradlew compileKotlin` | Compile the frontend, including parser and protocol generation dependencies. |
| `./gradlew compileDotNet` | Restore and build the backend solution, including protocol generation. |
| `./gradlew generateAngelScriptParser` | Regenerate parser/PSI sources; also depends on lexer generation. |
| `./gradlew generateAngelScriptLexer` | Regenerate the lexer. |

After npm dependencies are installed, `npm run bundle:lsp`, `npm run bundle:dap`, and `npm run bundle` provide direct bundling commands. There is no separate `compileThirdPartyLsp` task: esbuild consumes the TypeScript source directly.

## Tests

Run the LSP metadata and bundled-server tests:

```sh
./gradlew buildLsp
npm test
```

`buildLsp` installs the required npm dependencies. Alternatively, install them with `npm ci` and `npm --prefix third-party/vscode-unreal-angelscript ci`. `npm test` first rebuilds the LSP bundle, then runs metadata and bundled-server tests. Those tests use a synthetic AS project and a mock Unreal TCP endpoint on a temporary port; they do not require a running Unreal Editor.

Run the focused Kotlin navigation and file tree tests with the standard Gradle task:

```sh
./gradlew test --tests "com.scriptacus.riderunrealangelscript.navigation.*" --tests "com.scriptacus.riderunrealangelscript.toolwindow.*"
```

These tests cover native identity routing, overload candidates, cache expiry, declaration-to-usage routing, and navigation targets that remain side-effect free during inspection. The bundled-server tests additionally cover cross-file AS references, shadowed locals, declaration filtering, cancellation, and edits in other files. They do not exercise actual mouse/keymap dispatch.

Run the broader test suites:

```sh
./gradlew test testDotNet
```

The existing Gradle configuration excludes formatter and folding tests that need full Rider infrastructure. See [src/test/README.md](src/test/README.md) for parser fixtures. For real solution-protocol and C++ index tests, use the separate fixture and instructions in [src/test/native-navigation/README.md](src/test/native-navigation/README.md). Those tests require Rider and are not part of the plain JUnit command. Do not package their startup probe in a release plugin.

For UI acceptance, verify Ctrl-hover leaves the editor in place, then exercise Go to Declaration through Ctrl+click, middle click, and the configured keyboard shortcut. On AS declarations, check zero, one and multiple usages, the native popup and Find Usages window. On references, check declaration navigation, overload selection and navigation history. The plugin uses Rider's existing actions and does not change key bindings.

The standard focused Gradle task passes 24 navigation tests from an ASCII-path copy of the current sources, with generation, compilation, instrumentation, and test tasks enabled. The Node suite passes 72 tests. Earlier native-navigation validation passed 30 real RD→C++ checks in Rider 2026.2.1. This validates the focused navigation suite, not the complete `test testDotNet` suite. Actual mouse navigation remains a separate UI acceptance check.

## Troubleshooting

- **Java not found or invalid Java home:** check `JAVA_HOME` and the local `org.gradle.java.home` property. Java 21 is required.
- **Missing language-server sources:** run `git submodule update --init --recursive` and rebuild.
- **npm not found:** ensure `node --version` and `npm --version` work. Gradle also accepts the `npm.executable` property or `NPM_EXECUTABLE` environment variable.
- **Dependency resolution fails offline:** retry with network access and without `--offline`. Do not bypass generation or compilation tasks to create a release from stale artifacts.
- **Compiled test classes cannot be found on Windows:** with Gradle 8.13 and JBR 21 on a non-UTF-8 system code page, the Java launcher can decode the UTF-8 worker argument file incorrectly when classpath entries contain non-ASCII characters. Use ASCII paths for the checkout and Gradle cache, then run the same standard test task. This does not require disabling instrumentation or changing the tests.
- **.NET restore/build fails:** check `dotnet --info`, NuGet access, and the configured SDK versions. Windows is the environment used for the native navigation integration checks.
- **Parser expectations change:** regenerate the parser and review the affected fixtures before updating expected output.

See [CONTRIBUTING.md](CONTRIBUTING.md) for source-change guidelines and [LOCAL_FIXES.zh-CN.md](LOCAL_FIXES.zh-CN.md) for the current navigation behavior and limitations in Chinese.
