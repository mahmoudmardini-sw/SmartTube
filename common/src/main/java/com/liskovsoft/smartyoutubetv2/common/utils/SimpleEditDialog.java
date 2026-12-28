package com.liskovsoft.smartyoutubetv2.common.utils;

import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.text.GetChars;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.liskovsoft.sharedutils.helpers.KeyHelpers;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.R;

public class SimpleEditDialog {
    public interface OnChange {
        boolean onChange(String newValue);
    }

    public static void show(Context context, String dialogTitle, String defaultValue, OnChange onChange) {
        show(context, dialogTitle, dialogTitle, defaultValue, onChange, null);
    }

    public static void show(Context context, String dialogTitle, String dialogHint, String defaultValue, OnChange onChange) {
        show(context, dialogTitle, dialogHint, defaultValue, onChange, null);
    }

    public static void show(Context context, String dialogTitle, String dialogHint, String defaultValue, OnChange onChange, Runnable onDismiss) {
        show(context, dialogTitle, dialogHint, defaultValue, onChange, onDismiss, false);
    }

    public static void showPassword(Context context, String dialogTitle, String defaultValue, OnChange onChange) {
        showPassword(context, dialogTitle, defaultValue, onChange, null);
    }

    /**
     * Alphanumeric password entry (account passwords). Uses the soft keyboard / remote text
     * entry; numeric PINs go through {@link #showPin}.
     */
    public static void showPassword(Context context, String dialogTitle, String defaultValue, OnChange onChange, Runnable onDismiss) {
        show(context, dialogTitle, dialogTitle, defaultValue, onChange, onDismiss, true);
    }

    /**
     * Numeric PIN entry with an on-screen keypad (works on remotes without number keys).
     */
    public static void showPin(Context context, String dialogTitle, OnChange onChange) {
        showPin(context, dialogTitle, onChange, null);
    }

    public static void showPin(Context context, String dialogTitle, OnChange onChange, Runnable onDismiss) {
        showPinEntry(context, dialogTitle, onChange, onDismiss, true, R.string.cancel_dialog, null);
    }

    /**
     * @param showDefaultError when false, the callback must show the specific failure message
     *                         itself (wrong PIN, lockout, weak PIN, mismatch...)
     */
    public static void showPin(Context context, String dialogTitle, OnChange onChange, Runnable onDismiss, boolean showDefaultError) {
        showPinEntry(context, dialogTitle, onChange, onDismiss, showDefaultError, R.string.cancel_dialog, null);
    }

    /**
     * PIN keypad with a fallback action instead of the Cancel button (Back still cancels).
     */
    public static void showPin(Context context, String dialogTitle, OnChange onChange, Runnable onDismiss, boolean showDefaultError, int negativeButtonTextResId, Runnable onNegativeClick) {
        showPinEntry(context, dialogTitle, onChange, onDismiss, showDefaultError, negativeButtonTextResId, onNegativeClick);
    }

    private static void show(Context context, String dialogTitle, String dialogHint, String defaultValue, OnChange onChange, Runnable onDismiss, boolean isPassword) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context, R.style.AppDialog);
        LayoutInflater inflater = LayoutInflater.from(context);
        View contentView = inflater.inflate(R.layout.simple_edit_dialog, null);

        EditText editField = contentView.findViewById(R.id.simple_edit_value);
        if (isPassword) {
            // Always mask the password while typing. Some TV keyboards/IMEs briefly show the
            // typed character or switch the field to visible-password mode when only the
            // platform password variation is used, so force a fixed bullet transformation and
            // disable suggestions/autofill/extracted text.
            editField.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            editField.setTransformationMethod(new MaskedTransformationMethod());

            int imeOptions = editField.getImeOptions()
                    | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    | EditorInfo.IME_FLAG_NO_FULLSCREEN;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                imeOptions |= EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
                editField.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            }
            editField.setImeOptions(imeOptions);
            editField.setSaveEnabled(false);
            editField.setLongClickable(false);
            editField.setTextIsSelectable(false);
        }
        KeyHelpers.fixShowKeyboard(editField);

        // Never pre-fill a password field.
        editField.setText(isPassword ? "" : defaultValue);
        editField.setHint(dialogHint);
        editField.setNextFocusDownId(android.R.id.button1); // OK button

        if (!isPassword && defaultValue != null) { // move cursor to the end
            editField.setSelection(defaultValue.length());
        }

        // keep empty, will override below.
        // https://stackoverflow.com/a/15619098/5379584
        AlertDialog configDialog = builder
                .setTitle(dialogTitle)
                .setView(contentView)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> { })
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> { })
                .create();

        if (onDismiss != null) {
            configDialog.setOnDismissListener(dialog -> onDismiss.run());
        }

        editField.setOnEditorActionListener((v, actionId, event) -> {
            switch (actionId) {
                case EditorInfo.IME_ACTION_NEXT:
                    configDialog.getButton(AlertDialog.BUTTON_POSITIVE).requestFocus();
                    return true;
                case EditorInfo.IME_ACTION_DONE:
                    configDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                    return true;
            }
            return false;
        });

        try {
            configDialog.show();
        } catch (RuntimeException e) {
            // BadTokenException: Unable to add window -- token null is not for an application
            // RuntimeException: InputChannel is not initialized
            e.printStackTrace();
            MessageHelpers.showMessage(context, e.getMessage());
            return;
        }

        configDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener((view) -> {
            String newValue = editField.getText().toString();

            if (newValue.isEmpty()) {
                // Empty fields not allowed
                editField.setHint(R.string.enter_value);
                return;
            }

            boolean dismiss = onChange.onChange(newValue);

            if (dismiss) {
                configDialog.dismiss();
            } else if (isPassword) {
                // Wrong password: clear the entry so it has to be typed again.
                editField.setText("");
                editField.requestFocus();
            }
        });

        configDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener((view) -> configDialog.dismiss());

        //editField.setNextFocusDownId(configDialog.getButton(AlertDialog.BUTTON_POSITIVE).getId()); // OK button
    }

    private static void showPinEntry(Context context, String dialogTitle, OnChange onChange, Runnable onDismiss, boolean showDefaultError, int negativeButtonTextResId, Runnable onNegativeClick) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context, R.style.AppDialog);
        LayoutInflater inflater = LayoutInflater.from(context);
        View contentView = inflater.inflate(R.layout.simple_pin_dialog, null);

        final StringBuilder pinBuilder = new StringBuilder();
        final TextView dotsDisplay = contentView.findViewById(R.id.pin_dots_display);
        dotsDisplay.setText("");

        // OK lives inside the keypad (pin_key_ok), so the dialog only needs a secondary button.
        AlertDialog configDialog = builder
                .setTitle(dialogTitle)
                .setView(contentView)
                .setNegativeButton(negativeButtonTextResId, (dialog, which) -> { })
                .create();

        if (onDismiss != null) {
            configDialog.setOnDismissListener(dialog -> onDismiss.run());
        }

        final Runnable submitPin = () -> {
            if (pinBuilder.length() == 0) {
                MessageHelpers.showMessage(context, R.string.pin_empty);
                contentView.requestFocus();
                return;
            }

            String pin = pinBuilder.toString();
            boolean dismiss = onChange.onChange(pin);
            if (dismiss) {
                configDialog.dismiss();
            } else {
                // Rejected PIN: reset the entry so the user can retry right away.
                pinBuilder.setLength(0);
                updateDots(dotsDisplay, 0);
                contentView.requestFocus();

                if (showDefaultError) {
                    MessageHelpers.showMessage(context, R.string.wrong_pin);
                }
            }
        };

        // On-screen keypad: remotes without number keys can still enter the PIN.
        int[] digitIds = {
                R.id.pin_key_0, R.id.pin_key_1, R.id.pin_key_2, R.id.pin_key_3, R.id.pin_key_4,
                R.id.pin_key_5, R.id.pin_key_6, R.id.pin_key_7, R.id.pin_key_8, R.id.pin_key_9};
        for (int i = 0; i < digitIds.length; i++) {
            final char digit = (char) ('0' + i);
            contentView.findViewById(digitIds[i]).setOnClickListener(view -> {
                pinBuilder.append(digit);
                updateDots(dotsDisplay, pinBuilder.length());
            });
        }
        contentView.findViewById(R.id.pin_key_delete).setOnClickListener(view -> {
            if (pinBuilder.length() > 0) {
                pinBuilder.deleteCharAt(pinBuilder.length() - 1);
            }
            updateDots(dotsDisplay, pinBuilder.length());
        });
        contentView.findViewById(R.id.pin_key_ok).setOnClickListener(view -> submitPin.run());

        contentView.setFocusable(true);
        contentView.setFocusableInTouchMode(true);

        // Attach to the dialog, not the root: digits typed while a keypad button has focus
        // must still reach the PIN buffer.
        configDialog.setOnKeyListener((dialog, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) {
                return false;
            }

            int digit = keyCodeToDigit(keyCode);

            if (digit >= 0) {
                pinBuilder.append((char) ('0' + digit));
                updateDots(dotsDisplay, pinBuilder.length());
                // Keep focus on the dialog root after a physical digit so OK submits immediately.
                contentView.requestFocus();
                return true;
            }

            switch (keyCode) {
                case KeyEvent.KEYCODE_DEL:
                case KeyEvent.KEYCODE_FORWARD_DEL:
                    if (pinBuilder.length() > 0) {
                        pinBuilder.deleteCharAt(pinBuilder.length() - 1);
                    }
                    updateDots(dotsDisplay, pinBuilder.length());
                    contentView.requestFocus();
                    return true;
            }

            if (KeyHelpers.isConfirmKey(keyCode)) {
                if (event.getRepeatCount() > 0) {
                    return true;
                }

                View focused = configDialog.getCurrentFocus();

                if (focused instanceof Button) {
                    // Let a focused on-screen keypad/dialog button handle OK itself.
                    return false;
                }

                // Root is focused (the normal case when digits were typed with the remote):
                // OK/Enter submits right away.
                submitPin.run();
                return true;
            }

            return false;
        });

        try {
            configDialog.show();
            contentView.requestFocus();
        } catch (RuntimeException e) {
            e.printStackTrace();
            MessageHelpers.showMessage(context, e.getMessage());
        }

        configDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(view -> {
            configDialog.dismiss();

            if (onNegativeClick != null) {
                onNegativeClick.run();
            }
        });
    }

    /**
     * Maps the remote's number keys to 0-9, or -1 for any other key.
     */
    private static int keyCodeToDigit(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            return keyCode - KeyEvent.KEYCODE_0;
        }

        if (keyCode >= KeyEvent.KEYCODE_NUMPAD_0 && keyCode <= KeyEvent.KEYCODE_NUMPAD_9) {
            return keyCode - KeyEvent.KEYCODE_NUMPAD_0;
        }

        return -1;
    }

    private static void updateDots(TextView dotsDisplay, int count) {
        StringBuilder dots = new StringBuilder();
        for (int i = 0; i < count; i++) {
            dots.append('\u2022').append(' ');
        }
        dotsDisplay.setText(dots.toString().trim());
    }

    /**
     * Replaces every entered character with a bullet, regardless of the keyboard state.
     * Unlike the platform transformation it never reveals the active/last typed character.
     * <p>
     * The returned CharSequence must wrap the live Editable (not copy it): TextView only calls
     * getTransformation() once per setText(), so a snapshot would not grow while the user types
     * and the layout/cursor indices would no longer match the real text.
     */
    static class MaskedTransformationMethod extends PasswordTransformationMethod {
        @Override
        public CharSequence getTransformation(CharSequence source, View view) {
            return source != null ? new MaskedCharSequence(source) : null;
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
            // Do not add the platform "visible/active character" spans.
        }

        @Override
        public void onFocusChanged(View view, CharSequence sourceText, boolean focused, int direction, Rect previouslyFocusedRect) {
            // NOP
        }
    }

    static class MaskedCharSequence implements CharSequence, GetChars {
        private static final char BULLET = '\u2022';
        private final CharSequence mSource;

        MaskedCharSequence(CharSequence source) {
            mSource = source;
        }

        @Override
        public int length() {
            return mSource.length();
        }

        @Override
        public char charAt(int index) {
            if (index < 0 || index >= mSource.length()) {
                throw new IndexOutOfBoundsException("index=" + index + " length=" + mSource.length());
            }
            return BULLET;
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            char[] buffer = new char[Math.max(0, end - start)];
            getChars(start, end, buffer, 0);
            return new String(buffer);
        }

        @Override
        public void getChars(int start, int end, char[] dest, int destoff) {
            int length = mSource.length();
            if (start < 0 || end < start || end > length) {
                throw new IndexOutOfBoundsException("start=" + start + " end=" + end + " length=" + length);
            }
            for (int i = start; i < end; i++) {
                dest[destoff + i - start] = BULLET;
            }
        }

        @Override
        public String toString() {
            return subSequence(0, length()).toString();
        }
    }
}
