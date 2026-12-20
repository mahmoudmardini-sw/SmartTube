[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$Tag,

    [string]$Branch = "merge/$Tag",
    [string]$BaseBranch = "master",
    [string]$UpstreamRemote = "yuliskov"
)

$ErrorActionPreference = "Stop"

function Invoke-Git {
    param(
        [Parameter(ValueFromRemainingArguments = $true)]
        [string[]]$GitArgs
    )

    & git @GitArgs
    if ($LASTEXITCODE -ne 0) {
        throw "git $($GitArgs -join ' ') failed with exit code $LASTEXITCODE"
    }
}

if (-not (Get-Command git -ErrorAction SilentlyContinue)) {
    throw "git was not found on PATH."
}

$dirty = & git status --porcelain
if ($LASTEXITCODE -ne 0) {
    throw "Not a git repository (or git status failed)."
}
if ($dirty) {
    throw "Working tree is dirty. Commit or stash your changes before merging."
}

Invoke-Git config rerere.enabled true
Write-Host "Fetching $UpstreamRemote tags..."
Invoke-Git fetch $UpstreamRemote --tags

& git rev-parse --verify --quiet "refs/tags/$Tag^{commit}" | Out-Null
if ($LASTEXITCODE -ne 0) {
    throw "Tag '$Tag' was not found after fetching $UpstreamRemote. Check 'git tag --list'."
}

Write-Host ""
Write-Host "Upstream tag $Tag points at:"
& git log --oneline -5 $Tag

& git show-ref --verify --quiet "refs/heads/$Branch"
if ($LASTEXITCODE -eq 0) {
    Write-Host ""
    Write-Host "Switching to existing branch $Branch"
    Invoke-Git checkout $Branch
} else {
    Write-Host ""
    Write-Host "Creating branch $Branch from $BaseBranch"
    Invoke-Git checkout -b $Branch $BaseBranch
}

Write-Host ""
Write-Host "Starting merge (--no-ff --no-commit) of $Tag..."
& git merge --no-ff --no-commit $Tag
$mergeExit = $LASTEXITCODE

if ($mergeExit -gt 1) {
    throw "git merge failed with exit code $mergeExit."
}

Write-Host ""
if ($mergeExit -eq 1) {
    Write-Host "Merge stopped with conflicts. Working tree:"
} else {
    Write-Host "Merge applied without conflicts (still uncommitted). Working tree:"
}
& git status --short

$conflicts = & git diff --name-only --diff-filter=U
if ($conflicts) {
    Write-Host ""
    Write-Host "Conflicted files:"
    $conflicts | ForEach-Object { Write-Host "  - $_" }
}

Write-Host ""
Write-Host "Next steps:"
Write-Host "  1. Resolve conflicts and re-apply fork changes (see the table in FORK.md)."
Write-Host "  2. Re-apply fork commits in SharedModules and MediaServiceCore on fix/hardening-<version>"
Write-Host "     branches, then stage the new submodule pointers."
Write-Host "  3. Re-check common/src/ststable/res/values/update_urls.xml and values-ar/strings.xml."
Write-Host "  4. Build and verify signed APKs: ./gradlew :smarttubetv:assembleStstableRelease"
Write-Host "  5. Commit the merge on $Branch, fast-forward $BaseBranch, push, tag v<version>-fork,"
Write-Host "     publish the APKs + smarttube_stable.json, and verify the latest manifest URL."
