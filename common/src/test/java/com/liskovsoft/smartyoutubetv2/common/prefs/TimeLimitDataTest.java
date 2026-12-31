package com.liskovsoft.smartyoutubetv2.common.prefs;

import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class TimeLimitDataTest {
    private TimeLimitData mTimeLimitData;

    @Before
    public void setUp() throws Exception {
        resetSingleton(TimeLimitData.class, "sInstance");
        resetSingleton(AppPrefs.class, "sInstance");
        mTimeLimitData = TimeLimitData.instance(RuntimeEnvironment.getApplication());
    }

    @After
    public void tearDown() throws Exception {
        Utils.sHandler.removeCallbacksAndMessages(null);
        resetSingleton(TimeLimitData.class, "sInstance");
        resetSingleton(AppPrefs.class, "sInstance");
    }

    @Test
    public void exemptWatchTimeSkipsDailyTotalButCountsForChannelLimit() {
        mTimeLimitData.setDailyLimitMinutes(1);
        mTimeLimitData.setChannelLimit("UCquran", "Quran", 1);

        mTimeLimitData.addWatchSeconds("UCquran", 120, false);

        assertEquals(0, mTimeLimitData.getTotalWatchSeconds());
        assertEquals(120, mTimeLimitData.getChannelWatchSeconds("UCquran"));
        assertFalse(mTimeLimitData.isTotalLimitReached());
        assertTrue(mTimeLimitData.isChannelLimitReached("UCquran"));
    }

    @Test
    public void regularWatchTimeCountsTowardsDailyTotal() {
        mTimeLimitData.setDailyLimitMinutes(1);

        mTimeLimitData.addWatchSeconds("UCother", 60);

        assertEquals(60, mTimeLimitData.getTotalWatchSeconds());
        assertEquals(60, mTimeLimitData.getChannelWatchSeconds("UCother"));
        assertTrue(mTimeLimitData.isTotalLimitReached());
    }

    private static void resetSingleton(Class<?> type, String fieldName) throws Exception {
        Field field = type.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(null, null);
    }
}
