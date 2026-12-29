$ErrorActionPreference = 'Stop'

$repoRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$boardPath = Join-Path $env:USERPROFILE '.kilo-codex-board\messages.jsonl'
if (-not (Test-Path -LiteralPath $boardPath)) {
    throw "Shared agent board not found: $boardPath"
}

$messages = @(
    Get-Content -LiteralPath $boardPath | Where-Object { $_.Trim() } | ForEach-Object {
        try { $_ | ConvertFrom-Json -ErrorAction Stop } catch { throw 'Shared agent board contains an invalid message row.' }
    }
)
$goal = $messages | Where-Object { $_.message_type -eq 'goal' -and $_.recipient -eq 'kilo' } | Select-Object -Last 1
if ($null -eq $goal) {
    throw 'No pending goal assigned to Kilo. Ask Codex to assign a goal through the shared board first.'
}

$taskUpdates = @($messages | Where-Object { $_.message_type -eq 'status' -and $_.task_id -eq $goal.id })
$latestStatus = $taskUpdates | Select-Object -Last 1
if ($null -ne $latestStatus -and $latestStatus.status -in @('started', 'done', 'blocked')) {
    throw "Kilo goal is already marked '$($latestStatus.status)'. Read the board before starting another session."
}

$kiloCommand = Get-Command kilo -ErrorAction Stop
$pathList = @($goal.paths | ForEach-Object { "- $_" }) -join "`n"
$startupMessage = @"
Read recent messages from the pos_agent_board MCP before acting. Start a persistent Kilo goal using the goal tool for this assigned task, then carry it through the requested checks. Post status=started for task_id '$($goal.id)' before editing. Post status=done or status=blocked with exact paths, commands, observed results, and remaining issues when finished. Do not commit or push.

Assigned goal: $($goal.task)
$($goal.message)

Assigned paths:
$pathList
"@

Write-Host "Starting Kilo goal: $($goal.task)"
Write-Host "Repository: $repoRoot"
& $kiloCommand.Source run --dir $repoRoot --title $goal.task $startupMessage
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}
