[CmdletBinding()]
param(
    [string]$Python='python',
    [string]$Zig='zig',
    [string]$Icon,
    [switch]$Offline
)
$ErrorActionPreference='Stop'
Set-Location -LiteralPath $PSScriptRoot
$cache=(New-Item -ItemType Directory -Force -Path '.cache').FullName
$out=(New-Item -ItemType Directory -Force -Path 'out').FullName
function Get-SuijingSource([string]$Name,[string]$Uri,[string]$Hash){
    $path=Join-Path $cache $Name
    if(!(Test-Path -LiteralPath $path)){
        if($Offline){throw "Missing $Name"}
        Invoke-WebRequest -Uri $Uri -OutFile $path -UseBasicParsing
    }
    if((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $Hash){throw "SHA-256 mismatch for $Name"}
}
Get-SuijingSource 'Source-v1.3.0.zip' 'https://github.com/DVS-code/HorizonLens-FH6/archive/refs/tags/v1.3.0.zip' '9be827cb6b509e812773a407038b20fa39a5f8e80f91a07617767535cb58f0fa'
Get-SuijingSource 'python312-embed.zip' 'https://www.python.org/ftp/python/3.12.10/python-3.12.10-embed-amd64.zip' '4acbed6dd1c744b0376e3b1cf57ce906f9dc9e95e68824584c8099a63025a3c3'
if(!$Offline){
    & $Python -m pip install --disable-pip-version-check --only-binary=:all: --require-hashes --no-deps --no-compile --upgrade --target "$cache\deps" -r camera/requirements.txt
    if($LASTEXITCODE){throw 'Dependency installation failed'}
}
& $Python -X utf8 camera/package_core.py
if($LASTEXITCODE){throw 'Camera runtime failed'}
$env:ZIG_GLOBAL_CACHE_DIR=Join-Path $cache 'zig-global'
$env:ZIG_LOCAL_CACHE_DIR=Join-Path $cache 'zig-local'
& $Zig cc -target x86_64-windows-gnu -shared -O3 -s -Wall -Wno-unused-const-variable -o "$cache\LensVideo.dll" capture/lens.c -ld3d11 -ldxgi -ld3dcompiler_47 -luuid
if($LASTEXITCODE){throw 'Video library failed'}
$cs="$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
$options=@('/nologo','/optimize+','/unsafe','/platform:x64','/utf8output','/codepage:65001','/r:System.Drawing.dll','/r:System.Windows.Forms.dll','/r:System.Core.dll','/r:System.Security.dll','/r:System.Web.Extensions.dll','/r:System.IO.Compression.dll','/r:System.IO.Compression.FileSystem.dll')
$options+=@("/resource:$cache\engine.zip,SuijingEngine","/resource:$cache\engine.hashes,EngineHashes","/resource:$cache\LensVideo.dll,LensVideo.dll")
if($Icon){$options+="/win32icon:$Icon"}
$files=(Get-ChildItem -LiteralPath windows -File -Filter '*.cs').FullName
& $cs @options /target:winexe "/out:$out\Suijing-PC.exe" @files
if($LASTEXITCODE){throw 'Windows build failed'}
Get-Item -LiteralPath "$out\Suijing-PC.exe" | Select-Object Name,Length
