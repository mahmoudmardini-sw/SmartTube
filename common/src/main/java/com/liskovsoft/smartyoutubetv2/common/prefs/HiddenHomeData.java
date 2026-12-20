package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.TextUtils;
import android.util.Pair;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs.ProfileChangeListener;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Local, profile-scoped hide list for the Home section.
 * <p>
 * Stores row titles and channels the user chose to hide from Home. It never changes the
 * YouTube account state; the Home feed is filtered locally after it is loaded.
 * <p>
 * Persisted layout (DATA_DELIM separated fields):
 * 0: format marker ("v1")
 * 1: hidden row titles (ARRAY_DELIM separated strings)
 * 2: hidden channels (ARRAY_DELIM separated objects: channelId&vi;channelName)
 */
public class HiddenHomeData implements ProfileChangeListener {
    private static final String HIDDEN_HOME_DATA = "hidden_home_data";
    private static final String FORMAT_VERSION = "v1";
    private static final int FIELD_VERSION = 0;
    private static final int FIELD_ROWS = 1;
    private static final int FIELD_CHANNELS = 2;
    @SuppressLint("StaticFieldLeak")
    private static volatile HiddenHomeData sInstance;
    private final AppPrefs mPrefs;
    private final List<String> mRows = new ArrayList<>();
    private final List<HiddenChannel> mChannels = new ArrayList<>();

    private static class HiddenChannel {
        public final String channelId;
        public final String channelName;

        private HiddenChannel(String channelId, String channelName) {
            this.channelId = channelId;
            this.channelName = channelName;
        }

        @Nullable
        public static HiddenChannel fromString(String specs) {
            String[] split = Helpers.splitObj(specs);

            if (split == null || split.length != 2) {
                return null;
            }

            return new HiddenChannel(Helpers.parseStr(split[0]), Helpers.parseStr(split[1]));
        }

        @Override
        public String toString() {
            return Helpers.mergeObj(channelId, channelName);
        }
    }

    private HiddenHomeData(Context context) {
        mPrefs = AppPrefs.instance(context.getApplicationContext());
        mPrefs.addListener(this);
        restoreState();
    }

    public static HiddenHomeData instance(Context context) {
        if (sInstance == null) {
            synchronized (HiddenHomeData.class) {
                if (sInstance == null) {
                    sInstance = new HiddenHomeData(context.getApplicationContext());
                }
            }
        }

        return sInstance;
    }

    public void addHiddenRow(String rowTitle) {
        String title = clean(rowTitle);

        if (title == null || containsDelimiters(title) || containsRow(title)) {
            return;
        }

        mRows.add(title);
        persistState();
    }

    public void removeHiddenRow(String rowTitle) {
        String key = normalize(rowTitle);

        if (key.isEmpty()) {
            return;
        }

        boolean removed = false;
        for (int i = mRows.size() - 1; i >= 0; i--) {
            if (normalize(mRows.get(i)).equals(key)) {
                mRows.remove(i);
                removed = true;
            }
        }

        if (removed) {
            persistState();
        }
    }

    public boolean containsRow(String rowTitle) {
        String key = normalize(rowTitle);

        if (key.isEmpty()) {
            return false;
        }

        for (String row : mRows) {
            if (normalize(row).equals(key)) {
                return true;
            }
        }

        return false;
    }

    public List<String> getHiddenRows() {
        return new ArrayList<>(mRows);
    }

    public void addHiddenChannel(String channelId, String channelName) {
        String id = clean(channelId);
        String name = clean(channelName);

        if (Helpers.allNulls(id, name) || containsDelimiters(id) || containsDelimiters(name)
                || containsChannel(id, name)) {
            return;
        }

        mChannels.add(new HiddenChannel(id, name));
        persistState();
    }

    public void removeHiddenChannel(String channelId, String channelName) {
        String id = clean(channelId);
        String name = clean(channelName);

        if (Helpers.allNulls(id, name)) {
            return;
        }

        boolean removed = false;
        for (int i = mChannels.size() - 1; i >= 0; i--) {
            if (matches(mChannels.get(i), id, name)) {
                mChannels.remove(i);
                removed = true;
            }
        }

        if (removed) {
            persistState();
        }
    }

    public boolean containsChannel(String channelId, String channelName) {
        String id = clean(channelId);
        String name = clean(channelName);

        if (Helpers.allNulls(id, name)) {
            return false;
        }

        for (HiddenChannel channel : mChannels) {
            if (matches(channel, id, name)) {
                return true;
            }
        }

        return false;
    }

    public List<Pair<String, String>> getHiddenChannels() {
        List<Pair<String, String>> result = new ArrayList<>();

        for (HiddenChannel channel : mChannels) {
            result.add(new Pair<>(channel.channelId, channel.channelName));
        }

        return result;
    }

    public boolean isEmpty() {
        return mRows.isEmpty() && mChannels.isEmpty();
    }

    public void clear() {
        if (isEmpty()) {
            return;
        }

        mRows.clear();
        mChannels.clear();
        persistState();
    }

    public void persistNow() {
        persistState();
    }

    private void persistState() {
        mPrefs.setProfileData(HIDDEN_HOME_DATA, Helpers.mergeData(
                FORMAT_VERSION, mRows, mChannels));
    }

    private synchronized void restoreState() {
        String data = mPrefs.getProfileData(HIDDEN_HOME_DATA);
        String[] split = Helpers.splitData(data);

        mRows.clear();
        mChannels.clear();

        int offset = FORMAT_VERSION.equals(Helpers.parseStr(split, FIELD_VERSION)) ? 1 : 0;

        for (String row : Helpers.parseList(split, offset + FIELD_ROWS - 1, Helpers::parseStr)) {
            String title = clean(row);
            if (title != null && !containsDelimiters(title) && !containsRow(title)) {
                mRows.add(title);
            }
        }

        for (HiddenChannel channel : Helpers.parseList(split, offset + FIELD_CHANNELS - 1, HiddenChannel::fromString)) {
            if (channel == null || containsDelimiters(channel.channelId) || containsDelimiters(channel.channelName)) {
                continue;
            }

            String id = clean(channel.channelId);
            String name = clean(channel.channelName);
            if (!Helpers.allNulls(id, name) && !containsChannel(id, name)) {
                mChannels.add(new HiddenChannel(id, name));
            }
        }
    }

    private static boolean matches(HiddenChannel hidden, String channelId, String channelName) {
        if (hidden == null) {
            return false;
        }

        if (!TextUtils.isEmpty(hidden.channelId) && !TextUtils.isEmpty(channelId)) {
            return hidden.channelId.equals(channelId);
        }

        if (!TextUtils.isEmpty(hidden.channelName) && !TextUtils.isEmpty(channelName)) {
            return normalize(hidden.channelName).equals(normalize(channelName));
        }

        return false;
    }

    private static String clean(String value) {
        if (value == null) {
            return null;
        }

        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean containsDelimiters(String value) {
        return value != null && (value.contains("%AR%") || value.contains("%OB%")
                || value.contains("%PR%") || value.contains("&vi;"));
    }

    @Override
    public void onProfileChanged() {
        restoreState();
    }
}
