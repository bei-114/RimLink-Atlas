param(
    [string]$PclDirectory = (Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'PCL2'),
    [string]$RimWorldDirectory = (Join-Path ([Environment]::GetFolderPath('ProgramFilesX86')) 'Steam\steamapps\common\RimWorld'),
    [switch]$CheckOnly
)
$ErrorActionPreference = 'Stop'

function Assert-AtlasGamesClosed {
    $playing = Get-Process -Name 'RimWorld','java','javaw' -ErrorAction SilentlyContinue | Where-Object {
        $_.ProcessName -eq 'RimWorld' -or !$_.MainWindowTitle -or $_.MainWindowTitle -match 'Minecraft'
    }
    if ($playing) { throw '游戏正在运行。请分别保存并退出 Minecraft 和 RimWorld 后重试。PCL 可以保持打开。' }
}

function Get-AtlasHash([string]$Path) {
    return (Get-FileHash -Algorithm SHA256 -LiteralPath $Path).Hash
}

# Update an existing RC8 pair only. Both builds must be recognized before any write.
$info = (Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $PSScriptRoot 'Atlas\rc8-loot-check.json') | ConvertFrom-Json).artifacts
$mods = Join-Path $PclDirectory '.minecraft\versions\RimLinkAtlas\mods'
$rim = Join-Path $RimWorldDirectory 'Mods\MinecraftRimLinkDemo'
if (!(Test-Path -LiteralPath (Join-Path $rim '.rimlink-demo-owned') -PathType Leaf)) {
    throw '未找到已配对的 RimWorld 模组。已保留现有安装。'
}
if (@(Get-ChildItem -LiteralPath $mods -Filter 'rimlink*.jar' -File).Count -ne 1) {
    throw '请确认专用 RimLinkAtlas 实例中只有一个 RimLink 模组。'
}
$jar = 'rimlink-1.0.0-rc8.jar'
$pair = @(
    @{ name='Minecraft'; src=Join-Path $PSScriptRoot "..\Minecraft\build\libs\$jar"; dest=Join-Path $mods $jar; hash=$info.jarSHA256; old=$info.previousRC8Jars },
    @{ name='RimWorld'; src=Join-Path $PSScriptRoot '..\RimWorld\Assemblies\MinecraftRimLink.dll'; dest=Join-Path $rim 'Assemblies\MinecraftRimLink.dll'; hash=$info.dllSHA256; old=$info.previousRC8Dlls }
)
$updates = @()
foreach ($item in $pair) {
    if ((Get-AtlasHash $item.src) -ne $item.hash) { throw ($item.name + ' 更新文件校验失败。请重新解压完整包。') }
    $item.before = Get-AtlasHash $item.dest
    if ($item.before -eq $item.hash) { continue }
    if ($item.before -notin $item.old) { throw ($item.name + ' 是自定义或未知版本。未覆盖模组。') }
    $updates += $item
}
if (!$updates.Count) { Write-Output '已安装搜刮、近身互动与倒地保护更新。下次双击 RimLink-Atlas-PCL.exe 即可。'; return }
if ($CheckOnly) { Write-Output "RC8 pair verified. Pending updates: $($updates.Count)"; return }

Assert-AtlasGamesClosed
$done = @()
try {
    foreach ($item in $updates) {
        $base = Join-Path (Split-Path -Parent $item.dest) ('atlas-' + [guid]::NewGuid().ToString('N'))
        $item.stage = "$base.tmp"
        $item.backup = "$base.previous"
        [IO.File]::Copy($item.src,$item.stage)
        if ((Get-AtlasHash $item.stage) -ne $item.hash) { throw '更新文件复制校验失败。' }
    }
    foreach ($item in $updates) {
        Assert-AtlasGamesClosed
        if ((Get-AtlasHash $item.dest) -ne $item.before) { throw '检测到其他进程正在修改模组，已停止。' }
        [IO.File]::Replace($item.stage,$item.dest,$item.backup)
        $done = @($item) + $done
        if ((Get-AtlasHash $item.dest) -ne $item.hash -or (Get-AtlasHash $item.backup) -ne $item.before) {
            throw '更新后校验失败。'
        }
    }
} catch {
    foreach ($item in $done) {
        if ((Get-AtlasHash $item.dest) -eq $item.hash -and (Get-AtlasHash $item.backup) -eq $item.before) {
            [IO.File]::Replace($item.backup,$item.dest,$item.stage)
        }
    }
    throw
} finally {
    foreach ($item in $updates) {
        if ($item.stage -and [IO.File]::Exists($item.stage)) { Remove-Item -LiteralPath $item.stage }
    }
}
Write-Output '已更新联动模组，原文件保留为 .previous，存档未修改。'
Write-Output '关闭旧助手，双击 RimLink-Atlas-PCL.exe。在 MC 按 V → 搜刮，或潜行右键点遗体和掉落物。'
