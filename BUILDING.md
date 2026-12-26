# RimLink Atlas 开发与验证

仓库根目录对应发行包内的 `SharedWorld`。这是一套 Windows 单机联动模组，当前面向 Minecraft Java 1.21.1、Forge 52.1.16 和 RimWorld 1.7.5041。个人存档、游戏本体、工坊内容、邮箱、录屏和编译产物留在本地。

## 编译

使用 64 位 Windows PowerShell、64 位 Python 3.11 或更新版本、JDK 21 和 Windows .NET Framework 4 编译器。Forge 实例需具备对应版本的官方命名客户端和开发依赖。下面的路径按本机安装位置调整。在项目根目录执行。

```powershell
$jdk = 'D:\Android\jdk21'
$mc = Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'PCL2\.minecraft'
$env:RIMWORLD_GAME_PATH = 'C:\Program Files (x86)\Steam\steamapps\common\RimWorld'
.\Minecraft\build.ps1 -MinecraftRoot $mc -Jdk $jdk
.\RimWorld\Build.ps1 -GamePath $env:RIMWORLD_GAME_PATH
python RimWorld/Tests/run_testload.py
python Tests/check_atlas.py
python Tests/check_loot.py $jdk
python Tests/check_pair_update.py
```

Java 构建会运行协议、地表和配对测试。输出为 `Minecraft/build/libs/rimlink-1.0.0-rc8.jar` 和 `RimWorld/Assemblies/MinecraftRimLink.dll`。CLR 测试会加载游戏运行时，不启动游戏。独立测试档的创建方式见 [验收说明](Tests/ACCEPTANCE.md)。少数存档复核脚本需要本地保存的测试快照。

## 发行包与本地构建

`Integration/atlas-release.json` 记录经过验证的两个模组文件及可升级的原版本摘要。`python Integration/Build-Release.py --one-click` 使用校验通过的构建生成 Windows 包。自行编译时文件时间和程序集标识可能变化，导致摘要不同。此时可在测试副本中手动安装两个模组，正式更新器会保留未知的自定义版本。发行脚本不把运行记录、存档或工坊资源放入包中。

## RC8 地表回归记录

在测试存档副本中启动 RimWorld，用隔离驱动向原有地表读取方法发送模拟 MC 请求。在区块 (-6, -5) 选取 91 个可铺地格，先建立基线，再让一名殖民者占住第一格。下表根据实际地图地面类型和回执统计。

| 轮次 | 累计已铺 | 延期格数 | MC 巡回票 |
|---|---:|---:|---|
| 第一轮 | 48 | 43 | 继续保留 |
| 第二轮 | 90 | 1 | 继续保留 |
| 移开殖民者后 | 91 | 0 | 释放 |

用本次构建的 JAR 离线回放这三条实际回执，复核重试排程和票据释放。

另用独立副本双开游戏。测试驱动在 MC 联动地图触发真实右键处理函数，发送序号 105 时点中相对位置 (35, 1)，序号 106 的首个 Q 请求即区块 (3, -1)。点中心区收到逐轮同步提示。移动到远处后再点已卸载的区块 (-7, -9)，收到未加载提示。250 × 250 的地图共交换过 272 个区块，抽查时待重试为零。两端随后正常退出。

尚未覆盖长期巡回和全部第三方地形模组。扫描进度只表示交换过的范围，跨高度、跨维度和多殖民地仍有限制。
