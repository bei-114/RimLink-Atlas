param(
    [string]$MinecraftRoot = (Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'PCL2\.minecraft'),
    [string]$Jdk = 'D:\Android\jdk21',
    [switch]$SkipTests
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$classes = Join-Path $root ('build\classes-' + [guid]::NewGuid().ToString('N'))
$tests = Join-Path $root 'build\test-classes'
$libs = Join-Path $root 'build\libs'
New-Item -ItemType Directory -Force $classes,$tests,$libs | Out-Null
# Compile against the exact official-named Forge runtime. No obfuscated base client is included.
$runtime = Join-Path $MinecraftRoot 'libraries'
$patterns = @(
    'net\minecraftforge\forge\1.21.1-52.1.16\*-client.jar',
    'net\minecraftforge\forge\1.21.1-52.1.16\*-universal.jar',
    'net\minecraftforge\eventbus\6.2.33\*.jar',
    'net\minecraftforge\fmlcore\1.21.1-52.1.16\*.jar',
    'net\minecraftforge\javafmllanguage\1.21.1-52.1.16\*.jar',
    'com\mojang\brigadier\*\*.jar',
    'com\mojang\datafixerupper\*\*.jar',
    'com\mojang\authlib\*\*.jar',
    'com\google\guava\guava\*\*.jar',
    'org\joml\joml\1.10.5\*.jar',
    'net\minecraftforge\mergetool-api\*\*.jar',
    'net\minecraftforge\fmlloader\1.21.1-52.1.16\*.jar',
    'com\google\code\gson\gson\*\*.jar',
    'org\slf4j\slf4j-api\*\*.jar'
)
$jars = @($patterns | ForEach-Object { Get-ChildItem (Join-Path $runtime $_) -File | ForEach-Object FullName })
if ($jars.Count -lt 9) { throw 'Missing required local Forge development libraries' }
$cp = $jars -join ';'
$sources = @(Get-ChildItem (Join-Path $root 'src\main\java') -Recurse -Filter '*.java' | ForEach-Object FullName)
& "$Jdk\bin\javac.exe" -J-Xmx192m -encoding UTF-8 --release 21 -classpath $cp -d $classes @sources
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
Copy-Item (Join-Path $root 'src\main\resources\*') $classes -Recurse -Force
$jar = Join-Path $libs 'rimlink-1.0.0-rc8.jar'
& "$Jdk\bin\jar.exe" --create --file $jar -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'jar failed' }
if (!$SkipTests) {
    $testSources = @(Get-ChildItem (Join-Path $root 'src\test\java') -Recurse -Filter '*.java' | ForEach-Object FullName)
    & "$Jdk\bin\javac.exe" -J-Xmx128m -encoding UTF-8 --release 21 -classpath $classes -d $tests @testSources
    if ($LASTEXITCODE -ne 0) { throw 'test javac failed' }
    & "$Jdk\bin\java.exe" -Xmx96m -classpath "$classes;$tests" rimlink.ProtocolTest (Join-Path $root '..\Tests\vectors') (Join-Path $root 'build\test-mailbox')
    if ($LASTEXITCODE -ne 0) { throw 'Protocol tests failed' }
    & "$Jdk\bin\java.exe" -Xmx64m -classpath "$classes;$tests" rimlink.SoilTest
    if ($LASTEXITCODE -ne 0) { throw 'Soil tests failed' }
    & "$Jdk\bin\java.exe" -Xmx64m -classpath "$classes;$tests" rimlink.LaunchTest (Join-Path $root 'build')
    if ($LASTEXITCODE -ne 0) { throw 'Launcher handoff tests failed' }
}
Get-Item $jar | Select-Object FullName,Length
Get-FileHash $jar -Algorithm SHA256
