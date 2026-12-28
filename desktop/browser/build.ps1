# Builds the helper that passes the open site from the Driftlog extension to Serein, into the folder -Out.
param([Parameter(Mandatory)][string]$Out, [Parameter(Mandatory)][string]$Driftlog)
$ErrorActionPreference = 'Stop'

# Part of Windows, so nothing has to be installed.
$compiler = "$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
& $compiler /nologo /optimize /platform:x64 "/out:$Out\SereinBrowser.exe" "$PSScriptRoot\SereinBrowser.cs"
if ($LASTEXITCODE) { exit 1 }

# Browsers make the ID of an extension that isn't from a store out of the folder it is loaded from.
$path = [IO.Path]::GetFullPath($Driftlog).TrimEnd('\')
$hash = [Security.Cryptography.SHA256]::Create().ComputeHash([Text.Encoding]::Unicode.GetBytes($path))
$id = -join ($hash[0..15] | ForEach-Object { [char](97 + ($_ -shr 4)); [char](97 + ($_ -band 15)) })
@"
{
  "name": "com.serein.stats",
  "description": "Passes the open site to Serein",
  "path": "SereinBrowser.exe",
  "type": "stdio",
  "allowed_origins": ["chrome-extension://$id/"]
}
"@ | Set-Content "$Out\com.serein.stats.json" -Encoding Ascii
"Websites: connects Driftlog from $path ($id)"
