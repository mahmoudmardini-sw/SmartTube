package com.liskovsoft.smartyoutubetv2.common.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SimpleEditDialogPasswordMaskTest {
    @Test
    public void masksLiveTextAndFollowsTypedCharacters() {
        StringBuilder source = new StringBuilder("abc");

        CharSequence masked = new SimpleEditDialog.MaskedCharSequence(source);

        assertEquals(3, masked.length());
        assertEquals("\u2022\u2022\u2022", masked.toString());
        assertEquals('\u2022', masked.charAt(2));

        // The wrapper must follow the live source while the user types.
        source.append("d");
        assertEquals(4, masked.length());
        assertEquals("\u2022\u2022\u2022\u2022", masked.toString());
        assertEquals('\u2022', masked.charAt(3));
        assertEquals("\u2022\u2022", masked.subSequence(1, 3).toString());

        char[] buffer = new char[4];
        ((android.text.GetChars) masked).getChars(0, 4, buffer, 0);
        assertEquals("\u2022\u2022\u2022\u2022", new String(buffer));
    }
}
