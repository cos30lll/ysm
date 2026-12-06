[CmdletBinding()]
param(
    [Parameter(Mandatory, Position=0)][string] $Source,
    [Parameter(Mandatory, Position=1)][string] $Output,
    [string] $Preview,
    [string] $Java = 'java'
)
$ErrorActionPreference = 'Stop'
$sourcePath = (Resolve-Path -LiteralPath $Source).Path
$outputPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Output)
$previewPath = if ($Preview) { (Resolve-Path -LiteralPath $Preview).Path } else { '-' }
$runtime = Join-Path $PSScriptRoot 'runtime'
$classpath = (Join-Path $runtime 'writer.jar') + ';' + (Join-Path $runtime 'lib/*')
& $Java '-Dlog4j2.loggerContextFactory=org.apache.logging.log4j.simple.SimpleLoggerContextFactory' -cp $classpath SourceToMxc (Join-Path $runtime 'ysm.dll') $sourcePath $previewPath $outputPath
exit $LASTEXITCODE
