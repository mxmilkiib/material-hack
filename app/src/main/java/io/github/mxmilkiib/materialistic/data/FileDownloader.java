package io.github.mxmilkiib.materialistic.data;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import androidx.annotation.WorkerThread;

import java.io.File;
import java.io.IOException;

import javax.inject.Inject;

import io.github.mxmilkiib.materialistic.annotation.Synthetic;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;
import okio.ByteString;
import okio.Okio;

public class FileDownloader {
    private final Call.Factory mCallFactory;
    private final String mCacheDir;
    @Synthetic final Handler mMainHandler;

    @Inject
    public FileDownloader(Context context, Call.Factory callFactory) {
        mCacheDir = context.getCacheDir().getPath(); // don't need to keep a reference to context after this
        mCallFactory = callFactory;
        mMainHandler = new Handler(Looper.getMainLooper());
    }

    static String getCacheFileName(String url) {
        String baseName = Uri.parse(url).getLastPathSegment();
        if (TextUtils.isEmpty(baseName)) {
            baseName = "download";
        }
        baseName = baseName.replaceAll("[^A-Za-z0-9._-]", "_");
        if (baseName.length() > 64) {
            baseName = baseName.substring(baseName.length() - 64);
        }
        return ByteString.encodeUtf8(url).sha256().hex() + "-" + baseName;
    }

    @WorkerThread
    public void downloadFile(String url, String mimeType, FileDownloaderCallback callback) {
        File outputFile = new File(mCacheDir, getCacheFileName(url));
        try {
            String canonicalCacheDir = new File(mCacheDir).getCanonicalPath();
            if (!outputFile.getCanonicalPath().startsWith(canonicalCacheDir + File.separator)) {
                throw new IOException("Invalid file path");
            }
        } catch (IOException e) {
            mMainHandler.post(() -> callback.onFailure(null, e));
            return;
        }
        if (outputFile.exists()) {
            mMainHandler.post(() -> callback.onSuccess(outputFile.getPath()));
            return;
        }

        final Request request = new Request.Builder().url(url)
                .addHeader("Content-Type", mimeType)
                .build();

        mCallFactory.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                mMainHandler.post(() -> callback.onFailure(call, e));
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    ResponseBody body = response.body();
                    if (!response.isSuccessful()) {
                        throw new IOException("Unexpected response code " + response.code());
                    }
                    if (body == null) {
                        throw new IOException("Empty response body");
                    }
                    try (BufferedSink sink = Okio.buffer(Okio.sink(outputFile))) {
                        sink.writeAll(body.source());
                    }
                    mMainHandler.post(() -> callback.onSuccess(outputFile.getPath()));
                } catch (IOException e) {
                    outputFile.delete();
                    this.onFailure(call, e);
                } finally {
                    response.close();
                }
            }
        });
    }

    public interface FileDownloaderCallback {
        void onFailure(Call call, IOException e);
        void onSuccess(String filePath);
    }
}
