$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$localPropsPath = Join-Path $repoRoot 'local.properties'
$sdkDir = $null

if (Test-Path $localPropsPath) {
    foreach ($line in Get-Content $localPropsPath) {
        if ($line -match '^\s*sdk\.dir\s*=\s*(.+)$') {
            $raw = $matches[1].Trim()
            # Unescape Gradle properties escaping (\\ and \:)
            $sdkDir = $raw -replace '\\\\', '\' -replace '\\:', ':'
            break
        }
    }
}

if (-not $sdkDir -and $env:ANDROID_HOME) { $sdkDir = $env:ANDROID_HOME }
if (-not $sdkDir -and $env:ANDROID_SDK_ROOT) { $sdkDir = $env:ANDROID_SDK_ROOT }
if (-not $sdkDir -and $env:LOCALAPPDATA) {
    $candidate = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
    if (Test-Path $candidate) { $sdkDir = $candidate }
}

if (-not $sdkDir -or -not (Test-Path $sdkDir)) {
    throw "Android SDK directory not found. Set sdk.dir in local.properties or ANDROID_HOME."
}

$ndkRoot = Join-Path $sdkDir 'ndk'
if (-not (Test-Path $ndkRoot)) {
    throw "Android NDK directory not found under $ndkRoot."
}

$ndkDir = Get-ChildItem $ndkRoot -Directory |
    Sort-Object { [version]($_.Name -replace '[^0-9.].*$', '') } -Descending |
    Select-Object -First 1

if (-not $ndkDir) {
    throw "No installed NDK found under $ndkRoot."
}

$llvmBin = Join-Path $ndkDir.FullName 'toolchains\llvm\prebuilt\windows-x86_64\bin'
if (-not (Test-Path $llvmBin)) {
    throw "NDK LLVM toolchain bin directory not found: $llvmBin"
}

Write-Host "Using NDK: $($ndkDir.FullName)"

$targets = @(
    @{
        Triple = 'aarch64-linux-android'
        Abi    = 'arm64-v8a'
        Linker = (Join-Path $llvmBin 'aarch64-linux-android33-clang.cmd')
        EnvKey = 'CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER'
    },
    @{
        Triple = 'x86_64-linux-android'
        Abi    = 'x86_64'
        Linker = (Join-Path $llvmBin 'x86_64-linux-android33-clang.cmd')
        EnvKey = 'CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER'
    }
)

$manifestPath = Join-Path $repoRoot 'rust\Cargo.toml'
if (-not (Test-Path $manifestPath)) {
    throw "MiPlayCore submodule manifest not found at $manifestPath. Run 'git submodule update --init --recursive'."
}

$jniLibsRoot = Join-Path $repoRoot 'app\src\main\jniLibs'

foreach ($t in $targets) {
    if (-not (Test-Path $t.Linker)) {
        throw "Expected NDK linker not found: $($t.Linker)"
    }
    Write-Host "Building miplay-core for $($t.Triple) ($($t.Abi))..."
    Set-Item -Path "Env:$($t.EnvKey)" -Value $t.Linker
    $env:RUSTFLAGS = '-C link-arg=-Wl,-soname,libmiplay_core.so -C link-arg=-Wl,-z,max-page-size=16384'
    cargo build --manifest-path $manifestPath -p miplay-core --release --target $t.Triple
    if ($LASTEXITCODE -ne 0) {
        throw "cargo build failed for $($t.Triple) with exit code $LASTEXITCODE"
    }

    $srcSo = Join-Path $repoRoot "rust\target\$($t.Triple)\release\libmiplay_core.so"
    if (-not (Test-Path $srcSo)) {
        throw "Built library not found: $srcSo"
    }

    $dstDir = Join-Path $jniLibsRoot $t.Abi
    New-Item -ItemType Directory -Force -Path $dstDir | Out-Null
    $dstSo = Join-Path $dstDir 'libmiplay_core.so'
    Copy-Item -LiteralPath $srcSo -Destination $dstSo -Force
    $size = (Get-Item $dstSo).Length
    Write-Host "  -> $dstSo ($size bytes)"
}

Write-Host 'Done building MiPlayCore for Android.'
