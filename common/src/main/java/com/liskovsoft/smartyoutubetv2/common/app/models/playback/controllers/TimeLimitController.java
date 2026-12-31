package com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers;

import android.os.SystemClock;
import android.text.TextUtils;

import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.BasePlayerController;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.FamilyControlData;
import com.liskovsoft.smartyoutubetv2.common.prefs.MasterPasswordData;
import com.liskovsoft.smartyoutubetv2.common.prefs.TimeLimitData;
import com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Enforces daily watch time limits (total and per-channel) inside family control only.
 * <p>
 * Tracks the actual playback time via {@link #onPlay}/{@link #onPause}/{@link #onTickle} and
 * stops playback with a one-time notification when a limit is reached. At that moment it also
 * offers the parent a PIN-gated way to grant a one-time time bonus or to temporarily pause
 * family control.
 */
public class TimeLimitController extends BasePlayerController {
    private static final long LOW_TIME_WARNING_SEC = 5 * 60L;
    /**
     * Fixed Quran videos allowed all day even after the daily total watch limit is reached.
     * Their watch time is not charged to the daily total; channel limits still apply.
     */
    private static final List<String> DAILY_LIMIT_EXEMPT_VIDEO_IDS =
            Arrays.asList("FIMN0lJST88", "LtPSDiY_TQc");

    private long mPlayStartMs;
    private String mTrackingChannelId;
    private boolean mTrackingDailyLimitExempt;
    private boolean mWasLimitReached;
    private boolean mWasLowTimeWarningShown;

    @Override
    public void onPlay() {
        FamilyControlData.instance(getContext()).checkPauseExpiry();

        if (!isActive() || getPlayer() == null) {
            // Restrictions were lifted while tracking: flush the active interval and stop,
            // so the unrestricted time is not charged to the daily limit later.
            stopTracking();
            return;
        }

        if (isLimitReached()) {
            stopPlayback();
            return;
        }

        if (mPlayStartMs <= 0) {
            mPlayStartMs = SystemClock.elapsedRealtime();
            mTrackingChannelId = getChannelId();
            mTrackingDailyLimitExempt = isDailyLimitExempt(getVideo());
        }
    }

    @Override
    public void onPause() {
        stopTracking();
    }

    @Override
    public void onPlayEnd() {
        stopTracking();

        if (isActive() && isLimitReached()) {
            stopPlayback();
        }
    }

    @Override
    public void onEngineReleased() {
        stopTracking();
    }

    @Override
    public void onVideoLoaded(Video item) {
        FamilyControlData.instance(getContext()).checkPauseExpiry();
        stopTracking();

        if (isActive() && isLimitReached(item)) {
            stopPlayback();
        }
    }

    @Override
    public void onTickle() {
        // A pause may have expired mid-playback: re-apply the restrictions right away.
        FamilyControlData.instance(getContext()).checkPauseExpiry();

        if (!isActive() || getPlayer() == null) {
            // A pause was granted (or family control disabled): stop charging watch time.
            stopTracking();
            return;
        }

        // Autoplay can reach a playable state without a fresh onPlay edge: start an
        // interval so the viewing doesn't go untracked.
        if (mPlayStartMs <= 0 && getPlayer().isPlaying()) {
            mPlayStartMs = SystemClock.elapsedRealtime();
            mTrackingChannelId = getChannelId();
            mTrackingDailyLimitExempt = isDailyLimitExempt(getVideo());
        }

        flushUsage();

        // Detect the transition from "not blocked" to "blocked" and notify only once.
        boolean reached = isLimitReached();
        if (reached) {
            boolean firstTime = !mWasLimitReached;
            mWasLimitReached = true;
            String blockedTitle = getBlockedTitle();
            stopPlayback(blockedTitle);

            if (firstTime) {
                MessageHelpers.showLongMessage(getContext(), blockedTitle);
                showSnoozeDialog(blockedTitle);
            }
        } else {
            mWasLimitReached = false;
            warnOnLowTimeIfNeeded();
        }
    }

    /**
     * Gentle heads-up shortly before the closest limit (total or per-channel) hits,
     * instead of an abrupt cutoff. Shown once per window.
     */
    private void warnOnLowTimeIfNeeded() {
        TimeLimitData data = TimeLimitData.instance(getContext());
        long totalRemainingSec = isDailyLimitExempt(getVideo())
                ? Long.MAX_VALUE
                : data.getTotalRemainingSeconds();

        long remainingSec = Math.min(totalRemainingSec, data.getChannelRemainingSeconds(getChannelId()));

        if (remainingSec == Long.MAX_VALUE || remainingSec > LOW_TIME_WARNING_SEC) {
            mWasLowTimeWarningShown = false;
            return;
        }

        if (!mWasLowTimeWarningShown) {
            mWasLowTimeWarningShown = true;
            MessageHelpers.showLongMessage(getContext(), getContext().getString(
                    R.string.time_limit_ending_soon, Math.max(1, (int) Math.ceil(remainingSec / 60.0))));
        }
    }

    private boolean isActive() {
        return FamilyControlData.instance(getContext()).isFamilyControlEnabled();
    }

    private boolean isLimitReached() {
        return isLimitReached(getVideo());
    }

    private boolean isLimitReached(Video video) {
        TimeLimitData data = TimeLimitData.instance(getContext());

        return isTotalLimitReached(data, video) || data.isChannelLimitReached(getChannelId());
    }

    private boolean isTotalLimitReached(TimeLimitData data) {
        return isTotalLimitReached(data, getVideo());
    }

    private boolean isTotalLimitReached(TimeLimitData data, Video video) {
        return !isDailyLimitExempt(video) && data.isTotalLimitReached();
    }

    static boolean isDailyLimitExempt(Video video) {
        return video != null && video.videoId != null
                && DAILY_LIMIT_EXEMPT_VIDEO_IDS.contains(video.videoId.trim());
    }

    private void stopPlayback() {
        stopPlayback(getBlockedTitle());
    }

    private void stopPlayback(String title) {
        if (getPlayer() == null) {
            return;
        }

        stopTracking();
        getPlayer().setPlayWhenReady(false);
        getPlayer().setTitle(title);
        getPlayer().showOverlay(true);
    }

    /**
     * Human-readable reason shown on the player overlay: daily limit, a channel limit, or both.
     */
    private String getBlockedTitle() {
        TimeLimitData data = TimeLimitData.instance(getContext());
        String channelId = getChannelId();
        boolean totalReached = isTotalLimitReached(data);
        boolean channelReached = data.isChannelLimitReached(channelId);

        if (totalReached && channelReached) {
            return getContext().getString(R.string.time_limit_blocked_both_short, getChannelName());
        }

        if (channelReached) {
            return getContext().getString(R.string.time_limit_blocked_channel_short, getChannelName());
        }

        return getContext().getString(R.string.time_limit_blocked_daily_short);
    }

    private String getBlockedDetails() {
        TimeLimitData data = TimeLimitData.instance(getContext());
        String channelId = getChannelId();
        boolean totalReached = isTotalLimitReached(data);
        boolean channelReached = data.isChannelLimitReached(channelId);
        StringBuilder details = new StringBuilder();

        if (totalReached) {
            details.append(getContext().getString(
                    R.string.time_limit_blocked_daily_detail, data.getDailyLimitMinutes()));
        }

        if (channelReached) {
            if (details.length() > 0) {
                details.append('\n');
            }
            details.append(getContext().getString(
                    R.string.time_limit_blocked_channel_detail, getChannelName(),
                    data.getChannelLimitMinutes(channelId)));
        }

        if (details.length() == 0) {
            details.append(getContext().getString(R.string.time_limit_reached));
        }

        return details.toString();
    }

    private String getChannelName() {
        Video video = getVideo();
        String name = video != null ? video.getAuthor() : null;
        return TextUtils.isEmpty(name) ? getContext().getString(R.string.this_channel) : name;
    }

    /**
     * Offers the parent a PIN-gated way to extend the watch time or to pause family control.
     * Shown once per blocking episode (the transition detected in {@link #onTickle}).
     */
    private void showSnoozeDialog(String title) {
        if (!MasterPasswordData.instance(getContext()).hasPin()) {
            return; // nothing to verify against, so don't tease the option
        }

        AppDialogPresenter dialog = AppDialogPresenter.instance(getContext());

        dialog.appendHeader(getBlockedDetails());

        dialog.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.time_limit_extend_15_minutes), optionItem -> {
                    dialog.closeDialog();
                    askPin(this::grantExtension);
                }));

        dialog.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.family_control_more_options), optionItem -> {
                    dialog.closeDialog();
                    askPin(this::showSnoozeOptions);
                }));

        dialog.showDialog(title);
    }

    private void askPin(Runnable onSuccess) {
        SimpleEditDialog.showPin(
                getContext(),
                getContext().getString(R.string.enter_pin),
                pin -> {
                    MasterPasswordData data = MasterPasswordData.instance(getContext());
                    long lockoutSec = data.getPinLockoutRemainingMs() / 1000;

                    if (lockoutSec > 0) {
                        MessageHelpers.showMessage(getContext(), getContext().getString(
                                R.string.pin_locked_try_later, lockoutSec));
                        return false;
                    }

                    if (!data.isPinValid(pin)) {
                        MessageHelpers.showMessage(getContext(), R.string.wrong_pin);
                        return false;
                    }

                    onSuccess.run();
                    return true;
                },
                null,
                false);
    }

    /**
     * Grants a one-time 15-minute extension for the limit that was hit and resumes playback.
     */
    private void grantExtension() {
        TimeLimitData data = TimeLimitData.instance(getContext());
        String channelId = getChannelId();
        boolean totalReached = isTotalLimitReached(data);
        boolean channelReached = data.isChannelLimitReached(channelId);
        long extensionSec = 15 * 60L;

        if (totalReached) {
            data.addTotalBonusSeconds(extensionSec);
        }

        if (channelReached && channelId != null) {
            data.addChannelBonusSeconds(channelId, extensionSec);
        }

        if (!totalReached && !channelReached) {
            data.addTotalBonusSeconds(extensionSec);
        }

        MessageHelpers.showLongMessage(getContext(), getContext().getString(R.string.time_limit_extended_15_minutes));
        resumePlayback();
    }

    private void showSnoozeOptions() {
        AppDialogPresenter dialog = AppDialogPresenter.instance(getContext());

        appendPauseButton(dialog, R.string.pause_family_control_hour, 1);
        appendPauseButton(dialog, R.string.pause_family_control_3hours, 3);
        appendPauseButton(dialog, R.string.pause_family_control_until_midnight, -1);
        appendPauseButton(dialog, R.string.pause_family_control_day, 24);

        dialog.showDialog(getContext().getString(R.string.family_control_pause_options));
    }

    private void appendPauseButton(AppDialogPresenter dialog, int titleResId, int hours) {
        dialog.appendSingleButton(UiOptionItem.from(getContext().getString(titleResId), optionItem -> {
            dialog.closeDialog();

            long untilMs = hours > 0
                    ? System.currentTimeMillis() + hours * 3_600_000L
                    : untilMidnightMs();

            FamilyControlData.instance(getContext()).pauseFamilyControl(untilMs);
            long remainingMinutes = Math.max(1, (untilMs - System.currentTimeMillis() + 59_999) / 60_000);
            MessageHelpers.showLongMessage(getContext(), getContext().getString(
                    R.string.family_control_paused_until, formatTime(untilMs))
                    + " · " + getContext().getString(R.string.family_control_pause_remaining, remainingMinutes));
            resumePlayback();
        }));
    }

    private void resumePlayback() {
        if (getPlayer() == null) {
            return;
        }

        mWasLimitReached = false;
        mWasLowTimeWarningShown = false; // fresh window after a snooze/pause grant
        getPlayer().setPlayWhenReady(true);
    }

    private static long untilMidnightMs() {
        Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.DAY_OF_MONTH, 1);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);

        return calendar.getTimeInMillis();
    }

    private static String formatTime(long timeMs) {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(timeMs));
    }

    private String getChannelId() {
        Video video = getVideo();
        return video != null ? video.channelId : null;
    }

    private void flushUsage() {
        if (mPlayStartMs <= 0) {
            return;
        }

        // Monotonic clock: changing the system time must not inflate or erase watch time.
        long now = SystemClock.elapsedRealtime();
        long deltaMs = now - mPlayStartMs;
        mPlayStartMs = now;

        if (deltaMs > 0) {
            TimeLimitData.instance(getContext()).addWatchSeconds(
                    mTrackingChannelId, deltaMs / 1_000, !mTrackingDailyLimitExempt);
        }
    }

    private void stopTracking() {
        flushUsage();
        mPlayStartMs = 0;
        mTrackingChannelId = null;
        mTrackingDailyLimitExempt = false;
    }
}
