# Contributing to Rider Unreal Angelscript

Thank you for your interest in contributing! This document provides guidelines and instructions for developing and contributing to this plugin.

## Development Setup

### Prerequisites

Before you begin, ensure you have the following installed:

- **Java 21** - [Download from Adoptium](https://adoptium.net/)
- **Node.js 20 or newer** - [Download from nodejs.org](https://nodejs.org/)
- **.NET SDK 8** - [Download from Microsoft](https://dotnet.microsoft.com/download)
- **JetBrains Rider 2025.2 or newer** - For testing; the configured build SDK is 2025.2.5

See [BUILDING.md](BUILDING.md) for the supported build commands and the distinction between compilation, unit tests, native integration tests, and UI acceptance.

### Initial Setup

1. **Clone the repository**:
   ```bash
   git clone --recurse-submodules https://github.com/GGYgit/rider-unreal-angelscript.git
   cd rider-unreal-angelscript
   ```

2. **Configure build properties**:
   ```bash
   cp gradle.properties.template gradle.properties
   ```

   Edit the ignored `gradle.properties` and set `org.gradle.java.home` to your Java 21 installation path, or remove it and use `JAVA_HOME`:
   - Example (Windows): `C:/Program Files/Java/jdk-21`
   - Example (macOS): `/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home`
   - Example (Linux): `/usr/lib/jvm/java-21-openjdk`

   The template's `9999.0.0` version is for development. Choose a version in local properties or with `-PpluginVersion=...`; do not commit machine-specific paths. On Windows PowerShell, use `Copy-Item` to copy the template and `.\gradlew.bat` for Gradle commands.

3. **Build the plugin**:
   ```bash
   ./gradlew buildPlugin
   ```

## Project Structure

The plugin is a hybrid multi-platform project with three main components:

### 1. Kotlin/IntelliJ Platform (`src/rider/main/kotlin`)

The IDE integration layer providing:
- Language file type registration
- LSP client integration via lsp4ij
- Syntax highlighting and semantic token mapping
- Parser and lexer definitions

**Key files:**
- `AngelScriptFileType.kt` - File type registration
- `AngelScriptLanguage.kt` - Language definition
- `AngelScriptConnectionProvider.kt` - LSP server connection management
- `AngelScriptSemanticTokensColorsProvider.kt` - Syntax highlighting

### 2. .NET/ReSharper (`src/dotnet`)

Backend support for ReSharper and Rider:
- Zone definitions for ReSharper component system
- Built as separate .NET assemblies
- Native C++ symbol lookup using Rider's index and declaration ranges

**Key files:**
- `IAngelscriptRiderPluginZone.cs` - ReSharper zone definition
- `CppNativeSymbolResolver.cs` - Exact native identities, overloads, and function-library namespace mapping
- `AngelScriptNativeNavigationHost.cs` - Side-effect-free solution RD query endpoint
- `*.csproj` - Project files for each .NET component

The shared protocol lives in `protocol/src/main/kotlin/model/rider/`. Regenerate it with `./gradlew :protocol:rdgen`; do not manually edit its generated Kotlin/C# models.

### 3. Language Server (`third-party/vscode-unreal-angelscript`)

External LSP server bundled from the vscode-unreal-angelscript extension:
- TypeScript/JavaScript language server
- Bundled to single JS file via esbuild
- Modified for stdio communication

## Development Workflow

### Building Components

**Build everything:**
```bash
./gradlew buildPlugin
```

**Build only .NET components:**
```bash
./gradlew compileDotNet
```

**Bundle LSP server:**
```bash
npm run bundle
```

**Generate parser/lexer from grammar:**
```bash
./gradlew generateAngelScriptParser generateAngelScriptLexer
```

### Running and Testing

**Launch Rider with the plugin in a sandbox:**
```bash
./gradlew runIde
```

**Run Kotlin tests:**
```bash
./gradlew test
```

**Run focused navigation tests:**

```bash
./gradlew test --tests "com.scriptacus.riderunrealangelscript.navigation.*"
```

**Run LSP navigation tests:**

```bash
./gradlew buildLsp
npm test
```

`buildLsp` installs npm dependencies; `npm test` rebuilds the LSP bundle before testing. The Node tests use a mock Unreal connection. Real RD→C++ checks require the isolated Rider fixture described in [src/test/native-navigation/README.md](src/test/native-navigation/README.md); they are not run by the plain Kotlin test task. Keep the test probe out of production plugins. Record the exact tests run and their results rather than treating a successful build as test completion.

**Run .NET tests:**
```bash
./gradlew testDotNet
```
Or directly:
```bash
dotnet test Scriptacus.RiderUnrealAngelscript.sln
```

### Native Navigation Changes

AS definitions take precedence over C++ targets. Native metadata must preserve the declaring owner, exported name, symbol kind, and all unresolved overload candidates. Do not turn a failed semantic lookup into a guessed text match.

Target resolution and presentation must remain free of navigation side effects. Ctrl-hover must not open a file; actual navigation belongs to Rider's existing Go to Declaration actions. Do not add mouse listeners or change key bindings to implement cross-language navigation. Verify Ctrl+click, middle click, the configured keyboard action, candidate selection, and Back/Forward separately in a Rider sandbox.

Namespace aliases currently follow the default AngelScript function-library rules. The resolver checks inheritance from `UBlueprintFunctionLibrary` and validates static function declarations; it does not infer a library from its name alone. It handles `UBlueprint`/`UKismet` prefixes and the `BlueprintFunctionLibrary`, `BlueprintLibrary`, `FunctionLibrary`, `Statics`, and `Library` suffixes. Custom namespace `ScriptName` metadata and custom stripping configurations are not supported yet. Keep those limits explicit when changing the resolver or documenting behavior.

Preserve the LSP restart behavior: provide complete settings and resend them when a server enters `ServerStatus.started`. The project-scoped keep-alive lease and Unreal reconnect behavior are part of normal operation, not test infrastructure.

### Grammar Changes

If you modify the grammar files, you must regenerate the parser and lexer:

1. **Edit grammar files:**
   - `src/main/bnf/AngelScript.bnf` - Parser grammar (Grammar-Kit format)
   - `src/main/jflex/AngelScript.flex` - Lexer specification (JFlex format)

2. **Regenerate parser/lexer:**
   ```bash
   ./gradlew generateAngelScriptParser generateAngelScriptLexer
   ```

3. **Generated files** (do not edit manually):
   - `src/main/gen/com/scriptacus/riderunrealangelscript/lang/parser/`
   - `src/main/gen/com/scriptacus/riderunrealangelscript/lang/psi/`
   - `src/main/gen/com/scriptacus/riderunrealangelscript/lang/lexer/`

### LSP Server Changes

The bundled language server and debug adapter are built directly from TypeScript in the pinned `third-party/vscode-unreal-angelscript` submodule, based on [vscode-unreal-angelscript](https://github.com/Hazelight/vscode-unreal-angelscript). Rider adapters live in the repository's `scripts/` directory. Updating the pinned submodule requires reviewing those adapters and regenerating the bundles.

#### Patching Strategy

The build scripts (`scripts/bundle-lsp.js` and `scripts/bundle-dap.js`) apply source transforms before bundling and compatibility patches to the generated JavaScript:

**LSP Server Patching** (`scripts/bundle-lsp.js`):
- **Native metadata**: Injects request handlers importing `scripts/lsp-cpp-navigation.ts` before esbuild resolves and flattens modules.
- **Property write access**: Adds the parser's write flag at three verified member-access sites so metadata can distinguish getters and setters. If the expected sites change, bundling fails for review.
- **Stdio communication**: Replaces IPC readers/writers with stdin/stdout streams.
- **Unreal connection**: Supplies the default port and initial connection attempt; Rider sends the complete configured settings on each server start.

**Debug Adapter Patching** (`scripts/bundle-dap.js`):
- **VSCode API Stubbing**: Same as LSP server
- **Unreal Engine Compatibility**: Injects `unreal.setDataBreakpoints([])` during initialization to match VSCode's DAP client behavior
- **Why needed**: Unreal Engine expects this message; LSP4IJ (Rider's DAP client) follows DAP spec strictly and only sends it when user creates data breakpoints

#### Making Changes

1. **Modify the appropriate source adapter** in `scripts/`. If an upstream change is required, update the submodule commit explicitly and document it.
2. **Rebuild the bundles**: `npm run bundle` (or `npm run bundle:lsp` / `npm run bundle:dap` individually)
3. **Bundled outputs**:
   - LSP: `src/rider/main/resources/js/angelscript-language-server.js`
   - DAP: `src/rider/main/resources/js/angelscript-debug-adapter.js`
4. **Commit both** the source changes and regenerated bundled outputs. Do not hand-edit only the generated JavaScript.

#### Best Practices

1. **Keep patches minimal**: Only patch what's necessary for Rider compatibility
2. **Document patches**: Add comments explaining why each patch is needed
3. **Test thoroughly**: Verify LSP features and debugging after rebundling
4. **Commit together**: Always commit source changes and bundled outputs in the same commit

## Code Style

### Kotlin

- Follow [Kotlin coding conventions](https://kotlinlang.org/docs/coding-conventions.html)
- Use meaningful variable and function names
- Add KDoc comments for public APIs
- Use IntelliJ IDEA's auto-formatting (Ctrl+Alt+L)

### C#/.NET

- Follow [C# coding conventions](https://docs.microsoft.com/en-us/dotnet/csharp/fundamentals/coding-style/coding-conventions)
- Use PascalCase for types and public members
- Use camelCase for private fields with `_` prefix
- Add XML documentation comments for public APIs

### Commit Messages

- Use clear, descriptive commit messages
- Start with a verb in imperative mood (e.g., "Add", "Fix", "Update", "Remove")
- Keep the first line under 72 characters
- Add detailed explanation in the body if needed

Example:
```
Add support for inlay hints configuration

Implemented user-configurable inlay hints for parameter names
and type information. Settings are synced with LSP server
configuration protocol.
```

## Submitting Changes

### Pull Request Process

1. **Fork the repository** and create a feature branch:
   ```bash
   git checkout -b feature/my-new-feature
   ```

2. **Make your changes** following the code style guidelines

3. **Test thoroughly**:
   - Run all tests: `./gradlew test testDotNet`
   - For navigation changes, run the Node metadata/bundled-server tests and the focused Kotlin tests above
   - Run the isolated native integration fixture when backend resolution changes
   - Test manually in sandbox: `./gradlew runIde`
   - Verify with a real Unreal Engine AngelScript project if possible

4. **Commit your changes** with clear commit messages

5. **Push to your fork**:
   ```bash
   git push origin feature/my-new-feature
   ```

6. **Create a Pull Request** with:
   - Clear description of changes
   - Reference any related issues
   - Screenshots/GIFs for UI changes
   - Test results

### Pull Request Guidelines

- Keep PRs focused on a single feature or fix
- Update documentation if you change user-facing behavior
- Add tests for new functionality
- Ensure all tests pass
- Respond to review feedback promptly

## Reporting Issues

When reporting bugs or requesting features, please include:

- **Plugin version** (from Settings → Plugins)
- **Rider version** (from Help → About)
- **Operating system** and version
- **Steps to reproduce** (for bugs)
- **Expected vs. actual behavior** (for bugs)
- **Logs** (if applicable, from Help → Show Log in Explorer)

## Questions?

- **Issues**: [GitHub Issues](https://github.com/scriptacus/rider-unreal-angelscript/issues)
- **Discussions**: [GitHub Discussions](https://github.com/scriptacus/rider-unreal-angelscript/discussions)

## License

By contributing to this project, you agree that your contributions will be licensed under the MIT License.
