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

import android.content.Context;
import android.os.Build;
import androidx.annotation.WorkerThread;
import android.text.TextUtils;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import okhttp3.HttpUrl;
import okio.BufferedSource;
import okio.Okio;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Scheduler;
import io.reactivex.rxjava3.disposables.Disposable;

public class AdBlocker {
    // pgl.yoyo.org.txt is the upstream ad hosts file, kept pristine so it can
    // be diffed and refreshed wholesale. cmp-hosts.txt is maintained here and
    // carries consent-management vendors whose banners never render when
    // their loader scripts fail to arrive
    private static final String[] HOSTS_FILES = {"pgl.yoyo.org.txt", "cmp-hosts.txt"};
    private static final Set<String> AD_HOSTS = Collections.synchronizedSet(new HashSet<>());
    private static Disposable mInitDisposable;

    public static void init(Context context, Scheduler scheduler) {
        mInitDisposable = Completable.fromAction(() -> loadFromAssets(context))
                .subscribeOn(scheduler)
                .subscribe(
                        () -> {},
                        throwable -> { });
    }

    public static boolean isAd(String url) {
        HttpUrl httpUrl = HttpUrl.parse(url);
        return isAdHost(httpUrl != null ? httpUrl.host() : "");
    }

    public static WebResourceResponse createEmptyResource() {
        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream("".getBytes()));
    }

    @WorkerThread
    private static void loadFromAssets(Context context) throws IOException {
        for (String file : HOSTS_FILES) {
            try (InputStream stream = context.getAssets().open(file);
                 BufferedSource buffer = Okio.buffer(Okio.source(stream))) {
                String line;
                while ((line = buffer.readUtf8Line()) != null) {
                    AD_HOSTS.add(line);
                }
            }
        }
    }

    /**
     * Recursively walking up sub domain chain until we exhaust or find a match,
     * effectively doing a longest substring matching here
     */
    private static boolean isAdHost(String host) {
        if (TextUtils.isEmpty(host)) {
            return false;
        }
        int index = host.indexOf(".");
        return index >= 0 && (AD_HOSTS.contains(host) ||
                index + 1 < host.length() && isAdHost(host.substring(index + 1)));
    }
}
