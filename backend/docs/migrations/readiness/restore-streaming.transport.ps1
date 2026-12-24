# Pure transport helpers. Loading this file does not invoke Docker or access any backup.
function Resolve-MoneyLensDockerExecutable {
    $command = Get-Command -Name 'docker.exe' -CommandType Application -ErrorAction SilentlyContinue |
        Where-Object { [IO.Path]::GetFileName($_.Source) -ieq 'docker.exe' } |
        Select-Object -First 1
    if ($null -eq $command) { throw [InvalidOperationException]::new('docker.exe was not found on PATH.') }
    [string]$path = [IO.Path]::GetFullPath([string]$command.Source)
    if (-not [IO.Path]::IsPathRooted($path) -or [IO.Path]::GetFileName($path) -ine 'docker.exe' -or
        -not [IO.File]::Exists($path)) {
        throw [InvalidOperationException]::new('A single absolute existing docker.exe path is required.')
    }
    return $path
}

function ConvertTo-MoneyLensWindowsArgument {
    param([AllowEmptyString()][string]$Value)
    $escaped = [regex]::Replace($Value, '(\\*)"', '$1$1\"')
    $escaped = [regex]::Replace($escaped, '(\\+)$', '$1$1')
    return '"' + $escaped + '"'
}

function Get-MoneyLensSqlDiagnostics {
    param([string]$Text)
    # Return digits/SQLSTATE only. Never return the original line, SQL or message.
    $match = [regex]::Match($Text, '(?im)^\s*ERROR\s+(?<code>[0-9]{3,5})(?:\s+\((?<state>[A-Z0-9]{5})\))?(?:\s+at\s+line\s+(?<line>[0-9]{1,12}))?(?=\s|:|$)')
    if (-not $match.Success) { return '' }
    $safe = ' mariadb-code=' + $match.Groups['code'].Value
    if ($match.Groups['state'].Success) { $safe += ' sqlstate=' + $match.Groups['state'].Value }
    if ($match.Groups['line'].Success) { $safe += ' line=' + $match.Groups['line'].Value }
    return $safe
}

function Invoke-MoneyLensProcess {
    param(
        [Parameter(Mandatory=$true)][string]$Executable,
        [Parameter(Mandatory=$true)][AllowEmptyString()][string[]]$Arguments,
        [IO.Stream]$InputStream = $null,
        [ValidateRange(1,3600)][int]$TimeoutSeconds = 120,
        [switch]$HashStandardOutput,
        [switch]$UseLegacyArgumentString
    )
    $process = [Diagnostics.Process]::new()
    $hash = $null; $hashStream = $null
    $outputTask = $null; $errorTask = $null; $inputTask = $null
    $inputClosed = $false; $stdinFailed = $false; $timedOut = $false
    $outputFailed = $false; $exitCode = -1; $stdout = ''; $stderr = ''; $digest = ''
    try {
        if ($null -ne $InputStream -and -not $InputStream.CanRead) {
            throw [InvalidOperationException]::new('Input stream is not readable.')
        }
        $info = [Diagnostics.ProcessStartInfo]::new()
        $info.FileName = $Executable
        $info.UseShellExecute = $false
        $info.CreateNoWindow = $true
        $info.RedirectStandardInput = ($null -ne $InputStream)
        # .NET Framework (PS 5.1) lacks StandardInputEncoding.
        # Process constructs an auto-flushing writer even when we only use BaseStream.
        $hasInputEncoding = ($null -ne $info.PSObject.Properties['StandardInputEncoding'])
        if ($hasInputEncoding -and $null -ne $InputStream) {
            $info.StandardInputEncoding = [Text.UTF8Encoding]::new($false)
        }
        $info.RedirectStandardOutput = $true
        $info.RedirectStandardError = $true
        $info.StandardOutputEncoding = [Text.UTF8Encoding]::new($false)
        $info.StandardErrorEncoding = [Text.UTF8Encoding]::new($false)
        if (-not $UseLegacyArgumentString -and $null -ne $info.PSObject.Properties['ArgumentList']) {
            foreach ($argument in $Arguments) { $info.ArgumentList.Add($argument) }
        } else {
            $info.Arguments = ($Arguments | ForEach-Object { ConvertTo-MoneyLensWindowsArgument $_ }) -join ' '
        }
        $process.StartInfo = $info
        $consoleEncoding = $null
        try {
            if (-not $hasInputEncoding -and $null -ne $InputStream) {
                $consoleEncoding = [Console]::InputEncoding
                [Console]::InputEncoding = [Text.UTF8Encoding]::new($false)
            }
            if (-not $process.Start()) { throw [InvalidOperationException]::new('Process launch failed.') }
        } finally {
            if ($null -ne $consoleEncoding) { [Console]::InputEncoding = $consoleEncoding }
        }
        $deadline = [Diagnostics.Stopwatch]::StartNew()
        # Both output pipes start draining BEFORE stdin can fill its pipe.
        $errorTask = $process.StandardError.ReadToEndAsync()
        if ($HashStandardOutput) {
            $hash = [Security.Cryptography.SHA256]::Create()
            $hashStream = [Security.Cryptography.CryptoStream]::new(
                [IO.Stream]::Null, $hash, [Security.Cryptography.CryptoStreamMode]::Write)
            $outputTask = $process.StandardOutput.BaseStream.CopyToAsync($hashStream,81920)
        } else {
            $outputTask = $process.StandardOutput.ReadToEndAsync()
        }
        if ($null -ne $InputStream) {
            # Raw bytes only: never StreamWriter.Write, Get-Content or a text pipeline.
            $inputTask = $InputStream.CopyToAsync($process.StandardInput.BaseStream,81920)
        } else { $inputClosed = $true }

        while ($true) {
            if (-not $inputClosed -and $inputTask.IsCompleted) {
                if ($inputTask.IsFaulted -or $inputTask.IsCanceled) { $stdinFailed = $true }
                else { [void]$inputTask.GetAwaiter().GetResult() }
                try { $process.StandardInput.BaseStream.Close() } catch { $stdinFailed = $true }
                $inputClosed = $true # EOF, including after a broken pipe.
            }
            $inputDone = ($null -eq $inputTask -or $inputTask.IsCompleted)
            if ($process.HasExited -and $inputDone -and $outputTask.IsCompleted -and $errorTask.IsCompleted) { break }
            if ($deadline.Elapsed.TotalSeconds -ge $TimeoutSeconds) {
                $timedOut = $true
                try { $process.Kill() } catch { }
                if (-not $inputClosed) {
                    try { $process.StandardInput.BaseStream.Close() } catch { }
                    $inputClosed = $true
                }
                break
            }
            Start-Sleep -Milliseconds 10
        }
        # Bounded drain after timeout/early exit; never wait indefinitely for a pipe.
        foreach ($task in @($inputTask,$outputTask,$errorTask)) {
            if ($null -ne $task -and -not $task.IsCompleted) { try { [void]$task.Wait(1000) } catch { } }
        }
        if ($process.HasExited) { $exitCode = $process.ExitCode }
        if ($null -ne $inputTask -and
            (-not $inputTask.IsCompleted -or $inputTask.IsFaulted -or $inputTask.IsCanceled)) { $stdinFailed = $true }
        if ($errorTask.IsCompleted -and -not $errorTask.IsFaulted -and -not $errorTask.IsCanceled) {
            $stderr = $errorTask.GetAwaiter().GetResult()
        } else { $outputFailed = $true }
        if ($outputTask.IsCompleted -and -not $outputTask.IsFaulted -and -not $outputTask.IsCanceled) {
            if ($HashStandardOutput) {
                $hashStream.FlushFinalBlock()
                $digest = ([BitConverter]::ToString($hash.Hash)).Replace('-','')
            } else { $stdout = $outputTask.GetAwaiter().GetResult() }
        } else { $outputFailed = $true }
        return [pscustomobject]@{
            ExitCode=$exitCode; TimedOut=$timedOut; StdinFailed=$stdinFailed; OutputFailed=$outputFailed
            InputCompleted=($null -eq $inputTask -or ($inputTask.IsCompleted -and -not $stdinFailed))
            StdOut=$stdout; StdErr=$stderr; StdOutSha256=$digest
        }
    } catch {
        # Exceptions may include command arguments or SQL text: never expose them.
        try { if (-not $process.HasExited) { $process.Kill() } } catch { }
        throw [InvalidOperationException]::new('Process transport failed; raw diagnostics suppressed.')
    } finally {
        # Caller owns InputStream. No file/container deletion, and no cleanup may hide the error.
        try { if ($null -ne $hashStream) { $hashStream.Dispose() } } catch { }
        try { if ($null -ne $hash) { $hash.Dispose() } } catch { }
        try { $process.Dispose() } catch { }
    }
}
