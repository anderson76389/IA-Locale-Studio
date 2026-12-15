# Run on a trusted Windows PC, not in GitHub Actions.
$ErrorActionPreference = 'Stop'
$repo = 'anderson76389/IA-Locale-Studio'
$names = @('IA_ANDROID_KEYSTORE_B64','IA_ANDROID_KEYSTORE_PASSWORD','IA_ANDROID_KEY_ALIAS','IA_ANDROID_KEY_PASSWORD')
Get-Command gh,keytool -ErrorAction Stop | Out-Null
& gh auth status --hostname github.com
if ($LASTEXITCODE -ne 0) { throw 'Authentifiez-vous d''abord avec gh auth login.' }
$listed = & gh secret list --repo $repo --json name --jq '.[].name'
if ($LASTEXITCODE -ne 0) { throw 'Impossible de vérifier les secrets du dépôt.' }
$present = @($names | Where-Object { $listed -contains $_ })
if ($present.Count -eq $names.Count) {
    Write-Host 'La signature est déjà configurée. Aucun secret modifié.'
    exit 0
}
if ($present.Count -gt 0) {
    throw 'Configuration partielle détectée. Ne remplacez pas la clé existante ; restaurez les secrets manquants depuis votre sauvegarde.'
}
$dir = Join-Path $env:LOCALAPPDATA 'Claude-signing'
New-Item -ItemType Directory -Force -Path $dir | Out-Null
# The directory is private to the current Windows user and SYSTEM.
$sid = [System.Security.Principal.WindowsIdentity]::GetCurrent().User.Value
& icacls $dir /inheritance:r /grant:r "*$($sid):(OI)(CI)F" /grant:r '*S-1-5-18:(OI)(CI)F' | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Impossible de protéger le dossier de signature.' }
$key = Join-Path $dir 'claude-android.p12'
$passFile = Join-Path $dir 'password.txt'
$alias = 'claude'
if ((Test-Path $key) -ne (Test-Path $passFile)) {
    throw 'Sauvegarde locale incomplète. Ne générez pas une nouvelle clé.'
}
if (!(Test-Path $key)) {
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $password = -join ($bytes | ForEach-Object { $_.ToString('x2') })
    $env:CLAUDE_STOREPASS = $password
    try {
        & keytool -genkeypair -storetype PKCS12 -keystore $key -storepass:env CLAUDE_STOREPASS -keypass:env CLAUDE_STOREPASS -alias $alias -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Claude Android'
        if ($LASTEXITCODE -ne 0) { throw 'Création du keystore impossible.' }
        [System.IO.File]::WriteAllText($passFile,$password,[System.Text.UTF8Encoding]::new($false))
    } finally { Remove-Item Env:CLAUDE_STOREPASS -ErrorAction SilentlyContinue }
} else {
    $password = [System.IO.File]::ReadAllText($passFile).Trim()
}
if ($password.Length -lt 32) { throw 'Mot de passe de sauvegarde invalide.' }
$env:CLAUDE_STOREPASS = $password
try {
    & keytool -list -keystore $key -storepass:env CLAUDE_STOREPASS -alias $alias | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'La clé locale ne correspond pas à sa sauvegarde.' }
} finally { Remove-Item Env:CLAUDE_STOREPASS -ErrorAction SilentlyContinue }
$values = @{
    IA_ANDROID_KEYSTORE_B64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($key))
    IA_ANDROID_KEYSTORE_PASSWORD = $password
    IA_ANDROID_KEY_ALIAS = $alias
    IA_ANDROID_KEY_PASSWORD = $password
}
foreach ($name in $names) {
    # GitHub CLI reads secret values from stdin, not command-line arguments.
    $values[$name] | & gh secret set $name --repo $repo
    if ($LASTEXITCODE -ne 0) { throw "Échec de configuration de $name. Conservez votre sauvegarde locale." }
}
Write-Host "Signature configurée. Conservez la clé et le mot de passe dans une sauvegarde privée : $dir"
Write-Host 'Relancez le workflow Desktop sur main. Ne désinstallez pas une ancienne version Android si les certificats diffèrent.'
