$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$root=Split-Path $PSScriptRoot -Parent
. (Join-Path $root 'verify-moneylens-restore.manual.ps1')
$fixtures=[IO.File]::ReadAllText((Join-Path $PSScriptRoot 'fixtures/restore-metadata.synthetic.json'))|ConvertFrom-Json
$baseline=$fixtures[0]
$sections=@(Get-MoneyLensSections)
$tab=[string][char]9
$marker='marker'+$tab+'section_name'+$tab+'object_count'
$passed=0
foreach($case in @('zero','nonzero','negative','unknown','bare-marker','truncated','contradictory','duplicate')) {
 $lines=[Collections.Generic.List[string]]::new()
 foreach($line in $baseline.Source){$lines.Add($line)}
 foreach($name in @('StoredRoutines','Triggers','Events')) {
  $header=@($sections|Where-Object {$_.Name -ceq $name})[0].Header
  $index=$lines.IndexOf($header)
  $lines.RemoveAt($index+1)
  $lines.RemoveAt($index)
  $lines.Insert($index,$marker)
  $lines.Insert($index+1,('MONEYLENS_EMPTY'+$tab+$name+$tab+'0'))
 }
 $position=$lines.IndexOf($marker)
 if($case -ceq 'nonzero'){$lines[$position+1]='MONEYLENS_EMPTY'+$tab+'StoredRoutines'+$tab+'1'}
 if($case -ceq 'negative'){$lines[$position+1]='MONEYLENS_EMPTY'+$tab+'StoredRoutines'+$tab+'-1'}
 if($case -ceq 'unknown'){$lines[$position+1]='MONEYLENS_EMPTY'+$tab+'Unknown'+$tab+'0'}
 if($case -ceq 'bare-marker'){$lines.RemoveAt($position)}
 if($case -ceq 'truncated'){$lines.RemoveRange($position+1,$lines.Count-$position-1)}
 if($case -ceq 'contradictory'){$lines.Insert($position+2,('bad'+$tab+'PROCEDURE'+$tab+'READS SQL DATA'+$tab+'DEFINER'))}
 if($case -ceq 'duplicate'){$lines.Insert($position+2,$marker);$lines.Insert($position+3,('MONEYLENS_EMPTY'+$tab+'StoredRoutines'+$tab+'0'))}
 $result=Compare-MoneyLensMetadata $lines.ToArray() $lines.ToArray() 'moneylens_db' 'moneylens_db'
 if($result.Passed -ne ($case -ceq 'zero')){throw ('Bad explicit evidence result: '+$case)}
 if(-not $result.Passed -and ($result.Messages -join '') -cmatch 'PASS'){throw 'False PASS.'}
 $passed++
}
Write-Output ("PASS: "+$passed+" targeted explicit-empty tests; PowerShell "+$PSVersionTable.PSVersion)
