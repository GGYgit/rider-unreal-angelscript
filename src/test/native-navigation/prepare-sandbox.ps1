param(
    [Parameter(Mandatory=$true)][string]$RiderHome,
    [Parameter(Mandatory=$true)][string]$PluginZip,
    [Parameter(Mandatory=$true)][string]$Lsp4ijPluginDirectory,
    [Parameter(Mandatory=$true)][string]$ProbeJar,
    [string]$SandboxRoot
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../..'))
$RiderHome = (Resolve-Path -LiteralPath $RiderHome).Path
$PluginZip = (Resolve-Path -LiteralPath $PluginZip).Path
$ProbeJar = (Resolve-Path -LiteralPath $ProbeJar).Path
$Lsp4ijPluginDirectory = (Resolve-Path -LiteralPath $Lsp4ijPluginDirectory).Path
$riderExe = Join-Path $RiderHome 'bin/rider64.exe'
if (!(Test-Path -LiteralPath $riderExe -PathType Leaf)) { throw 'RiderHome must point to a Windows Rider installation.' }
if (!(Test-Path -LiteralPath (Join-Path $Lsp4ijPluginDirectory 'lib') -PathType Container)) { throw 'Lsp4ijPluginDirectory must contain the extracted LSP4IJ plugin lib/ directory.' }
if (!$SandboxRoot) { $SandboxRoot = Join-Path $repo ('build/native-navigation-sandbox-' + [Guid]::NewGuid().ToString('N')) }
$SandboxRoot = [IO.Path]::GetFullPath($SandboxRoot)
$buildRoot = [IO.Path]::GetFullPath((Join-Path $repo 'build'))
$buildPrefix = $buildRoot + [IO.Path]::DirectorySeparatorChar
if (!$SandboxRoot.StartsWith($buildPrefix, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'SandboxRoot must be a new subdirectory of this repository build/ directory.'
}
$ancestor = Split-Path -Parent $SandboxRoot
while ($ancestor -and $ancestor.StartsWith($buildRoot, [StringComparison]::OrdinalIgnoreCase)) {
    if ((Test-Path -LiteralPath $ancestor) -and ((Get-Item -LiteralPath $ancestor).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Sandbox directories must not pass through a filesystem link.'
    }
    $ancestor = Split-Path -Parent $ancestor
}
if (Test-Path -LiteralPath $SandboxRoot) { throw 'SandboxRoot must be a new directory; existing IDE directories are never reused.' }
$plugins = Join-Path $SandboxRoot 'plugins'
New-Item -ItemType Directory -Path $plugins | Out-Null
$archive = [IO.Compression.ZipFile]::OpenRead($PluginZip)
try {
    $destinationPrefix = [IO.Path]::GetFullPath($plugins) + [IO.Path]::DirectorySeparatorChar
    foreach ($entry in $archive.Entries) {
        $target = [IO.Path]::GetFullPath((Join-Path $plugins $entry.FullName))
        if (!$target.StartsWith($destinationPrefix, [StringComparison]::OrdinalIgnoreCase)) { throw 'ZIP entry points outside the isolated plugin directory.' }
    }
} finally { $archive.Dispose() }
[IO.Compression.ZipFile]::ExtractToDirectory($PluginZip, $plugins)
$plugin = Join-Path $plugins 'Scriptacus.RiderUnrealAngelscript'
$pluginLib = Join-Path $plugin 'lib'
if (!(Test-Path -LiteralPath $pluginLib -PathType Container)) { throw 'PluginZip has an unexpected plugin directory layout.' }
Copy-Item -LiteralPath $Lsp4ijPluginDirectory -Destination (Join-Path $plugins 'lsp4ij') -Recurse
$pluginJar = @(Get-ChildItem -LiteralPath $pluginLib -Filter '*.jar' -File | Where-Object Name -like 'Scriptacus.RiderUnrealAngelscript-*')
if ($pluginJar.Count -ne 1) { throw 'Expected exactly one production plugin JAR in the isolated copy.' }
$archive = [IO.Compression.ZipFile]::Open($pluginJar[0].FullName, [IO.Compression.ZipArchiveMode]::Update)
try {
    $entry = $archive.GetEntry('META-INF/plugin.xml')
    if (!$entry) { throw 'Plugin JAR has no plugin.xml.' }
    $reader = [IO.StreamReader]::new($entry.Open())
    try { [xml]$manifest = $reader.ReadToEnd() } finally { $reader.Dispose() }
    $extensions = $manifest.SelectSingleNode('/idea-plugin/extensions[@defaultExtensionNs="com.intellij"]')
    if (!$extensions) { throw 'Plugin manifest has no IntelliJ extension section.' }
    $activity = $manifest.CreateElement('postStartupActivity')
    $activity.SetAttribute('implementation', 'com.scriptacus.riderunrealangelscript.probe.NativeNavigationStartupProbe')
    [void]$extensions.AppendChild($activity)
    $entry.Delete()
    $writer = [IO.StreamWriter]::new($archive.CreateEntry('META-INF/plugin.xml').Open(), [Text.UTF8Encoding]::new($false))
    try { $writer.Write($manifest.OuterXml) } finally { $writer.Dispose() }
} finally { $archive.Dispose() }
Copy-Item -LiteralPath $ProbeJar -Destination (Join-Path $pluginLib 'native-navigation-probe.jar')
$fixture = Join-Path $SandboxRoot 'fixture'
New-Item -ItemType Directory -Path $fixture | Out-Null
foreach ($file in @('FixtureTypes.h', 'FixtureTypes.cpp', 'CrLfFixture.h', 'NamespaceBindings.h',
    'NamespaceBindings.cpp', 'NativeNavigationFixture.sln', 'NativeNavigationFixture.vcxproj', 'expected-navigation.json')) {
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot $file) -Destination (Join-Path $fixture $file)
}
foreach ($directory in @('config','system','log')) { New-Item -ItemType Directory -Path (Join-Path $SandboxRoot $directory) | Out-Null }
$normalizedRoot = $SandboxRoot.Replace('\', '/')
$properties = Join-Path $SandboxRoot 'rider-test.properties'
[IO.File]::WriteAllLines($properties, @(
    "idea.config.path=$normalizedRoot/config", "idea.system.path=$normalizedRoot/system",
    "idea.plugins.path=$normalizedRoot/plugins", "idea.log.path=$normalizedRoot/log"
), [Text.UTF8Encoding]::new($false))
[PSCustomObject]@{
    SandboxRoot = $SandboxRoot
    RiderExecutable = $riderExe
    Properties = $properties
    Solution = Join-Path $fixture 'NativeNavigationFixture.sln'
    Report = Join-Path $SandboxRoot 'system/native-navigation-probe.json'
}
