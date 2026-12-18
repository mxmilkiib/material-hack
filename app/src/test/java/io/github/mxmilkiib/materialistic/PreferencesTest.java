package io.github.mxmilkiib.materialistic;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.DisplayMetrics;

import androidx.preference.PreferenceManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class PreferencesTest {

    @Test
    public void commentIndentWidthScalesWithDisplayDensity() {
        Context context = RuntimeEnvironment.getApplication();
        String key = context.getString(R.string.pref_comment_indent_width);
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        float originalDensity = metrics.density;
        preferences.edit().putInt(key, 24).apply();
        try {
            metrics.density = 2f;
            assertEquals(48, Preferences.getCommentIndentWidth(context));
            metrics.density = 1.5f;
            assertEquals(36, Preferences.getCommentIndentWidth(context));
        } finally {
            metrics.density = originalDensity;
            preferences.edit().remove(key).apply();
        }
    }
}
