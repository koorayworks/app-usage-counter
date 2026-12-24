# 使用時間カウンタ Windowsエージェント（インストール不要）
# 使い方: タブレット画面に出ているIPとトークンを下に書いて、PowerShellで実行
#   powershell -ExecutionPolicy Bypass -File counter-agent.ps1
# 自動起動したい場合は、スタートアップフォルダにこのファイルへの
# ショートカット（上記コマンド）を置く。

$Tablet = ""                     # 空なら自動探索（固定IP不要）
$Token  = "xxxxxxxx"             # タブレット画面のトークン
$Targets = @{
    "RobloxPlayerBeta" = "Roblox"
    # "RobloxStudioBeta" = "Roblox Studio"
}

Add-Type @"
using System;
using System.Runtime.InteropServices;
public class Fg {
    [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
    [DllImport("kernel32.dll")] public static extern IntPtr GetConsoleWindow();
    [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int cmd);
}
"@

# Hide own console so it never pops to the foreground.
[void][Fg]::ShowWindow([Fg]::GetConsoleWindow(), 0)

function Find-Tablet {
    $ip = (Get-NetIPAddress -AddressFamily IPv4 |
        Where-Object { $_.IPAddress -like "192.168.*" } |
        Select-Object -First 1).IPAddress
    if (-not $ip) { return $null }
    $prefix = $ip.Substring(0, $ip.LastIndexOf(".") + 1)
    foreach ($i in 1..254) {
        $host2 = "$prefix$i"
        try {
            $nonce = [guid]::NewGuid().ToString()
            $r = Invoke-WebRequest -Uri "http://${host2}:8765/ping?nonce=$nonce" -UseBasicParsing -TimeoutSec 1
            $hmac = New-Object System.Security.Cryptography.HMACSHA256
            $hmac.Key = [Text.Encoding]::UTF8.GetBytes($Token)
            $hash = ($hmac.ComputeHash([Text.Encoding]::UTF8.GetBytes($nonce)) |
                ForEach-Object { $_.ToString("x2") }) -join ""
            if ($r.Content.Trim() -eq "app-usage-counter:$hash") {
                Write-Host "タブレット発見: $host2"
                return "${host2}:8765"
            }
        } catch { }
    }
    return $null
}

# Accept a bare IP in $Tablet by adding the port.
if ($Tablet -and $Tablet -notlike "*:*") { $Tablet = "${Tablet}:8765" }
$script:Web = New-Object System.Net.WebClient

function Send-Event($app, $state) {
    if (-not $script:Tablet) { $script:Tablet = Find-Tablet }
    if (-not $script:Tablet) { return }
    try {
        $url = "http://$script:Tablet/event?app=$([uri]::EscapeDataString($app))&state=$state&ts=$([DateTimeOffset]::Now.ToUnixTimeSeconds())&token=$Token"
        $script:Web.DownloadString($url) | Out-Null
    } catch {
        $script:Tablet = $null
    }
}

$active = @{}      # app -> $true if session open
$awaySince = @{}   # app -> time foreground was lost
$lastBeat = Get-Date

Write-Host "カウンタエージェント開始 (Ctrl+Cで終了)"
while ($true) {
    $fgApp = $null
    $hwnd = [Fg]::GetForegroundWindow()
    if ($hwnd -ne [IntPtr]::Zero) {
        $pid2 = 0
        [Fg]::GetWindowThreadProcessId($hwnd, [ref]$pid2) | Out-Null
        try {
            $proc = Get-Process -Id $pid2 -ErrorAction Stop
            if ($Targets.ContainsKey($proc.ProcessName)) {
                $fgApp = $Targets[$proc.ProcessName]
            }
        } catch { }
    }

    foreach ($app in $Targets.Values) {
        if ($app -eq $fgApp) {
            $awaySince.Remove($app)
            if (-not $active[$app]) {
                $active[$app] = $true
                Send-Event $app "start"
                Write-Host "$(Get-Date -Format HH:mm:ss) $app 開始"
            }
        } elseif ($active[$app]) {
            if (-not $awaySince.ContainsKey($app)) {
                $awaySince[$app] = Get-Date
            } elseif (((Get-Date) - $awaySince[$app]).TotalSeconds -ge 3) {
                $active[$app] = $false
                $awaySince.Remove($app)
                Send-Event $app "stop"
                Write-Host "$(Get-Date -Format HH:mm:ss) $app 終了"
            }
        }
    }

    if (((Get-Date) - $lastBeat).TotalSeconds -ge 5) {
        $lastBeat = Get-Date
        foreach ($app in $Targets.Values) {
            if ($active[$app]) { Send-Event $app "heartbeat" }
        }
    }
    Start-Sleep -Milliseconds 1000
}
