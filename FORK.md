# SmartTube — Arabic-first fork

Fork of [yuliskov/SmartTube](https://github.com/yuliskov/SmartTube) (Android TV YouTube client).

What this fork adds on top of upstream:

- **Family control** — PIN-protected restrictions per account: hidden sections/search/account
  switcher, limited player buttons, daily and per-channel watch-time limits, an app access
  schedule, and a parent-granted temporary pause.
- **Home cleanup and management** — automatic local removal of duplicate Home rows and repeated
  videos, plus “hide this row/channel from Home” in the video context menu. Hidden rows and
  channels can be restored from **Settings → General → Hide unwanted content**. All Home hide
  state is local and per profile (`hidden_home_data`); it never changes the YouTube account.
- **Smart Home** — the Home feed starts with “Latest from your subscriptions” (newest uploads,
  respecting the Home hide shortcuts/watch filters and the Home context menu actions) and
  “Continue watching” (partially watched videos from local history), followed by the regular
  personalized YouTube Home rows. Toggle in **Settings → General → Smart Home**; Home also
  auto-refreshes every 30 minutes. Both extra rows are local and profile-scoped.
- **Masked password entry** — account password dialogs always render bullets while typing
  (custom transformation, no suggestions/autofill/extracted text), clear the field on a wrong
  attempt and show a localized error message.
- **Account lock UX** — protect an account with a quick numeric PIN entered on the on-screen
  number pad only; remote number keys type immediately and OK/Enter submits right away. Choose
  how long an unlock is remembered (every launch, 15 minutes, 24 hours, or until locked
  manually), and lock it instantly from **Settings → Accounts**. Repeated wrong attempts are
  throttled. Existing password-protected accounts keep working: when a master PIN is configured
  they can unlock with the master PIN number pad right from the lock prompt (old password stays as
  a fallback) and switch to a dedicated PIN or remove the old password from **Settings → Accounts**
  after verifying with the master PIN number pad instead of typing the old password.
- **Family lock clarity & extensions** — playback blocking explains whether the daily limit, a
  channel limit (or both) was reached and offers a PIN-gated **Extend 15 minutes** action plus
  pause options; paused-family-control status shows the remaining minutes, and the app-access
  lock prompt shows the allowed hours window.
- **Daily-limit Quran exception** — the two fixed videos `FIMN0lJST88` and `LtPSDiY_TQc` stay
  playable all day even after the daily total limit is reached; their watch time is not charged
  to the daily total (per-channel limits still apply).
- **Undo and focus memory** — hiding a Home row or channel shows a short Undo dialog (with the
  path to restore hidden items later). Browse remembers the focused card per section across
  data refreshes, player round-trips and section switches. Pending focus restoration is tracked
  separately from the remembered card and stops once the card is found, so pagination (notably
  Subscriptions) appends pages normally without jumping back or leaving the loading overlay on.
- **Playback improvements** — quick chapter skipping with the Up button (exposed in
  **Settings → General → Key remapping** and translated to Arabic), chapter names in the skip
  toast, and localized Arabic playback recovery/error messages while technical details remain
  in the logs.
- **Self-update** — stable builds check this fork's own GitHub Releases manifest and install the
  ABI-matched signed APK through Android's installer, keeping all settings. The first 32.99
  install from a 32.72 build has to be manual once because 32.72 had self-update disabled; every
  later 32.99+ build updates in-app. See “Self-update” below.
- **Arabic-first UI** — Arabic strings for everything the fork adds, RTL-correct PIN entry and
  layouts.
- **Restyled settings UI** — floating rounded panels, accent-tinted focus highlights that follow
  the selected color scheme.
- **Theme pack** — three extra dark palettes appended to the existing color schemes:
  Arabian Nights (indigo + warm gold), Sahara (warm charcoal + terracotta) and Laylak
  (violet + lavender). The theme picker shows a palette swatch (background/card/accent)
  and a short description for each new theme.

## Remotes

| Remote     | URL                                              |
| ---------- | ------------------------------------------------ |
| `origin`   | https://github.com/mahmoudmardini-sw/SmartTube    |
| `yuliskov` | https://github.com/yuliskov/SmartTube (upstream)  |

## Automated upstream stable releases (GitHub Actions)

`.github/workflows/auto-upstream-release.yml` runs every 6 hours (UTC) and can also be
started manually from **Actions → Auto upstream stable release → Run workflow** (optionally
passing a specific upstream stable tag such as `33.01s`). Use the `dry_run` input to build,
sign and verify the release on the runner and generate the manifest without pushing or
publishing anything.

What it does when a new upstream stable release appears:

1. Finds the newest published non-prerelease `yuliskov/SmartTube` release whose tag looks like
   `N.Ns` (for example `33.01s`). If `v<N.N>-fork` is already published with all assets, it
   exits without doing anything.
2. Re-applies the fork commits to new `fix/hardening-<version>` branches in the fork
   submodules on top of any new upstream submodule pins, then merges the upstream tag into the
   fork and resolves **only** submodule-pointer conflicts automatically.
   - If there is any code/resource conflict, or a fork submodule commit does not cherry-pick
     cleanly, the workflow stops with an error and a step summary listing the conflicted paths.
     Nothing is pushed and no release is published.
   - To recover from a conflict: resolve it manually following the table below, push the merge
     to `master` (and any new submodule branches to their forks), then re-run the workflow.
     Since the upstream tag is then already an ancestor of `master`, the workflow skips the
     merge and continues with build/sign/publish.
3. Validates that `smarttubetv/build.gradle` still has `org.smarttube.stable` and the upstream
   version, that `update_urls.xml` still points at the fork manifest (and beta stays empty),
   and that `.gitmodules` still points at the fork submodules.
4. Builds `:smarttubetv:assembleStstableRelease` with JDK 17 and the fork signing key from
   repository secrets.
5. Verifies all four APKs: package `org.smarttube.stable`, upstream `versionCode`/`versionName`,
   `REQUEST_INSTALL_PACKAGES`, and signing certificate SHA-256.
6. Generates `smarttube_stable.json` (with tag-specific ABI URLs and English/Arabic changelogs)
   and release notes.
7. Pushes the new submodule fork branches first, then atomically pushes `master`,
   `merge/<version>` and `v<version>-fork`.
8. Creates/updates the GitHub Release, uploads all four APKs plus `smarttube_stable.json`,
   publishes it as latest, and verifies that
   `https://github.com/mahmoudmardini-sw/SmartTube/releases/latest/download/smarttube_stable.json`
   returns the new version and that every APK URL downloads with the expected size.

### Required repository secrets

Add these under **GitHub → Settings → Secrets and variables → Actions → New repository secret**:

| Secret | Value |
| ------ | ----- |
| `FORK_RELEASE_TOKEN` | Classic GitHub PAT for `mahmoudmardini-sw` with **`repo`** and **`workflow`** scopes (needed to push submodule forks and releases). Renew it before expiry. |
| `FORK_KEYSTORE_BASE64` | Base64 of `C:/Users/mahmo/.smarttube/signing/debug.keystore` (never commit it) |
| `FORK_KEYSTORE_PASSWORD` | `storePassword` from `keystore.properties` |
| `FORK_KEY_ALIAS` | `keyAlias` from `keystore.properties` |
| `FORK_KEY_PASSWORD` | `keyPassword` from `keystore.properties` |

You can copy the keystore base64 to the clipboard without printing it:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes('C:\Users\mahmo\.smarttube\signing\debug.keystore')) | Set-Clipboard
```

The workflow masks secrets in logs and deletes the temporary keystore with the runner. The
automation helper script is `scripts/upstream_release.py`; its subcommands can also be run
locally for testing (`detect`, `validate`, `package`, `verify` work without the token when the
repository is public).

## Merging an upstream release manually

Helper script (local/manual path):

```powershell
pwsh ./scripts/merge-upstream.ps1 -Tag 32.99s -Branch merge/32.99
```

It checks for a clean tree, enables `git rerere`, fetches upstream tags, creates or switches to
the merge branch, starts `git merge --no-ff --no-commit <tag>`, and prints the conflict checklist.
Resolve the conflicts, then commit the merge on the branch before fast-forwarding `master`.

Manual equivalent:

```bash
git config rerere.enabled true
git fetch yuliskov --tags
git log --oneline -5 $(git describe --tags --abbrev=0)   # sanity-check the newest tag
git checkout -b merge/<version> master
git merge --no-ff --no-commit <tag>                      # e.g. 32.99s
```

Then work through these spots, which have conflicted before:

| Path | Why |
| ---- | --- |
| `.gitignore` | this fork ignores `keystore.properties`, `*.jks`, `*.keystore` and `.zcode/`; upstream keeps adding its own entries |
| `common/.../playback/controllers/ErrorFixerController.java` | fork's SABR client-fallback budget + terminal state vs upstream's `SabrReloadPlayerError`/`SabrBackoffError` actions. Keep both; reset `mSabrExhausted` in `onNewVideo`, not `onPlay`; keep user-facing recovery/error strings localized and technical details in logs |
| `common/.../playback/controllers/VideoLoaderController.java` | this fork gates `onNextClicked()` behind family control and tracks `mIsSabrActive`; upstream keeps moving code (sleep timer, live SABR) out of this class. Re-apply `mIsSabrActive` to the live-SABR branch |
| `common/.../settings/GeneralSettingsPresenter.java` | fork keeps the check-for-updates menu entry, quick chapter-skip switch, hidden Home items restore UI and family-control settings; upstream keeps reorganizing categories (network settings moved into a single sub-dialog in 32.70+) |
| `common/.../presenters/BrowsePresenter.java` | fork filters duplicate/hidden Home rows and channels and handles hide-row/channel callbacks; upstream adds Home/SABR feed changes |
| `common/.../presenters/dialogs/menu/VideoMenuPresenter.java` | fork adds Home hide-row/channel actions, channel time limit and update-check menu wiring; upstream changes menu ordering/items |
| `smarttubetv/.../dialogs/AppPreferenceManager.java` | upstream switched single switches to `CheckBoxPreference`; fork adds `TYPE_HEADER` + accent color |
| `common/src/main/res/values/strings.xml` + `values-ar/strings.xml` | take upstream's files, then re-add the fork-only keys. Add Arabic only for fork-added UI; don't run a broad translation pass over upstream strings |
| `common/src/ststable/res/values/update_urls.xml` + `stbeta/...` | stable points at this fork's `smarttube_stable.json`; beta stays empty because beta builds are not published (wrong package/signing key for the stable manifest) |
| `MediaServiceCore`, `SharedModules` | submodule pointers — see below |
| `smarttubetv/build.gradle` | version numbers; keep upstream's (see “Version policy”) |

After resolving, grep for leftovers of any code upstream relocated — a conflict-free merge can
still leave a stale copy of moved code. Check `git diff --check` only for real whitespace issues;
the repo has CRLF files that produce noisy warnings.

## Submodules

Both submodules point at forks under `mahmoudmardini-sw` because they carry local fixes that
upstream still does not have:

| Submodule | Fix |
| --------- | --- |
| `MediaServiceCore` | `YouTubeAccount.equals` treats a matching email as the same account, so re-fetched accounts merge instead of duplicating (the “konto reset” duplicate-account bug); plus scoped equality with `hashCode` and walking the client list on repeated switches |
| `SharedModules` | `SharedPreferencesBase.getData` writes the migrated file before clearing the `SharedPreferences` entry, so an account reset can no longer lose data; plus atomic file writes, exact change detection, a `parseLong` overflow guard, and the fork-compatible update manifest parser (single-latest + multi-version manifests, `changelog_<lang>`, ABI URL fallbacks) |

They are stored on the `fix/hardening-<version>` branches in the forks (the app release pins the
exact commits). A fresh clone needs `git submodule update --init --recursive` after the branch
is pushed.

Current pins (33.07 merge):

- `SharedModules` → `055312340a38096baf6f4e63083971da5a02b9ea` on `fix/hardening-33.07`
- `MediaServiceCore` → `fe3617a9fcb8de6ba4ec20e69f3995e9dbf11787` on `fix/hardening-33.07`
  (its nested `SharedModules` pointer is `055312340a38096baf6f4e63083971da5a02b9ea`, and its
  `.gitmodules` points at the fork SharedModules repo so recursive clones work)

The 32.99 merge used `MediaServiceCore a3cb1087` / `SharedModules 83dd04c` on
`fix/hardening-32.99`, rebased from upstream `7fb6662b` / `3ba376dd`.

The 32.72 merge used `MediaServiceCore 4be5193d` / `SharedModules 5b6b5d1d` as upstream bases,
with fork pins `59d0c22b` / `a685da5`.

**After an upstream submodule bump** (the app release pins new submodule commits), re-apply the
fixes on top of the new pin:

```bash
# SharedModules
git -C SharedModules fetch origin
git -C SharedModules switch -c fix/hardening-<version> <new pinned commit>
git -C SharedModules cherry-pick <MOD: prefs migration commit> <hardening commit> <update manifest parser commit>
git -C SharedModules push fork fix/hardening-<version>

# MediaServiceCore (its fix also carries a nested-submodule pointer change)
git -C MediaServiceCore fetch origin
git -C MediaServiceCore switch -c fix/hardening-<version> <new pinned commit>
git -C MediaServiceCore cherry-pick <MOD: account equality commit> <hardening commit>
# VideoInfoService was renamed upstream (VideoInfoType -> Client, mActualClient/mNextClient,
# CLIENT_LIST, switchNextClientInt). Adapt the hardening commit, then:
git -C MediaServiceCore/SharedModules fetch "C:\...\SmartTube\SharedModules" fix/hardening-<version>
git -C MediaServiceCore/SharedModules checkout <new SharedModules commit>
git -C MediaServiceCore add SharedModules && git -C MediaServiceCore commit -m "chore: update SharedModules"
git -C MediaServiceCore push fork fix/hardening-<version>

# record the new pointers in the superproject
git add MediaServiceCore SharedModules && git commit
```

Find the fix commits with `git -C <submodule> log --grep="^MOD:"` and `--grep="Hardening"`.
The SharedModules update-manifest parser is the commit whose message starts with `Update checker:`.

## Version policy

`smarttubetv/build.gradle` keeps upstream's `versionCode`/`versionName` unchanged. That keeps the
version line conflict-free on every merge and lets an install upgrade in place. `versionCode` must
never go down, so never reuse an older number for a new build. The 33.07 merge is `versionCode 2497`
(the 32.99 merge was `versionCode 2489`).

## Building

```bash
./gradlew :smarttubetv:assembleStstableDebug     # debug (unsigned)
./gradlew :smarttubetv:assembleStstableRelease   # release, signed only if keystore.properties exists
```

Release builds are signed from `keystore.properties` in the repo root (not committed):

```properties
storeFile=../path/to/keystore.jks
storePassword=...
keyAlias=...
keyPassword=...
```

The existing installs are signed with the fork's debug keystore, kept outside the repo at
`C:/Users/mahmo/.smarttube/signing/debug.keystore` (back it up; do not commit it). The signing
files (`keystore.properties`, `*.jks`, `*.keystore`) are ignored by git. Every distributed APK
must use the same key and package `org.smarttube.stable`, otherwise Android refuses to install
it over the existing app and settings are lost. The certificate SHA-256 must stay:

```
00:D7:1E:74:08:B9:69:C3:2F:9A:59:CE:69:81:E8:5D:F8:3A:91:67:33:9B:D3:C2:CC:5C:A0:4F:CC:59:66:DE
```

Without `keystore.properties` `assembleStstableRelease` produces an unsigned APK. APKs land in
`smarttubetv/build/outputs/apk/ststable/release/` as `SmartTube_stable_<versionName>_<arch>.apk`
(`arm64-v8a`, `armeabi-v7a`, `x86`, `universal`). Verify signing with `apksigner verify --print-certs`.

## Preference file formats

`FamilyControlData`, `MasterPasswordData` and `TimeLimitData` each write a `v2` marker as the first
field of their stored data and read fields through an offset, so data written by older builds keeps
loading. **When adding a field, keep the marker first and document the field order** in the class —
the previous layout relied on positional indices only and was easy to break.

The PIN is stored as a salted, iterated hash (`pbkdf2$<iterations>$<salt>$<hash>`, see
`Utils.hashPin`). Older values (unsalted SHA-256 or plaintext) keep working and are upgraded to the
current format on the next successful PIN entry. Five wrong PINs lock further attempts for a minute.
New PINs must be at least 4 digits and not trivial (`MasterPasswordData.isPinAcceptable`).
Security state (PIN hash, lockout counter, enable/disable/pause) is written synchronously, so a
force-kill can't roll it back; the lockout uses the monotonic clock.

`HiddenHomeData` (`hidden_home_data`, `v1` marker, fields: `1` hidden row titles, `2` hidden
channels as `channelId&vi;channelName`) is profile-scoped and listed in both
`AppPrefs.PROFILE_DATA_KEYS` and `migrateProfileKeyScheme`. Hiding affects only local Home
rendering; `BlockedChannelData` remains the separate account-independent channel block list.

## Self-update

Stable builds (`ststable`) are self-updating from this fork's GitHub Releases:

- `SplashPresenter` schedules a check 20 seconds after startup (`BootDialogPresenter` →
  `AppUpdatePresenter` → `AppUpdateChecker`). Forced checks are available from the About screen
  and the update-check menu entry; the old-update-notification switch chooses between a dialog
  and a pinned update section.
- `AppUpdateChecker` downloads the ABI-matched APK to `cache/update.apk`, verifies size and
  package name, then opens Android's installer through the app-update library's FileProvider
  (`REQUEST_INSTALL_PACKAGES` is supplied by that library's manifest). Because the package and
  signing key stay the same, installing over the existing app keeps all data and settings.
- **First 32.99 install:** builds up to 32.72 had self-update disabled and cannot discover this
  release. Install the 32.99 `SmartTube_stable_32.99_<arch>.apk` manually once over the existing
  app (do **not** uninstall it). From then on, in-app update checks work.
- `stbeta` keeps `update_urls` empty intentionally: beta builds are not published, and pointing
  them at the stable manifest would target a different package/signing key.

The manifest URL is:

```
https://github.com/mahmoudmardini-sw/SmartTube/releases/latest/download/smarttube_stable.json
```

The manifest uses tag-specific APK URLs (the release tag, not `/latest/`), e.g. for `v32.99-fork`:

```json
{
  "package": { "name": "org.smarttube.stable" },
  "versionName": "32.99",
  "versionCode": 2489,
  "changelog": ["Merged upstream 32.99s", "One-button in-app self-update", "Home cleanup and hide/restore"],
  "changelog_ar": ["دمج إصدار 32.99s", "تحديث التطبيق بضغطة واحدة", "تنظيف الرئيسية وإخفاء/استعادة الصفوف والقنوات"],
  "downloadUrlList_arm64-v8a": "https://github.com/mahmoudmardini-sw/SmartTube/releases/download/v32.99-fork/SmartTube_stable_32.99_arm64-v8a.apk",
  "downloadUrlList_armeabi-v7a": "https://github.com/mahmoudmardini-sw/SmartTube/releases/download/v32.99-fork/SmartTube_stable_32.99_armeabi-v7a.apk",
  "downloadUrlList_x86": "https://github.com/mahmoudmardini-sw/SmartTube/releases/download/v32.99-fork/SmartTube_stable_32.99_x86.apk",
  "downloadUrlList_universal": "https://github.com/mahmoudmardini-sw/SmartTube/releases/download/v32.99-fork/SmartTube_stable_32.99_universal.apk",
  "downloadUrl": "https://github.com/mahmoudmardini-sw/SmartTube/releases/download/v32.99-fork/SmartTube_stable_32.99_universal.apk"
}
```

`AppVersionChecker` compares `versionCode` against the installed build. It accepts both this
single-latest/fork layout (including flat fields or a `versionName` object, string or array
changelogs, and `changelog_<lang>`) and the upstream multi-version layout (`"32.99": {...}`).
For downloads it tries `downloadUrlList_<abi>` first, then `downloadUrlList_universal`,
`downloadUrlList` and finally `downloadUrl`.

Releasing a new version:

1. Keep the same package and signing key as above.
2. Build all four APKs and verify the certificate SHA-256.
3. Create a GitHub Release with a tag such as `v32.99-fork`; upload the APKs and
   `smarttube_stable.json` whose version/tag URLs point at that release.
4. Check `https://github.com/mahmoudmardini-sw/SmartTube/releases/latest/download/smarttube_stable.json`
   resolves to the new manifest. Publish uses a GitHub token from an environment variable
   (`GITHUB_TOKEN`/`GH_TOKEN`); never commit or persist the token.

## Security hardening (2026-10)

Batch review fixed: PIN change requires the current PIN + confirmation; account passwords are
hashed at rest (no universal backdoor); `parseLong` overflow guard; atomic file writes with
profile-key snapshotting; `YouTubeAccount` email equality scoped to page/channel + `hashCode`;
SABR fallback budget resets per video with client rotation and a terminal no-retry state;
family-control Next goes through the `onNextClicked` chain (incl. remote control).

## Security hardening (2026-11)

Branch `fix/security-hardening` (on top of `merge/32.72`):

- **Trusted clock** — `MasterPasswordData` (access window) and `TimeLimitData` (daily reset)
  persist a wall-clock anchor plus an `elapsedRealtime` projection. Wall-clock jumps beyond the
  tolerance (60 s / 5 min) are ignored; a reboot re-anchors (a forward jump across a reboot is
  indistinguishable from the device being off). The PIN lockout and watch-time accounting use
  `elapsedRealtime` only.
- **App lock on return** — `MotherActivity` re-checks the access window when the app returns to
  the foreground; dismissing the PIN dialog exits the app. Cold starts stay in `SplashPresenter`.
- **PIN entry on any remote** — `SimpleEditDialog.showPin` shows an on-screen 3×4 keypad
  (remote number keys still work); `showPassword` is text-only and used for account passwords.
- **Settings gate** — every settings item asks for the PIN whenever one exists, not only while
  family control is active. Hidden sections, hidden Home items and channel time limits stay
  protected during a pause (`isFamilyControlConfigured`).
- **Write ordering** — `persistNow()` cancels the pending debounced write (a stale payload could
  otherwise overwrite a security change); lock-window toggles persist immediately;
  `disableFamilyControl()` restores the UI before clearing its snapshot.
- **Profile storage** — family control and time-limit data are always per-profile; the old
  multi-profile migration moved them to bare keys, so the getters recover and re-key that data.
- **Watch-time accounting** — `TimeLimitController` uses the monotonic clock, stops tracking
  when family control is inactive/paused, and flushes the active interval before pausing.

## Merge history

| Branch | Upstream base | Notes |
| ------ | ------------- | ----- |
| `merge/32.47s` | `32.47s` | first fork merge |
| `merge/32.56s` | `32.56s` | self-update disabled |
| `merge/32.72` | `yuliskov/master` @ `32.72` (versionCode 2462) | SABR live support, DIAL casting, add-to-queue intent, settings reorg; submodules rebased from `MediaServiceCore 4be5193d` / `SharedModules 5b6b5d1d` to fork commits `59d0c22b` / `a685da5` |
| `fix/security-hardening` | `merge/32.72` | trusted clocks, foreground app lock, on-screen PIN keypad, settings/section gates, persist ordering, per-profile family data |
| `merge/32.99` | `32.99s` (versionCode 2489) | one-button GitHub Releases self-update (stable), hardened manifest parser in SharedModules `83dd04c`, MediaServiceCore `53f6d7ed` (fork branch tip `a3cb1087` for recursive clone URL fix), Home duplicate cleanup + hide/restore rows/channels, quick chapter skip, localized Arabic playback errors |
| `merge/33.07` | `33.07s` (versionCode 2497) | SABR live prefetch/buffer and DIAL server updates; submodules rebased to upstream `SharedModules b53e303` / `MediaServiceCore c251d39a` with fork fixes re-applied (`fix/hardening-33.07`); fixed focus memory in grid/rows so Subscriptions pagination no longer jumps back to the old card or gets stuck on Loading (pending restore is tracked separately and cleared once the card is selected) |
