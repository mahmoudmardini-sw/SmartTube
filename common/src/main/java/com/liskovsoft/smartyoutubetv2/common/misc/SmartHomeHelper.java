package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;
import android.text.TextUtils;

import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.HomeLocalGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SimpleMediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService.State;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Builds the first rows of the Smart Home feed:
 * <ul>
 *     <li>Newest uploads from the user's subscribed channels.</li>
 *     <li>Locally stored videos that were only partially watched.</li>
 * </ul>
 * Both rows are local additions; the regular YouTube Home rows follow them and the
 * existing Home cleanup/deduplication still applies afterwards.
 */
public final class SmartHomeHelper {
    private static final int MAX_LATEST_ITEMS = 60;
    private static final int MAX_CONTINUE_ITEMS = 20;
    private static final int WATCHED_THRESHOLD = 80;
    private static final int MIN_CONTINUE_PERCENT = 3;
    private static final int MAX_CONTINUE_PERCENT = 95;
    private static final long MIN_CONTINUE_DURATION_MS = 65_000; // skip Shorts

    private SmartHomeHelper() {
    }

    /**
     * Top rows shown before the regular Home rows.
     */
    public static List<MediaGroup> buildTopRows(Context context, MediaGroup subscriptions) {
        List<MediaGroup> rows = new ArrayList<>();

        MediaGroup latestRow = createLatestSubscriptionsRow(context, subscriptions);
        if (latestRow != null) {
            rows.add(latestRow);
        }

        MediaGroup continueRow = createContinueWatchingRow(context);
        if (continueRow != null) {
            rows.add(continueRow);
        }

        return rows;
    }

    /**
     * Local rows usable even when the subscriptions request failed.
     */
    public static List<MediaGroup> buildLocalRows(Context context) {
        MediaGroup continueRow = createContinueWatchingRow(context);

        if (continueRow == null) {
            return Collections.emptyList();
        }

        return Collections.singletonList(continueRow);
    }

    private static MediaGroup createLatestSubscriptionsRow(Context context, MediaGroup subscriptions) {
        if (subscriptions == null || subscriptions.getMediaItems() == null) {
            return null;
        }

        MediaServiceData data = MediaServiceData.instance();
        boolean hideShorts = data.isContentHidden(MediaServiceData.CONTENT_SHORTS_HOME);
        boolean hideUpcoming = data.isContentHidden(MediaServiceData.CONTENT_UPCOMING_HOME);
        boolean hideWatched = data.isContentHidden(MediaServiceData.CONTENT_WATCHED_HOME);
        boolean hideMixes = data.isContentHidden(MediaServiceData.CONTENT_MIXES);
        VideoStateService stateService = VideoStateService.instance(context);

        List<MediaItem> items = new ArrayList<>();
        Set<String> seenVideoIds = new HashSet<>();

        for (MediaItem item : subscriptions.getMediaItems()) {
            if (item == null || TextUtils.isEmpty(item.getVideoId())) {
                continue;
            }

            if (!seenVideoIds.add(item.getVideoId())) {
                continue;
            }

            if (hideShorts && (item.isShorts() || YouTubeHelper.isShorts(item, false))) {
                continue;
            }

            if (hideUpcoming && item.isUpcoming()) {
                continue;
            }

            if (hideMixes && YouTubeHelper.isMix(item)) {
                continue;
            }

            if (hideWatched && !item.isLive() && isWatched(item, stateService)) {
                continue;
            }

            items.add(item);

            if (items.size() >= MAX_LATEST_ITEMS) {
                break;
            }
        }

        if (items.isEmpty()) {
            return null;
        }

        // Mark the row as part of Home so the Home context menu actions (not interested,
        // hide row/channel from Home...) and the Home watched filters apply to it.
        HomeLocalGroup row = new HomeLocalGroup(MediaGroup.TYPE_HOME);
        row.setTitle(context.getString(R.string.home_latest_row));
        row.setMediaItems(items);
        return row;
    }

    private static MediaGroup createContinueWatchingRow(Context context) {
        if (GeneralData.instance(context).getHistoryState() == GeneralData.HISTORY_DISABLED) {
            return null;
        }

        VideoStateService stateService = VideoStateService.instance(context);
        if (stateService == null || stateService.isEmpty()) {
            return null;
        }

        List<State> states = stateService.getStates();
        List<MediaItem> items = new ArrayList<>();
        Set<String> seenVideoIds = new HashSet<>();

        // States are ordered oldest to newest (LRU list): walk backwards for the latest.
        for (int i = states.size() - 1; i >= 0 && items.size() < MAX_CONTINUE_ITEMS; i--) {
            State state = states.get(i);
            if (state == null || state.video == null || TextUtils.isEmpty(state.video.videoId)) {
                continue;
            }

            if (state.durationMs < MIN_CONTINUE_DURATION_MS || state.positionMs <= 0) {
                continue;
            }

            Video video = state.video;
            if (video.isLive || video.isUpcoming) {
                continue;
            }

            if (!seenVideoIds.add(video.videoId)) {
                continue;
            }

            float percent = (state.positionMs * 100f) / state.durationMs;
            if (percent < MIN_CONTINUE_PERCENT || percent >= MAX_CONTINUE_PERCENT) {
                continue;
            }

            if (TextUtils.isEmpty(video.title) || TextUtils.isEmpty(video.cardImageUrl)) {
                continue;
            }

            Video copy = Video.from(video);
            copy.author = video.getAuthor();
            copy.percentWatched = percent;
            copy.isShorts = false;
            copy.isLive = false;
            copy.isUpcoming = false;
            copy.sectionId = -1;
            items.add(SimpleMediaItem.from(copy));
        }

        if (items.isEmpty()) {
            return null;
        }

        HomeLocalGroup row = new HomeLocalGroup(MediaGroup.TYPE_HOME);
        row.setTitle(context.getString(R.string.home_continue_watching_row));
        row.setMediaItems(items);
        return row;
    }

    private static boolean isWatched(MediaItem item, VideoStateService stateService) {
        if (item.getPercentWatched() > WATCHED_THRESHOLD) {
            return true;
        }

        if (stateService != null) {
            State state = stateService.getByVideoId(item.getVideoId());
            if (state != null && state.durationMs > 0) {
                return state.positionMs * 100f / state.durationMs > WATCHED_THRESHOLD;
            }
        }

        return false;
    }
}
