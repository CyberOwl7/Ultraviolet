# Ultraviolet's one runner: setup, build, test, rebuild, send and publish, on Windows (Windows PowerShell 5.1 or
# PowerShell 7) and Linux/macOS (PowerShell 7, pwsh). The double-click / shell files next to it only call this.
#
#   run.ps1 build [release|debug] [-NoInstall]  APK into apk\ (asks Release or Debug without one; Enter = release),
#                                               then installs it over USB if a phone is connected, else offers Wi-Fi
#                                               (-Refresh, also for test: Gradle --refresh-dependencies)
#   run.ps1 test                                unit tests (Gradle) and the build-ID script's tests (node)
#   run.ps1 rebuild                             deletes every build output and cache, then builds debug (re-checking
#                                               every dependency download), runs the tests and builds release
#                                               (skipped with exit code 2 when there is no release key); no install
#   run.ps1 send-apk                            serves the newest APK over Wi-Fi (the phone opens the printed link);
#                                               builds first when there is none or it is older than the source
#   run.ps1 publish [version]                   release built here: scripts/release.js --local --ask (see there)
#   run.ps1 publish <version> -ActionsBuild     tag and push only; GitHub Actions builds and publishes the release
#   run.ps1 make-key [-IfMissing]               creates the release signing key (never silently replaces one)
#   run.ps1 setup                               only the JDK and Android SDK checks/installs
#
# Windows installs what's missing (Temurin JDK 21 with winget, Android command-line tools and SDK packages);
# Linux/macOS need a JDK 17+ and an Android SDK (ANDROID_HOME, or the default location) and install the SDK packages.
# build/rebuild first get the latest commit from GitHub (see Update-FromGitHub). Secrets are never stored here: the
# release key is ~/.android/ultraviolet-release.jks with its password in ultraviolet-release.password.txt next to it
# (or UV_KEYSTORE_PASSWORD); UV_KEY_ALIAS overrides the alias. The Twitch Client ID is committed in
# gradle.properties; TWITCH_CLIENT_ID or local.properties twitch.clientId override it. CI=1 never asks anything.
# Every build embeds a build ID (scripts/build-id.cjs) shown next to the version: "1.7.0 (build 3fa9c1e)".

param(
  [Parameter(Position = 0)][string]$Command = "build",
  [Parameter(Position = 1)][string]$Target,
  [switch]$NoInstall, [switch]$Refresh, [switch]$ActionsBuild, [switch]$IfMissing
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
$Root = Split-Path $PSScriptRoot -Parent
Set-Location $Root
$OnWindows = $env:OS -eq "Windows_NT"
$UserHome = [Environment]::GetFolderPath("UserProfile")
$KeyDir = Join-Path $UserHome ".android"
$Jks = Join-Path $KeyDir "ultraviolet-release.jks"
$PwFile = Join-Path $KeyDir "ultraviolet-release.password.txt"
$KeyAlias = "ultraviolet"
$Gradlew = if ($OnWindows) { Join-Path $Root "gradlew.bat" } else { Join-Path $Root "gradlew" }

function Step($msg) { Write-Host "`n==> $msg" -ForegroundColor Cyan }
function Warn($msg) { Write-Host $msg -ForegroundColor Yellow }
function Has($cmd) { [bool](Get-Command $cmd -ErrorAction SilentlyContinue) }
function Ask($question) { if ($env:CI) { return "" }; return "$(Read-Host $question)".Trim() }
# Runs a native command; stops with $why when it fails.
function Invoke-Native($why, $exe) {
  & $exe @args
  if ($LASTEXITCODE -ne 0) { throw $why }
}
# Another PowerShell running this script, so its failure comes back here as an exit code ($script:SelfCode).
# Called as a statement (never captured), so the child keeps the console.
function Invoke-Self([string[]]$fwd) {
  $ps = (Get-Process -Id $PID).Path
  $psArgs = @("-NoProfile"); if ($OnWindows) { $psArgs += @("-ExecutionPolicy", "Bypass") }
  $ErrorActionPreference = "Continue"
  & $ps @psArgs -File $PSCommandPath @fwd
  $script:SelfCode = $LASTEXITCODE
}

# --- Latest commit from GitHub (build, rebuild) -----------------------------------------------------------------
# Builds always start from the latest commit on GitHub's main. Skipped without git, outside a git checkout and on
# a detached HEAD. Another branch checked out (a session branch built once to test it) is left for main as soon as
# that loses nothing: nothing uncommitted and every commit on it is on GitHub (in a branch or a pull request, merged
# or not). Pull requests merged by squashing leave the branch's commits outside main, so "is it in main" can't be
# asked of the commits; "is it on GitHub" can. A branch with commits only this machine has is built as it is, with a
# warning. If the pull fails (offline, local commits on main, uncommitted changes in the way) the local copy is
# built; nothing is stashed or reset. If HEAD moved, this script runs once more (UV_PULLED stops a loop) so its new
# version is the one that builds.
function Test-AllOnGitHub {
  $local = @(& git rev-list HEAD --not --remotes=origin 2>$null)
  return ($LASTEXITCODE -eq 0 -and $local.Count -eq 0)
}
# Its commits are in main (a merge or fast-forward), or main has a commit with exactly the files of this branch's
# last commit on GitHub (a squash merge; GitHub's copy may have more commits than this one).
function Test-InMain($main) {
  & git merge-base --is-ancestor HEAD "origin/$main" 2>$null
  if ($LASTEXITCODE -eq 0) { return $true }
  $trees = @(& git log -n 500 --format=%T "origin/$main")
  $tips = @("HEAD") + @(& git for-each-ref --contains HEAD --format="%(objectname)" refs/remotes/origin)
  foreach ($tip in $tips) { if ($trees -contains (& git rev-parse "$tip^{tree}")) { return $true } }
  return $false
}
function Update-FromGitHub([string[]]$fwd) {
  if ($env:UV_PULLED -or -not (Has git)) { return }
  $ErrorActionPreference = "Continue"   # git writes progress to stderr; success is checked by exit code
  & git rev-parse --is-inside-work-tree 2>&1 | Out-Null
  if ($LASTEXITCODE -ne 0) { return }
  $branch = & git symbolic-ref --short -q HEAD 2>$null
  if ($LASTEXITCODE -ne 0 -or -not $branch) { return }
  $before = & git rev-parse HEAD
  $env:GIT_TERMINAL_PROMPT = "0"
  $main = "main"   # GitHub's default branch, asked directly (the local origin/HEAD can be stale)
  foreach ($line in @(& git ls-remote --symref origin HEAD 2>$null)) { if ("$line" -match '^ref: refs/heads/(\S+)\s+HEAD$') { $main = $Matches[1] } }
  Step "Getting the latest $main from GitHub"
  & git fetch -q --prune origin "+refs/heads/*:refs/remotes/origin/*" "+refs/pull/*/head:refs/remotes/origin/pull/*" 2>&1 | ForEach-Object { "$_" } | Out-Host
  $ok = $LASTEXITCODE -eq 0
  if (-not $ok) { Warn "Couldn't reach GitHub (see git's message above). Building the local copy, which may not be the latest." }
  if ($ok -and $branch -ne $main) {
    if ((& git status --porcelain) -or -not (Test-AllOnGitHub)) {
      Warn "You are on $branch, which has changes or commits only this machine has: building $branch, not $main. To build ${main}: git checkout $main"
      & git rev-parse -q --verify "refs/remotes/origin/$branch" 2>&1 | Out-Null
      if ($LASTEXITCODE -eq 0) { & git merge -q --ff-only "origin/$branch" 2>&1 | ForEach-Object { "$_" } | Out-Host }
      $ok = $false
    } else {
      $merged = Test-InMain $main
      & git checkout -q $main 2>&1 | ForEach-Object { "$_" } | Out-Host
      if ($LASTEXITCODE -ne 0) { & git checkout -q -b $main "origin/$main" 2>&1 | ForEach-Object { "$_" } | Out-Host }
      $ok = $LASTEXITCODE -eq 0
      if ($ok -and $merged) { Write-Host "Left $branch (its work is in $main) for $main." }
      elseif ($ok) { Warn "Left $branch for ${main}: $branch isn't merged into $main yet, so this build doesn't have it." }
    }
  }
  if ($ok) {
    & git merge -q --ff-only "origin/$main" 2>&1 | ForEach-Object { "$_" } | Out-Host
    if ($LASTEXITCODE -ne 0) {
      Warn "Couldn't get the latest $main (local commits not on GitHub, or uncommitted changes in the way; see git's message above). Building the local copy, which may not be the latest."
    }
  }
  Remove-Item Env:GIT_TERMINAL_PROMPT -ErrorAction SilentlyContinue
  if ((& git rev-parse HEAD) -ne $before) {
    $env:UV_PULLED = "1"
    Invoke-Self $fwd
    Remove-Item Env:UV_PULLED -ErrorAction SilentlyContinue   # else a later run in this console skips the pull
    exit $script:SelfCode
  }
}

# --- JDK and Android SDK ----------------------------------------------------------------------------------------
$SdkPackages = @(   # names as the Android CLI writes them ("/"); the classic sdkmanager wants ";"
  @{ Name = "platform-tools";         Check = "platform-tools/adb" },
  @{ Name = "platforms/android-37.1"; Check = "platforms/android-37.1/android.jar" },
  @{ Name = "build-tools/37.0.0";     Check = "build-tools/37.0.0/source.properties" }
)
$CmdlineZipUrl = "https://dl.google.com/android/repository/commandlinetools-win-16111833_latest.zip"
$ClassicZipUrl = "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip"   # classic sdkmanager, last resort

function Set-UserEnv($name, $value) {
  if ($OnWindows) { [Environment]::SetEnvironmentVariable($name, $value, "User") }
  Set-Item -Path "Env:$name" -Value $value
}
function Find-Jdk {
  $javac = if ($OnWindows) { "bin\javac.exe" } else { "bin/javac" }
  if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME $javac))) { return $env:JAVA_HOME }
  if (-not $OnWindows) { return $null }
  foreach ($r in "C:\Program Files\Eclipse Adoptium", "C:\Program Files\Microsoft", "C:\Program Files\Java", "C:\Program Files\Android\Android Studio\jbr") {
    if (Test-Path (Join-Path $r $javac)) { return $r }
    $jdk = Get-ChildItem $r -Directory -Filter "jdk-*" -ErrorAction SilentlyContinue |
           Where-Object { $_.Name -match "^jdk-(\d+)" -and [int]$Matches[1] -ge 17 } |
           Sort-Object Name -Descending | Select-Object -First 1
    if ($jdk) { return $jdk.FullName }
  }
  return $null
}
function Initialize-Jdk {
  Step "Checking Java (JDK 17 or newer)"
  $jdk = Find-Jdk
  if (-not $jdk -and $OnWindows) {
    if (-not (Has winget)) { throw "No JDK 17+ found and winget is missing. Install Temurin JDK 21 from adoptium.net, then run this again." }
    Write-Host "Installing Temurin JDK 21 with winget..."
    & winget install --id EclipseAdoptium.Temurin.21.JDK -e --accept-package-agreements --accept-source-agreements | Out-Host
    $jdk = Find-Jdk
    if (-not $jdk) { throw "JDK not found after install. Install Temurin JDK 21 manually and run this again." }
  }
  if ($jdk) {
    Set-UserEnv "JAVA_HOME" $jdk
    $env:PATH = (Join-Path $jdk "bin") + [IO.Path]::PathSeparator + $env:PATH
  }
  if (-not (Has java)) { throw "Java not found. Install JDK 17+ (e.g. 'sudo apt install openjdk-21-jdk' or 'brew install openjdk@21')." }
  $ErrorActionPreference = "Continue"
  $props = & java -XshowSettings:properties -version 2>&1 | ForEach-Object { "$_" }
  $ErrorActionPreference = "Stop"
  $m = $props | Select-String "java\.specification\.version = (\S+)" | Select-Object -First 1
  if (-not $m) { throw "Couldn't read the Java version ('java -version' failed?). Install JDK 17+." }
  $jv = $m.Matches[0].Groups[1].Value
  if ([int]($jv -split "\.")[0] -lt 17) { throw "Java $jv is too old; JDK 17 or newer is needed." }
  Write-Host "Using Java $jv$(if ($jdk) { " at $jdk" })"
}
function Get-SdkRoot {
  if ($env:ANDROID_HOME) { return $env:ANDROID_HOME }
  if ($OnWindows) { return Join-Path $env:LOCALAPPDATA "Android\Sdk" }
  foreach ($d in (Join-Path $UserHome "Android/Sdk"), (Join-Path $UserHome "Library/Android/sdk")) { if (Test-Path $d) { return $d } }
  throw "Android SDK not found. Install Android Studio or the command-line tools, then set ANDROID_HOME."
}
function Get-MissingSdkPackages {
  @($SdkPackages | Where-Object {
    $check = $_.Check; if ($OnWindows -and $check -eq "platform-tools/adb") { $check += ".exe" }
    -not (Test-Path (Join-Path $script:SdkRoot $check)) } | ForEach-Object { $_.Name })
}
function Test-SdkLicense { Test-Path (Join-Path $script:SdkRoot "licenses/android-sdk-license") }
function Find-AndroidCli($bin) {
  foreach ($name in "android", "android.exe", "android.bat", "android.cmd") {
    $p = Join-Path $bin $name
    if (Test-Path $p -PathType Leaf) { return $p }
  }
  return $null
}
function Install-WithAndroidCli($cli, $packages) {
  Write-Host "Using the Android CLI: $cli"
  $ErrorActionPreference = "Continue"   # it prints notices on stderr; success is checked afterwards
  1..40 | ForEach-Object { "y" } | & $cli "--sdk=$script:SdkRoot" sdk install @packages 2>&1 | Out-Host
  $ErrorActionPreference = "Stop"
}
# On Windows sdkmanager.bat is called through a .cmd file with every name quoted: cmd.exe splits unquoted
# arguments at ";", so "platforms;android-37.1" would install nothing.
function Install-WithSdkManager($tool, $packages) {
  Write-Host "Using sdkmanager: $tool"
  $legacy = @($packages | ForEach-Object { $_ -replace '/', ';' })
  $ErrorActionPreference = "Continue"
  if ($OnWindows) {
    $quoted = ($legacy | ForEach-Object { '"' + $_ + '"' }) -join " "
    $cmd = Join-Path $env:TEMP "uv-sdkmanager.cmd"
    Set-Content -Path $cmd -Encoding ASCII -Value @(
      "@echo off",
      "call `"$tool`" `"--sdk_root=$script:SdkRoot`" --licenses",
      "call `"$tool`" `"--sdk_root=$script:SdkRoot`" $quoted"
    )
    1..80 | ForEach-Object { "y" } | & $cmd 2>&1 | Out-Host
    Remove-Item $cmd -Force -ErrorAction SilentlyContinue
  } else {
    1..80 | ForEach-Object { "y" } | & $tool "--sdk_root=$script:SdkRoot" --licenses 2>&1 | Out-Null
    1..80 | ForEach-Object { "y" } | & $tool "--sdk_root=$script:SdkRoot" @legacy 2>&1 | Out-Host
  }
  $ErrorActionPreference = "Stop"
}
function Initialize-Sdk {
  $script:SdkRoot = Get-SdkRoot
  Step "Checking Android SDK at $script:SdkRoot"
  Set-UserEnv "ANDROID_HOME" $script:SdkRoot
  $bin = Join-Path $script:SdkRoot "cmdline-tools/latest/bin"
  if ($OnWindows -and -not (Test-Path $bin)) {
    New-Item -ItemType Directory -Force $script:SdkRoot | Out-Null
    Write-Host "Installing Android command-line tools..."
    $zip = Join-Path $env:TEMP "uv-cmdline-tools.zip"
    $tmp = Join-Path $env:TEMP "uv-cmdline-tools"
    Invoke-WebRequest $CmdlineZipUrl -OutFile $zip
    if (Test-Path $tmp) { Remove-Item $tmp -Recurse -Force }
    Expand-Archive $zip -DestinationPath $tmp -Force
    New-Item -ItemType Directory -Force (Join-Path $script:SdkRoot "cmdline-tools") | Out-Null
    Move-Item (Join-Path $tmp "cmdline-tools") (Join-Path $script:SdkRoot "cmdline-tools\latest")
    Remove-Item $zip, $tmp -Recurse -Force
  }
  $missing = Get-MissingSdkPackages
  if ($missing.Count -eq 0 -and (Test-SdkLicense)) {
    Write-Host "SDK packages are installed: $(($SdkPackages | ForEach-Object { $_.Name }) -join ', ')"
  } else {
    Write-Host "Installing $($missing -join ', ') and accepting licenses (first run is a big download)..."
    $all = @($SdkPackages | ForEach-Object { $_.Name })
    $cli = Find-AndroidCli $bin
    if ($cli) { Install-WithAndroidCli $cli $all }
    $sdkmanager = Join-Path $bin $(if ($OnWindows) { "sdkmanager.bat" } else { "sdkmanager" })
    if (((Get-MissingSdkPackages).Count -gt 0 -or -not (Test-SdkLicense)) -and (Test-Path $sdkmanager)) {
      Install-WithSdkManager $sdkmanager $all
    }
    # Last resort on Windows: the classic command-line tools in a folder of their own (Android Studio's copy is left alone).
    if ($OnWindows -and ((Get-MissingSdkPackages).Count -gt 0 -or -not (Test-SdkLicense))) {
      $classicDir = Join-Path $env:LOCALAPPDATA "Ultraviolet\cmdline-tools-classic"
      $classic = Join-Path $classicDir "cmdline-tools\bin\sdkmanager.bat"
      if (-not (Test-Path $classic)) {
        Write-Host "Getting the classic sdkmanager to finish the install..."
        $zip = Join-Path $env:TEMP "uv-cmdline-tools-classic.zip"
        Invoke-WebRequest $ClassicZipUrl -OutFile $zip
        if (Test-Path $classicDir) { Remove-Item $classicDir -Recurse -Force }
        Expand-Archive $zip -DestinationPath $classicDir -Force
        Remove-Item $zip -Force
      }
      Install-WithSdkManager $classic $all
    }
    if (-not $cli -and -not (Test-Path $sdkmanager) -and -not $OnWindows) { Warn "No Android command-line tools in $bin." }
    $still = Get-MissingSdkPackages
    if ($still.Count -gt 0) {
      # Gradle downloads missing SDK packages itself once the licenses are accepted, so carry on and let it try.
      Warn "Still missing: $($still -join ', '). Gradle will try to download them during the build."
      Warn "If the build then fails on them, install them in Android Studio > Settings > Languages & Frameworks > Android SDK (SDK Platforms: Android 17.1 / API 37.1; SDK Tools: Build-Tools 37.0.0)."
    } else { Write-Host "SDK packages are installed." }
    if (-not (Test-SdkLicense)) { Warn "No accepted SDK license found in $script:SdkRoot/licenses. If Gradle complains about licenses, accept them once in Android Studio's SDK Manager." }
  }
  $script:Adb = Join-Path $script:SdkRoot $(if ($OnWindows) { "platform-tools\adb.exe" } else { "platform-tools/adb" })
}
function Initialize-Toolchain { Initialize-Jdk; Initialize-Sdk }

# 32 letters and digits (safe in every shell) from the system's random numbers for secrets; Get-Random isn't meant for those.
function New-Password {
  $chars = [char[]]((48..57) + (65..90) + (97..122))
  $random = [Security.Cryptography.RandomNumberGenerator]::Create()
  $byte = New-Object byte[] 1
  $password = ""
  while ($password.Length -lt 32) {
    $random.GetBytes($byte)
    if ($byte[0] -lt 248) { $password += $chars[$byte[0] % 62] }   # 248 = 4 x 62: each as likely as the others
  }
  $random.Dispose()
  return $password
}

# --- Release key ------------------------------------------------------------------------------------------------
# Creates the release signing key at ~/.android/ultraviolet-release.jks with a random password saved next to it.
# A phone only accepts updates signed with the key of the version it has, so an existing key is never replaced
# silently: with -IfMissing (build, publish) it is kept; "make-key" alone offers to replace it, keeping the old one as
# a backup file. Returns whether the key exists afterwards. BACK UP the .jks and its password; never commit them.
function New-ReleaseKey([bool]$onlyIfMissing) {
  $b64File = Join-Path $KeyDir "ultraviolet-release.keystore.base64.txt"
  if (Test-Path $Jks) {
    Write-Host "Release key: $Jks"
    if ($onlyIfMissing -or $env:CI) { return $true }
    Write-Host "Apps signed with it can only be updated by builds signed with it."
    if ((Ask "Replace it with a NEW key? The old one is kept as a backup file. (y/N)") -notmatch "^[yY]") { Write-Host "Nothing changed."; return $true }
    $stamp = Get-Date -Format "yyyy-MM-dd-HHmmss"
    Move-Item $Jks (Join-Path $KeyDir "ultraviolet-release-OLD-$stamp.jks")
    if (Test-Path $PwFile) { Move-Item $PwFile (Join-Path $KeyDir "ultraviolet-release-OLD-$stamp.password.txt") }
  } else {
    if ($env:CI) { Warn "Release key not found at $Jks."; return $false }
    Warn "No release key found at $Jks."
    Write-Host "Release builds must be signed with the same key every time: phones only install an update signed with the"
    Write-Host "key of the version they have. If you have the key somewhere (a backup, another PC), answer N and copy"
    Write-Host "ultraviolet-release.jks and ultraviolet-release.password.txt into $KeyDir instead."
    if ((Ask "Create a NEW release key now? (y/N)") -notmatch "^[yY]") { Write-Host "No key created."; return $false }
    # A password without its key: the key may still turn up in a backup, and is lost for good without it.
    if (Test-Path $PwFile) { Move-Item $PwFile (Join-Path $KeyDir "ultraviolet-release-OLD-$(Get-Date -Format "yyyy-MM-dd-HHmmss").password.txt") }
  }
  if (-not (Has keytool)) { Initialize-Jdk | Out-Host }   # keytool comes with the JDK
  if (-not (Has keytool)) { throw "keytool (part of a JDK) not found. Install a JDK 17+ (run.ps1 setup does on Windows), then run this again." }
  New-Item -ItemType Directory -Force $KeyDir | Out-Null
  $password = New-Password
  $ErrorActionPreference = "Continue"   # keytool writes progress/warnings to stderr; that is not an error
  $out = & keytool -genkeypair -v -keystore $Jks -alias $KeyAlias -keyalg RSA -keysize 4096 -validity 10000 `
    -storetype PKCS12 -storepass $password -keypass $password -dname "CN=Ultraviolet, O=Ultraviolet" 2>&1 | Out-String
  $gen = $LASTEXITCODE
  $null = & keytool -list -keystore $Jks -storepass $password -alias $KeyAlias 2>&1   # it must open with its password
  $chk = $LASTEXITCODE
  $ErrorActionPreference = "Stop"
  if ($gen -ne 0 -or -not (Test-Path $Jks)) { Write-Host $out; throw "keytool failed to create the key." }
  if ($chk -ne 0) { throw "The new key does not open with its own password; something is wrong with keytool/JDK. Delete $Jks and try again." }
  Set-Content -Path $PwFile -Value $password -NoNewline
  Set-Content -Path $b64File -Value ([Convert]::ToBase64String([IO.File]::ReadAllBytes($Jks))) -NoNewline
  if (-not $OnWindows) { & chmod 600 $Jks $PwFile $b64File }
  Write-Host "`nNew release key created: $Jks" -ForegroundColor Green
  Write-Host "Its password is in $PwFile."
  Warn "BACK UP BOTH FILES NOW (cloud drive + USB stick). If the key is lost, installed apps can never be updated."
  Write-Host "GitHub Actions (Release and Build APK workflows) sign with it once these repository secrets are set"
  Write-Host "(https://github.com/CyberOwl7/Ultraviolet/settings/secrets/actions):"
  Write-Host "  KEYSTORE_BASE64                 = the text in $b64File (delete that file afterwards)"
  Write-Host "  KEYSTORE_PASSWORD, KEY_PASSWORD = the password in $PwFile"
  Write-Host "  KEY_ALIAS                       = $KeyAlias"
  return $true
}

# --- Build, test, send ------------------------------------------------------------------------------------------
function Get-Version { (Select-String -Path (Join-Path $Root "version.properties") -Pattern "^\s*VERSION_NAME\s*=\s*(\S+)").Matches[0].Groups[1].Value }
# The build ID every build embeds (scripts/build-id.cjs), computed once here and handed to Gradle.
function Set-BuildId {
  $id = $null
  try { $id = & node scripts/build-id.cjs | Select-Object -First 1 } catch { }
  if (-not $id) { $id = "nogit" }
  $env:ULTRAVIOLET_BUILD_ID = $id
  $env:ULTRAVIOLET_BUILD_ID_SOURCE = "runner"
  return $id
}
function Invoke-Tests([string[]]$gradleFlags) {
  Step "Running unit tests"
  Invoke-Native "Tests failed (reports: app/build/reports/tests, core/twitch/build/reports/tests)." $Gradlew test @gradleFlags
  if (Has node) {
    Step "Testing the build-ID script"
    Invoke-Native "scripts/build-id.test.cjs failed, see above." node "--test" scripts/build-id.test.cjs
  } else { Warn "Node.js not found: skipped scripts/build-id.test.cjs." }
  Write-Host "`nAll tests passed." -ForegroundColor Green
}
# Builds the debug or release APK into apk/; its path goes to $script:LastApk. Called as a statement (never
# captured), so Gradle keeps the console.
function Build-Apk([bool]$release, [string[]]$gradleFlags) {
  $version = Get-Version
  $buildId = Set-BuildId
  New-Item -ItemType Directory -Force (Join-Path $Root "apk") | Out-Null
  if ($release) {
    Step "Preparing the release signing key"
    if (-not (New-ReleaseKey $true)) { throw "No release key at $Jks, so no release build. Copy yours there, or run this again and answer y to create one." }
    $password = if ($env:UV_KEYSTORE_PASSWORD) { $env:UV_KEYSTORE_PASSWORD } elseif (Test-Path $PwFile) { (Get-Content $PwFile -Raw).Trim() } else { $null }
    if (-not $password) {
      $secure = Read-Host "Release key password" -AsSecureString
      $password = [Runtime.InteropServices.Marshal]::PtrToStringBSTR([Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
    }
    $env:UV_KEYSTORE_FILE = $Jks
    $env:UV_KEYSTORE_PASSWORD = $password
    if (-not $env:UV_KEY_ALIAS) { $env:UV_KEY_ALIAS = $KeyAlias }
    Step "Building release APK $version (build $buildId)"
    Invoke-Native "Build failed, see above." $Gradlew :app:assembleRelease @gradleFlags
    $from = "app/build/outputs/apk/release/app-release.apk"; $out = "apk/Ultraviolet-$version.apk"
  } else {
    Step "Building debug APK $version (build $buildId)"
    Invoke-Native "Build failed, see above." $Gradlew :app:assembleDebug @gradleFlags
    $from = "app/build/outputs/apk/debug/app-debug.apk"; $out = "apk/Ultraviolet-$version-debug.apk"
  }
  Copy-Item (Join-Path $Root $from) (Join-Path $Root $out) -Force
  $out = (Resolve-Path $out).Path
  Write-Host "`nBuilt: $out ($version, build $buildId)" -ForegroundColor Green
  $script:LastApk = $out
}
function Find-Apk { Get-ChildItem (Join-Path $Root "apk") -Filter "Ultraviolet*.apk" -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1 }
# Whether anything the APK is built from changed after it was built.
function Test-ApkStale($apk) {
  $inputs = @("app", "core", "gradle") | ForEach-Object { Join-Path $Root $_ } | Where-Object { Test-Path $_ } |
    ForEach-Object { Get-ChildItem $_ -Recurse -File -Force -ErrorAction SilentlyContinue } |
    Where-Object { $_.FullName -notmatch '[\\/](build|\.gradle|\.kotlin|\.cxx)[\\/]' }
  $inputs = @($inputs) + @(Get-ChildItem $Root -File | Where-Object { $_.Name -match '\.(kts|properties)$' })
  $newest = $inputs | Sort-Object LastWriteTime -Descending | Select-Object -First 1
  return ($newest -and $newest.LastWriteTime -gt $apk.LastWriteTime)
}
# Serves the APK over Wi-Fi (scripts/serve-apk.js): the phone opens the printed link. No USB or debugging needed.
function Send-Apk([string]$path) {
  if (-not (Has node)) { throw "Node.js is needed for this (nodejs.org, LTS)." }
  $apk = Get-Item $path
  Write-Host "APK: $($apk.FullName)  (built $($apk.LastWriteTime))" -ForegroundColor Cyan
  if ($apk.Name -match "-debug\.apk$") { Warn "This is a DEBUG build: it installs next to a release build (different app ID), not over it." }
  Invoke-Native "Serving the APK failed, see above." node (Join-Path $PSScriptRoot "serve-apk.js") $apk.FullName
}

function Invoke-Build([string]$variant, [bool]$noInstall, [string[]]$gradleFlags) {
  $variant = "$variant".Trim().ToLower()
  if (-not $variant) {
    $variant = "release"
    while (-not $env:CI) {
      $answer = Ask "Release or Debug? [R/d]"
      if (-not $answer -or $answer -match '^[rR]') { break }
      if ($answer -match '^[dD]') { $variant = "debug"; break }
      Warn "Type R (or just press Enter) for release, D for debug."
    }
  }
  if ($variant -notin "release", "debug") { throw "Unknown build type '$variant': use release or debug." }
  Initialize-Toolchain
  Build-Apk ($variant -eq "release") $gradleFlags
  $out = $script:LastApk
  if ($noInstall) { return }
  if (Test-Path $script:Adb) {
    $devices = @(& $script:Adb devices | Select-String "\tdevice$")
    if ($devices.Count -gt 0) {
      Step "Installing on the connected phone"
      & $script:Adb install -r $out
      if ($LASTEXITCODE -ne 0) { Warn "Install failed. A release build can't replace a debug build (or the reverse): uninstall the app first." }
      return
    }
  }
  if ($env:CI) { return }
  Write-Host "`nNo phone connected over USB (with USB debugging on)."
  if ((Ask "Send the APK to the phone over Wi-Fi instead (no debugging needed)? (Y/n)") -notmatch '^[nN]') {
    # A problem there (no Node.js) doesn't turn this finished build into a failure.
    try { Send-Apk $out } catch { Warn "$($_.Exception.Message)" }
  }
  Write-Host "`nBuilt: $out" -ForegroundColor Green
}

function Invoke-Rebuild {
  Step "Deleting build outputs and caches"
  if (Test-Path $Gradlew) { $ErrorActionPreference = "Continue"; & $Gradlew --stop *> $null; $ErrorActionPreference = "Stop" }
  if ($OnWindows) {
    # The Kotlin compile daemon is a separate java process that can keep files in build\ locked; it restarts when needed.
    Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" -ErrorAction SilentlyContinue |
      Where-Object { $_.CommandLine -match 'KotlinCompileDaemon' } |
      ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
  }
  $sep = [IO.Path]::DirectorySeparatorChar
  $names = "build", ".gradle", ".kotlin", ".cxx", ".externalNativeBuild"
  $dirs = @(Get-ChildItem -Path $Root -Directory -Force -Recurse -ErrorAction SilentlyContinue |
    Where-Object { $names -contains $_.Name -and $_.FullName -notmatch '[\\/]\.git([\\/]|$)' } |
    Sort-Object { $_.FullName.Length } | ForEach-Object { $_.FullName })
  $deleted = @()
  foreach ($d in $dirs + @(Join-Path $Root "apk")) {
    if (-not (Test-Path $d) -or ($deleted | Where-Object { $d.StartsWith("$_$sep") })) { continue }
    Write-Host "  $($d.Substring($Root.Length + 1))"
    try { Remove-Item -Recurse -Force $d }
    catch { throw "Couldn't delete ${d}: a program has a file in it open. Close Android Studio and any window or app using it, then run this again (it picks up where it stopped). $($_.Exception.Message)" }
    $deleted += $d
  }
  $env:GRADLE_OPTS = "$env:GRADLE_OPTS -Dorg.gradle.caching=false"
  $flags = @("--refresh-dependencies")
  Initialize-Toolchain
  Build-Apk $false $flags
  Invoke-Tests @()
  if (-not (Test-Path $Jks)) {
    Warn "`nRelease build SKIPPED: release key not found at $Jks. Build release (or run.ps1 make-key) creates one, or copy your .jks there."
    exit 2
  }
  Build-Apk $true $flags
  Write-Host "`nRebuilt: debug and release APKs in $(Join-Path $Root 'apk')" -ForegroundColor Green
  Get-ChildItem (Join-Path $Root "apk/*.apk") | ForEach-Object { Write-Host "  $($_.FullName)" }
}

function Invoke-SendApk {
  $apk = Find-Apk
  $why = if (-not $apk) { "No APK built yet." } elseif (Test-ApkStale $apk) { "The newest APK ($($apk.Name)) is older than the source." } else { $null }
  if ($why) {
    if ($env:CI) { if (-not $apk) { throw "$why Build one first (Build Ultraviolet)." }; Warn "$why Sending it anyway (CI)." }
    elseif ((Ask "$why Build one now? (Y/n)") -notmatch "^[nN]") {
      $env:UV_PULLED = "1"   # build this copy as it is (no pull)
      Invoke-Self @("build", "-NoInstall")
      Remove-Item Env:UV_PULLED -ErrorAction SilentlyContinue
      if ($script:SelfCode -ne 0) { throw "The build failed (see above), so there is nothing to send." }
      $apk = Find-Apk
      if (-not $apk) { throw "The build made no APK in apk/." }
    } elseif (-not $apk) { Write-Host "Nothing sent."; return }
  }
  Send-Apk $apk.FullName
}

function Invoke-Publish([string]$version) {
  if (-not (Has node)) { throw "Node.js is needed for this (nodejs.org, LTS)." }
  if (-not (Has git)) { throw "Git is needed for this (git-scm.com)." }
  if ($ActionsBuild) {
    # Tag and push only; the Release workflow builds the signed APK and publishes the GitHub Release.
    if (-not $version) { & node scripts/version.js; throw "Usage: run.ps1 publish <version | beta | rc | release | patch | minor | major> -ActionsBuild" }
    Invoke-Native "Publishing failed, see above." node scripts/release.js $version
    return
  }
  if (-not (Has gh) -and $OnWindows -and (Has winget)) {
    if ((Ask "The GitHub CLI (gh) is needed to publish. Install it now with winget? (Y/n)") -notmatch "^[nN]") {
      $ErrorActionPreference = "Continue"
      & winget install --id GitHub.cli -e --accept-package-agreements --accept-source-agreements
      $ErrorActionPreference = "Stop"
      # winget updates the PATH of new windows only; add it to this one's.
      $env:Path += ";" + [Environment]::GetEnvironmentVariable("Path", "Machine") + ";" + [Environment]::GetEnvironmentVariable("Path", "User")
    }
  }
  if (-not (Has gh)) { throw "The GitHub CLI (gh) is needed to publish. Install it (cli.github.com; on Windows 'winget install GitHub.cli'), then run this again." }
  $ErrorActionPreference = "Continue"
  & gh auth status *> $null
  if ($LASTEXITCODE -ne 0) {
    Warn "The GitHub CLI is not logged in to GitHub yet. Logging in now (Enter takes its suggested answers):"
    & gh auth login
    & gh auth status *> $null
  }
  $ErrorActionPreference = "Stop"
  if ($LASTEXITCODE -ne 0) { throw "The GitHub CLI isn't logged in. Run 'gh auth login', then run this again." }
  # release.js suggests the version (Enter takes it), checks main, the toolchain (run.ps1 setup) and the release key
  # (run.ps1 make-key -IfMissing), confirms, then tests and builds here (run.ps1 test / build release) and publishes.
  $nodeArgs = @("scripts/release.js", "--local", "--ask")
  if ($version) { $nodeArgs += $version }
  Invoke-Native "Publishing failed, see above." node @nodeArgs
}

# --- Main -------------------------------------------------------------------------------------------------------
$fwd = @($Command); if ($Target) { $fwd += $Target }
foreach ($k in "NoInstall", "Refresh", "ActionsBuild", "IfMissing") { if ($PSBoundParameters.ContainsKey($k)) { $fwd += "-$k" } }
$gradleFlags = @(); if ($Refresh) { $gradleFlags = @("--refresh-dependencies") }
switch ($Command.ToLower()) {
  "build"    { Update-FromGitHub $fwd; Invoke-Build $Target ([bool]$NoInstall) $gradleFlags }
  "rebuild"  { Update-FromGitHub $fwd; Invoke-Rebuild }
  "test"     { Initialize-Toolchain; Invoke-Tests $gradleFlags }
  "send-apk" { Invoke-SendApk }
  "publish"  { Invoke-Publish $Target }
  "make-key" { if (-not (New-ReleaseKey ([bool]$IfMissing))) { exit 1 } }
  "setup"    { Initialize-Toolchain; Write-Host "`nThe JDK and the Android SDK are ready." -ForegroundColor Green }
  default    { throw "Unknown command '$Command'. Use: build [release|debug] | test | rebuild | send-apk | publish [version] | make-key | setup" }
}
exit 0
