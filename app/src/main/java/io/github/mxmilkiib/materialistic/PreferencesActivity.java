/*
 * Copyright (c) 2016 Ha Duy Trung
 * Copyright (c) 2026 mxmilkiib
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.mxmilkiib.materialistic;

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.appcompat.app.ActionBar;
import androidx.preference.PreferenceFragmentCompat;
import androidx.appcompat.widget.Toolbar;
import android.view.Menu;
import android.view.MenuItem;

public class PreferencesActivity extends ThemedActivity {
    public static final String EXTRA_TITLE = PreferencesActivity.class.getName() + ".EXTRA_TITLE";
    public static final String EXTRA_PREFERENCES = PreferencesActivity.class.getName() + ".EXTRA_PREFERENCES";

    private static final int[] SECTION_TITLES = {
            R.string.appearance,
            R.string.behaviour,
            R.string.offline
    };
    private static final int[] SECTION_XML = {
            R.xml.preferences_appearance,
            R.xml.preferences_behaviour,
            R.xml.preferences_offline
    };

    private int mCurrentSection;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_preferences);
        mCurrentSection = sectionIndexFromIntent();
        setTitle(SECTION_TITLES[mCurrentSection]);
        setSupportActionBar((Toolbar) findViewById(R.id.toolbar));
        //noinspection ConstantConditions
        getSupportActionBar().setDisplayOptions(ActionBar.DISPLAY_SHOW_HOME |
                ActionBar.DISPLAY_HOME_AS_UP | ActionBar.DISPLAY_SHOW_TITLE);
        if (savedInstanceState == null) {
            showSection(mCurrentSection);
        }
    }

    private int sectionIndexFromIntent() {
        int xml = getIntent().getIntExtra(EXTRA_PREFERENCES, R.xml.preferences_appearance);
        for (int i = 0; i < SECTION_XML.length; i++) {
            if (SECTION_XML[i] == xml) {
                return i;
            }
        }
        return 0;
    }

    private void showSection(int section) {
        mCurrentSection = section;
        setTitle(SECTION_TITLES[section]);
        Bundle args = new Bundle();
        args.putInt(EXTRA_PREFERENCES, SECTION_XML[section]);
        getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.content_frame,
                        Fragment.instantiate(this, SettingsFragment.class.getName(), args),
                        SettingsFragment.class.getName())
                .commit();
    }

    private void cycleSection(int delta) {
        int next = (mCurrentSection + delta + SECTION_TITLES.length) % SECTION_TITLES.length;
        showSection(next);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_preferences, menu);
        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        if (item.getItemId() == R.id.menu_prev_section) {
            cycleSection(-1);
            return true;
        }
        if (item.getItemId() == R.id.menu_next_section) {
            cycleSection(1);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public static class SettingsFragment extends PreferenceFragmentCompat
            implements SharedPreferences.OnSharedPreferenceChangeListener {

        private final ActivityResultLauncher<String> mNotificationPermissionLauncher =
                registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                    // Nothing to undo either way: sync notifications degrade
                    // silently when the permission stays denied
                });

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            Preferences.sync(getPreferenceManager());
        }

        @Override
        public void onCreatePreferences(Bundle bundle, String s) {
            addPreferencesFromResource(getArguments().getInt(EXTRA_PREFERENCES));
        }

        @Override
        public void onResume() {
            super.onResume();
            getPreferenceManager().getSharedPreferences()
                    .registerOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onPause() {
            super.onPause();
            getPreferenceManager().getSharedPreferences()
                    .unregisterOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
            if (getString(R.string.pref_app_icon).equals(key)) {
                AppIconUtils.applyIcon(getContext(),
                        sharedPreferences.getString(key, getString(R.string.pref_app_icon_value_default)));
            }
            if (getString(R.string.pref_offline_notification).equals(key) &&
                    sharedPreferences.getBoolean(key, false) &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(requireContext(),
                            Manifest.permission.POST_NOTIFICATIONS) !=
                            PackageManager.PERMISSION_GRANTED) {
                // The feature is useless without the runtime permission on
                // Android 13+, so enabling it is the moment to ask
                mNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            }
        }
    }
}
