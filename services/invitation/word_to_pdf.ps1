param(
    [Parameter(Mandatory=$true)][string]$InputPath,
    [Parameter(Mandatory=$true)][string]$OutputPath,
    [Parameter(Mandatory=$true)][string]$PidPath
)
$ErrorActionPreference = 'Stop'
$word = $null
$document = $null
$existingWordIds = @(Get-Process WINWORD -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
try {
    Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class InvitationWindow {
    [DllImport("user32.dll")]
    public static extern uint GetWindowThreadProcessId(IntPtr window, out uint processId);
}
'@
    $word = New-Object -ComObject Word.Application
    $word.Visible = $false
    $word.DisplayAlerts = 0
    $word.AutomationSecurity = 3
    $word.Options.UpdateLinksAtOpen = $false
    $confirmConversions = $false
    $readOnly = $true
    $addToRecent = $false
    $document = $word.Documents.Open([ref]$InputPath, [ref]$confirmConversions, [ref]$readOnly, [ref]$addToRecent)
    [uint32]$wordProcessId = 0
    [void][InvitationWindow]::GetWindowThreadProcessId([IntPtr]$document.ActiveWindow.Hwnd, [ref]$wordProcessId)
    if ($wordProcessId -gt 0 -and $wordProcessId -notin $existingWordIds) {
        [IO.File]::WriteAllText($PidPath, [string]$wordProcessId)
    }
    # wdExportFormatPDF=17. Word defaults to all pages and document content without markup.
    $document.ExportAsFixedFormat($OutputPath, 17)
} finally {
    if ($null -ne $document) {
        $document.Close([ref]0)
        [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($document)
    }
    if ($null -ne $word) {
        $word.Quit([ref]0)
        [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($word)
    }
    [GC]::Collect()
    [GC]::WaitForPendingFinalizers()
}
