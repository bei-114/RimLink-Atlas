param([string]$PclDirectory,[string]$RimWorldDirectory,[switch]$CheckOnly)
$ErrorActionPreference='Stop'
if([bool]$PclDirectory -eq [bool]$RimWorldDirectory){throw 'Specify one Atlas installation.'}
if($PclDirectory){
    $directory=Join-Path $PclDirectory '.minecraft\versions\RimLinkAtlas\mods'
    $old=Join-Path $directory 'rimlink-1.0.0-rc1.jar'
    $rc2=Join-Path $directory 'rimlink-1.0.0-rc2.jar'
    if(Test-Path -LiteralPath $rc2){
        if(Test-Path -LiteralPath $old){throw 'Multiple prior versions of RimLink are installed.'}
        $old=$rc2
    }
    $rc3=Join-Path $directory 'rimlink-1.0.0-rc3.jar'
    if(Test-Path -LiteralPath $rc3){
        if(Test-Path -LiteralPath $old){throw 'Multiple prior versions of RimLink are installed.'}
        $old=$rc3
    }
    $rc4=Join-Path $directory 'rimlink-1.0.0-rc4.jar'
    if(Test-Path -LiteralPath $rc4){
        if(Test-Path -LiteralPath $old){throw 'Multiple prior versions of RimLink are installed.'}
        $old=$rc4
    }
    $rc5=Join-Path $directory 'rimlink-1.0.0-rc5.jar'
    if(Test-Path -LiteralPath $rc5){
        if(Test-Path -LiteralPath $old){throw 'Multiple prior versions of RimLink are installed.'}
        $old=$rc5
    }
    $rc6=Join-Path $directory 'rimlink-1.0.0-rc6.jar'
    if(Test-Path -LiteralPath $rc6){
        if(Test-Path -LiteralPath $old){throw 'Multiple prior versions of RimLink are installed.'}
        $old=$rc6
    }
    $rc7=Join-Path $directory 'rimlink-1.0.0-rc7.jar'
    if(Test-Path -LiteralPath $rc7){
        if(Test-Path -LiteralPath $old){throw 'Multiple prior versions of RimLink are installed.'}
        $old=$rc7
    }
    $final=Join-Path $directory 'rimlink-1.0.0-rc8.jar'
    $source=Join-Path $PSScriptRoot '..\Minecraft\build\libs\rimlink-1.0.0-rc8.jar'
    $known=@('6EB9C64EBCF6E59E3BC473D4AF8EF96C870DE424812F2E94289C593FEBF7F2A4','98D76A624F96598BA68FB09FE9239508070217CFE573554F87D4F8306356C4AA','4D4BDF46170F81584E4FC022AFA88D6FB340DDEFD5E98E1F0D85C036431538E5')
    $known+='6C453FF5E40A836D462236157811B3E0A3282DBA36C88E8B1A93043FD35ACD39'
    $known+='5AB17087B54A6EA394F65A07952E172A8A6C4832E952B63192BCFA0DFA12F59A'
    $known+='AE070F8D1E66905EFED1C8F3C8D4B7ECD0A3A0ECDA747C73B0AB13BEAAF6659D'
    $known+='124E3C90399CFA7B6F1D5FF8F7B3E424C4573F417ACD3B0AC7E7DA13A1769811'
    $known+='6FCF4F3E1570535897910B963C45FD7620C63582E235535EBB335504C382F7CD'
    $expected='82004AC165DBD794CA72E23D729CE801F54556FA66A065403DAD6AC81C55BDC1'
    $previousRC8=@('57B93FEC1F2E811AAA498A6146B25F783378A923EF232B0E2AEF751D83293C87','AD0A764C433EAC9FD6216FE7D5CF53DA8AA9EC66B83BB35BD912080483008850','FD9DF331B9930DE1018D8B829C13F0D5C557A6CF77CBC64980C8DB6D67C5210B','26EF5AF591AAAC41B6C1B36A6F7247955EE74214A0FD74E7BCE045103D8A0ABE','9CB78C3598ECA5194809AA653FE6A20D815612B936B58C4FBB09426969672AE2')
    $previousRC8+='96355591E487CD29D46A8B9E144A94DEFCCCB6A9069A83BF7C2C4789E7743873'
    $known+=$previousRC8
    if(Test-Path -LiteralPath $final){
        if(Test-Path -LiteralPath $old){throw 'Both versions of RimLink are installed. Keep only one jar.'}
        $current=(Get-FileHash -LiteralPath $final).Hash
        if($current -eq $expected){Write-Output 'Atlas RC8 is installed.';return}
        if($current -notin $previousRC8){Write-Warning 'Keeping custom Atlas jar.';return}
        $old=$final
    }
    $running=Get-Process -Name 'java','javaw' -ErrorAction SilentlyContinue | Where-Object {!$_.MainWindowTitle -or $_.MainWindowTitle -match 'Minecraft'}
} else {
    $mod=Join-Path $RimWorldDirectory 'Mods\MinecraftRimLinkDemo'
    if(!(Test-Path -LiteralPath "$mod\.rimlink-demo-owned")){Write-Warning 'Unmanaged RimWorld installation. No changes made.';return}
    $directory=Join-Path $mod 'Assemblies'
    $old=Join-Path $directory 'MinecraftRimLink.dll'
    $final=$old
    $source=Join-Path $PSScriptRoot '..\RimWorld\Assemblies\MinecraftRimLink.dll'
    $known=@('1BD524F66421B62268AB2DFBE073B06F69C4E1A49C926390E27D599D855EE050','962A2E0FC839E83D802B1EC3808651115A91D41756D2E97570FD3094EFE173A1')
    $known+='6BDF819B6870B364660AEDE2313D41646652CFCE591CFD681BEE053206D404FE'
    $known+='C3F0B46265839D72692182FCADA07C70D54C2B4AB3CBC68D75D5B6E7D5AF240C'
    $known+='FD17DF17CAC480AA04EB49480675D1834D183BE9E8ABA7E3C05FAFBB02E5CEA7'
    $known+='B0BAFBD7879BA29F228C71F39D9FF2EF739C724C633205746ADB561C18171465'
    $known+='2C42F616F59D44997FF58131CD1E262572E3F408418F37A4551F2C81FC240CFC'
    $known+='15906F9591B497F4892A8F17523C60AE671D4E875505FAB5FC71FD8CE30DEB76'
    $known+='F8B21FA1E112C0D6D7CAF698DCE22BAA5BB982E3386B2BBFCD7004165475CD3B'
    $known+='66D65AD991A8F37E3B931791766559CFF4C873772D329F53F8F4856D00E3A43C'
    $known+='457DDE5D5B3518E46F500DBF4FBA2DF80DDECF83E6BED330E685FC92396FA21E'
    $expected='B5912C2E16ECA045E0E9AFDF646B8033C2DE4DBE7D8F5143318ABB5222AEEC81'
    $running=Get-Process -Name RimWorld -ErrorAction SilentlyContinue
}
if(!(Test-Path -LiteralPath $old)){Write-Warning 'No known older build. No changes made.';return}
$installed=(Get-FileHash -LiteralPath $old -Algorithm SHA256).Hash
if($installed -eq $expected){Write-Output 'Atlas RC8 is installed.';return}
if($installed -notin $known){Write-Warning 'Keeping custom installed mod.';return}
if((Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash -ne $expected){Write-Warning 'Source build changed. Keeping installed mod.';return}
if($CheckOnly){Write-Output 'Verified installed and source hashes. RC8 is ready for the next launch.';return}
if($running){Write-Warning 'Game is active. Update deferred.';return}
$token=[guid]::NewGuid().ToString('N')
$staged=Join-Path $directory ("atlas-$token.tmp")
$backup=Join-Path $directory ("atlas-$token.previous")
Copy-Item -LiteralPath $source -Destination $staged
if((Get-FileHash -LiteralPath $staged).Hash -ne $expected -or (Get-FileHash -LiteralPath $old).Hash -ne $installed){throw 'Mod changed while staging.'}
[IO.File]::Replace($staged,$old,$backup)
if($old -ne $final){[IO.File]::Move($old,$final)}
if((Get-FileHash -LiteralPath $final).Hash -ne $expected){throw 'Installed hash mismatch.'}
Write-Output 'RimLink Atlas RC8 installed. Previous binary kept as .previous.'
