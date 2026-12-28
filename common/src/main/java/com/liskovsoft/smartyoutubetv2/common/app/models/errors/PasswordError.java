package com.liskovsoft.smartyoutubetv2.common.app.models.errors;

import android.content.Context;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.AccountSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.AccountsData;
import com.liskovsoft.smartyoutubetv2.common.prefs.MasterPasswordData;

public class PasswordError implements ErrorFragmentData {
    private final Context mContext;

    public PasswordError(Context context) {
        mContext = context;
    }

    @Override
    public void onAction() {
        AccountSettingsPresenter.instance(mContext).showCheckPasswordDialog();
    }

    @Override
    public String getMessage() {
        return mContext.getString(R.string.account_locked_hint);
    }

    @Override
    public String getActionText() {
        if (AccountsData.instance(mContext).isAccountPinProtection()) {
            return mContext.getString(R.string.enter_account_pin);
        }

        if (MasterPasswordData.instance(mContext).hasPin()) {
            return mContext.getString(R.string.enter_master_pin);
        }

        return mContext.getString(R.string.enter_account_password);
    }
}
