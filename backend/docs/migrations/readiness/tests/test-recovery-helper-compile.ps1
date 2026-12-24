# Parse the recovery entry point and compile its embedded Java WITHOUT running it.
# Loading only the JDK finder function avoids prompts, JDBC, and password changes.
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$backend=Split-Path (Split-Path (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent) -Parent) -Parent
$helper=Join-Path $backend 'reset-moneylens-app-password.ps1'
$tokens=$null
$errors=$null
$ast=[Management.Automation.Language.Parser]::ParseFile($helper,[ref]$tokens,[ref]$errors)
if($errors.Count -ne 0){throw 'Recovery PowerShell syntax failed.'}
$finder=$ast.Find({param($n) $n -is [Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -ceq 'Find-Jdk21JavaExe'},$true)
Invoke-Expression $finder.Extent.Text
$java=Find-Jdk21JavaExe
$javac=Join-Path (Split-Path $java -Parent) 'javac.exe'
if(-not(Test-Path -LiteralPath $javac)){throw 'JDK compiler absent.'}
$constants=@($ast.FindAll({param($n) $n -is [Management.Automation.Language.StringConstantExpressionAst] -and $n.Value.StartsWith('import java.sql.Connection;')},$true))
if($constants.Count -ne 1){throw 'Embedded helper ambiguous.'}
$source=$constants[0].Value
if(-not $source.Contains('c:\\xampp-new2\\mysql\\data') -or $source.Contains('c:\\xampp-new\\mysql\\data')){throw 'Data directory guard incorrect.'}
$temp=Join-Path (Join-Path $backend 'target') ('moneylens-helper-compile-'+[guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory -Path $temp
try {
 $file=Join-Path $temp 'MoneyLensAppPwdHelper.java'
 [IO.File]::WriteAllText($file,$source,[Text.UTF8Encoding]::new($false))
 & $javac -encoding UTF-8 -d $temp $file
 if($LASTEXITCODE -ne 0){throw 'Embedded Java compilation failed.'}
 Write-Output 'PASS: recovery PowerShell syntax; corrected Java guard; embedded Java compiled. Helper was not executed.'
} finally {
 # Retain nonsecret compilation artifacts under ignored backend/target.
 # No recovery helper execution or credential access occurs.
}
