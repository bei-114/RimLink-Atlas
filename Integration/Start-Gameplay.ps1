param([ValidateSet('Minecraft','RimWorld')][string]$Target='Minecraft')
$ErrorActionPreference='Stop'
$env:MINECRAFT_RIMLINK_DIR=Join-Path $PSScriptRoot 'mailbox'
$env:MINECRAFT_RIMLINK_DEMO='0'
$env:MINECRAFT_RIMLINK_TESTWOOD='0'
$env:MINECRAFT_RIMLINK_TEST='0'
$env:MINECRAFT_RIMLINK_ROUNDTRIP='0'
$env:RIMLINK_DRIVER=''
$env:RIMLINK_ATLAS_PROBE='0'
$env:RIMLINK_ATLAS='1'
$env:RIMLINK_ATLAS_DATA=Join-Path $PSScriptRoot 'AtlasColony'
if($Target -eq 'Minecraft') {
    $launcher=Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'PCL2\Plain Craft Launcher 2.exe'
    if(-not (Test-Path -LiteralPath $launcher)){throw 'Set the installed authorized launcher path in Start-Gameplay.ps1 first.'}
    & (Join-Path $PSScriptRoot 'Update-AtlasClient.ps1') -PclDirectory (Split-Path $launcher)
    Write-Output 'Use PCL to launch RimLinkAtlas and load rimlink-atlas-10. Use Launch-RimWorld.cmd for the paired colony.'
    Write-Output "If PCL is not already open, copy this path and paste it in Win+R."
    Write-Output ('"' + $launcher + '"')
} else {
    $game='C:\Program Files (x86)\Steam\steamapps\common\RimWorld'
    $exe=Join-Path $game 'RimWorld.exe'
    $save=Join-Path $PSScriptRoot 'AtlasColony'
    if(-not (Test-Path -LiteralPath $exe)){throw 'Set the installed RimWorld path in Start-Gameplay.ps1 first.'}
    if(@(Get-Process -Name RimWorld -ErrorAction SilentlyContinue).Count -gt 0){throw 'Close the existing RimWorld process normally before starting the isolated profile.'}
    New-Item -ItemType Directory -Force $save|Out-Null
    $latest=Get-ChildItem -LiteralPath (Join-Path $save 'Saves') -Filter '*.rws' -File | Sort-Object LastWriteTimeUtc -Descending | Select-Object -First 1
    if(!$latest){throw 'The local paired colony is missing. Use the prepared SharedWorld folder.'}
    & (Join-Path $PSScriptRoot 'Update-AtlasClient.ps1') -RimWorldDirectory $game
    Write-Output "RimWorld Atlas profile. Latest save is $($latest.BaseName). Continue the latest paired progress, unpause and keep both games running."
    $pcl=Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'PCL2'
    & (Join-Path $PSScriptRoot 'Update-AtlasClient.ps1') -PclDirectory $pcl
    Add-Type -Path (Join-Path $PSScriptRoot '..\Launcher\JoinTicket.cs')
    $channel='rimlink-atlas-10'
    $ticketRoot=[RimLink.AtlasLauncher.JoinTicket]::Root($env:MINECRAFT_RIMLINK_DIR)
    [RimLink.AtlasLauncher.JoinTicket]::Probe($ticketRoot,$channel)
    $process=Start-Process -PassThru -FilePath $exe -WorkingDirectory $game -ArgumentList @("-savedatafolder=`"$save`"",'-screen-fullscreen','0','-screen-width','1152','-screen-height','768')
    $world=Join-Path $pcl ".minecraft\versions\RimLinkAtlas\saves\$channel"
    [RimLink.AtlasLauncher.JoinTicket]::Write($ticketRoot,$channel,$world,$env:MINECRAFT_RIMLINK_DIR,$process)
}
