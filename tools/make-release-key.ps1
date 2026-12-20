# Shiori の release 版に署名する鍵を作る。1度だけ実行する。
# 鍵とパスワードは %USERPROFILE%\.shiori-signing に置く（プロジェクトの外）。
$ErrorActionPreference = 'Stop'
$dir = Join-Path $env:USERPROFILE '.shiori-signing'
$jks = Join-Path $dir 'shiori-release.jks'
if (Test-Path $jks) { Write-Host "鍵はもうあります: $jks"; Write-Host '作り直すと、今の release 版を同じアプリとして更新できなくなります。'; exit 1 }

$keytool = 'C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe'
if (-not (Test-Path $keytool)) { $keytool = (Get-Command keytool -ErrorAction Stop).Source }

function Read-Plain($prompt) {
    $s = Read-Host -Prompt $prompt -AsSecureString
    [Runtime.InteropServices.Marshal]::PtrToStringBSTR([Runtime.InteropServices.Marshal]::SecureStringToBSTR($s))
}
while ($true) {
    $pw = Read-Plain '鍵のパスワード（半角6文字以上。英数字と記号）'
    if ($pw.Length -lt 6 -or $pw -notmatch '^[\x21-\x7E]+$') { Write-Host '半角6文字以上で、空白や全角を含まないものにしてください。'; continue }
    if ((Read-Plain 'もう一度') -ne $pw) { Write-Host '一致しませんでした。もう一度入れてください。'; continue }
    break
}

New-Item -ItemType Directory -Force $dir | Out-Null
$env:SHIORI_KEY_PW = $pw
try {
    & $keytool -genkeypair -keystore $jks -storetype PKCS12 -alias shiori -keyalg RSA -keysize 3072 -validity 36500 `
        -dname 'CN=Shiori' -storepass:env SHIORI_KEY_PW -keypass:env SHIORI_KEY_PW
    if ($LASTEXITCODE -ne 0) { throw '鍵を作れませんでした。' }
} finally { Remove-Item Env:SHIORI_KEY_PW }

$esc = $pw.Replace('\', '\\')
$props = "storeFile=shiori-release.jks`nkeyAlias=shiori`nstorePassword=$esc`nkeyPassword=$esc`n"
[IO.File]::WriteAllText((Join-Path $dir 'signing.properties'), $props, [Text.Encoding]::ASCII)

Write-Host ''
Write-Host "鍵を作りました: $dir"
Write-Host 'このフォルダは、USBメモリなど別の場所にもコピーして保管してください。'
Write-Host '失くすと、release 版を同じアプリとして更新できなくなります。'
