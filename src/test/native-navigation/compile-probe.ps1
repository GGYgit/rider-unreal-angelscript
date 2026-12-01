param(
    [Parameter(Mandatory=$true)][string]$Kotlinc,
    [Parameter(Mandatory=$true)][string]$RiderSdkLib,
    [Parameter(Mandatory=$true)][string]$PluginJar,
    [string]$OutputJar
)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../..'))
if (!$OutputJar) { $OutputJar = Join-Path $repo 'build/native-navigation-probe.jar' }
$OutputJar = [IO.Path]::GetFullPath($OutputJar)
$RiderSdkLib = (Resolve-Path -LiteralPath $RiderSdkLib).Path
$PluginJar = (Resolve-Path -LiteralPath $PluginJar).Path
$buildPrefix = [IO.Path]::GetFullPath((Join-Path $repo 'build')) + [IO.Path]::DirectorySeparatorChar
$productionPrefix = [IO.Path]::GetFullPath((Join-Path $repo 'build/libs')) + [IO.Path]::DirectorySeparatorChar
if (!$OutputJar.StartsWith($buildPrefix, [StringComparison]::OrdinalIgnoreCase) -or
    $OutputJar.StartsWith($productionPrefix, [StringComparison]::OrdinalIgnoreCase) -or
    $OutputJar.Equals($PluginJar, [StringComparison]::OrdinalIgnoreCase) -or
    (Test-Path -LiteralPath $OutputJar)) {
    throw 'OutputJar must be a new test JAR under build/, outside build/libs/; existing files are never overwritten.'
}
function CompilerPath([string]$FilePath) {
    $baseUri = [Uri]($repo.Replace('\', '/') + '/')
    $relative = $baseUri.MakeRelativeUri([Uri]$FilePath)
    if ($relative.IsAbsoluteUri) { return $FilePath }
    return [Uri]::UnescapeDataString($relative.ToString())
}
$compiler = (Get-Command $Kotlinc -CommandType Application -ErrorAction Stop).Source
$jars = @($PluginJar)
$jars += Get-ChildItem -LiteralPath $RiderSdkLib -File -Filter '*.jar' | ForEach-Object FullName
$rdLibrary = Join-Path $RiderSdkLib 'rd'
if (!(Test-Path -LiteralPath $rdLibrary -PathType Container)) { throw 'RiderSdkLib must be the SDK lib directory containing rd/.' }
$jars += Get-ChildItem -LiteralPath $rdLibrary -File -Filter '*.jar' | ForEach-Object FullName
$outputDirectory = Split-Path -Parent $OutputJar
New-Item -ItemType Directory -Force -Path $outputDirectory | Out-Null
$arguments = @('-no-stdlib', '-no-reflect', '-jvm-target', '21', '-classpath',
    (($jars | ForEach-Object { CompilerPath $_ }) -join [IO.Path]::PathSeparator), '-d', (CompilerPath $OutputJar),
    (CompilerPath (Join-Path $PSScriptRoot 'probe/NativeNavigationStartupProbe.kt')))
$argumentFile = [IO.Path]::ChangeExtension($OutputJar, '.args')
$quotedArguments = $arguments | ForEach-Object { '"' + $_.Replace('\', '/').Replace('"', '\"') + '"' }
[IO.File]::WriteAllLines($argumentFile, $quotedArguments, [Text.UTF8Encoding]::new($false))
Push-Location -LiteralPath $repo
try { & $compiler ('@' + (CompilerPath $argumentFile)) } finally { Pop-Location }
if ($LASTEXITCODE -ne 0) { throw "Kotlin probe compilation failed with exit code $LASTEXITCODE." }
Get-Item -LiteralPath $OutputJar | Select-Object FullName,Length
