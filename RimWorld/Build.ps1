param([string]$GamePath = 'C:\Program Files (x86)\Steam\steamapps\common\RimWorld')
$ErrorActionPreference = 'Stop'
$game = (Resolve-Path -LiteralPath $GamePath).Path
$compiler = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
$assemblies = Join-Path $PSScriptRoot 'Assemblies'
New-Item -ItemType Directory -Force -Path $assemblies | Out-Null
$references = @('System.Private.CoreLib.dll','System.Runtime.dll','System.Collections.dll','System.IO.FileSystem.dll','System.IO.Pipes.dll','System.Threading.Tasks.dll','System.Private.Xml.dll','System.Xml.ReaderWriter.dll','System.Xml.XmlDocument.dll','UnityStubs.dll','Assembly-CSharp.dll')
$arguments = @('/nologo','/noconfig','/nostdlib+','/target:library','/optimize+','/platform:x64','/codepage:65001',('/out:' + (Join-Path $assemblies 'MinecraftRimLink.dll')))
foreach ($reference in $references) { $arguments += '/reference:' + (Join-Path $game $reference) }
$arguments += @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'Source') -Filter '*.cs' -File | ForEach-Object { $_.FullName })
& $compiler @arguments
if ($LASTEXITCODE -ne 0) { throw "Mod compilation failed with exit $LASTEXITCODE" }
$testArguments = @('/nologo','/noconfig','/nostdlib+','/target:exe','/platform:x64','/codepage:65001',('/out:' + (Join-Path $PSScriptRoot 'Tests\TestLoad.dll')))
foreach ($reference in ($references + @('System.Console.dll','System.Text.Json.dll','System.Memory.dll'))) { $testArguments += '/reference:' + (Join-Path $game $reference) }
$testArguments += '/reference:' + (Join-Path $assemblies 'MinecraftRimLink.dll')
$testArguments += Join-Path $PSScriptRoot 'Tests\TestLoad.cs'
& $compiler @testArguments
if ($LASTEXITCODE -ne 0) { throw "Test compilation failed with exit $LASTEXITCODE" }
Write-Output "Built $(Join-Path $assemblies 'MinecraftRimLink.dll')"
