package com.liskovsoft.smartyoutubetv2.common.app.presenters.settings;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;

import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.YTSignInPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.AccountSelectionPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.AccountsData;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs;
import com.liskovsoft.smartyoutubetv2.common.prefs.MasterPasswordData;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;
import com.liskovsoft.smartyoutubetv2.common.utils.GlideIconFetcher;
import com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.util.ArrayList;
import java.util.List;

public class AccountSettingsPresenter extends BasePresenter<Void> {
    private static final String TAG = AccountSettingsPresenter.class.getSimpleName();
    @SuppressLint("StaticFieldLeak")
    private static AccountSettingsPresenter sInstance;
    private final MediaServiceManager mMediaServiceManager;

    public AccountSettingsPresenter(Context context) {
        super(context);
        mMediaServiceManager = MediaServiceManager.instance();
    }

    public static AccountSettingsPresenter instance(Context context) {
        if (sInstance == null) {
            sInstance = new AccountSettingsPresenter(context);
        }

        sInstance.setContext(context);

        return sInstance;
    }

    public void unhold() {
        sInstance = null;
    }

    public void show() {
        mMediaServiceManager.loadAccounts(this::fetchImagesAndShowDialog);
    }

    private void fetchImagesAndShowDialog(List<Account> accounts) {
        GlideIconFetcher.fetchDrawables(getContext(),
                Helpers.map(accounts, Account::getAvatarImageUrl),
                icons -> createAndShowDialog(accounts, icons));
    }

    private void createAndShowDialog(List<Account> accounts, List<Drawable> icons) {
        AppDialogPresenter settingsPresenter = AppDialogPresenter.instance(getContext());

        appendSelectAccountSection(accounts, icons, settingsPresenter);
        appendSignInButton(settingsPresenter);
        appendSignOutSection(accounts, icons, settingsPresenter);
        appendProtectAccountWithPassword(settingsPresenter);
        appendSeparateSettings(settingsPresenter);
        appendSelectAccountOnBoot(settingsPresenter);

        Account account = getSignInService().getSelectedAccount();
        int accountIndex = accounts != null ? accounts.indexOf(account) : -1;
        CharSequence accountIcon = accountIndex != -1 ? Utils.icon(icons.get(accountIndex)) : null;
        settingsPresenter.showDialog(account != null ? TextUtils.concat(accountIcon, " ", account.getName())
                : getContext().getString(R.string.settings_accounts), this::unhold);
    }

    private void appendSelectAccountSection(List<Account> accounts, List<Drawable> icons, AppDialogPresenter settingsPresenter) {
        if (accounts == null || accounts.isEmpty()) {
            return;
        }

        List<OptionItem> optionItems = new ArrayList<>();

        optionItems.add(UiOptionItem.from(
                getContext().getString(R.string.dialog_account_none), optionItem -> {
                    AccountSelectionPresenter.instance(getContext()).selectAccount(null);
                    settingsPresenter.closeDialog();
                }, true
        ));

        CharSequence accountName = " (" + getContext().getString(R.string.dialog_account_none) + ")";

        int index = -1;

        for (Account account : accounts) {
            index++;
            CharSequence icon = Utils.icon(icons.get(index));
            optionItems.add(UiOptionItem.from(
                    TextUtils.concat(icon, " ", getFullName(account)), option -> {
                        AccountSelectionPresenter.instance(getContext()).selectAccount(account);
                        settingsPresenter.closeDialog();
                    }, account.isSelected()
            ));

            if (account.isSelected()) {
                accountName = " (" + getSimpleName(account) + ")";
            }
        }

        String categoryTitle = getContext().getString(R.string.dialog_account_list);
        settingsPresenter.appendRadioCategory(categoryTitle, optionItems);
    }

    private void appendSignOutSection(List<Account> accounts, List<Drawable> icons, AppDialogPresenter settingsPresenter) {
        if (accounts == null || accounts.isEmpty()) {
            return;
        }

        List<OptionItem> optionItems = new ArrayList<>();

        int index = -1;

        for (Account account : accounts) {
            index++;
            CharSequence icon = Utils.icon(icons.get(index));
            optionItems.add(UiOptionItem.from(
                    TextUtils.concat(icon, " ", getFullName(account)), option ->
                        AppDialogUtil.showConfirmationDialog(
                                getContext(), getContext().getString(R.string.dialog_remove_account), () -> {
                                    removeAccount(account);
                                    settingsPresenter.closeDialog();
                                    MessageHelpers.showMessage(getContext(), R.string.msg_done);
                                })
            ));
        }

        settingsPresenter.appendStringsCategory(getContext().getString(R.string.dialog_remove_account), optionItems);
    }

    private void appendSignInButton(AppDialogPresenter settingsPresenter) {
        settingsPresenter.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.dialog_add_account), option -> YTSignInPresenter.instance(getContext()).start()));
    }

    private void appendSelectAccountOnBoot(AppDialogPresenter settingsPresenter) {
        settingsPresenter.appendSingleSwitch(UiOptionItem.from(getContext().getString(R.string.select_account_on_boot), optionItem -> {
            AccountsData.instance(getContext()).selectAccountOnBoot(optionItem.isSelected());
        }, AccountsData.instance(getContext()).isSelectAccountOnBootEnabled()));
    }

    private void appendProtectAccountWithPassword(AppDialogPresenter settingsPresenter) {
        AccountsData data = AccountsData.instance(getContext());
        boolean isProtected = data.getAccountPassword() != null;

        settingsPresenter.appendSingleSwitch(UiOptionItem.from(getContext().getString(R.string.protect_account_with_password), optionItem -> {
            if (optionItem.isSelected()) {
                startSetAccountPin(settingsPresenter);
            } else {
                showRemovePasswordDialog(settingsPresenter);
            }
        }, isProtected));

        if (!isProtected) {
            return;
        }

        int changeTitleResId = data.isAccountPinProtection()
                ? R.string.change_account_pin : R.string.switch_to_account_pin;
        settingsPresenter.appendSingleButton(UiOptionItem.from(
                getContext().getString(changeTitleResId),
                optionItem -> {
                    settingsPresenter.closeDialog();
                    askCurrentSecret(this::showSetAccountPinDialog);
                }));

        appendLockTimeoutOptions(settingsPresenter, data);

        settingsPresenter.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.lock_account_now),
                optionItem -> {
                    data.lockNow();
                    settingsPresenter.closeDialog();
                    BrowsePresenter.instance(getContext()).updateSections();
                    MessageHelpers.showMessage(getContext(), R.string.account_locked_now);
                }));
    }

    private void appendLockTimeoutOptions(AppDialogPresenter settingsPresenter, AccountsData data) {
        List<OptionItem> options = new ArrayList<>();
        int current = data.getLockTimeoutMode();

        options.add(UiOptionItem.from(
                getContext().getString(R.string.account_lock_every_launch),
                option -> data.setLockTimeoutMode(AccountsData.LOCK_MODE_EVERY_LAUNCH),
                current == AccountsData.LOCK_MODE_EVERY_LAUNCH));
        options.add(UiOptionItem.from(
                getContext().getString(R.string.account_lock_15_minutes),
                option -> data.setLockTimeoutMode(AccountsData.LOCK_MODE_15_MINUTES),
                current == AccountsData.LOCK_MODE_15_MINUTES));
        options.add(UiOptionItem.from(
                getContext().getString(R.string.account_lock_24_hours),
                option -> data.setLockTimeoutMode(AccountsData.LOCK_MODE_24_HOURS),
                current == AccountsData.LOCK_MODE_24_HOURS));
        options.add(UiOptionItem.from(
                getContext().getString(R.string.account_lock_until_manual),
                option -> data.setLockTimeoutMode(AccountsData.LOCK_MODE_UNTIL_MANUAL),
                current == AccountsData.LOCK_MODE_UNTIL_MANUAL));

        settingsPresenter.appendRadioCategory(
                getContext().getString(R.string.account_lock_timeout), options);
    }

    /**
     * Account protection is numeric-only and always uses the on-screen number pad.
     * Called after the current settings dialog closes.
     */
    private void startSetAccountPin(AppDialogPresenter settingsPresenter) {
        settingsPresenter.closeDialog();

        Utils.postDelayed(() -> {
            if (getContext() != null) {
                showSetAccountPinDialog();
            }
        }, 350);
    }

    private void appendSeparateSettings(AppDialogPresenter settingsPresenter) {
        settingsPresenter.appendSingleSwitch(UiOptionItem.from(getContext().getString(R.string.multi_profiles),
                option -> {
                    AppPrefs.instance(getContext()).enableMultiProfiles(option.isSelected());
                    BrowsePresenter.instance(getContext()).updateSections();
                },
                AppPrefs.instance(getContext()).isMultiProfilesEnabled()));
    }

    private String getFullName(Account account) {
        String format;

        if (account.getEmail() != null) {
            format = String.format("%s (%s)", account.getName(), account.getEmail());
        } else {
            format = account.getName();
        }

        return format;
    }

    private String getSimpleName(Account account) {
        return account.getName() != null ? account.getName() : account.getEmail();
    }

    private void removeAccount(Account account) {
        getSignInService().removeAccount(account);
        BrowsePresenter.instance(getContext()).refresh(false);
    }

    private void showSetAccountPinDialog() {
        SimpleEditDialog.showPin(
                getContext(),
                getContext().getString(R.string.set_account_pin),
                first -> {
                    if (!MasterPasswordData.isPinAcceptable(first)) {
                        MessageHelpers.showMessage(getContext(), R.string.pin_too_weak);
                        return false;
                    }

                    SimpleEditDialog.showPin(
                            getContext(),
                            getContext().getString(R.string.confirm_account_pin),
                            second -> {
                                if (!first.equals(second)) {
                                    MessageHelpers.showMessage(getContext(), R.string.pin_mismatch);
                                    return false;
                                }

                                if (!AccountsData.instance(getContext()).setAccountPin(second)) {
                                    MessageHelpers.showMessage(getContext(), R.string.pin_too_weak);
                                    return false;
                                }

                                BrowsePresenter.instance(getContext()).updateSections();
                                return true;
                            },
                            null,
                            false);
                    return true;
                },
                null,
                false);
    }

    private void showRemovePasswordDialog(AppDialogPresenter settingsPresenter) {
        String password = AccountsData.instance(getContext()).getAccountPassword();

        if (password == null) {
            return;
        }

        settingsPresenter.closeDialog();
        askCurrentSecret(() -> {
            AccountsData.instance(getContext()).setAccountPassword(null);
            BrowsePresenter.instance(getContext()).updateSections();
        });
    }

    private void askCurrentSecret(Runnable onSuccess) {
        AccountsData data = AccountsData.instance(getContext());

        if (data.getAccountPassword() == null) {
            onSuccess.run();
            return;
        }

        if (data.isAccountPinProtection()) {
            SimpleEditDialog.showPin(
                    getContext(),
                    getContext().getString(R.string.enter_account_pin),
                    pin -> {
                        long lockoutSec = data.getLockoutRemainingMs() / 1000;
                        if (lockoutSec > 0) {
                            MessageHelpers.showMessage(getContext(), getContext().getString(
                                    R.string.pin_locked_try_later, lockoutSec));
                            return false;
                        }

                        if (!data.verifyAccountSecret(pin)) {
                            MessageHelpers.showMessage(getContext(), R.string.wrong_pin);
                            return false;
                        }

                        onSuccess.run();
                        return true;
                    },
                    null,
                    false);
        } else if (MasterPasswordData.instance(getContext()).hasPin()) {
            // Legacy password-protected accounts: offer the master PIN (number pad) as well as
            // the old password so switching to a PIN does not require the keyboard.
            Utils.postDelayed(() -> {
                if (getContext() != null) {
                    showLegacyVerificationDialog(onSuccess);
                }
            }, 350);
        } else {
            askLegacyAccountPassword(onSuccess);
        }
    }

    private void showLegacyVerificationDialog(Runnable onSuccess) {
        AppDialogPresenter dialog = AppDialogPresenter.instance(getContext());
        List<OptionItem> options = new ArrayList<>();

        options.add(UiOptionItem.from(
                getContext().getString(R.string.verify_with_master_pin),
                optionItem -> {
                    dialog.closeDialog();
                    Utils.postDelayed(() -> {
                        if (getContext() != null) {
                            askMasterPin(onSuccess);
                        }
                    }, 350);
                }));

        options.add(UiOptionItem.from(
                getContext().getString(R.string.verify_with_account_password),
                optionItem -> {
                    dialog.closeDialog();
                    Utils.postDelayed(() -> {
                        if (getContext() != null) {
                            askLegacyAccountPassword(onSuccess);
                        }
                    }, 350);
                }));

        dialog.appendStringsCategory(getContext().getString(R.string.verify_identity), options);
        dialog.showDialog();
    }

    private void askMasterPin(Runnable onSuccess) {
        MasterPasswordData masterPassword = MasterPasswordData.instance(getContext());

        SimpleEditDialog.showPin(
                getContext(),
                getContext().getString(R.string.enter_master_pin),
                pin -> {
                    long lockoutSec = masterPassword.getPinLockoutRemainingMs() / 1000;
                    if (lockoutSec > 0) {
                        MessageHelpers.showMessage(getContext(), getContext().getString(
                                R.string.pin_locked_try_later, lockoutSec));
                        return false;
                    }

                    if (!masterPassword.isPinValid(pin)) {
                        MessageHelpers.showMessage(getContext(), R.string.wrong_pin);
                        return false;
                    }

                    onSuccess.run();
                    return true;
                },
                null,
                false);
    }

    private void askLegacyAccountPassword(Runnable onSuccess) {
        AccountsData data = AccountsData.instance(getContext());

        SimpleEditDialog.showPassword(
                getContext(),
                getContext().getString(R.string.enter_account_password),
                null,
                newValue -> {
                    long lockoutSec = data.getLockoutRemainingMs() / 1000;
                    if (lockoutSec > 0) {
                        MessageHelpers.showMessage(getContext(), getContext().getString(
                                R.string.too_many_attempts_try_later, lockoutSec));
                        return false;
                    }

                    if (!data.verifyAccountSecret(newValue)) {
                        MessageHelpers.showMessage(getContext(), R.string.wrong_password);
                        return false;
                    }

                    onSuccess.run();
                    return true;
                });
    }

    public void showCheckPasswordDialog() {
        AccountsData data = AccountsData.instance(getContext());

        if (data.getAccountPassword() == null) {
            return;
        }

        if (data.isAccountPinProtection()) {
            showAccountPinUnlockDialog(data);
        } else if (MasterPasswordData.instance(getContext()).hasPin()) {
            // Legacy password-protected account: unlock with the family/master PIN on the number
            // pad, keeping the old account password as fallback.
            showLegacyMasterPinUnlockDialog(data);
        } else {
            showLegacyPasswordUnlockDialog(data);
        }
    }

    private void showAccountPinUnlockDialog(AccountsData data) {
        SimpleEditDialog.showPin(
                getContext(),
                getContext().getString(R.string.enter_account_pin),
                newValue -> {
                    long lockoutSec = data.getLockoutRemainingMs() / 1000;
                    if (lockoutSec > 0) {
                        MessageHelpers.showMessage(getContext(), getContext().getString(
                                R.string.pin_locked_try_later, lockoutSec));
                        return false;
                    }

                    if (data.verifyAccountSecret(newValue)) {
                        unlockAccount(data);
                        return true;
                    }

                    MessageHelpers.showMessage(getContext(), R.string.wrong_pin);
                    return false;
                },
                null,
                false);
    }

    private void showLegacyMasterPinUnlockDialog(AccountsData data) {
        MasterPasswordData masterPassword = MasterPasswordData.instance(getContext());

        SimpleEditDialog.showPin(
                getContext(),
                getContext().getString(R.string.enter_master_pin),
                pin -> {
                    long lockoutSec = masterPassword.getPinLockoutRemainingMs() / 1000;
                    if (lockoutSec > 0) {
                        MessageHelpers.showMessage(getContext(), getContext().getString(
                                R.string.pin_locked_try_later, lockoutSec));
                        return false;
                    }

                    if (!masterPassword.isPinValid(pin)) {
                        MessageHelpers.showMessage(getContext(), R.string.wrong_pin);
                        return false;
                    }

                    unlockAccount(data);
                    return true;
                },
                null,
                false,
                R.string.use_account_password,
                () -> Utils.postDelayed(() -> {
                    if (getContext() != null) {
                        showLegacyPasswordUnlockDialog(data);
                    }
                }, 350));
    }

    private void showLegacyPasswordUnlockDialog(AccountsData data) {
        SimpleEditDialog.showPassword(
                getContext(),
                getContext().getString(R.string.enter_account_password),
                null,
                newValue -> {
                    long lockoutSec = data.getLockoutRemainingMs() / 1000;
                    if (lockoutSec > 0) {
                        MessageHelpers.showMessage(getContext(), getContext().getString(
                                R.string.too_many_attempts_try_later, lockoutSec));
                        return false;
                    }

                    if (data.verifyAccountSecret(newValue)) {
                        unlockAccount(data);
                        return true;
                    }

                    MessageHelpers.showMessage(getContext(), R.string.wrong_password);
                    return false;
                });
    }

    private void unlockAccount(AccountsData data) {
        data.setPasswordAccepted(true);
        BrowsePresenter.instance(getContext()).updateSections();
    }
}
