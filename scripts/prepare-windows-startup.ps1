#Requires -Version 5.1
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string] $AppImage
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$image = (Get-Item -LiteralPath $AppImage).FullName
$launcher = Join-Path $image 'VRCM.exe'
$appDirectory = Join-Path $image 'app'
$configPath = Join-Path $appDirectory 'VRCM.cfg'
$config = [IO.File]::ReadAllText($configPath)
$mainClass = [regex]::Match($config, '(?m)^app\.mainclass=([^\r\n]+)')
if (!$mainClass.Success -or !$config.Contains('[JavaOptions]')) {
    throw "Unexpected launcher configuration in $configPath"
}

function Invoke-Launcher {
    param([string] $VmOptions, [switch] $OpenWindow)

    $startInfo = New-Object Diagnostics.ProcessStartInfo
    $startInfo.FileName = $launcher
    $startInfo.WorkingDirectory = $profileDirectory.FullName
    $startInfo.UseShellExecute = $false
    $startInfo.RedirectStandardOutput = $true
    $startInfo.RedirectStandardError = $true
    # Give the launcher the same PATH it would set before re-launching itself,
    # so the process we start is the one that owns the profiling window.
    $startInfo.EnvironmentVariables['PATH'] += ";$appDirectory"
    # Isolate the account, database, caches, and legacy settings migration.
    foreach ($name in @('APPDATA', 'LOCALAPPDATA', 'TEMP', 'TMP')) {
        $startInfo.EnvironmentVariables[$name] = $profileDirectory.FullName
    }
    $userHome = '"-Duser.home=' + $profileDirectory.FullName + '"'
    $temporaryDir = '"-Djava.io.tmpdir=' + $profileDirectory.FullName + '"'
    $startInfo.EnvironmentVariables['JAVA_TOOL_OPTIONS'] =
        "$userHome $temporaryDir -Dvrcm.startupProfile=true $VmOptions"
    $startInfo.EnvironmentVariables.Remove('_JAVA_OPTIONS')
    $startInfo.EnvironmentVariables.Remove('JDK_JAVA_OPTIONS')

    $process = [Diagnostics.Process]::Start($startInfo)
    try {
        $stdout = $process.StandardOutput.ReadToEndAsync()
        $stderr = $process.StandardError.ReadToEndAsync()
        $windowOpened = $false
        if ($OpenWindow) {
            $elapsed = [Diagnostics.Stopwatch]::StartNew()
            do {
                $process.Refresh()
                if ($process.HasExited) { break }
                if ($process.MainWindowTitle -eq 'VRCM') {
                    $windowOpened = $true
                    if (!$process.CloseMainWindow()) { throw 'Could not close the VRCM profiling window.' }
                    break
                }
                if ($elapsed.Elapsed.TotalSeconds -ge 120) {
                    throw "The VRCM main window did not open: $VmOptions"
                }
                Start-Sleep -Milliseconds 25
            } while ($true)
        }
        if (!$process.WaitForExit(120000)) { throw "The VRCM startup archive step timed out: $VmOptions" }
        if ($process.ExitCode -ne 0 -or ($OpenWindow -and !$windowOpened)) {
            throw "VRCM exited with code $($process.ExitCode), window opened: ${windowOpened}. $VmOptions`n$($stdout.GetAwaiter().GetResult())`n$($stderr.GetAwaiter().GetResult())"
        }
    } finally {
        if (!$process.HasExited) {
            $process.Kill()
            [void] $process.WaitForExit(5000)
        }
        $process.Dispose()
    }
}

# Inno Setup stores file timestamps at two-second precision. HotSpot validates
# the JAR timestamps against the values captured in the archive.
$installerTimestampTicks = 2 * [TimeSpan]::TicksPerSecond
foreach ($jar in Get-ChildItem -LiteralPath $appDirectory -File -Filter '*.jar') {
    $time = $jar.LastWriteTimeUtc
    $jar.LastWriteTimeUtc = $time.AddTicks(-($time.Ticks % $installerTimestampTicks))
}

$tempRoot = (Get-Item -LiteralPath ([IO.Path]::GetTempPath())).FullName
$profileName = "vrcm-cds-$([guid]::NewGuid())"
$profileDirectory = New-Item -ItemType Directory -Path (Join-Path $tempRoot $profileName)
try {
    # Use the shipped launcher for all three runs so the JVM and classpath match
    # the release, including the order of jpackage's classpath entries.
    Invoke-Launcher '-Xshare:off -XX:DumpLoadedClassList=loaded-classes.txt' -OpenWindow
    Invoke-Launcher '-Xshare:dump -XX:SharedClassListFile=loaded-classes.txt -XX:SharedArchiveFile=startup.jsa'
    Invoke-Launcher '-Xshare:on -XX:SharedArchiveFile=startup.jsa -Xlog:class+load=info:archive-load.log' -OpenWindow

    $classLog = Join-Path $profileDirectory.FullName 'archive-load.log'
    $sharedEntryPoint = "$($mainClass.Groups[1].Value) source: shared objects file"
    if (!(Select-String -LiteralPath $classLog -Pattern $sharedEntryPoint -SimpleMatch -Quiet)) {
        throw 'The startup archive did not load the application entry point.'
    }

    $archive = Get-Item -LiteralPath (Join-Path $profileDirectory.FullName 'startup.jsa')
    $packagedArchive = Join-Path $appDirectory 'startup.jsa'
    Copy-Item -LiteralPath $archive.FullName -Destination $packagedArchive -Force
    # HotSpot writes a read-only archive. Let the installer replace it on upgrades.
    (Get-Item -LiteralPath $packagedArchive).IsReadOnly = $false
    # HotSpot's default sharing mode falls back to normal class loading when the archive cannot be used.
    $archiveOption = 'java-options=-XX:SharedArchiveFile=$APPDIR\startup.jsa'
    if (!$config.Contains($archiveOption)) {
        [IO.File]::WriteAllText($configPath, $config.Replace('[JavaOptions]', "[JavaOptions]`r`n$archiveOption"))
    }
    Write-Host ('Windows startup archive: {0:N1} MiB' -f ($archive.Length / 1MB))
} finally {
    $resolvedDirectory = Get-Item -LiteralPath $profileDirectory.FullName
    if ($resolvedDirectory.Parent.FullName.TrimEnd('\') -eq $tempRoot.TrimEnd('\') -and
        $resolvedDirectory.Name -eq $profileName -and
        !($resolvedDirectory.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $resolvedDirectory.FullName -Recurse -Force
    }
}
