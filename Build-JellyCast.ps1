param([string]$OutputDirectory = (Join-Path $PSScriptRoot 'builds'))
$ErrorActionPreference = 'Stop'
$compiler = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
$build = $OutputDirectory
New-Item -ItemType Directory -Force -Path $build | Out-Null
& $compiler /nologo /target:winexe /optimize+ "/win32icon:$PSScriptRoot\player\channelcast.ico" "/out:$build\JellyCast.Windows.exe" /reference:System.Web.Extensions.dll "$PSScriptRoot\player\Program.cs"
if ($LASTEXITCODE -ne 0) { throw 'Windows player compilation failed.' }

