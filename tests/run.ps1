param([switch]$World,[string]$Python="python",[string]$Jdk=$env:JAVA_HOME)
$ErrorActionPreference='Stop'
$base=Split-Path -Parent $PSScriptRoot
$c=(New-Item -ItemType Directory -Path "$base\.cache\checks" -Force).FullName
Get-ChildItem -LiteralPath $PSScriptRoot -File | Where-Object {$_.Extension -in '.java','.cs','.py'} | Copy-Item -Destination $c -Force
$extra=@()
$parts=(Get-ChildItem "$base/windows" -File -Filter '*.cs' | Where-Object {$_.Name -notin 'Window.cs','EngineHost.cs','CameraService.cs'}).FullName
if($World){
    $py=$Python
    & $py -X utf8 "$c/prepare_world.py"
    if($LASTEXITCODE){throw 'simulation runtime'}
    $extra=@('/define:REAL_SERVICE', '/r:System.IO.Compression.dll','/r:System.IO.Compression.FileSystem.dll',"/resource:$c\world.zip,SuijingEngine","/resource:$c\world.hashes,EngineHashes","$base\windows\CameraService.cs","$base\windows\EngineHost.cs")
}
& "$env:WINDIR/Microsoft.NET/Framework64/v4.0.30319/csc.exe" /nologo /optimize+ /unsafe /platform:x64 /codepage:65001 /r:System.Drawing.dll /r:System.Windows.Forms.dll /r:System.Core.dll /r:System.Security.dll /r:System.Web.Extensions.dll /define:FAKE_INPUT /target:exe /main:Suijing.Sim /utf8output "/out:$c\Sim.exe" "$c\Sim.cs" @parts @extra
if($LASTEXITCODE){throw 'simulation build'}
$jk=Join-Path $Jdk "bin"
$app="$base\android\app"
[IO.File]::WriteAllText("$c\LensLink.java",([IO.File]::ReadAllText("$app\LensLink.java").Replace('PORT=49832','PORT=49872')))
& "$jk\javac.exe" -encoding UTF-8 -d $c "$app\GamePcm.java" "$c\LensLink.java" "$app\LensGeometry.java" "$app\DrivingLens.java" "$c\Sim.java"
if($LASTEXITCODE){throw 'java'}
$pc=Start-Process -FilePath "$c\Sim.exe" -ArgumentList 'pair-test.tmp' -WorkingDirectory $c -WindowStyle Hidden -PassThru -RedirectStandardOutput "$c\sim.log" -RedirectStandardError "$c\sim-error.log"
Start-Sleep -Milliseconds 900
& "$jk\java.exe" -cp "$c" cn.suijing.lens.Sim "$c\pair-test.tmp"
$code=$LASTEXITCODE
if(!$pc.WaitForExit(46000)){throw 'simulation timeout'}
Get-Content -LiteralPath "$c\sim.log","$c\sim-error.log" -Encoding utf8
if($pc.ExitCode -ne 0 -or $code -ne 0){throw 'sim failed'}
if(!$World){
    & $Python -X utf8 "$c/check_poses.py"
    if($LASTEXITCODE){throw 'pose tests failed'}
}
if($World){
    & $py -X utf8 "$c/check_world.py"
    if($LASTEXITCODE){throw 'world checks'}
}
