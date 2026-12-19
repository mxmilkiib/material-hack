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

package io.github.mxmilkiib.materialistic.data;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.PersistableBundle;
import android.os.Process;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.webkit.WebView;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import javax.inject.Inject;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.UiThread;
import androidx.annotation.VisibleForTesting;
import androidx.core.app.NotificationCompat;
import io.github.mxmilkiib.materialistic.AppUtils;
import io.github.mxmilkiib.materialistic.ItemActivity;
import io.github.mxmilkiib.materialistic.Preferences;
import io.github.mxmilkiib.materialistic.R;
import io.github.mxmilkiib.materialistic.annotation.Synthetic;
import io.github.mxmilkiib.materialistic.widget.AdBlockWebViewClient;
import io.github.mxmilkiib.materialistic.widget.CacheableWebView;
import retrofit2.Call;

public class SyncDelegate {
    static final String SYNC_PREFERENCES_FILE = "_syncpreferences";
    static final int DEFERRED_JOB_ID = Integer.MAX_VALUE;
    private static final String NOTIFICATION_GROUP_KEY = "group";
    // Serialised fetching spreads a large comment tree over minutes rather
    // than hammering the API concurrently, so the abandonment budget is
    // correspondingly longer than the original concurrent design needed
    private static final long TIMEOUT_MILLIS = 5 * DateUtils.MINUTE_IN_MILLIS;
    private static final String DOWNLOADS_CHANNEL_ID = "downloads";

    @VisibleForTesting
    static int parseItemId(String id) {
        try {
            return Integer.parseInt(id);
        } catch (NumberFormatException e) {
            return id.hashCode();
        }
    }

    private final HackerNewsClient.RestService mHnRestService;
    private final ReadabilityClient mReadabilityClient;
    private final SharedPreferences mSharedPreferences;
    private final NotificationManager mNotificationManager;
    private final NotificationCompat.Builder mNotificationBuilder;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    // The sync chain is serialised on this thread, keeping cache lookups,
    // recursion, and progress state off the main thread and consistent.
    // Deeply nested threads recurse per depth level, so the chain thread
    // gets a larger stack than the platform default
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor(
            r -> new Thread(null, r, "ItemSync", 4 * 1024 * 1024));
    private volatile Call<HackerNewsItem> mCurrentCall;
    private volatile boolean mStopped;
    private SyncProgress mSyncProgress;
    private final Context mContext;
    private ProgressListener mListener;
    private Job mJob;
    private boolean mFinished;
    @VisibleForTesting volatile CacheableWebView mWebView;

    @Inject
    SyncDelegate(Context context, RestServiceFactory factory,
                 ReadabilityClient readabilityClient) {
        mContext = context;
        mSharedPreferences = context.getSharedPreferences(
                context.getPackageName() + SYNC_PREFERENCES_FILE, Context.MODE_PRIVATE);
        mHnRestService = factory.create(HackerNewsClient.BASE_API_URL,
                HackerNewsClient.RestService.class, new BackgroundThreadExecutor());
        mReadabilityClient = readabilityClient;
        mNotificationManager = (NotificationManager) context
                .getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(DOWNLOADS_CHANNEL_ID,
                    context.getString(R.string.notification_channel_downloads),
                    NotificationManager.IMPORTANCE_LOW);
            mNotificationManager.createNotificationChannel(channel);
            mNotificationBuilder = new NotificationCompat.Builder(context, DOWNLOADS_CHANNEL_ID);
        } else {
            //noinspection deprecation
            mNotificationBuilder = new NotificationCompat.Builder(context);
        }
        mNotificationBuilder
                .setLargeIcon(BitmapFactory.decodeResource(context.getResources(),
                        R.mipmap.ic_launcher))
                .setSmallIcon(R.drawable.ic_notification)
                .setGroup(NOTIFICATION_GROUP_KEY)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setAutoCancel(true);
    }

    @UiThread
    public static void scheduleSync(Context context, Job job) {
        if (!Preferences.Offline.isEnabled(context)) {
            return;
        }
        // Deferred-item drains carry no item id. They use a reserved job id far
        // above any real Hacker News item id so both kinds share one job service.
        int jobId = TextUtils.isEmpty(job.id) ? DEFERRED_JOB_ID : parseItemId(job.id);
        JobInfo.Builder builder = new JobInfo.Builder(jobId,
                new ComponentName(context.getPackageName(),
                        ItemSyncJobService.class.getName()))
                .setRequiredNetworkType(Preferences.Offline.isWifiOnly(context) ?
                        JobInfo.NETWORK_TYPE_UNMETERED :
                        JobInfo.NETWORK_TYPE_ANY)
                .setExtras(job.toPersistableBundle());
        if (Preferences.Offline.currentConnectionEnabled(context)) {
            builder.setOverrideDeadline(0);
        }
        ((JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE))
                .schedule(builder.build());
    }

    void subscribe(ProgressListener listener) {
        mListener = listener;
    }

    void performSync(@NonNull Job job) {
        // assume that connection wouldn't change until we finish syncing
        mJob = job;
        if (TextUtils.isEmpty(mJob.id)) {
            // Deferred drains are completed synchronously by the job service
            return;
        }
        // On timeout the sync is abandoned, but the job still needs its
        // completion callback so the scheduler can release it
        Message message = Message.obtain(mHandler, this::abandon);
        message.what = parseItemId(mJob.id);
        mHandler.sendMessageDelayed(message, TIMEOUT_MILLIS);
        mSyncProgress = new SyncProgress(mJob);
        try {
            mExecutor.execute(() -> {
                sync(mJob.id);
                // The whole tree is cached once the root call unwinds
                stopSync();
            });
        } catch (RejectedExecutionException e) {
            // Stopped before the chain even started
        }
    }

    void drainDeferredItems() {
        Set<String> itemIds = mSharedPreferences.getAll().keySet();
        for (String itemId : itemIds) {
            scheduleSync(mContext, new JobBuilder(mContext, itemId).setNotificationEnabled(false).build());
        }
    }

    private void sync(String itemId) {
        if (mStopped) {
            return;
        }
        if (!mJob.connectionEnabled) {
            defer(itemId);
            if (TextUtils.equals(itemId, mJob.id)) {
                // Nothing else is pending for a deferred root, so end the job
                // rather than leaving it to the timeout
                finish();
            }
            return;
        }
        HackerNewsItem cachedItem;
        if ((cachedItem = getFromCache(itemId)) != null) {
            sync(cachedItem);
            return;
        }
        updateProgress();
        // TODO defer on low battery as well?
        HackerNewsItem item = fetchItem(itemId);
        if (item != null) {
            sync(item);
        } else {
            notifyItem(itemId, null);
        }
    }

    @Nullable
    private HackerNewsItem fetchItem(String itemId) {
        Call<HackerNewsItem> call = mHnRestService.networkItem(itemId);
        mCurrentCall = call;
        try {
            return call.execute().body();
        } catch (IOException e) {
            return null;
        } finally {
            mCurrentCall = null;
        }
    }

    @Synthetic
    void sync(@NonNull HackerNewsItem item) {
        mSharedPreferences.edit().remove(item.getId()).apply();
        notifyItem(item.getId(), item);
        syncReadability(item);
        syncArticle(item);
        syncChildren(item);
    }

    private void syncReadability(@NonNull HackerNewsItem item) {
        if (mJob.readabilityEnabled && item.isStoryType()) {
            final String itemId = item.getId();
            mReadabilityClient.parse(itemId, item.getRawUrl(), content -> notifyReadability());
        }
    }

    private void syncArticle(@NonNull HackerNewsItem item) {
        if (mJob.articleEnabled && item.isStoryType() && !TextUtils.isEmpty(item.getUrl())) {
            // Web views live on the main thread regardless of which thread syncs
            mHandler.post(() -> loadArticle(item));
        }
    }

    private void loadArticle(@NonNull final HackerNewsItem item) {
        if (mStopped) {
            return;
        }
        mWebView = new CacheableWebView(mContext);
        mWebView.setWebViewClient(new AdBlockWebViewClient(Preferences.adBlockEnabled(mContext)));
        mWebView.setWebChromeClient(new CacheableWebView.ArchiveClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                super.onProgressChanged(view, newProgress);
                notifyArticle(newProgress);
            }
        });
        notifyArticle(0);
        mWebView.loadUrl(item.getUrl());
    }

    private void syncChildren(@NonNull HackerNewsItem item) {
        if (mJob.commentsEnabled && item.getKids() != null) {
            for (long id : item.getKids()) {
                sync(String.valueOf(id));
            }
        }
        if (mJob.commentsEnabled && item.getParts() != null) {
            for (long id : item.getParts()) {
                sync(String.valueOf(id));
            }
        }
    }

    private void defer(String itemId) {
        mSharedPreferences.edit().putBoolean(itemId, true).apply();
    }

    private HackerNewsItem getFromCache(String itemId) {
        try {
            return mHnRestService.cachedItem(itemId).execute().body();
        } catch (IOException e) {
            return null;
        }
    }

    @Synthetic
    void notifyItem(@NonNull String id, @Nullable HackerNewsItem item) {
        mSyncProgress.finishItem(id, item,
                mJob.commentsEnabled && mJob.connectionEnabled,
                mJob.readabilityEnabled && mJob.connectionEnabled,
                mJob.articleEnabled && mJob.connectionEnabled);
        updateProgress();
    }

    private void notifyReadability() {
        mSyncProgress.finishReadability();
        updateProgress();
    }

    @Synthetic
    void notifyArticle(int newProgress) {
        mSyncProgress.updateArticle(newProgress, 100);
        updateProgress();
    }

    private void updateProgress() {
        if (mSyncProgress.getProgress() >= mSyncProgress.getMax()) {
            finish();
        } else if (mJob.notificationEnabled) {
            showProgress();
        }
    }

    private void showProgress() {
        mNotificationManager.notify(parseItemId(mJob.id), mNotificationBuilder
                .setContentTitle(mSyncProgress.title)
                .setContentText(mContext.getString(R.string.download_in_progress))
                .setContentIntent(getItemActivity(mJob.id))
                .setOnlyAlertOnce(true)
                .setProgress(mSyncProgress.getMax(), mSyncProgress.getProgress(), false)
                .setSortKey(mJob.id)
                .build());
    }

    private void finish() {
        // Completion, abandonment and timeout can race across threads,
        // but the job must only report completion once
        synchronized (this) {
            if (mFinished) {
                return;
            }
            mFinished = true;
        }
        if (mListener != null) {
            mListener.onDone(mJob.id);
            mListener = null;
        }
        mNotificationManager.cancel(parseItemId(mJob.id));
        destroyWebView();
        // The chain is deliberately not stopped here. Core content is done,
        // so deeper descendants keep caching best-effort until the root
        // call unwinds or the timeout backstop abandons the job
    }

    private void abandon() {
        finish();
        stopSync();
    }

    void stopSync() {
        mStopped = true;
        int id = parseItemId(mJob.id);
        mNotificationManager.cancel(id);
        mHandler.removeMessages(id);
        Call<HackerNewsItem> call = mCurrentCall;
        if (call != null) {
            call.cancel();
        }
        mExecutor.shutdown();
        destroyWebView();
    }

    private void destroyWebView() {
        if (mWebView != null) {
            final CacheableWebView webView = mWebView;
            mWebView = null;
            mHandler.post(webView::destroy);
        }
    }

    private PendingIntent getItemActivity(String itemId) {
        return PendingIntent.getActivity(mContext, 0,
                new Intent(Intent.ACTION_VIEW)
                        .setData(AppUtils.createItemUri(itemId))
                        .putExtra(ItemActivity.EXTRA_CACHE_MODE, ItemManager.MODE_CACHE)
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static class SyncProgress {
        private final String id;
        private Boolean self;
        private int totalKids, finishedKids, webProgress, maxWebProgress;
        private Boolean readability;
        private Set<String> kids;
        volatile String title;

        @Synthetic
        SyncProgress(Job job) {
            this.id = job.id;
            if (job.commentsEnabled) {
                totalKids = 1;
            }
            if (job.articleEnabled) {
                maxWebProgress = 100;
            }
            if (job.readabilityEnabled) {
                readability = false;
            }
        }

        synchronized int getMax() {
            return 1 + totalKids + (readability != null ? 1 : 0) + maxWebProgress;
        }

        synchronized int getProgress() {
            return (self != null ? 1 : 0) + finishedKids + (readability != null && readability ? 1 :0) + webProgress;
        }

        @Synthetic
        synchronized void finishItem(@NonNull String id, @Nullable HackerNewsItem item,
                        boolean kidsEnabled, boolean readabilityEnabled,
                        boolean articleEnabled) {
            if (TextUtils.equals(id, this.id)) {
                finishSelf(item, kidsEnabled, readabilityEnabled, articleEnabled);
            } else if (kids != null && kids.contains(id)) {
                // Descendants are fetched recursively but only immediate
                // children count towards progress
                finishedKids++;
            }
        }

        @Synthetic
        synchronized void finishReadability() {
            readability = true;
        }

        @Synthetic
        synchronized void updateArticle(int webProgress, int maxWebProgress) {
            this.webProgress = webProgress;
            this.maxWebProgress = maxWebProgress;
        }

        private void finishSelf(@Nullable HackerNewsItem item, boolean kidsEnabled,
                                boolean readabilityEnabled, boolean articleEnabled) {
            self = item != null;
            title = item != null ? item.getTitle() : null;
            if (kidsEnabled && item != null &&
                    (item.getKids() != null || item.getParts() != null)) {
                kids = new HashSet<>();
                if (item.getKids() != null) {
                    for (long kid : item.getKids()) {
                        kids.add(String.valueOf(kid));
                    }
                }
                // Poll options hydrate through the same item pipeline, so
                // they count toward completion alongside the comments
                if (item.getParts() != null) {
                    for (long part : item.getParts()) {
                        kids.add(String.valueOf(part));
                    }
                }
                totalKids = kids.size();
            } else {
                totalKids = 0;
            }
            // Readability and article archiving only run for stories with a
            // url. Anything else would never report progress, so those slots
            // are settled here rather than left to the job timeout
            boolean archivable = item != null && item.isStoryType();
            if (readabilityEnabled && archivable) {
                readability = false;
            } else if (readability != null) {
                readability = true;
            }
            if (!archivable || item == null || TextUtils.isEmpty(item.getUrl())) {
                maxWebProgress = 0;
                webProgress = 0;
            }
        }
    }

    private static class BackgroundThreadExecutor implements Executor {

        @Synthetic BackgroundThreadExecutor() { }

        @Override
        public void execute(@NonNull Runnable r) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }
    }

    interface ProgressListener {
        void onDone(String token);
    }

    static class Job {
        private static final String EXTRA_ID = "extra:id";
        private static final String EXTRA_CONNECTION_ENABLED = "extra:connectionEnabled";
        private static final String EXTRA_READABILITY_ENABLED = "extra:readabilityEnabled";
        private static final String EXTRA_ARTICLE_ENABLED = "extra:articleEnabled";
        private static final String EXTRA_COMMENTS_ENABLED = "extra:commentsEnabled";
        private static final String EXTRA_NOTIFICATION_ENABLED = "extra:notificationEnabled";
        final String id;
        boolean connectionEnabled;
        boolean readabilityEnabled;
        boolean articleEnabled;
        boolean commentsEnabled;
        boolean notificationEnabled;

        Job(String id) {
            this.id = id;
        }

        Job(PersistableBundle bundle) {
            id = bundle.getString(EXTRA_ID);
            connectionEnabled = bundle.getInt(EXTRA_CONNECTION_ENABLED) == 1;
            readabilityEnabled = bundle.getInt(EXTRA_READABILITY_ENABLED) == 1;
            articleEnabled = bundle.getInt(EXTRA_ARTICLE_ENABLED) == 1;
            commentsEnabled = bundle.getInt(EXTRA_COMMENTS_ENABLED) == 1;
            notificationEnabled = bundle.getInt(EXTRA_NOTIFICATION_ENABLED) == 1;
        }

        @Synthetic PersistableBundle toPersistableBundle() {
            PersistableBundle bundle = new PersistableBundle();
            bundle.putString(EXTRA_ID, id);
            bundle.putInt(EXTRA_CONNECTION_ENABLED, connectionEnabled ? 1 : 0);
            bundle.putInt(EXTRA_READABILITY_ENABLED, readabilityEnabled ? 1 : 0);
            bundle.putInt(EXTRA_ARTICLE_ENABLED, articleEnabled ? 1 : 0);
            bundle.putInt(EXTRA_COMMENTS_ENABLED, commentsEnabled ? 1 : 0);
            bundle.putInt(EXTRA_NOTIFICATION_ENABLED, notificationEnabled ? 1 : 0);
            return bundle;
        }
    }

    public static class JobBuilder {
        private final Job job;

        public JobBuilder(Context context, String id) {
            job = new Job(id);
            setConnectionEnabled(Preferences.Offline.currentConnectionEnabled(context));
            setReadabilityEnabled(Preferences.Offline.isReadabilityEnabled(context));
            setArticleEnabled(Preferences.Offline.isArticleEnabled(context));
            setCommentsEnabled(Preferences.Offline.isCommentsEnabled(context));
            setNotificationEnabled(Preferences.Offline.isNotificationEnabled(context));
        }

        JobBuilder setConnectionEnabled(boolean connectionEnabled) {
            job.connectionEnabled = connectionEnabled;
            return this;
        }

        JobBuilder setReadabilityEnabled(boolean readabilityEnabled) {
            job.readabilityEnabled = readabilityEnabled;
            return this;
        }

        JobBuilder setArticleEnabled(boolean articleEnabled) {
            job.articleEnabled = articleEnabled;
            return this;
        }

        JobBuilder setCommentsEnabled(boolean commentsEnabled) {
            job.commentsEnabled = commentsEnabled;
            return this;
        }

        public JobBuilder setNotificationEnabled(boolean notificationEnabled) {
            job.notificationEnabled = notificationEnabled;
            return this;
        }

        public Job build() {
            return job;
        }
    }
}
