[CmdletBinding()]
param(
    [string]$Jdk=$env:JAVA_HOME,
    [string]$BuildTools="$env:ANDROID_HOME\build-tools\35.0.0",
    [string]$PlatformJar="$env:ANDROID_HOME\platforms\android-35\android.jar",
    [string]$Keystore,
    [string]$PasswordFile
)
$ErrorActionPreference='Stop'
Set-Location -LiteralPath $PSScriptRoot
if(!$Jdk){throw 'Set JAVA_HOME to JDK 17.'}
$j=Join-Path $Jdk 'bin'
$tools=(Resolve-Path -LiteralPath $BuildTools).Path
$platform=(Resolve-Path -LiteralPath $PlatformJar).Path
if(($Keystore -and !$PasswordFile) -or ($PasswordFile -and !$Keystore)){throw 'Pass both Keystore and PasswordFile or neither.'}
if($Keystore){
    $Keystore=(Resolve-Path -LiteralPath $Keystore).Path
    $PasswordFile=(Resolve-Path -LiteralPath $PasswordFile).Path
    foreach($p in @($Keystore,$PasswordFile)){
        if($p.StartsWith($PSScriptRoot+'\',[StringComparison]::OrdinalIgnoreCase)){throw 'Keep signing files outside the source tree.'}
    }
}
function Invoke-SuijingTool([string]$Program,[string[]]$Arguments){
    & $Program @Arguments
    if($LASTEXITCODE){throw "Build failed in $Program ($LASTEXITCODE)"}
}
$out=(New-Item -ItemType Directory -Force -Path 'out').FullName
$b=(New-Item -ItemType Directory -Path ('.cache\android-'+[Guid]::NewGuid().ToString('N')) -Force).FullName
New-Item -ItemType Directory -Force -Path "$b\gen","$b\dex","$b\classes","$b\android-home" | Out-Null
$env:ANDROID_USER_HOME="$b\android-home"
Invoke-SuijingTool "$tools\aapt2.exe" @("compile","--dir","android/app/res","-o","$b\res.zip")
Invoke-SuijingTool "$tools\aapt2.exe" @("link","-I",$platform,"--manifest","android/app/AndroidManifest.xml","--min-sdk-version","29","--target-sdk-version","35","--java","$b\gen","-o","$b\raw.apk","$b\res.zip")
$files=(Get-ChildItem -LiteralPath "android/app","$b\gen" -Filter '*.java' -File -Recurse).FullName
Invoke-SuijingTool "$j\javac.exe" (@("-g:none","-sourcepath","$b\gen","-encoding","UTF-8","-source","8","-target","8","-bootclasspath","$tools\core-lambda-stubs.jar;$platform","-d","$b\classes")+$files)
Invoke-SuijingTool "$j\jar.exe" @("cf","$b\classes.jar","-C","$b\classes",".")
Invoke-SuijingTool "$j\java.exe" @("-classpath","$tools\lib\d8.jar","com.android.tools.r8.D8","--min-api","29","--release","--lib",$platform,"--output","$b\dex","$b\classes.jar")
Invoke-SuijingTool "$j\jar.exe" @("uf","$b\raw.apk","-C","$b\dex","classes.dex")
Invoke-SuijingTool "$tools\zipalign.exe" @("-f","-p","4","$b\raw.apk","$out\Suijing-unsigned.apk")
if($Keystore){
    Invoke-SuijingTool "$j\java.exe" @("-jar","$tools\lib\apksigner.jar","sign","--ks",$Keystore,"--ks-pass","file:$PasswordFile","--v4-signing-enabled","false","--out","$out\Suijing-Android.apk","$out\Suijing-unsigned.apk")
    Invoke-SuijingTool "$j\java.exe" @("-jar","$tools\lib\apksigner.jar","verify","$out\Suijing-Android.apk")
    Get-Item -LiteralPath "$out\Suijing-Android.apk" | Select-Object Name,Length
}else{
    Get-Item -LiteralPath "$out\Suijing-unsigned.apk" | Select-Object Name,Length
}
