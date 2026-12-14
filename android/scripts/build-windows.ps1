param(
    [string]$Sdk = '',
    [string]$JavaHome = '',
    [string]$Ndk = '',
    [string]$CMake = '',
    [string]$OutputDirectory = '',
    [string]$BuildTools = '36.0.0',
    [string]$Platform = 'android-37.0',
    # zakuroishi (the library app) or exalt (EmblemDS: its own package, android/exalt manifest and resources)
    [ValidateSet('zakuroishi','exalt')][string]$Flavor = 'zakuroishi',
    # FFmpeg for arm64 Android (android/scripts/build-ffmpeg.sh's prefix): ships libexalt_ffmpeg.so and FFmpeg's
    # libraries, which HD movie import decodes with; without it the import says it isn't available
    [string]$FFmpeg = '',
    # a release build ("1.0" or "v1.0", the release's tag): needs -Flavor exalt and the release key, and android/exalt's
    # manifest must already carry this versionName (with a raised versionCode), or players would be offered an update
    # the in-app updater can't install
    [string]$ReleaseVersion = ''
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$repo = (Resolve-Path "$PSScriptRoot/../..").Path
if (!$Sdk) { $Sdk = $env:ANDROID_HOME }
if (!$Sdk) { $Sdk = Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'Android/Sdk' }
if (!$JavaHome) { $JavaHome = 'C:/Program Files/Android/Android Studio/jbr' }
if (!(Test-Path "$JavaHome/bin/javac.exe")) { $JavaHome = $env:JAVA_HOME }
if (!$Ndk) { $Ndk = Join-Path $repo 'build/toolchain/android-ndk-r27c' }
if (!$CMake) { $CMake = Join-Path $repo 'build/toolchain/cmake-3.31.6-windows-x86_64/bin/cmake.exe' }
if (!$OutputDirectory) { $OutputDirectory = Join-Path $repo 'build/android-windows' }
$out = [IO.Path]::GetFullPath($OutputDirectory)
if ($ReleaseVersion) {
    $version = $ReleaseVersion -replace '^v',''
    if ($Flavor -ne 'exalt') { throw "-ReleaseVersion $ReleaseVersion needs -Flavor exalt" }
    $releaseKey = Join-Path $out 'private-signing/exaltds-release.p12'
    if (!(Test-Path -LiteralPath $releaseKey)) { throw "Release $version must be signed with the release key, and $releaseKey is missing" }
    $releaseManifest = Join-Path $repo 'android/exalt/AndroidManifest.xml'
    $manifestRoot = ([xml](Get-Content -Raw -LiteralPath $releaseManifest)).DocumentElement
    $androidNs = 'http://schemas.android.com/apk/res/android'
    $manifestVersion = $manifestRoot.GetAttribute('versionName',$androidNs)
    if ($manifestVersion -ne $version) {
        throw "Release $version, but $releaseManifest has versionName $manifestVersion (versionCode $($manifestRoot.GetAttribute('versionCode',$androidNs))): raise versionName and versionCode there first"
    }
    # The in-app updater refuses an APK whose versionCode isn't above the installed one, so a release that doesn't
    # raise it reaches nobody. Released versions are the tags v* (ExaltDS and EmblemDS) and 3comp/v* (teton-dev/3comp,
    # whose v1.0.0 would clash with EmblemDS's here, so its tags are fetched under 3comp/). Fetch both first.
    $manifestCode = [int]$manifestRoot.GetAttribute('versionCode',$androidNs)
    $releasedCode = 0; $releasedTag = ''
    $tags = @(git -C $repo tag --list 'v*' '3comp/v*')
    if ($LASTEXITCODE -ne 0) { throw "Cannot list the release tags of $repo" }
    foreach ($tag in $tags) {
        # tags from before the exalt flavor have no such manifest
        if (!(git -C $repo ls-tree --name-only $tag -- android/exalt/AndroidManifest.xml)) { continue }
        $tagged = git -C $repo show "${tag}:android/exalt/AndroidManifest.xml"
        if ($LASTEXITCODE -ne 0) { throw "Cannot read $tag's android/exalt/AndroidManifest.xml" }
        $code = [int]([xml]($tagged -join "`n")).DocumentElement.GetAttribute('versionCode',$androidNs)
        if ($code -gt $releasedCode) { $releasedCode = $code; $releasedTag = $tag }
    }
    # with no tags (a shallow or tagless checkout) every versionCode would pass, the released ones too
    if (!$releasedTag) { throw "Release ${version}: no v* or 3comp/v* tag with android/exalt/AndroidManifest.xml in $repo, so the released versionCode is unknown: fetch the release repository's tags first" }
    if ($manifestCode -le $releasedCode) {
        throw "Release $version has versionCode $manifestCode, not above ${releasedTag}'s ${releasedCode}: raise it in $releaseManifest"
    }
    # every release so far shipped HD movie decoding (android/scripts/build-ffmpeg.sh)
    if (!$FFmpeg) { throw "Release $version needs -FFmpeg (the FFmpeg prefix android/scripts/build-ffmpeg.sh made)" }
    # releases carry no telemetry address: the key in local-res has shipped before and is public
    if (Test-Path -LiteralPath (Join-Path $repo 'android/exalt/local-res')) {
        throw "Release $version must not include android/exalt/local-res (telemetry address and key); build from a checkout without it"
    }
}
# EmblemDS's game picker: its pictures, font, menu music and sounds (android/exalt/assets), bundled whole
$pickerAssetFolders = @('picker','fonts','menu_music')
$ndkBin = Join-Path $Ndk 'toolchains/llvm/prebuilt/windows-x86_64/bin'
$tools = Join-Path $Sdk "build-tools/$BuildTools"
$androidJar = Join-Path $Sdk "platforms/$Platform/android.jar"
foreach ($file in @($CMake, "$Ndk/prebuilt/windows-x86_64/bin/make.exe", "$ndkBin/aarch64-linux-android30-clang.cmd", "$ndkBin/llvm-strip.exe",
    "$JavaHome/bin/javac.exe", "$JavaHome/bin/jar.exe", "$tools/aapt2.exe",
    "$tools/aapt.exe", "$tools/d8.bat", "$tools/zipalign.exe", "$tools/apksigner.bat", $androidJar)) {
    if (!(Test-Path -LiteralPath $file)) { throw "Missing tool: $file" }
}
$run = (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [guid]::NewGuid().ToString('N').Substring(0,8)
$work = Join-Path $out "work-$run"
New-Item -ItemType Directory -Force "$work/classes", "$work/dex", "$work/lib/arm64-v8a" | Out-Null
$log = Join-Path $out "build-$run.log"
$identity = @{
    zakuroishi = @{ Apk = 'zakuro-android-test'; Package = 'io.github.zakuro.android'; Launcher = 'io.github.zakuro.android.Launcher'; AppDir = 'android/app/src/main' }
    exalt      = @{ Apk = 'exaltds'; Package = 'io.github.exaltds'; Launcher = 'io.github.zakuro.android.GamePicker'; AppDir = 'android/exalt' }
}[$Flavor]
$apk = Join-Path $out ($identity.Apk + "-$run.apk")
$package = $identity.Package
$launcherActivity = $identity.Launcher
$appDir = $identity.AppDir
# EmblemDS builds the game's code on the device (android/exalt/clang-kit.py)
$compilerKit = $Flavor -eq 'exalt'
function Invoke-Tool([string]$Exe, [string[]]$Arguments) {
    # Windows PowerShell 5.1 turns native stderr into terminating errors under Stop;
    # the exit code below is the real failure signal.
    $ErrorActionPreference = 'Continue'
    & $Exe @Arguments 2>&1 | ForEach-Object { "$_" } | Tee-Object -FilePath $log -Append | Out-Host
    if ($LASTEXITCODE -ne 0) {
        $failure = [Exception]::new("$Exe failed with exit $LASTEXITCODE; log: $log")
        $failure.Data['ExitCode'] = $LASTEXITCODE
        throw $failure
    }
}
$vars = @('JAVA_HOME','PATH','CARGO_TARGET_DIR','CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER',
    'CARGO_ENCODED_RUSTFLAGS','CC_aarch64_linux_android','AR_aarch64_linux_android')
$previous = @{}
foreach ($name in $vars) { $previous[$name] = [Environment]::GetEnvironmentVariable($name,'Process') }
$oldLocation = Get-Location
$buildLock = $null
try {
    Set-Location $repo
    $env:JAVA_HOME = $JavaHome
    $env:PATH = "$JavaHome/bin;$ndkBin;$env:PATH"
    # GNU dlltool does not quote its temporary prefix when the target path has spaces.
    $env:CARGO_TARGET_DIR = Join-Path ([IO.Path]::GetTempPath()) 'zakuro-android-target'
    if ($env:CARGO_TARGET_DIR -match '\s') { throw 'Windows GNU build requires a TEMP path without spaces' }
    Write-Host "Cargo cache: $env:CARGO_TARGET_DIR"
    New-Item -ItemType Directory -Force $env:CARGO_TARGET_DIR | Out-Null
    try {
        $buildLock = [IO.FileStream]::new((Join-Path $env:CARGO_TARGET_DIR '.build.lock'),
            [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
    } catch [IO.IOException] {
        throw "Cannot acquire Windows build lock at $env:CARGO_TARGET_DIR/.build.lock; another build may be running."
    }
    $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = "$ndkBin/aarch64-linux-android30-clang.cmd"
    # Panic messages carry source paths; remap the ones that hold this machine's user name and folders (Cargo
    # home, the repository, and the target folder, where build scripts write generated code). The encoded form
    # separates flags with 0x1F, so these paths may hold spaces; with --target it reaches the Android code only.
    $cargoHome = if ($env:CARGO_HOME) { $env:CARGO_HOME } else { Join-Path $HOME '.cargo' }
    $env:CARGO_ENCODED_RUSTFLAGS = @('-C','link-arg=-Wl,-z,max-page-size=16384',"--remap-path-prefix=$cargoHome=/cargo",
        "--remap-path-prefix=$repo=/src","--remap-path-prefix=$env:CARGO_TARGET_DIR=/target") -join [char]0x1F
    $env:CC_aarch64_linux_android = $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER
    $env:AR_aarch64_linux_android = "$ndkBin/llvm-ar.exe"
    $driverBuild = Join-Path $env:CARGO_TARGET_DIR 'adrenotools'
    # MinGW Makefiles uses an 8.3 compiler name, losing clang++'s C++ driver selection.
    Invoke-Tool $CMake @('-S',"$repo/android/third_party/libadrenotools",'-B',$driverBuild,'-G','MinGW Makefiles',
        "-DCMAKE_MAKE_PROGRAM=$Ndk/prebuilt/windows-x86_64/bin/make.exe",
        "-DCMAKE_TOOLCHAIN_FILE=$Ndk/build/cmake/android.toolchain.cmake",
        '-DANDROID_ABI=arm64-v8a','-DANDROID_PLATFORM=android-30','-DANDROID_STL=c++_static',
        '-DCMAKE_CXX_FLAGS=--driver-mode=g++',
        '-DBUILD_SHARED_LIBS=ON','-DCMAKE_BUILD_TYPE=Release','-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384')
    Invoke-Tool $CMake @('--build',$driverBuild,'--parallel','4')
    foreach ($library in @('libadrenotools.so','libhook_impl.so','libmain_hook.so','libfile_redirect_hook.so','libgsl_alloc_hook.so')) {
        $found = @(Get-ChildItem $driverBuild -Recurse -File -Filter $library)
        if ($found.Count -ne 1) { throw "Missing or duplicate driver support library: $library" }
        Invoke-Tool "$ndkBin/llvm-strip.exe" @('-o',"$work/lib/arm64-v8a/$library",$found[0].FullName)
    }
    $lsfgBuild = Join-Path $env:CARGO_TARGET_DIR 'lsfg-bridge'
    Invoke-Tool $CMake @('-S',"$repo/android/third_party/lsfg",'-B',$lsfgBuild,'-G','MinGW Makefiles',
        "-DCMAKE_MAKE_PROGRAM=$Ndk/prebuilt/windows-x86_64/bin/make.exe",
        "-DCMAKE_TOOLCHAIN_FILE=$Ndk/build/cmake/android.toolchain.cmake",
        '-DANDROID_ABI=arm64-v8a','-DANDROID_PLATFORM=android-30','-DANDROID_STL=c++_static',
        '-DCMAKE_CXX_FLAGS=--driver-mode=g++',
        '-DCMAKE_BUILD_TYPE=Release','-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384')
    Invoke-Tool $CMake @('--build',$lsfgBuild,'--parallel','8')
    Invoke-Tool "$ndkBin/llvm-strip.exe" @('-o',"$work/lib/arm64-v8a/liblsfg_bridge.so","$lsfgBuild/liblsfg_bridge.so")
    if ($Flavor -eq 'exalt') {
        # update decryption (android/third_party/cia3ds, UpdateDecrypt.java): only EmblemDS downloads game updates
        Invoke-Tool 'python' @('-I',"$repo/android/cia3ds/fetch.py")
        $cia3dsBuild = Join-Path $env:CARGO_TARGET_DIR 'cia3ds'
        Invoke-Tool $CMake @('-S',"$repo/android/third_party/cia3ds",'-B',$cia3dsBuild,'-G','MinGW Makefiles',
            "-DCMAKE_MAKE_PROGRAM=$Ndk/prebuilt/windows-x86_64/bin/make.exe",
            "-DCMAKE_TOOLCHAIN_FILE=$Ndk/build/cmake/android.toolchain.cmake",
            '-DANDROID_ABI=arm64-v8a','-DANDROID_PLATFORM=android-30','-DANDROID_STL=c++_static',
            '-DCMAKE_CXX_FLAGS=--driver-mode=g++',
            '-DCMAKE_BUILD_TYPE=Release','-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384')
        Invoke-Tool $CMake @('--build',$cia3dsBuild,'--parallel','8')
        Invoke-Tool "$ndkBin/llvm-strip.exe" @('-o',"$work/lib/arm64-v8a/libcia3ds.so","$cia3dsBuild/libcia3ds.so")
    }
    Invoke-Tool 'rustup' @('target','add','--toolchain','1.95.0','aarch64-linux-android')
    Invoke-Tool 'cargo' @('+1.95.0','build','--release','--locked','--target','aarch64-linux-android',
        '-p','zakuro-android','--lib','--features','zakuro-gpu/vulkan')
    Invoke-Tool "$ndkBin/llvm-strip.exe" @('-o',"$work/lib/arm64-v8a/libzakuro_android.so",
        "$env:CARGO_TARGET_DIR/aarch64-linux-android/release/libzakuro_android.so")
    # HD movie import's decoding: FFmpeg's libraries (LGPL, dynamic) and the shim over them
    if ($FFmpeg) {
        $ffmpegLibraries = @('libavutil.so','libswscale.so','libavcodec.so','libavformat.so','libavfilter.so')
        foreach ($library in $ffmpegLibraries) {
            Invoke-Tool "$ndkBin/llvm-strip.exe" @('-o',"$work/lib/arm64-v8a/$library","$FFmpeg/lib/$library")
        }
        Invoke-Tool "$ndkBin/clang.exe" @('--target=aarch64-linux-android30','-O2','-fPIC','-shared','-fvisibility=hidden',
            "-I$FFmpeg/include","-L$FFmpeg/lib",'-o',"$work/libexalt_ffmpeg.so","$repo/crates/zakuro-android/ffmpeg/hdmovies.c",
            '-lavformat','-lavcodec','-lavfilter','-lavutil','-Wl,-soname,libexalt_ffmpeg.so','-Wl,-z,max-page-size=16384')
        Invoke-Tool "$ndkBin/llvm-strip.exe" @('-o',"$work/lib/arm64-v8a/libexalt_ffmpeg.so","$work/libexalt_ffmpeg.so")
    }
    $manifest = Join-Path $repo "$appDir/AndroidManifest.xml"
    $sources = @(Get-ChildItem "$repo/android/app/src/main/java" -Filter '*.java' -Recurse | Sort-Object FullName | ForEach-Object FullName)
    if (!$sources.Count) { throw 'No Java sources' }
    Invoke-Tool "$tools/aapt2.exe" @('compile','--dir',"$repo/$appDir/res",'-o',"$work/resources.zip")
    $resources = @("$work/resources.zip")
    # ExaltDS's telemetry address and key (telemetry_url, telemetry_key) live in a git-ignored local folder, never in the
    # repository; a build without it has no diagnostics at all
    $localRes = Join-Path $repo "$appDir/local-res"
    if ($Flavor -eq 'exalt' -and (Test-Path -LiteralPath $localRes)) {
        Invoke-Tool "$tools/aapt2.exe" @('compile','--dir',$localRes,'-o',"$work/local-resources.zip")
        $resources += "$work/local-resources.zip"
    }
    Invoke-Tool "$tools/aapt2.exe" (@('link','-o',"$work/unsigned.apk",'--manifest',$manifest,'-I',$androidJar) + $resources)
    Invoke-Tool "$JavaHome/bin/javac.exe" (@('-nowarn','--release','11','-classpath',$androidJar,'-d',"$work/classes") + $sources)
    # one jar, not every .class on the command line (too long for d8.bat once there are enough classes)
    Invoke-Tool "$JavaHome/bin/jar.exe" @('--create','--file',"$work/classes.jar",'-C',"$work/classes",'.')
    Invoke-Tool "$tools/d8.bat" @('--min-api','30','--lib',$androidJar,'--output',"$work/dex","$work/classes.jar")
    # Windows aapt2 emits backslashes in nested asset names; jar writes portable ZIP paths.
    New-Item -ItemType Directory -Force "$work/assets/licenses" | Out-Null
    foreach ($license in @('ADRENOTOOLS','LINKERNSBYPASS','LSFG','ZAKURO')) {
        Copy-Item -LiteralPath "$repo/android/app/src/main/assets/licenses/$license.txt" -Destination "$work/assets/licenses/$license.txt"
    }
    # the native library's Rust crates, and oras-mods' PokeDaisy-based files, which put a build that includes them
    # under the GPL version 3 (crates/oras-mods/NOTICE)
    Invoke-Tool 'python' @('-I',"$repo/android/scripts/rust-licenses.py",$repo,"$work/assets/licenses/RUST-CRATES.txt")
    Copy-Item -LiteralPath "$repo/crates/oras-mods/NOTICE" -Destination "$work/assets/licenses/ORAS-MODS-NOTICE.txt"
    Copy-Item -LiteralPath "$repo/crates/oras-mods/LICENSE-GPL-3.0.txt" -Destination "$work/assets/licenses/GPL-3.0.txt"
    if ($FFmpeg) { Copy-Item -LiteralPath "$FFmpeg/LICENSE-FFMPEG.txt" -Destination "$work/assets/licenses/FFMPEG.txt" }
    # the on-device compiler (android/exalt/clang-kit.py): programs and libraries for lib/,
    # headers and runtime in assets/clang-kit.zip, LLVM's license (exalt-mods is in the native library either way)
    if ($compilerKit) {
        Invoke-Tool 'python' @('-I',"$repo/android/exalt/clang-kit.py",$Ndk,"$work/kit","$repo/build/clang-kit-cache")
        Copy-Item -LiteralPath "$work/kit/assets/clang-kit.zip" -Destination "$work/assets/clang-kit.zip"
        Copy-Item -LiteralPath "$work/kit/assets/licenses/LLVM.txt" -Destination "$work/assets/licenses/LLVM.txt"
        Copy-Item -LiteralPath "$work/kit/assets/licenses/CLANG-KIT-LIBRARIES.txt" -Destination "$work/assets/licenses/CLANG-KIT-LIBRARIES.txt"
        Copy-Item -LiteralPath "$repo/crates/exalt-mods/NOTICE.md" -Destination "$work/assets/licenses/EXALT-MODS.txt"
    }
    if ($Flavor -eq 'exalt') {
        # the game picker's 3DS cartridge (android/exalt/cart3ds.py; CC BY 4.0, credited in the license file)
        New-Item -ItemType Directory -Force "$work/assets/cart" | Out-Null
        foreach ($cart in @('cart3ds.mesh','body.png')) { Copy-Item -LiteralPath "$repo/android/exalt/assets/cart/$cart" -Destination "$work/assets/cart/$cart" }
        Copy-Item -LiteralPath "$repo/android/exalt/assets/licenses/3DS-CARTRIDGE-MODEL.txt" -Destination "$work/assets/licenses/3DS-CARTRIDGE-MODEL.txt"
        Copy-Item -LiteralPath "$repo/android/exalt/assets/licenses/CIA3DS.txt" -Destination "$work/assets/licenses/CIA3DS.txt"
        Copy-Item -LiteralPath "$repo/android/exalt/THIRD_PARTY_NOTICES.md" -Destination "$work/assets/licenses/THIRD_PARTY_NOTICES.md"
        # the picker's art (made for EmblemDS) and its font, Cal Sans Text UI (SIL OFL 1.1)
        foreach ($folder in $pickerAssetFolders) { Copy-Item -Recurse -Force -LiteralPath "$repo/android/exalt/assets/$folder" -Destination "$work/assets/$folder" }
        Copy-Item -LiteralPath "$repo/android/exalt/assets/licenses/CAL-SANS-UI.txt" -Destination "$work/assets/licenses/CAL-SANS-UI.txt"
        # the picker's menu music and sounds (assets/menu_music, made by android/exalt/encode-menu-audio.py) and their license
        Copy-Item -LiteralPath "$repo/android/exalt/assets/licenses/MENU-MUSIC.txt" -Destination "$work/assets/licenses/MENU-MUSIC.txt"
        # the picker's compatibility rating reads Zakuro's list as it is (Compat.java)
        New-Item -ItemType Directory -Force "$work/assets/compat" | Out-Null
        Copy-Item -LiteralPath "$repo/COMPATIBILITY.md" -Destination "$work/assets/compat/COMPATIBILITY.md"
    }
    Invoke-Tool "$JavaHome/bin/jar.exe" @('--update','--file',"$work/unsigned.apk",'--no-manifest',
        '--no-compress','-C',"$work/dex",'classes.dex','-C',$work,'lib','-C',$work,'assets')
    # the compiler's ~200 MB compress well; installed with extractNativeLibs, they need not be stored
    if ($compilerKit) {
        Invoke-Tool "$JavaHome/bin/jar.exe" @('--update','--file',"$work/unsigned.apk",'--no-manifest','-C',"$work/kit",'lib')
    }
    Invoke-Tool "$tools/zipalign.exe" @('-P','16','-f','4',"$work/unsigned.apk","$work/aligned.apk")
    # The Windows fallback has its own local test identity; no Docker key is exported.
    $private = Join-Path $out 'private-signing'
    $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
    if (!(Test-Path $private)) {
        New-Item -ItemType Directory $private | Out-Null
        $acl = [Security.AccessControl.DirectorySecurity]::new()
        $acl.SetOwner($sid)
        $acl.SetAccessRuleProtection($true,$false)
        $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($sid,'FullControl','ContainerInherit,ObjectInherit','None','Allow'))
        Set-Acl -LiteralPath $private -AclObject $acl
    } else {
        $acl = Get-Acl -LiteralPath $private
        $otherUsers = @($acl.Access | Where-Object {
            $_.AccessControlType -eq 'Allow' -and
            $_.IdentityReference.Translate([Security.Principal.SecurityIdentifier]).Value -ne $sid.Value
        })
        if (!$acl.AreAccessRulesProtected -or $otherUsers.Count) { throw 'Existing signing directory is not private to the current user' }
    }
    $key = Join-Path $private 'test.p12'
    if (!(Test-Path $key)) {
        Invoke-Tool "$JavaHome/bin/keytool.exe" @('-genkeypair','-storetype','PKCS12','-keystore',$key,
            '-storepass','android','-keypass','android','-alias','zakuro-android-test','-keyalg','RSA',
            '-keysize','4096','-validity','10000','-dname','CN=Zakuro Android Windows Test')
    }
    $release = Join-Path $private 'release.p12'
    $exaltRelease = Join-Path $private 'exaltds-release.p12'
    if ($Flavor -eq 'exalt' -and (Test-Path -LiteralPath $exaltRelease)) {
        # ExaltDS's own release key; android/exalt/signing/lineage.bin proves it descends from test.p12, so
        # test builds already installed update in place. Its password file is DPAPI-encrypted for this Windows user.
        $env:EXALT_KEYSTORE_PASSWORD = [Net.NetworkCredential]::new('', (Get-Content -LiteralPath (Join-Path $private 'exaltds-release.password.dpapi') | ConvertTo-SecureString)).Password
        try {
            Invoke-Tool "$tools/apksigner.bat" @('sign','--ks',$exaltRelease,'--ks-pass','env:EXALT_KEYSTORE_PASSWORD','--ks-key-alias','exaltds-release',
                '--lineage',"$repo/android/exalt/signing/lineage.bin",'--rotation-min-sdk-version','28','--v1-signing-enabled','false','--v2-signing-enabled','false','--out',$apk,"$work/aligned.apk")
        } finally { Remove-Item Env:EXALT_KEYSTORE_PASSWORD }
    } elseif (Test-Path -LiteralPath $release) {
        # The lineage proves this key descends from test.p12, so an installed app updates in place.
        # The password file is encrypted for this Windows user (DPAPI) and the value only travels through the environment.
        $env:ZAKURO_KEYSTORE_PASSWORD = [Net.NetworkCredential]::new('', (Get-Content -LiteralPath (Join-Path $private 'release.password.dpapi') | ConvertTo-SecureString)).Password
        try {
            Invoke-Tool "$tools/apksigner.bat" @('sign','--ks',$release,'--ks-pass','env:ZAKURO_KEYSTORE_PASSWORD','--ks-key-alias','zakuroishi-release',
                '--lineage',(Join-Path $PSScriptRoot '../signing/lineage.bin'),'--rotation-min-sdk-version','28','--v1-signing-enabled','false','--v2-signing-enabled','false','--out',$apk,"$work/aligned.apk")
        } finally { Remove-Item Env:ZAKURO_KEYSTORE_PASSWORD }
    } else {
        Invoke-Tool "$tools/apksigner.bat" @('sign','--ks',$key,'--ks-pass','pass:android',
            '--ks-key-alias','zakuro-android-test','--out',$apk,"$work/aligned.apk")
    }
    Invoke-Tool "$tools/apksigner.bat" @('verify','--verbose','--print-certs',$apk)
    Invoke-Tool "$tools/zipalign.exe" @('-c','-P','16','4',$apk)
    $badging = & "$tools/aapt.exe" dump badging $apk
    if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect APK' }
    $badging | Add-Content $log
    if (!($badging -match "package: name='$package'") -or
        !($badging -match "launchable-activity: name='$launcherActivity'")) { throw 'APK identity mismatch' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::OpenRead($apk)
    try {
        $entries = @($archive.Entries | ForEach-Object FullName)
        if ('lib/arm64-v8a/libzakuro_android.so' -notin $entries) { throw 'Native library missing' }
        $allowedAssets = @('assets/licenses/ADRENOTOOLS.txt','assets/licenses/LINKERNSBYPASS.txt','assets/licenses/LSFG.txt','assets/licenses/ZAKURO.txt',
            'assets/licenses/RUST-CRATES.txt','assets/licenses/ORAS-MODS-NOTICE.txt','assets/licenses/GPL-3.0.txt')
        # the compiler kit (headers and runtime only: no game data), and EmblemDS's picker cartridge
        if ($compilerKit) { $allowedAssets += @('assets/clang-kit.zip','assets/licenses/LLVM.txt','assets/licenses/CLANG-KIT-LIBRARIES.txt','assets/licenses/EXALT-MODS.txt') }
        if ($Flavor -eq 'exalt') {
            $allowedAssets += @('assets/cart/cart3ds.mesh','assets/cart/body.png','assets/licenses/3DS-CARTRIDGE-MODEL.txt','assets/licenses/CIA3DS.txt','assets/licenses/CAL-SANS-UI.txt',
                'assets/licenses/THIRD_PARTY_NOTICES.md','assets/compat/COMPATIBILITY.md')
            $allowedAssets += 'assets/licenses/MENU-MUSIC.txt'
            if ('lib/arm64-v8a/libcia3ds.so' -notin $entries) { throw 'Update decryption missing: libcia3ds.so' }
            foreach ($folder in $pickerAssetFolders) {
                $allowedAssets += @(Get-ChildItem -File -LiteralPath "$repo/android/exalt/assets/$folder" | ForEach-Object { "assets/$folder/$($_.Name)" })
            }
        }
        if ($FFmpeg) {
            $allowedAssets += 'assets/licenses/FFMPEG.txt'
            foreach ($library in @('libexalt_ffmpeg.so','libavutil.so','libswscale.so','libavcodec.so','libavformat.so','libavfilter.so')) {
                if ("lib/arm64-v8a/$library" -notin $entries) { throw "HD movie decoding missing: $library" }
            }
        }
        if (@($entries | Where-Object { $_ -match '^assets/' -and !$_.EndsWith('/') -and $_ -notin $allowedAssets }).Count) { throw 'Unexpected bundled assets' }
        if (@($entries | Where-Object { $_ -match '\.(dll|spv|dxbc)$' }).Count) { throw 'Shader or DLL files in the APK' }
        if ('lib/arm64-v8a/liblsfg_bridge.so' -notin $entries) { throw 'Frame generation bridge missing' }
        foreach ($library in @('libadrenotools.so','libhook_impl.so','libmain_hook.so','libfile_redirect_hook.so','libgsl_alloc_hook.so')) {
            if ("lib/arm64-v8a/$library" -notin $entries) { throw "Driver support missing: $library" }
        }
    } finally { $archive.Dispose() }
    $hash = (Get-FileHash $apk -Algorithm SHA256).Hash.ToLower()
    "$hash  $([IO.Path]::GetFileName($apk))" | Set-Content -Encoding ascii "$apk.sha256"
    Write-Host "APK: $apk"
    Write-Host "Log: $log"
} catch {
    Write-Host $_ -ForegroundColor Red
    $code = $_.Exception.Data['ExitCode']
    if (!$code) { $code = 1 }
    exit $code
} finally {
    if ($buildLock) { $buildLock.Dispose() }
    Set-Location $oldLocation
    foreach ($name in $vars) { [Environment]::SetEnvironmentVariable($name,$previous[$name],'Process') }
}
