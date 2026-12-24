# Safe tests: synthetic memory bytes + Java fixture. Never invokes Docker/SQL.
[CmdletBinding()]
param()
Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'
$helper=Join-Path $PSScriptRoot '../restore-streaming.transport.ps1'
$restore=Join-Path $PSScriptRoot '../restore-moneylens-isolated.manual.ps1'
$tokens=$null; $parseErrors=$null
[void][Management.Automation.Language.Parser]::ParseFile($helper,[ref]$tokens,[ref]$parseErrors)
if ($parseErrors.Count -ne 0) { throw 'Transport syntax failed.' }
. $helper
$java=[string](Get-Command java.exe -CommandType Application | Select-Object -First 1).Source
$fixture=Join-Path $PSScriptRoot 'StreamProbe.java'
$script:passed=0
function Assert-Safe { param([bool]$Condition,[string]$Name)
    if (-not $Condition) { throw "FAIL: $Name (raw diagnostics suppressed)" }
    $script:passed++; Write-Output "PASS: $Name"
}
function Hash-Bytes { param([byte[]]$Bytes)
    $algorithm=[Security.Cryptography.SHA256]::Create()
    try { return ([BitConverter]::ToString($algorithm.ComputeHash($Bytes))).Replace('-','') }
    finally { $algorithm.Dispose() }
}
# Every byte, including NUL/CR/LF/BOM patterns; larger than process pipe capacity.
[byte[]]$bytes=New-Object byte[] (2*1024*1024)
for ($i=0;$i -lt $bytes.Length;$i++) { $bytes[$i]=[byte]($i % 256) }
$expectedHash=Hash-Bytes $bytes
$originalConsoleEncoding=[Console]::InputEncoding
foreach ($mode in @('stdin','flood')) {
    $fixtureInput=[IO.MemoryStream]::new($bytes,$false)
    try {
        $r=Invoke-MoneyLensProcess -Executable $java -Arguments @($fixture,$mode) -InputStream $fixtureInput -TimeoutSeconds 30
        Assert-Safe ($r.ExitCode -eq 0 -and -not $r.TimedOut -and -not $r.StdinFailed -and -not $r.OutputFailed -and $r.InputCompleted -and $r.StdOut -match ("RESULT:"+$bytes.Length+":"+$expectedHash+"(\r?\n)?$")) "binary stdin + async output: $mode"
    } finally { $fixtureInput.Dispose() }
}
Assert-Safe ([Console]::InputEncoding.CodePage -eq $originalConsoleEncoding.CodePage -and
    [BitConverter]::ToString([Console]::InputEncoding.GetPreamble()) -eq
    [BitConverter]::ToString($originalConsoleEncoding.GetPreamble())) 'console input encoding restored'
$unicode='Unicode '+[char]0x1EBF+[char]0x1EC7+[char]::ConvertFromUtf32(0x1F600)
$dummyArguments=@('space value','quote"value','C:\dummy folder\','',$unicode)
$expected=($dummyArguments | ForEach-Object { 'ARG:'+[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($_)) }) -join ([string][char]10)
foreach ($legacy in @($false,$true)) {
    $r=Invoke-MoneyLensProcess -Executable $java -Arguments (@($fixture,'args')+$dummyArguments) -UseLegacyArgumentString:$legacy -TimeoutSeconds 30
    $normalized=$r.StdOut.Replace(([string][char]13+[char]10),([string][char]10)).TrimEnd([char]10)
    Assert-Safe ($r.ExitCode -eq 0 -and $normalized -ceq $expected) "Windows argv spaces/quotes/backslash/empty/Unicode; legacy=$legacy"
}
$r=Invoke-MoneyLensProcess -Executable $java -Arguments @($fixture,'hash') -HashStandardOutput -TimeoutSeconds 30
Assert-Safe ($r.ExitCode -eq 0 -and -not $r.OutputFailed -and $r.StdOut -eq '' -and $r.StdOutSha256 -eq $expectedHash) 'stdout bytes hashed in memory, no SQL temporary file'
$r=Invoke-MoneyLensProcess -Executable $java -Arguments @($fixture,'sqlerror') -TimeoutSeconds 30
$safe=Get-MoneyLensSqlDiagnostics $r.StdErr
Assert-Safe ($r.ExitCode -eq 1 -and $safe -eq ' mariadb-code=1064 sqlstate=42000 line=17' -and $safe -notmatch 'SENSITIVE') 'nonzero exit + whitelist SQL diagnostics'
$fixtureInput=[IO.MemoryStream]::new($bytes,$false)
try {
    $r=Invoke-MoneyLensProcess -Executable $java -Arguments @($fixture,'reject') -InputStream $fixtureInput -TimeoutSeconds 30
    Assert-Safe ($r.StdinFailed -and -not $r.InputCompleted) 'early consumer exit reports stdin failure'
} finally { $fixtureInput.Dispose() }
$fixtureInput=[IO.MemoryStream]::new($bytes,$false)
try {
    $clock=[Diagnostics.Stopwatch]::StartNew()
    $r=Invoke-MoneyLensProcess -Executable $java -Arguments @($fixture,'sleep') -InputStream $fixtureInput -TimeoutSeconds 1
    Assert-Safe ($r.TimedOut -and $clock.Elapsed.TotalSeconds -lt 8) 'timeout covers blocked stdin and bounded output drains'
} finally { $fixtureInput.Dispose() }
$actualDocker=[string](Get-Command docker.exe -CommandType Application | Select-Object -First 1).Source
$resolved=& {
    function Get-Command { [CmdletBinding()]param([string]$Name,[string]$CommandType)
        [pscustomobject]@{Source=$actualDocker}
        [pscustomobject]@{Source=($actualDocker -replace '\.exe$','')}
    }
    Resolve-MoneyLensDockerExecutable
}
Assert-Safe ($resolved -is [string] -and $resolved -ceq $actualDocker -and [IO.Path]::IsPathRooted($resolved) -and [IO.File]::Exists($resolved)) 'docker.exe resolver ignores extensionless duplicate'
$missing=& {
    function Get-Command { [CmdletBinding()]param([string]$Name,[string]$CommandType) }
    try { [void](Resolve-MoneyLensDockerExecutable); return $false }
    catch { return $_.Exception.Message -eq 'docker.exe was not found on PATH.' }
}
Assert-Safe $missing 'missing docker.exe returns safe error'
# Parse only; NEVER dot-source or invoke the restore entry point.
$ast=[Management.Automation.Language.Parser]::ParseFile($restore,[ref]$tokens,[ref]$parseErrors)
Assert-Safe ($parseErrors.Count -eq 0) 'restore entry point syntax'
$source=$ast.Extent.Text
Assert-Safe ($source -notmatch "'cp'|/tmp/restore\.sql|--result-file") 'no copy/source or temporary SQL dependency'
foreach ($guard in @('DOCKER_HOST','DOCKER_CONTEXT','moneylens.restore.token','HostConfig.NetworkMode',
    'HostConfig.PortBindings','NetworkSettings.Ports','HostConfig.Tmpfs','details.Id','details.Name',
    'details.Config.Image','manifest.sha256','manifest.byteLength','ExpectedSha256',
    'sourceSchemaSelectedByDump','dataBaselineSha256','Assert-IsolatedContainer')) {
    Assert-Safe ($source.Contains($guard)) ("retained guard: "+$guard)
}
Assert-Safe ($source.Contains("'exec', '-i',") -and $source.Contains('-InputStream $sqlInput') -and
    $source.Contains('[IO.FileShare]::Read')) 'locked file bytes wired to interactive exec'
Assert-Safe ($source -cnotmatch "'rm'|'stop'|'--rm'") 'no automatic container removal/stop'
# Load only pure failure formatting functions from the AST, never the entry point.
foreach ($name in @('Stop-Restore','Assert-CommandSuccess')) {
    $definition=$ast.Find({param($node)
        $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq $name
    },$true)
    . ([scriptblock]::Create($definition.Extent.Text))
}
$stage='synthetic'
foreach ($case in @('exit','stdin','output','timeout','sql-zero-exit')) {
    $result=[pscustomobject]@{ExitCode=0;TimedOut=$false;StdinFailed=$false;OutputFailed=$false;
        InputCompleted=$true;StdOut='';StdErr=''}
    switch ($case) {
        'exit' {$result.ExitCode=7}
        'stdin' {$result.StdinFailed=$true;$result.InputCompleted=$false}
        'output' {$result.OutputFailed=$true}
        'timeout' {$result.TimedOut=$true}
        'sql-zero-exit' {$result.StdErr='ERROR 1064 (42000) at line 17: SENSITIVE_SYNTHETIC_MARKER'}
    }
    $caught=$false
    try { Assert-CommandSuccess $result 'Synthetic operation' }
    catch { $caught=$_.Exception.Data.Contains('MoneyLens.SafeMessage') -and
        $_.Exception.Message.Contains('stage=synthetic') -and $_.Exception.Message -notmatch 'SENSITIVE' }
    Assert-Safe $caught ("failure gate and redaction: "+$case)
}
Assert-Safe ((Get-MoneyLensSqlDiagnostics 'arbitrary SENSITIVE text') -eq '') 'unknown diagnostics stay suppressed'
$launchFailed=$false
try { [void](Invoke-MoneyLensProcess -Executable 'Z:\nonexistent-probe.exe' -Arguments @('SENSITIVE')) }
catch { $launchFailed=$_.Exception.Message -eq 'Process transport failed; raw diagnostics suppressed.' }
Assert-Safe $launchFailed 'launch failure safely filtered'
$definition=$ast.Find({param($node)
    $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq 'Assert-IsolatedContainer'
},$true)
. ([scriptblock]::Create($definition.Extent.Text))
$container='moneylens-restore-synthetic'; $nonce='synthetic'; $containerId=('a'*64)
function New-IsolationFixture {
    return [pscustomobject]@{
        Id=$containerId; Name=('/'+$container)
        Config=@{Labels=@{'moneylens.restore.token'=$nonce};Image='mariadb:10.4.32'}
        HostConfig=@{NetworkMode='none';PublishAllPorts=$false;PortBindings=@{};
            Tmpfs=@{'/var/lib/mysql'='';'/tmp'=''}}
        Mounts=@(@{Type='tmpfs'});NetworkSettings=@{Ports=@{}};State=@{Running=$true}
    }
}
function Invoke-DockerCommand {
    param([string[]]$Arguments,[int]$TimeoutSeconds)
    return [pscustomobject]@{ExitCode=0;TimedOut=$false;StdinFailed=$false;OutputFailed=$false;
        InputCompleted=$true;StdOut=($script:inspection | ConvertTo-Json -Depth 10);StdErr=''}
}
$definition=$ast.Find({param($node)
    $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq 'ConvertFrom-SingleJsonObject'
},$true)
. ([scriptblock]::Create($definition.Extent.Text))
$script:inspection=New-IsolationFixture
Assert-IsolatedContainer
Assert-Safe $true 'valid synthetic isolation with empty tmpfs options'
foreach ($case in @('id','name','nonce','image','network','mount','publish','binding','active-port','tmpfs','stopped')) {
    $script:inspection=New-IsolationFixture
    switch ($case) {
        'id' {$script:inspection.Id='wrong'}
        'name' {$script:inspection.Name='/wrong'}
        'nonce' {$script:inspection.Config.Labels['moneylens.restore.token']='wrong'}
        'image' {$script:inspection.Config.Image='wrong'}
        'network' {$script:inspection.HostConfig.NetworkMode='bridge'}
        'mount' {$script:inspection.Mounts=@(@{Type='volume'})}
        'publish' {$script:inspection.HostConfig.PublishAllPorts=$true}
        'binding' {$script:inspection.HostConfig.PortBindings=@{'3306/tcp'=@()}}
        'active-port' {$script:inspection.NetworkSettings.Ports=@{'3306/tcp'=@(@{HostPort='3306'})}}
        'tmpfs' {$script:inspection.HostConfig.Tmpfs=@{'/tmp'=''}}
        'stopped' {$script:inspection.State.Running=$false}
    }
    $caught=$false
    try { Assert-IsolatedContainer }
    catch { $caught=$_.Exception.Data.Contains('MoneyLens.SafeMessage') }
    Assert-Safe $caught ("reject unsafe synthetic container: "+$case)
}
Write-Output ("TOTAL PASS: "+$script:passed+"; PowerShell "+$PSVersionTable.PSVersion.ToString())
