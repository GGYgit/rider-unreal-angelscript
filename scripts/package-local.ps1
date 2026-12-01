<#
.SYNOPSIS
Packages previously built Rider plugin artifacts without overwriting an existing release.
.DESCRIPTION
Build composedJar with -PpluginVersion=<Version> and build the Rider.csproj with the
same Configuration before running this script. This script packages those outputs;
it does not build or select the newest DLL from another configuration.
#>
param(
    [Parameter(Mandatory=$true)][string]$Version,
    [ValidateSet('Debug','Release')][string]$Configuration='Debug'
)
$ErrorActionPreference='Stop'
if ($Version -notmatch '^[0-9A-Za-z][0-9A-Za-z.\-]+$') { throw 'Invalid plugin version' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$repo=Split-Path -Parent $PSScriptRoot
$pluginName='Scriptacus.RiderUnrealAngelscript'
$jar=Join-Path $repo "build\libs\$pluginName-$Version.jar"
$backend=Join-Path $repo "src\dotnet\$pluginName\bin\$pluginName.Rider\$Configuration"
$files=@{
    "$pluginName/lib/$pluginName-$Version.jar"=$jar
    "$pluginName/dotnet/$pluginName.dll"=(Join-Path $backend "$pluginName.dll")
    "$pluginName/dotnet/$pluginName.pdb"=(Join-Path $backend "$pluginName.pdb")
}
foreach($file in $files.Values) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) {
        throw "Missing build artifact: $file. Build composedJar for $Version and the Rider.csproj in $Configuration before packaging."
    }
    if ((Get-Item -LiteralPath $file).Length -eq 0) { throw "Empty build artifact: $file" }
}
$assemblyName=[System.Reflection.AssemblyName]::GetAssemblyName((Join-Path $backend "$pluginName.dll"))
if ($assemblyName.Name -ne $pluginName) { throw "Unexpected backend assembly: $($assemblyName.Name)" }
$archive=[System.IO.Compression.ZipFile]::OpenRead($jar)
try {
    $manifestEntry=$archive.GetEntry('META-INF/plugin.xml')
    if (!$manifestEntry) { throw 'JAR is missing META-INF/plugin.xml' }
    $reader=New-Object System.IO.StreamReader($manifestEntry.Open())
    try { [xml]$manifest=$reader.ReadToEnd() } finally { $reader.Dispose() }
    if ($manifest.'idea-plugin'.version -ne $Version) { throw 'JAR manifest version differs from the requested version' }
    if ($manifest.OuterXml -match 'NativeNavigationStartupProbe' -or
        ($archive.Entries | Where-Object { $_.FullName -match 'NativeNavigationStartupProbe' })) {
        throw 'Test probe must not be shipped'
    }
    foreach($entry in @(
        'com/scriptacus/riderunrealangelscript/navigation/AngelScriptCppNavigationHandler.class',
        'com/scriptacus/riderunrealangelscript/bridge/NativeSymbolBackendBridge.class',
        'com/scriptacus/riderunrealangelscript/protocol/AngelScriptNativeNavigationModel.class',
        'js/angelscript-language-server.js'
    )) { if (!$archive.GetEntry($entry)) { throw "Missing plugin entry: $entry" } }
} finally { $archive.Dispose() }
$outputDirectory=Join-Path $repo 'output'
New-Item -ItemType Directory -Force -Path $outputDirectory | Out-Null
$output=Join-Path $outputDirectory "$pluginName-$Version.zip"
$stream=[System.IO.File]::Open($output,[System.IO.FileMode]::CreateNew)
$zip=New-Object System.IO.Compression.ZipArchive($stream,[System.IO.Compression.ZipArchiveMode]::Create)
try {
    foreach($name in ($files.Keys | Sort-Object)) {
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$files[$name],$name,[System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    }
} finally { $zip.Dispose(); $stream.Dispose() }
$hash=Get-FileHash -LiteralPath $output -Algorithm SHA256
[System.IO.File]::WriteAllText($output+'.sha256',$hash.Hash+'  '+[System.IO.Path]::GetFileName($output)+[Environment]::NewLine)
Get-Item -LiteralPath $output | Select-Object FullName,Length
Write-Output ('SHA256: '+$hash.Hash)
