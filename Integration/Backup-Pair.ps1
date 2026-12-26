param([string]$Versions=(Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'PCL2\.minecraft\versions'))
$ErrorActionPreference='Stop'
if(Get-Process -Name 'RimWorld','java','javaw' -ErrorAction SilentlyContinue | Where-Object {$_.ProcessName -eq 'RimWorld' -or $_.MainWindowTitle -match 'Minecraft'}){throw 'Save and close both games before taking a paired backup.'}
Add-Type -AssemblyName System.IO.Compression.FileSystem
Add-Type -AssemblyName System.IO.Compression
$channel='rimlink-atlas-10'
$root=Join-Path $PSScriptRoot 'backup'
$world=Join-Path $Versions "RimLinkAtlas\saves\$channel"
$colony=Join-Path $PSScriptRoot 'AtlasColony'
$mail=Join-Path $PSScriptRoot "mailbox\channels\$channel"
if(!(Test-Path -LiteralPath "$world\level.dat") -or !(Test-Path -LiteralPath "$world\data\rimlink_transfers.dat") -or !(Test-Path -LiteralPath "$colony\Config\ModsConfig.xml") -or !(Test-Path -LiteralPath $mail) -or !(Get-ChildItem -LiteralPath "$colony\Saves" -File -Filter '*.rws')){throw 'Paired local world missing.'}
New-Item -ItemType Directory -Force -Path $root|Out-Null
$out=Join-Path $root ('Atlas-'+(Get-Date -Format 'yyyyMMdd-HHmmss-fff')+'.zip')
$zip=[IO.Compression.ZipFile]::Open($out,[IO.Compression.ZipArchiveMode]::Create)
function Add-AtlasFolder([string]$Local,[string]$Prefix) {
    foreach($f in (Get-ChildItem -LiteralPath $Local -Recurse -File)){
        if($f.Name -eq 'session.lock' -or $f.Extension -in '.frame','.next'){continue}
        $rel=$f.FullName.Substring($Local.Length+1).Replace('\','/')
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$f.FullName,"$Prefix/$rel")|Out-Null
    }
}
try {
    Add-AtlasFolder $world "RimLinkAtlas/saves/$channel"
    Add-AtlasFolder "$colony\Config" 'Integration/AtlasColony/Config'
    Add-AtlasFolder "$colony\Saves" 'Integration/AtlasColony/Saves'
    Add-AtlasFolder $mail "Integration/mailbox/channels/$channel"
    foreach($f in (Get-ChildItem -LiteralPath $PSScriptRoot -Filter 'atlas-*.tsv' -File)){
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$f.FullName,"Integration/$($f.Name)")|Out-Null
    }
} finally {$zip.Dispose()}
$verify=[IO.Compression.ZipFile]::OpenRead($out)
try {if(!$verify.GetEntry("RimLinkAtlas/saves/$channel/level.dat") -or !$verify.GetEntry('Integration/AtlasColony/Config/ModsConfig.xml')){throw 'Incomplete backup.'}} finally {$verify.Dispose()}
Write-Output "Local paired backup created at $out"
Get-FileHash -LiteralPath $out -Algorithm SHA256 | Select-Object Hash