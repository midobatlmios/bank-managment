# Shows the emails GreenMail caught (the bank's dev mail catcher, started by start-bank.ps1).
# GreenMail has no inbox page, only an API on http://127.0.0.1:8025, so this script reads it.
#
#   .\scripts\show-emails.ps1                          all caught emails, newest last
#   .\scripts\show-emails.ps1 -To someone@example.com  only that person's emails
#   .\scripts\show-emails.ps1 -Last 3                  only the last 3
#   .\scripts\show-emails.ps1 -Clear                   delete all caught emails
#
# Emails live in GreenMail's memory only: Stop Bank deletes them.
param(
    [string]$To,
    [int]$Last = 0,
    [switch]$Clear
)
$ErrorActionPreference = 'Stop'
$api = 'http://127.0.0.1:8025/api'

try {
    $null = Invoke-RestMethod "$api/service/readiness" -TimeoutSec 3
} catch {
    Write-Host 'GreenMail is not running (start the bank with Start Bank).' -ForegroundColor Yellow
    exit 1
}

if ($Clear) {
    $null = Invoke-RestMethod "$api/mail/purge" -Method Post
    Write-Host 'All caught emails deleted.'
    exit 0
}

# Quoted-printable: "=C3=A7" is one byte written as text, "=" at a line end joins two lines.
function ConvertFrom-QuotedPrintable([string]$text) {
    $text = $text -replace "=\r?\n", ''
    $bytes = New-Object System.Collections.Generic.List[byte]
    for ($i = 0; $i -lt $text.Length; $i++) {
        if ($text[$i] -eq '=' -and $i + 2 -lt $text.Length -and $text.Substring($i + 1, 2) -match '^[0-9A-Fa-f]{2}$') {
            $bytes.Add([Convert]::ToByte($text.Substring($i + 1, 2), 16)); $i += 2
        } else {
            $bytes.AddRange([Text.Encoding]::UTF8.GetBytes([string]$text[$i]))
        }
    }
    [Text.Encoding]::UTF8.GetString($bytes.ToArray())
}

# Every address that received mail is a GreenMail "user". The bank's SMTP login shows up as one
# too (GreenMail creates a user for any login); it has no emails, so it never prints.
# GreenMail's answers don't name their character set, and Windows PowerShell 5.1 then reads them
# as Latin-1 ("reçu" becomes "reÃ§u"): read the bytes and decode them as UTF-8 ourselves.
# ConvertFrom-Json hands a JSON list back as ONE item (an empty list too): "| ForEach-Object"
# unrolls it into its elements, so an empty list gives nothing.
function Get-List([string]$url) {
    $response = Invoke-WebRequest $url -UseBasicParsing
    [Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray()) | ConvertFrom-Json | ForEach-Object { $_ }
}
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$users = @(Get-List "$api/user")
if ($To) {
    $users = @($users | Where-Object { $_.email -eq $To })
    if ($users.Count -eq 0) { Write-Host "No emails caught for $To."; exit 0 }
}
$emails = foreach ($user in $users) {
    $address = [uri]::EscapeDataString($user.email)
    foreach ($m in @(Get-List "$api/user/$address/messages/INBOX")) {
        $raw = $m.mimeMessage -replace "`r`n", "`n"
        $split = $raw.IndexOf("`n`n")
        $headers = $raw.Substring(0, $split)
        $body = $raw.Substring($split + 2)
        if ($headers -match '(?mi)^Content-Transfer-Encoding:\s*quoted-printable') { $body = ConvertFrom-QuotedPrintable $body }
        elseif ($headers -match '(?mi)^Content-Transfer-Encoding:\s*base64') { $body = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String(($body -replace '\s', ''))) }
        $date = if ($headers -match '(?mi)^Date:\s*(.+?)\s*(\(.*\))?$') { [DateTimeOffset]::Parse($Matches[1]) } else { [DateTimeOffset]::MinValue }
        [pscustomobject]@{ To = $user.email; Date = $date; Subject = $m.subject; Body = $body.Trim() }
    }
}
$emails = @($emails | Sort-Object Date)
if ($Last -gt 0) { $emails = @($emails | Select-Object -Last $Last) }

if ($emails.Count -eq 0) { Write-Host 'No emails caught yet.'; exit 0 }
foreach ($e in $emails) {
    Write-Host ('-' * 70) -ForegroundColor DarkGray
    Write-Host "To:      $($e.To)"
    Write-Host "Date:    $($e.Date.ToString('yyyy-MM-dd HH:mm:ss'))"
    Write-Host "Subject: $($e.Subject)" -ForegroundColor Cyan
    Write-Host ''
    Write-Host $e.Body
}
Write-Host ('-' * 70) -ForegroundColor DarkGray
Write-Host "$($emails.Count) email(s)."
