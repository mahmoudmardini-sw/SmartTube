package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.SystemClock;
import androidx.annotation.NonNull;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager.AccountChangeListener;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.util.HashMap;
import java.util.Map;

public class AccountsData implements AccountChangeListener {
    private static final String ACCOUNTS_DATA = "accounts_data";
    /** Password/PIN is requested on every app launch (the original behavior). */
    public static final int LOCK_MODE_EVERY_LAUNCH = 0;
    /** Unlock is remembered for 15 minutes. */
    public static final int LOCK_MODE_15_MINUTES = 1;
    /** Unlock is remembered for 24 hours. */
    public static final int LOCK_MODE_24_HOURS = 2;
    /** Unlock is remembered until the user explicitly locks the account. */
    public static final int LOCK_MODE_UNTIL_MANUAL = 3;
    private static final long FIFTEEN_MINUTES_MS = 15 * 60_000L;
    private static final long TWENTY_FOUR_HOURS_MS = 24 * 60 * 60_000L;
    private static final int MAX_ATTEMPTS = 5;
    private static final long LOCKOUT_MS = 60_000L;
    @SuppressLint("StaticFieldLeak")
    private static AccountsData sInstance;
    private final Context mContext;
    private final AppPrefs mAppPrefs;
    private boolean mIsSelectAccountOnBootEnabled;
    private boolean mIsPasswordAccepted;
    private int mLockTimeoutMode;
    private long mLastUnlockMs;
    private String mLastUnlockAccount;
    private int mFailedAttempts;
    private long mLockoutUntilMs;
    private final Map<String, PasswordItem> mPasswords = new HashMap<>();

    private static class PasswordItem {
        public String accountName;
        public String password;
        public boolean isPin;

        public PasswordItem(String accountName, String password) {
            this(accountName, password, false);
        }

        public PasswordItem(String accountName, String password, boolean isPin) {
            this.accountName = accountName;
            this.password = password;
            this.isPin = isPin;
        }

        public static PasswordItem fromString(String specs) {
            String[] split = Helpers.splitObj(specs);

            if (split == null || split.length < 2) {
                return new PasswordItem(null, null);
            }

            boolean isPin = split.length >= 3 && "1".equals(Helpers.parseStr(split[2]));

            return new PasswordItem(Helpers.parseStr(split[0]), Helpers.parseStr(split[1]), isPin);
        }

        @NonNull
        @Override
        public String toString() {
            return Helpers.mergeObj(accountName, password, isPin ? 1 : 0);
        }
    }

    private AccountsData(Context context) {
        mContext = context;
        mAppPrefs = AppPrefs.instance(mContext);
        MediaServiceManager.instance().addAccountListener(this);
        restoreState();
    }

    public static AccountsData instance(Context context) {
        if (sInstance == null) {
            sInstance = new AccountsData(context.getApplicationContext());
        }

        return sInstance;
    }

    public void selectAccountOnBoot(boolean select) {
        mIsSelectAccountOnBootEnabled = select;
        persistState();
    }

    public boolean isSelectAccountOnBootEnabled() {
        return mIsSelectAccountOnBootEnabled;
    }

    public void setAccountPassword(String password) {
        setAccountSecret(password, false);
    }

    /**
     * Quick numeric PIN protection for the account (4-6 digits, entered with the on-screen keypad).
     */
    public boolean setAccountPin(String pin) {
        if (!MasterPasswordData.isPinAcceptable(pin)) {
            return false;
        }

        return setAccountSecret(pin, true);
    }

    private boolean setAccountSecret(String secret, boolean isPin) {
        String accountName = getAccountName();

        if (secret == null) {
            mPasswords.put(accountName, new PasswordItem(accountName, null, false));
            clearSession();
            persistState();
            return true;
        }

        // Hashed at rest; verifyPin still accepts older plaintext entries.
        // Fail closed: never persist the plaintext when hashing fails.
        String stored = Utils.hashPin(secret);
        if (stored == null) {
            return false;
        }

        mPasswords.put(accountName, new PasswordItem(accountName, stored, isPin));
        mFailedAttempts = 0;
        mLockoutUntilMs = 0;
        // The user just entered the secret to set it: keep this session unlocked instead of
        // immediately asking for it again.
        mIsPasswordAccepted = true;
        mLastUnlockMs = System.currentTimeMillis();
        mLastUnlockAccount = accountName;
        persistState();
        return true;
    }

    public String getAccountPassword() {
        if (getAccountName() == null) {
            return null;
        }

        PasswordItem passwordItem = mPasswords.get(getAccountName());

        return passwordItem != null ? passwordItem.password : null;
    }

    public boolean isAccountPinProtection() {
        if (getAccountName() == null) {
            return false;
        }

        PasswordItem passwordItem = mPasswords.get(getAccountName());
        return passwordItem != null && passwordItem.password != null && passwordItem.isPin;
    }

    public boolean isPasswordAccepted() {
        if (getAccountPassword() == null) {
            return true;
        }

        if (mIsPasswordAccepted) {
            return true;
        }

        return isWithinGracePeriod();
    }

    public void setPasswordAccepted(boolean accepted) {
        mIsPasswordAccepted = accepted;

        if (accepted) {
            mLastUnlockMs = System.currentTimeMillis();
            mLastUnlockAccount = getAccountName();
            mFailedAttempts = 0;
            mLockoutUntilMs = 0;
        } else {
            mLastUnlockMs = 0;
            mLastUnlockAccount = null;
        }

        persistState();
    }

    /**
     * Called when the app starts. Keeps a timed unlock when its grace period is still valid and
     * otherwise re-locks the account. The "every launch" mode always asks again.
     */
    public void checkOnLaunch() {
        if (getAccountPassword() == null) {
            return;
        }

        if (mLockTimeoutMode == LOCK_MODE_EVERY_LAUNCH) {
            clearSession();
            persistState();
            return;
        }

        if (!isWithinGracePeriod()) {
            clearSession();
            persistState();
        }
    }

    public int getLockTimeoutMode() {
        return mLockTimeoutMode;
    }

    public void setLockTimeoutMode(int mode) {
        if (mode < LOCK_MODE_EVERY_LAUNCH || mode > LOCK_MODE_UNTIL_MANUAL) {
            return;
        }

        boolean wasUnlocked = isPasswordAccepted();
        mLockTimeoutMode = mode;

        if (getAccountPassword() != null) {
            if (wasUnlocked) {
                // Keep the current session unlocked and start the newly chosen grace period now.
                mIsPasswordAccepted = true;

                if (mode == LOCK_MODE_EVERY_LAUNCH) {
                    mLastUnlockMs = 0;
                    mLastUnlockAccount = null;
                } else {
                    mLastUnlockMs = System.currentTimeMillis();
                    mLastUnlockAccount = getAccountName();
                }
            } else {
                clearSession();
            }
        }

        persistState();
    }

    /**
     * Locks the protected account immediately, discarding any remembered unlock.
     */
    public void lockNow() {
        clearSession();
        persistState();
    }

    public long getLockoutRemainingMs() {
        long remaining = mLockoutUntilMs - SystemClock.elapsedRealtime();

        if (remaining > LOCKOUT_MS) {
            remaining = LOCKOUT_MS;
        }

        return remaining > 0 ? remaining : 0;
    }

    /**
     * Verifies the stored account password/PIN, throttling repeated guessing.
     */
    public boolean verifyAccountSecret(String typed) {
        String stored = getAccountPassword();

        if (stored == null || typed == null || getLockoutRemainingMs() > 0) {
            return false;
        }

        if (Utils.passwordMatch(stored, typed)) {
            mFailedAttempts = 0;
            mLockoutUntilMs = 0;
            persistState();
            return true;
        }

        mFailedAttempts++;
        if (mFailedAttempts >= MAX_ATTEMPTS) {
            mFailedAttempts = 0;
            mLockoutUntilMs = SystemClock.elapsedRealtime() + LOCKOUT_MS;
        }
        persistState();
        return false;
    }

    private boolean isWithinGracePeriod() {
        if (mLockTimeoutMode == LOCK_MODE_EVERY_LAUNCH || mLastUnlockMs <= 0) {
            return false;
        }

        if (!Helpers.equals(mLastUnlockAccount, getAccountName())) {
            return false;
        }

        if (mLockTimeoutMode == LOCK_MODE_UNTIL_MANUAL) {
            return true;
        }

        long timeoutMs = mLockTimeoutMode == LOCK_MODE_15_MINUTES
                ? FIFTEEN_MINUTES_MS : TWENTY_FOUR_HOURS_MS;
        long elapsedMs = System.currentTimeMillis() - mLastUnlockMs;

        return elapsedMs >= 0 && elapsedMs <= timeoutMs;
    }

    private void clearSession() {
        mIsPasswordAccepted = false;
        mLastUnlockMs = 0;
        mLastUnlockAccount = null;
    }

    private void restoreState() {
        String data = mAppPrefs.getData(ACCOUNTS_DATA);

        String[] split = Helpers.splitData(data);

        mIsSelectAccountOnBootEnabled = Helpers.parseBoolean(split, 0, false);
        // mIsAccountProtectedWithPassword
        // mAccountPassword
        String[] passwords = Helpers.parseArray(split, 3);

        if (passwords != null) {
            for (String passwordSpec : passwords) {
                PasswordItem item = PasswordItem.fromString(passwordSpec);
                if (item.accountName != null) {
                    mPasswords.put(item.accountName, item);
                }
            }
        }

        mLockTimeoutMode = Helpers.parseInt(split, 4, LOCK_MODE_EVERY_LAUNCH);
        mLastUnlockMs = Helpers.parseLong(split, 5, 0);
        mLastUnlockAccount = Helpers.parseStr(split, 6);
        mFailedAttempts = Helpers.parseInt(split, 7, 0);
        mLockoutUntilMs = Helpers.parseLong(split, 8, 0);
    }

    private void persistState() {
        mAppPrefs.setData(ACCOUNTS_DATA, Helpers.mergeData(
                mIsSelectAccountOnBootEnabled, null, null, Helpers.mergeArray(mPasswords.values().toArray()),
                mLockTimeoutMode, mLastUnlockMs, mLastUnlockAccount, mFailedAttempts, mLockoutUntilMs
        ));
    }

    private String getAccountName() {
        Account account = MediaServiceManager.instance().getSelectedAccount();
        return account != null ? account.getName() : null;
    }

    @Override
    public void onAccountChanged(Account account) {
        String newName = account != null ? account.getName() : null;

        if (!Helpers.equals(newName, mLastUnlockAccount)) {
            clearSession();
            persistState();
        }
    }
}
