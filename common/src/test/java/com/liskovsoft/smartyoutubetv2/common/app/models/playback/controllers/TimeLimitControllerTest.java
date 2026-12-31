package com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TimeLimitControllerTest {
    @Test
    public void fixedQuranVideosAreExempt() {
        assertTrue(TimeLimitController.isDailyLimitExempt(Video.from("FIMN0lJST88")));
        assertTrue(TimeLimitController.isDailyLimitExempt(Video.from("LtPSDiY_TQc")));
    }

    @Test
    public void otherAndMissingVideosAreNotExempt() {
        assertFalse(TimeLimitController.isDailyLimitExempt(Video.from("dQw4w9WgXcQ")));
        assertFalse(TimeLimitController.isDailyLimitExempt(new Video()));
        assertFalse(TimeLimitController.isDailyLimitExempt(null));
    }
}
