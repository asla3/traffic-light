# One-time signing setup for asla3/traffic-light. Run locally, not in CI.
# Prerequisites: Java JDK (keytool), GitHub CLI (gh), authenticated as a repo admin.
param(
    [string]$KeystorePath = (Join-Path $HOME '.traffic-light-signing\traffic-light.p12')
)

$ErrorActionPreference = 'Stop'
$repo = 'asla3/traffic-light'
$secretName = 'TRAFFIC_LIGHT_SIGNING'
$certName = 'TRAFFIC_LIGHT_CERT_SHA256'

if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
    throw 'Install GitHub CLI (gh) first, then run gh auth login.'
}
& gh auth status --hostname github.com
if ($LASTEXITCODE -ne 0) { throw 'Run gh auth login first.' }

$keytool = Get-Command keytool -ErrorAction SilentlyContinue
if ($keytool) {
    $keytool = $keytool.Source
} elseif ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\keytool.exe'))) {
    $keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
} elseif (Test-Path "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe") {
    $keytool = "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe"
} else {
    throw 'Java keytool not found. Install a JDK or configure JAVA_HOME.'
}

# Never overwrite an existing signing secret (rotation breaks installed apps).
$existingSecrets = & gh secret list --repo $repo
if ($LASTEXITCODE -ne 0) { throw 'Unable to list repository secrets.' }
if ($existingSecrets -match "^\s*$secretName\s") {
    throw 'A signing secret already exists. Do not replace it. Use the existing key.'
}
$pinned = & gh api "repos/$repo/actions/variables" --paginate --jq '.variables[] | select(.name == "TRAFFIC_LIGHT_CERT_SHA256") | .value'
if ($LASTEXITCODE -ne 0) { throw 'Unable to read repository variables.' }

$KeystorePath = [IO.Path]::GetFullPath($KeystorePath)
if ($pinned -and -not (Test-Path -LiteralPath $KeystorePath)) {
    throw 'A certificate is already pinned. Restore the matching keystore backup instead of generating a new key.'
}
$certFile = [IO.Path]::GetTempFileName()
$secure = Read-Host 'Enter the keystore password (save it in your password manager)' -AsSecureString
$ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try {
    $env:TL_SIGN_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
    if ($env:TL_SIGN_PASSWORD.Length -lt 12 -or $env:TL_SIGN_PASSWORD -match '[^\x20-\x7E]') { throw 'Choose at least 12 printable ASCII characters for Java PKCS12 compatibility.' }

    if (-not (Test-Path -LiteralPath $KeystorePath)) {
        $confirm = Read-Host 'Confirm the new keystore password' -AsSecureString
        $confirmPtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($confirm)
        try {
            if ([Runtime.InteropServices.Marshal]::PtrToStringBSTR($confirmPtr) -cne $env:TL_SIGN_PASSWORD) {
                throw 'Passwords do not match.'
            }
        } finally {
            [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($confirmPtr)
            $confirm.Dispose()
        }
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $KeystorePath) | Out-Null
        & $keytool -genkeypair -keystore $KeystorePath -storetype PKCS12 -alias traffic-light -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Traffic Light Fork' -storepass:env TL_SIGN_PASSWORD -keypass:env TL_SIGN_PASSWORD
        if ($LASTEXITCODE -ne 0) { throw 'Key generation failed.' }
    }
    & $keytool -exportcert -keystore $KeystorePath -storetype PKCS12 -alias traffic-light -storepass:env TL_SIGN_PASSWORD -file $certFile
    if ($LASTEXITCODE -ne 0) { throw 'Cannot read the certificate. Check your key and password.' }
    $fingerprint = (Get-FileHash -LiteralPath $certFile -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($pinned -and $fingerprint -ne $pinned.Trim().ToLowerInvariant()) {
        throw 'The certificate does not match the pinned fingerprint; refusing to replace it.'
    }
    if (-not $pinned) {
        & gh variable set $certName --repo $repo --body $fingerprint
        if ($LASTEXITCODE -ne 0) { throw 'Unable to pin the certificate fingerprint.' }
    }

    # Pipe directly into gh; do not print the JSON, write it to a file, or commit it.
    $config = @{
        keystore = [Convert]::ToBase64String([IO.File]::ReadAllBytes($KeystorePath))
        password = $env:TL_SIGN_PASSWORD
    } | ConvertTo-Json -Compress
    # ASCII-safe JSON keeps Windows PowerShell's native stdin encoding from altering passwords.
    $config = [regex]::Replace($config, '[^\x00-\x7F]', { param($m) '\u' + ('{0:x4}' -f [int][char]$m.Value) })
    $config | & gh secret set $secretName --repo $repo
    if ($LASTEXITCODE -ne 0) { throw 'Unable to save the signing secret. Retry with the same keystore.' }
    Write-Host "Certificate SHA-256: $fingerprint"
    Write-Host "Back up this encrypted keystore somewhere safe: $KeystorePath"
    Write-Host 'Keep the password in your password manager. Do not commit the keystore.'
    & gh workflow run fork-sync.yml --repo $repo --ref main
    if ($LASTEXITCODE -ne 0) {
        Write-Warning 'Signing setup succeeded. Start the sync workflow manually on GitHub Actions.'
    } else {
        Write-Host 'Signed build requested. Check GitHub Actions for the result.'
    }
} finally {
    Remove-Variable config -ErrorAction SilentlyContinue
    Remove-Item Env:\TL_SIGN_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $certFile -Force -ErrorAction SilentlyContinue
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
    $secure.Dispose()
}
