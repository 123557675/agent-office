$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$d='../outputs/智能体办公室-第5步'
New-Item -ItemType Directory -Force $d | Out-Null
if(!(Test-Path sdk/lib/net462)){
 Invoke-WebRequest https://api.nuget.org/v3-flatcontainer/microsoft.web.webview2/1.0.4402.50/microsoft.web.webview2.1.0.4402.50.nupkg -OutFile sdk.zip
 Expand-Archive sdk.zip sdk
}
Copy-Item sdk/lib/net462/Microsoft.Web.WebView2.Core.dll,sdk/lib/net462/Microsoft.Web.WebView2.WinForms.dll,sdk/runtimes/win-x64/native/WebView2Loader.dll,sdk/LICENSE.txt,sdk/NOTICE.txt $d -Force
& C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe /nologo /codepage:65001 /target:winexe /platform:x64 /optimize /r:System.Web.Extensions.dll,System.Net.Http.dll,System.Security.dll,sdk/lib/net462/Microsoft.Web.WebView2.Core.dll,sdk/lib/net462/Microsoft.Web.WebView2.WinForms.dll /resource:avatars\chatgpt.png,chatgpt.png /resource:avatars\deepseek.png,deepseek.png /resource:avatars\doubao.png,doubao.png /resource:avatars\gemini.png,gemini.png /resource:avatars\grok.png,grok.png /resource:avatars\nono.png,nono.png /resource:avatars\claude.png,claude.png /resource:office.html,ui "/out:$d/智能体办公室.exe" Office.cs
if($LASTEXITCODE){throw 'Build failed'}
