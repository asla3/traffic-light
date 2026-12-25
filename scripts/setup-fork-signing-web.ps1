# One-time signing setup for asla3/traffic-light. Run locally, not in CI.
# Browser-only setup. Requires built-in Windows PowerShell, no GitHub CLI or Java.
param(
    [string]$KeystorePath = (Join-Path $HOME '.traffic-light-signing\traffic-light.p12')
)

$ErrorActionPreference = 'Stop'
$repo = 'asla3/traffic-light'
$secretName = 'TRAFFIC_LIGHT_SIGNING'
$certName = 'TRAFFIC_LIGHT_CERT_SHA256'

# Check these settings in the browser before generating or uploading a key.
Write-Host 'Check https://github.com/asla3/traffic-light/settings/secrets/actions'
Write-Host 'If TRAFFIC_LIGHT_SIGNING already exists, stop. Never overwrite a working signing key.'
if ((Read-Host 'Is TRAFFIC_LIGHT_SIGNING absent? Type YES to continue') -cne 'YES') {
    throw 'Setup cancelled to protect the existing signing key.'
}
Write-Host 'Check https://github.com/asla3/traffic-light/settings/variables/actions'
$pinned = (Read-Host 'Paste the existing TRAFFIC_LIGHT_CERT_SHA256 value, or press Enter if absent').Trim()
if ($pinned -and $pinned -notmatch '^[0-9a-fA-F]{64}$') { throw 'Invalid certificate fingerprint.' }

$KeystorePath = [IO.Path]::GetFullPath($KeystorePath)
if ($pinned -and -not (Test-Path -LiteralPath $KeystorePath)) {
    throw 'A certificate is already pinned. Restore the matching keystore backup instead of generating a new key.'
}
$secure = Read-Host 'Enter the keystore password (save it in your password manager)' -AsSecureString
$ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try {
    $env:TL_SIGN_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
    if ($env:TL_SIGN_PASSWORD.Length -lt 12 -or $env:TL_SIGN_PASSWORD -match '[^\x20-\x7E]') { throw 'Choose at least 12 printable ASCII characters.' }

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
        $newCert = New-SelfSignedCertificate -Type CodeSigningCert -Subject 'CN=Traffic Light Fork' -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -KeyExportPolicy Exportable -CertStoreLocation 'Cert:\CurrentUser\My' -FriendlyName 'traffic-light' -NotAfter (Get-Date).AddYears(27)
        try {
            Export-PfxCertificate -Cert $newCert -FilePath $KeystorePath -Password $secure -CryptoAlgorithmOption TripleDES_SHA1 -ChainOption EndEntityCertOnly | Out-Null
        } finally {
            # This is solely the temporary certificate created by this invocation.
            Remove-Item -LiteralPath ("Cert:\CurrentUser\My\" + $newCert.Thumbprint) -DeleteKey -ErrorAction SilentlyContinue
        }
    }
    $cert = [System.Security.Cryptography.X509Certificates.X509Certificate2]::new($KeystorePath, $secure, [System.Security.Cryptography.X509Certificates.X509KeyStorageFlags]::EphemeralKeySet)
    try {
        if (-not $cert.HasPrivateKey) { throw 'The PFX has no private signing key.' }
        $sha = [System.Security.Cryptography.SHA256]::Create()
        try {
            $fingerprint = [BitConverter]::ToString($sha.ComputeHash($cert.RawData)).Replace('-', '').ToLowerInvariant()
        } finally { $sha.Dispose() }
    } finally { $cert.Dispose() }
    if ($pinned -and $fingerprint -ne $pinned.Trim().ToLowerInvariant()) {
        throw 'The certificate does not match the pinned fingerprint; refusing to replace it.'
    }
    Write-Host "Certificate SHA-256: $fingerprint"
    Write-Host "Back up this encrypted keystore somewhere safe: $KeystorePath"
    Write-Host 'Keep the password in your password manager. Do not commit the keystore.'
    if (-not $pinned) {
        Write-Host 'Create a repository variable named TRAFFIC_LIGHT_CERT_SHA256 with the fingerprint above.'
        Start-Process 'https://github.com/asla3/traffic-light/settings/variables/actions'
        [void](Read-Host 'After saving the variable, press Enter')
    }

    # Copy the secret directly to the local clipboard, not the console or disk.
    # The clipboard holds both the encrypted keystore and its password.
    Write-Warning 'Disable Windows clipboard history/sync before continuing. Paste the next clipboard value ONLY into GitHub Actions Secrets.'
    if ((Read-Host 'Ready to paste the secret into GitHub? Type YES') -cne 'YES') {
        throw 'Cancelled before copying the key. Rerun this script with the same keystore.'
    }
    $config = @{
        keystore = [Convert]::ToBase64String([IO.File]::ReadAllBytes($KeystorePath))
        password = $env:TL_SIGN_PASSWORD
    } | ConvertTo-Json -Compress
    Set-Clipboard -Value $config
    Write-Host 'New repository secret name: TRAFFIC_LIGHT_SIGNING'
    Write-Host 'Paste the clipboard value into the Secret field and save. Do not paste it anywhere else.'
    Start-Process 'https://github.com/asla3/traffic-light/settings/secrets/actions'
    [void](Read-Host 'After saving the secret, press Enter to clear the clipboard')
    if ((Get-Clipboard -Raw) -ceq $config) { Set-Clipboard -Value ' ' }
    Write-Host 'Now run the Sync Traffic Light and build APK workflow on main.'
    Start-Process 'https://github.com/asla3/traffic-light/actions/workflows/fork-sync.yml'
} finally {
    try { if ($null -ne $config -and (Get-Clipboard -Raw) -ceq $config) { Set-Clipboard -Value ' ' } } catch { Write-Warning 'Clear your clipboard manually.' }
    Remove-Variable config -ErrorAction SilentlyContinue
    Remove-Item Env:\TL_SIGN_PASSWORD -ErrorAction SilentlyContinue
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
    $secure.Dispose()
}
