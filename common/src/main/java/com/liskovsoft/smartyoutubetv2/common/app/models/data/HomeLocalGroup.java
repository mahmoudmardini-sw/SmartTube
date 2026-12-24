package com.liskovsoft.smartyoutubetv2.common.app.models.data;

import com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup;

/**
 * A Home row built locally from device data (e.g. Continue watching).
 * It has no remote continuation page, so callers must not request one.
 */
public class HomeLocalGroup extends YouTubeMediaGroup {
    public HomeLocalGroup(int type) {
        super(type);
    }
}
