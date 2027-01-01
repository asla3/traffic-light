# Manual data plans fork

The fork changes live on `manual-data-plans`. Keep `main` as your mirror of the original Traffic Light project. The bundle includes both branches and their shared history.

## Bring in upstream changes

After cloning the bundle or your GitHub fork, add the original repository once if `git remote -v` does not already list it as `upstream`.

```sh
git remote add upstream https://github.com/leekleak/traffic-light.git
```

To update the custom branch:

```sh
git switch manual-data-plans
git fetch upstream
git merge upstream/main
```

If you host the fork on GitHub, push the result with `git push -u origin manual-data-plans`. On GitHub, **Sync fork** on the fork's default branch updates that branch. Merge the resulting upstream changes into `manual-data-plans` to update the custom build. Future upstream changes to plan tracking, the Room schema, or the plan editor may require a merge resolution. Run the Android tests and build after a merge.

Build and install the same variant with the same signing key for each update so Android can keep your app data and Tasker token. Upstream store releases and locally signed builds can have different signatures. A debug variant has a `.debug` package suffix and can be installed alongside the upstream release.

## Minimize conflicts when updating the fork

Keep upstream layout, navigation behavior and generic charts in their original files. The fork's plan screen now enters through `ManualDataPlans.kt`; it uses two small extension slots in upstream `DataPlans.kt` (insights and overlay). Manual activation dialogs are in `ManualPackageActions.kt`, budget rendering in `PlanSections.kt`, and bonus controls in `WeekendBonusRow.kt`. The fork reuses upstream insight widgets, with filtered bonuses and the manual-plan activity period guard. Prefer adding or modifying code in these fork-owned files rather than editing the upstream screen or copying its layout.

When resolving a merge, preserve both upstream behavior and the custom hooks. Check the following on the Full debug build: phone and tablet layout, start/end a manual package, the budget tab, bonus scheduling and expiry, and activation error feedback. Run `bash gradlew --no-daemon :app:testFullDebugUnitTest :app:assembleFullDebug`.

This reduces textual overlap but cannot prevent conflicts when upstream changes the hook signatures, plan model, database schema or notification lifecycle. Never use an automatic "ours" or "theirs" resolution for shared Kotlin or schema files. The scheduled sync must stop on a conflict or failed build rather than publish an untested APK.

## Tasker intent contract

In Traffic Light, save a plan for your SIM, then reopen **Configure plan**, enable **Allow Tasker to update this plan**, and copy its token. The token selects the SIM and authorizes changes. Turning the setting off revokes it. Keep the token local to your Tasker setup.

Use Tasker's **Send Intent** action with **Target** set to **Broadcast Receiver**. Set **Class** to `com.leekleak.trafficlight.integrations.tasker.TaskerPlanReceiver`. Set **Package** to the installed variant's application ID.

| Build | Package |
| --- | --- |
| Full or Play release | `com.leekleak.trafficlight` |
| Full or Play debug | `com.leekleak.trafficlight.debug` |
| Lite release | `com.leekleak.trafficlight.lite` |
| Lite debug | `com.leekleak.trafficlight.lite.debug` |

### Start the main package

Action `com.leekleak.trafficlight.action.START_MAIN_PLAN`

- Extra `token:<copied token>`
- Extra `started_at:ms_<Unix milliseconds>`. When using variables, preserve the original activation timestamp for retries.

Enable **Start manually** for the main plan first. The intent uses the plan's configured allowance and duration. Sending the same timestamp again leaves that activation intact. An older activation is rejected if it would replace a newer one or replay already-accounted extras.

### End the main package early

Tap **Start package** and set the start date and time before confirming. You can track a package that already started if it is still valid and its start does not conflict with usage already counted under an add-on. A package in **Start manually** mode expires at the end of its duration and waits for a new activation. To end it early, tap **End package now**, or send action `com.leekleak.trafficlight.action.END_MAIN_PLAN` with the token and the same `started_at` value used to start that package. The timestamp keeps an old stop request from ending a newer package. The weekend bonus keeps its own expiry.

### Add a confirmed weekend bonus

On **Data Plans**, tap **Add bonus** and confirm the allowance, duration and start time. Swipe between the main package and each active or scheduled bonus. On tablets, select the package in the list. The bonus preset applies to future activations. Ending or cancelling a bonus changes local tracking only.

Each package page uses the native SIM card and Plan/Budget tabs. The physical subscription owns all writes. Bonus activity shows up to seven days of charged usage. Top Apps estimates each app’s share proportionally if a usage window crosses the allowance limit. Android does not identify the app that exhausted the bonus.

In **Configure plan → Weekend bonus preset**, save the allowance in MB and the duration in hours. The default is **1500 MB for 48 hours**. A Saturday 10:45 a.m. start expires Monday at 10:45 a.m. in Santo Domingo. Editing the preset applies to the next activation.

Action `com.leekleak.trafficlight.action.ADD_WEEKEND_BONUS`

- Extra `token:<copied token>`
- Extra `started_at:ms_<start Unix milliseconds>`

Use the start time confirmed by Altice and preserve it for retries. The app uses the saved preset to calculate the allowance and expiry. The bonus can be used without an active main package.

For a one-off override, send both `bytes:<allowance in bytes>` and `validity:ms_<start>/ms_<expiry>` in place of `started_at`. Conflicting overlapping bonuses and backdated bonuses that would reassign settled usage are rejected.

The intents update local tracking only. They return `RESULT_OK` for accepted ordered broadcasts, including repeats, and `RESULT_CANCELED` for rejected requests.
