# Native navigation regression fixture

This standalone C++ project exercises 30 native navigation requests through the real Rider frontend → RD protocol → C++ symbol index. It contains synthetic types only; Unreal Engine and a game project are not required.

The probe is test-only. Its Kotlin source is outside the plugin's main source set, and its JAR must never be added to a release ZIP or installed in your normal Rider profile. `prepare-sandbox.ps1` modifies only a fresh isolated copy of a production plugin ZIP and does not copy IDE settings, accounts, or credentials.

## What is checked

- Classes, structs, enum types and values, inherited fields, delegate fields, typedefs, declarations and implementations.
- Multiple overloads and wrong-owner rejection.
- `ExampleActor` → `UExampleActorStatics` function-library namespace mapping, static methods, indirect inheritance and ambiguous aliases.
- Real C++ namespaces, explicitly qualified native names and rejection of unrelated classes/nonstatic methods.
- Offsets for an unopened CRLF file: `CrLfFixture.h` contains the token `Value` at disk offset 56, while Rider navigation must return frontend document offset 51.

Normal fixture headers and sources use LF. The local `.gitattributes` preserves CRLF for `CrLfFixture.h`. Do not run a blanket line-ending formatter over this directory.

## Requirements

- Windows, Rider with C++ support, Visual Studio 2022 C++ tools (`v143`) and a Windows 10/11 SDK.
- A production plugin ZIP and the matching production JAR built from the same checkout; see [BUILDING.md](../../../BUILDING.md).
- LSP4IJ extracted plugin directory matching the production plugin dependency.
- JDK 21 and Kotlin command-line compiler 2.1.20 to compile the probe. Compile against the same Rider SDK used by the project (`productVersion`, currently 2025.2.5); its `lib` directory must contain `rd/`.
- Node.js 18 or newer for manifest generation/checking.

Rider 2026.2.1 was used to validate the original 30-case suite. A successful compiler run alone does not establish runtime SDK compatibility; run the probe against every Rider version you claim to support.

## 1. Verify the fixture

Run from the repository root:

```powershell
node src/test/native-navigation/generate-manifest.cjs --check
```

If a fixture changes, regenerate the numeric expectations and review the diff:

```powershell
node src/test/native-navigation/generate-manifest.cjs
```

The generator derives offsets from source identifiers after LF document normalization. It also verifies the physical CRLF fixture and the number of cases. You may optionally build `NativeNavigationFixture.sln` with MSBuild to check C++ syntax; Rider only needs to load/index it for navigation tests.

## 2. Compile the separate probe JAR

Set paths to your own toolchain and the matching production JAR. `RiderSdkLib` is the **SDK's** `lib` directory, not an assumed path in somebody else's Gradle cache. The SDK is downloaded by the regular Gradle build; locate its `riderRD-<productVersion>/lib` directory in your environment.

```powershell
./src/test/native-navigation/compile-probe.ps1 `
  -Kotlinc 'C:/Tools/kotlinc/bin/kotlinc.bat' `
  -RiderSdkLib 'C:/SDKs/riderRD-2025.2.5/lib' `
  -PluginJar './build/libs/Scriptacus.RiderUnrealAngelscript-<version>.jar'
```

This writes `build/native-navigation-probe.jar`. Existing files are never overwritten, and output must remain under `build/` outside `build/libs/`. For another compile, pass a fresh filename with `-OutputJar ./build/native-navigation-probe-next.jar`. The compiler response file avoids Windows command-line length limits.

## 3. Prepare a new isolated Rider profile

This copies the production ZIP and LSP4IJ dependency into a new sandbox, adds the probe only to that copy, and copies the C++ fixture. The script only creates a new directory under the repository build/ folder and refuses existing directories or filesystem links. It does not launch or stop Rider.

```powershell
$test = ./src/test/native-navigation/prepare-sandbox.ps1 `
  -RiderHome 'C:/Tools/JetBrains Rider' `
  -PluginZip './output/Scriptacus.RiderUnrealAngelscript-<version>.zip' `
  -Lsp4ijPluginDirectory 'C:/Tools/plugins/lsp4ij' `
  -ProbeJar './build/native-navigation-probe.jar'
```

Do not install the patched sandbox plugin in your normal IDE. Do not set `SandboxRoot` to any existing Rider config/system/plugins directory.

## 4. Launch the isolated instance and read the report

Launch the visible test instance so Rider can complete first-run/project-load steps. The environment variable below applies only to the current shell and is restored immediately after launch:

```powershell
$previousProperties = $env:RIDER_PROPERTIES
try {
  $env:RIDER_PROPERTIES = $test.Properties
  Start-Process -FilePath $test.RiderExecutable `
    -ArgumentList ('"' + $test.Solution + '"') -WindowStyle Normal
} finally {
  $env:RIDER_PROPERTIES = $previousProperties
}
```

Complete any first-run or solution-trust prompts **in the isolated instance**. Confirm its logs appear under `$test.SandboxRoot/log`. Leave `CrLfFixture.h` unopened until the report completes; this tests offset conversion for a backend-loaded disk document.

The startup activity runs only when the opened project contains `expected-navigation.json`. It retries while indexing, up to 30 attempts at five-second intervals. Read the report after its `phase` becomes `complete`:

```powershell
$result = Get-Content -Raw -LiteralPath $test.Report | ConvertFrom-Json
$result | Select-Object phase, attempt, passed, total
$result.cases | Where-Object { !$_.passed } | ConvertTo-Json -Depth 8
```

A passing run has `phase = complete`, `passed = 30`, and `total = 30`. A completed run can also contain failures; always check `passed`. Inspect the case responses and isolated backend log if a request fails. To rerun after editing source or rebuilding the plugin, close only the isolated Rider instance and prepare a fresh sandbox with the new artifacts. The production plugin ZIP is never modified.
