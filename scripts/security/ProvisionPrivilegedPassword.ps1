# Run from a real PowerShell terminal after the provisioner tests pass.
param([Parameter(Mandatory=$true)][ValidateSet('generate','verify-existing')][string]$Mode)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$module = Join-Path $root 'backend/cliente-service'
$name = 'com.microserviciocliente.tools.PrivilegedPasswordProvisionerTest'
$report = Join-Path $module "target/surefire-reports/TEST-$name.xml"
if (!(Test-Path -LiteralPath $report -PathType Leaf)) { throw 'Run the provisioner tests first.' }
[xml]$xml = Get-Content -LiteralPath $report -Raw
$suite = $xml.testsuite
if ($suite.name -ne $name -or [int]$suite.tests -ne 21 -or [int]$suite.failures -ne 0 -or [int]$suite.errors -ne 0 -or [int]$suite.skipped -ne 0) {
    throw 'Provisioner test report is missing or not green.'
}
$property = @($suite.properties.property | Where-Object { $_.name -eq 'java.class.path' })
if ($property.Count -ne 1) { throw 'Test classpath not available.' }
$entries = @(([string]$property[0].value).Split([IO.Path]::PathSeparator))
$crypto = @($entries | Where-Object { [IO.Path]::GetFileName($_) -match '^spring-security-crypto-[^\\/]+\.jar$' })
$logging = @($entries | Where-Object { [IO.Path]::GetFileName($_) -match '^(commons-logging|spring-jcl)-[^\\/]+\.jar$' })
if ($crypto.Count -ne 1 -or $logging.Count -ne 1) { throw 'Cannot identify exact tested crypto/logging dependencies.' }
$classes = Join-Path $module 'target/test-classes'
$main = 'com.microserviciocliente.tools.PrivilegedPasswordProvisioner'
$classFile = Join-Path $classes 'com/microserviciocliente/tools/PrivilegedPasswordProvisioner.class'
foreach ($path in @($crypto[0], $logging[0], $classFile)) {
    if (!(Test-Path -LiteralPath $path -PathType Leaf)) { throw 'Compiled tool or dependency missing.' }
}
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { (Get-Command java -ErrorAction Stop).Source }
if (!(Test-Path -LiteralPath $java -PathType Leaf)) { throw 'Java executable not found.' }
# Only the mode and classpath are arguments. Never redirect or capture this process.
& $java -cp (@($classes, $crypto[0], $logging[0]) -join [IO.Path]::PathSeparator) $main $Mode
if ($LASTEXITCODE -ne 0) { throw 'Credential operation did not pass. No configuration was changed.' }
