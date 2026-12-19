/*
 * Copyright (c) 2015 Ha Duy Trung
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

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebMessage;
import android.webkit.WebMessagePort;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.widget.ViewSwitcher;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import javax.inject.Inject;
import javax.inject.Named;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.webkit.WebViewAssetLoader;
import io.github.mxmilkiib.materialistic.annotation.Synthetic;
import io.github.mxmilkiib.materialistic.data.FileDownloader;
import io.github.mxmilkiib.materialistic.data.Item;
import io.github.mxmilkiib.materialistic.data.ItemManager;
import io.github.mxmilkiib.materialistic.data.ReadabilityClient;
import io.github.mxmilkiib.materialistic.data.ResponseListener;
import io.github.mxmilkiib.materialistic.data.WebItem;
import io.github.mxmilkiib.materialistic.widget.AdBlockWebViewClient;
import io.github.mxmilkiib.materialistic.widget.CacheableWebView;
import io.github.mxmilkiib.materialistic.widget.PopupMenu;
import io.github.mxmilkiib.materialistic.widget.WebView;
import okhttp3.Call;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;

public class WebFragment extends LazyLoadFragment
        implements Scrollable, KeyDelegate.BackInterceptor {
    public static final String EXTRA_ITEM = WebFragment.class.getName() +".EXTRA_ITEM";
    private static final String STATE_EMPTY = "state:empty";
    private static final String STATE_READABILITY = "state:readability";
    private static final String STATE_FULLSCREEN = "state:fullscreen";
    private static final String STATE_CONTENT = "state:content";
    private static final int DEFAULT_PROGRESS = 20;
    private static final String PDF_LOADER_ORIGIN = "https://appassets.androidplatform.net";
    public static final String PDF_LOADER_URL = PDF_LOADER_ORIGIN + "/assets/pdf/index.html";
    private static final String PDF_MIME_TYPE = "application/pdf";
    private static final String COOKIE_REJECT_ASSET = "cookie-reject.js";
    private static final String TAG = WebFragment.class.getSimpleName();
    @Synthetic WebView mWebView;
    @Synthetic boolean mExternalRequired = false;
    @Inject @Named(ActivityModule.HN) ItemManager mItemManager;
    @Inject PopupMenu mPopupMenu;
    private final Preferences.Observable mPreferenceObservable = new Preferences.Observable();
    private ViewGroup mFullscreenView;
    private ViewGroup mScrollViewContent;
    @Synthetic ImageButton mButtonRefresh;
    private ViewSwitcher mControls;
    private EditText mEditText;
    private View mButtonMore;
    private View mButtonNext;
    protected ProgressBar mProgressBar;
    private boolean mFullscreen;
    private boolean mIsPdf;
    private FullscreenViewModel mFullscreenViewModel;
    private WebViewAssetLoader mAssetLoader;
    private PdfBridge mPdfBridge;
    private WebMessagePort mPdfPort;
    private String mCookieRejectScript;
    protected String mContent;
    private AppUtils.SystemUiHelper mSystemUiHelper;
    private View mFragmentView;
    @Inject ReadabilityClient mReadabilityClient;
    @Inject @Synthetic FileDownloader mFileDownloader;
    private WebItem mItem;
    private boolean mIsHackerNewsUrl, mEmpty, mReadability;

    @Override
    public void onAttach(Context context) {
        super.onAttach(context);
        mPreferenceObservable.subscribe(context, this::onPreferenceChanged,
                R.string.pref_readability_font,
                R.string.pref_readability_line_height,
                R.string.pref_readability_text_size);
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            mFullscreen = savedInstanceState.getBoolean(STATE_FULLSCREEN, false);
            mContent = savedInstanceState.getString(STATE_CONTENT);
            mEmpty = savedInstanceState.getBoolean(STATE_EMPTY, false);
            mReadability = savedInstanceState.getBoolean(STATE_READABILITY, false);
            mItem = AppUtils.getParcelable(savedInstanceState, EXTRA_ITEM, io.github.mxmilkiib.materialistic.data.WebItem.class);
        } else {
            mReadability = Preferences.getDefaultStoryView(getActivity()) ==
                    Preferences.StoryViewMode.Readability;
            mItem = AppUtils.getParcelable(getArguments(), EXTRA_ITEM, io.github.mxmilkiib.materialistic.data.WebItem.class);
        }
        mIsHackerNewsUrl = AppUtils.isHackerNewsUrl(mItem);
    }

    @Override
    public void onActivityCreated(@Nullable Bundle savedInstanceState) {
        if (getActivity() instanceof Injectable) {
            ((Injectable) getActivity()).getActivityComponent().inject(this);
        }
        super.onActivityCreated(savedInstanceState);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        if (isNewInstance()) {
            mFragmentView = inflater.inflate(R.layout.fragment_web, container, false);
            mFullscreenView = (ViewGroup) mFragmentView.findViewById(R.id.fullscreen);
            mScrollViewContent = (ViewGroup) mFragmentView.findViewById(R.id.scroll_view_content);
            mControls = (ViewSwitcher) mFragmentView.findViewById(R.id.control_switcher);
            mWebView = (WebView) mFragmentView.findViewById(R.id.web_view);
            mButtonRefresh = (ImageButton) mFragmentView.findViewById(R.id.button_refresh);
            mButtonMore = mFragmentView.findViewById(R.id.button_more);
            mButtonNext = mFragmentView.findViewById(R.id.button_next);
            mButtonNext.setEnabled(false);
            mEditText = (EditText) mFragmentView.findViewById(R.id.edittext);
            setUpWebControls(mFragmentView);
            setUpWebView(mFragmentView);
        }
        return mFragmentView;
    }

    @Override
    public void onViewCreated(View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        setHasOptionsMenu(true);
        if (isNewInstance()) {
            mSystemUiHelper = new AppUtils.SystemUiHelper(getActivity().getWindow());
            mSystemUiHelper.setEnabled(!getResources().getBoolean(R.bool.multi_pane));
            if (mFullscreen) {
                setFullscreen(true);
            }
        }
        mFullscreenViewModel = new ViewModelProvider(requireActivity()).get(FullscreenViewModel.class);
        mFullscreenViewModel.getFullscreen().observe(getViewLifecycleOwner(), fullscreen -> {
            if (fullscreen != null) setFullscreen(fullscreen);
        });
    }

    @Override
    protected void createOptionsMenu(Menu menu, MenuInflater inflater) {
        inflater.inflate(R.menu.menu_article, menu);
    }

    @Override
    protected void prepareOptionsMenu(Menu menu) {
        MenuItem menuReadability = menu.findItem(R.id.menu_readability);
        menuReadability.setVisible(modeToggleEnabled());
        mMenuTintDelegate.setIcon(menuReadability, mReadability ?
                R.drawable.ic_web_black_24dp : R.drawable.ic_chrome_reader_mode_black_24dp);
        menuReadability.setTitle(mReadability ? R.string.article : R.string.readability);
        menu.findItem(R.id.menu_font_options).setVisible(fontEnabled());
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.menu_font_options) {
            showPreferences();
            return true;
        }
        if (item.getItemId() == R.id.menu_readability) {
            mReadability = !mReadability;
            load();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onResume() {
        super.onResume();
        mWebView.onResume();
        mWebView.resumeTimers();
    }

    @Override
    public void onStop() {
        super.onStop();
        pauseWebView();
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_FULLSCREEN, mFullscreen);
        outState.putString(STATE_CONTENT, mContent);
        outState.putParcelable(EXTRA_ITEM, mItem);
        outState.putBoolean(STATE_EMPTY, mEmpty);
        outState.putBoolean(STATE_READABILITY, mReadability);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        clearPdfBridge();
        mWebView.destroy();
    }

    @Override
    public void onDetach() {
        Context context = getActivity();
        super.onDetach();
        if (context != null) {
            mPreferenceObservable.unsubscribe(context);
        }
    }

    @Override
    public void scrollToTop() {
        mWebView.pageUp(true);
    }

    @Override
    public boolean scrollToNext() {
        return mWebView.pageDown(false);
    }

    @Override
    public boolean scrollToPrevious() {
        return mWebView.pageUp(false);
    }

    @Override
    public boolean onBackPressed() {
        if (mWebView.canGoBack()) {
            mWebView.goBack();
            return true;
        }
        return false;
    }

    @Override
    protected void load() {
        mWebView.setVisibility(View.INVISIBLE);
        if (mIsHackerNewsUrl) {
            bindContent();
        } else if (mReadability && !mEmpty) {
            if (TextUtils.isEmpty(mContent)) {
                parse();
            } else {
                loadContent();
            }
        } else {
            loadUrl();
        }
    }

    private void loadUrl() {
        setWebSettings(true);
        reloadUrl(mItem.getUrl());
    }

    private void reloadUrl(String url) {
        mIsPdf = false;
        clearPdfBridge();
        mWebView.reloadUrl(url);
    }

    private void reloadPdf(String sourceUrl, String filePath) {
        mIsPdf = false;
        clearPdfBridge();
        setProgress(80);
        mIsPdf = true;
        mPdfBridge = new PdfBridge(filePath, new PdfBridge.Callbacks() {
            @Override
            public void onFailure() {
                offerExternalApp(sourceUrl);
                setProgress(100);
            }

            @Override
            public void onLoad() {
                setProgress(100);
            }
        });
        mWebView.setInitialScale(1);
        mWebView.reloadUrl(PDF_LOADER_URL);
    }

    private void clearPdfBridge() {
        if (mPdfBridge != null) {
            mPdfBridge.cleanUp();
            mPdfBridge = null;
        }
        if (mPdfPort != null) {
            mPdfPort.close();
            mPdfPort = null;
        }
    }

    private void injectPdfPort() {
        WebMessagePort[] channel = mWebView.createWebMessageChannel();
        mPdfPort = channel[0];
        mPdfPort.setWebMessageCallback(new WebMessagePort.WebMessageCallback() {
            @Override
            public void onMessage(WebMessagePort port, WebMessage message) {
                PdfBridge pdfBridge = mPdfBridge;
                if (pdfBridge == null) {
                    return;
                }
                pdfBridge.handleMessageAsync(message.getData(), port);
            }
        });
        mWebView.postWebMessage(
                new WebMessage("pdfPort", new WebMessagePort[]{channel[1]}),
                Uri.parse(PDF_LOADER_ORIGIN));
    }

    private void injectCookieRejection(android.webkit.WebView view) {
        String script = mCookieRejectScript;
        if (script == null) {
            return;
        }
        view.evaluateJavascript(script, null);
    }

    private void loadCookieRejectScript() {
        try (InputStream stream = getActivity().getAssets().open(COOKIE_REJECT_ASSET);
             BufferedReader reader = new BufferedReader(new InputStreamReader(stream))) {
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line).append('\n');
            }
            mCookieRejectScript = builder.toString();
        } catch (IOException e) {
            // Rejection is best-effort; without its script it simply never runs
            mCookieRejectScript = "";
        }
    }

    @Synthetic
    void loadContent() {
        if (getActivity() == null) return;
        setWebSettings(false);
        mWebView.reloadHtml(AppUtils.wrapHtml(getActivity(), mContent));
    }

    private void parse() {
        mProgressBar.setProgress(DEFAULT_PROGRESS);
        mReadabilityClient.parse(mItem.getId(), mItem.getUrl(), new ReadabilityCallback(this));
    }

    private void bindContent() {
        if (mItem instanceof Item) {
            mContent = ((Item) mItem).getText();
            loadContent();
        } else {
            mItemManager.getItem(mItem.getId(), ItemManager.MODE_DEFAULT, new ItemResponseListener(this));
        }
    }

    private void pauseWebView() {
        mWebView.onPause();
        mWebView.pauseTimers();
    }

    private boolean fontEnabled() {
        return mReadability && !mEmpty && !TextUtils.isEmpty(mContent);
    }

    private boolean modeToggleEnabled() {
        return !mIsHackerNewsUrl && !mWebView.canGoBack();
    }

    private void setUpWebControls(View view) {
        view.findViewById(R.id.toolbar_web).setOnClickListener(v -> scrollToTop());
        view.findViewById(R.id.button_back).setOnClickListener(v -> mWebView.goBack());
        view.findViewById(R.id.button_forward).setOnClickListener(v -> mWebView.goForward());
        view.findViewById(R.id.button_clear).setOnClickListener(v -> {
            mSystemUiHelper.setFullscreen(true);
            reset();
            mControls.showNext();
        });
        view.findViewById(R.id.button_find).setOnClickListener(v -> {
            mEditText.requestFocus();
            toggleSoftKeyboard(true);
            mControls.showNext();
        });
        mButtonRefresh.setOnClickListener(v -> {
            if (mWebView.getProgress() < 100) {
                mWebView.stopLoading();
            } else {
                mWebView.reload();
            }
        });
        view.findViewById(R.id.button_exit).setOnClickListener(v ->
                mFullscreenViewModel.setFullscreen(false));
        mButtonNext.setOnClickListener(v -> mWebView.findNext(true));
        mButtonMore.setOnClickListener(v ->
                mPopupMenu.create(getActivity(), mButtonMore, Gravity.NO_GRAVITY)
                        .inflate(R.menu.menu_web)
                        .setOnMenuItemClickListener(item -> {
                            if (item.getItemId() == R.id.menu_font_options) {
                                showPreferences();
                                return true;
                            }
                            if (item.getItemId() == R.id.menu_zoom_in) {
                                mWebView.zoomIn();
                                return true;
                            }
                            if (item.getItemId() == R.id.menu_zoom_out) {
                                mWebView.zoomOut();
                                return true;
                            }
                            return false;
                        })
                        .setMenuItemVisible(R.id.menu_font_options, fontEnabled())
                        .show());
        mEditText.setOnEditorActionListener((v, actionId, event) -> { findInPage(); return true; });
    }

    private void setUpWebView(View view) {
        mProgressBar = (ProgressBar) view.findViewById(R.id.progress);
        mWebView.setBackgroundColor(Color.TRANSPARENT);
        loadCookieRejectScript();
        mAssetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(getActivity()))
                .build();
        mWebView.setWebViewClient(new AdBlockWebViewClient(Preferences.adBlockEnabled(getActivity())) {
            @Override
            public WebResourceResponse shouldInterceptRequest(
                    android.webkit.WebView view, WebResourceRequest request) {
                WebResourceResponse response = mAssetLoader.shouldInterceptRequest(request.getUrl());
                if (response != null) {
                    return response;
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageStarted(android.webkit.WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (getActivity() != null) {
                    getActivity().invalidateOptionsMenu();
                }
            }

            @Override
            public void onPageFinished(android.webkit.WebView view, String url) {
                super.onPageFinished(view, url);
                if (mIsPdf && mPdfBridge != null && TextUtils.equals(url, PDF_LOADER_URL)) {
                    injectPdfPort();
                }
                // Restricting to remote pages keeps the script out of the
                // pdf loader, readability output and other local content
                if (!mIsPdf && url != null && url.startsWith("http") &&
                        getActivity() != null &&
                        Preferences.autoRejectCookiesEnabled(getActivity())) {
                    injectCookieRejection(view);
                }
                if (getActivity() != null) {
                    getActivity().invalidateOptionsMenu();
                }
            }
        });
        mWebView.setWebChromeClient(new CacheableWebView.ArchiveClient() {
            @Override
            public void onProgressChanged(android.webkit.WebView view, int newProgress) {
                super.onProgressChanged(view, newProgress);
                if (!mIsPdf) {
                    setProgress(newProgress);
                }
            }
        });
        mWebView.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
            if (getActivity() == null) {
                return;
            }
            if (mimetype.equals(PDF_MIME_TYPE)) {
                setProgress(10);
                mIsPdf = true;
                downloadFileAndRenderPdf(url);
            } else {
                offerExternalApp(url);
            }
        });
        AppUtils.toggleWebViewZoom(mWebView.getSettings(), false);
    }

    private void offerExternalApp(String url) {
        View view = getView();
        if (getActivity() == null || view == null) {
            return;
        }
        final Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        if (AppUtils.resolveActivity(getActivity(), intent) == null) {
            return;
        }
        mExternalRequired = true;
        mWebView.setVisibility(GONE);
        view.findViewById(R.id.empty).setVisibility(VISIBLE);
        view.findViewById(R.id.download_button).setOnClickListener(v -> startActivity(intent));
    }

    private void setProgress(int progress) {
        mProgressBar.setProgress(progress);
        mProgressBar.setVisibility(progress == 100 ? GONE : VISIBLE);
        mButtonRefresh.setImageResource(progress == 100 ?
                R.drawable.ic_refresh_white_24dp : R.drawable.ic_clear_white_24dp);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setWebSettings(boolean isRemote) {
        mReadability = !isRemote;
        mWebView.setBackgroundColor(isRemote ? Color.WHITE : Color.TRANSPARENT);
        mWebView.getSettings().setLoadWithOverviewMode(isRemote);
        mWebView.getSettings().setUseWideViewPort(isRemote);
        mWebView.getSettings().setJavaScriptEnabled(true);
        if (getActivity() != null) {
            getActivity().invalidateOptionsMenu();
        }
    }

    @Synthetic
    void setFullscreen(boolean isFullscreen) {
        if (getView() == null) {
            return;
        }
        if (isFullscreen == mFullscreen && mFullscreenView.getChildCount() == (isFullscreen ? 1 : 0)) {
            return;
        }
        mFullscreen = isFullscreen;
        mControls.setVisibility(isFullscreen ? VISIBLE : View.GONE);
        AppUtils.toggleWebViewZoom(mWebView.getSettings(), isFullscreen);
        if (isFullscreen) {
            ViewGroup parent = (ViewGroup) mScrollViewContent.getParent();
            if (parent != null) {
                parent.removeView(mScrollViewContent);
            }
            mFullscreenView.addView(mScrollViewContent);
        } else {
            reset();
            // We'll zoom out until it returns false, which means it has min zoom level.
            // It's quite dangerous piece of code - potentially could lead to infinite loop,
            // so let's add some reasonable limit just in case
            int i = 0;
            while (mWebView.zoomOut() && i < 30) {
                i++;
            }
            mFullscreenView.removeView(mScrollViewContent);
            if (mScrollViewContent.getParent() != mFragmentView) {
                ((ViewGroup) mFragmentView).addView(mScrollViewContent, 0);
            }
        }
    }

    private void showPreferences() {
        Bundle args = new Bundle();
        args.putInt(PopupSettingsFragment.EXTRA_TITLE, R.string.font_options);
        args.putIntArray(PopupSettingsFragment.EXTRA_XML_PREFERENCES,
                new int[]{R.xml.preferences_readability});
        ((DialogFragment) Fragment.instantiate(getActivity(),
                PopupSettingsFragment.class.getName(), args))
                .show(getFragmentManager(), PopupSettingsFragment.class.getName());
    }

    private void onPreferenceChanged(int key, boolean contextChanged) {
        if (!contextChanged) {
            load();
        }
    }

    private void reset() {
        mEditText.setText(null);
        mButtonNext.setEnabled(false);
        toggleSoftKeyboard(false);
        mWebView.clearMatches();
    }

    private void findInPage() {
        String query = mEditText.getText().toString().trim();
        if (TextUtils.isEmpty(query)) {
            return;
        }
        mWebView.setFindListener((activeMatchOrdinal, numberOfMatches, isDoneCounting) -> {
            if (isDoneCounting) {
                handleFindResults(numberOfMatches);
            }
        });
        mWebView.findAllAsync(query);
    }

    private void handleFindResults(int numberOfMatches) {
        mButtonNext.setEnabled(numberOfMatches > 0);
        if (numberOfMatches == 0) {
            Toast.makeText(getContext(), R.string.no_matches, Toast.LENGTH_SHORT).show();
        } else {
            toggleSoftKeyboard(false);
        }
    }

    private void toggleSoftKeyboard(boolean visible) {
        InputMethodManager imm = (InputMethodManager) getActivity().getSystemService(
                Context.INPUT_METHOD_SERVICE);
        if (visible) {
            imm.showSoftInput(mEditText, InputMethodManager.SHOW_IMPLICIT);
        } else {
            imm.hideSoftInputFromWindow(mEditText.getWindowToken(), 0);
        }
    }

    @Synthetic
    void onParsed(String content) {
        if (isAttached()) {
            mContent = content;
            if (!TextUtils.isEmpty(mContent)) {
                loadContent();
            } else {
                mEmpty = true;
                if (mReadability) {
                    Toast.makeText(getActivity(), R.string.readability_failed, Toast.LENGTH_SHORT).show();
                }
                loadUrl();
            }
        }
    }

    @Synthetic
    void onItemLoaded(@NonNull Item response) {
        if (getActivity() != null) {
            getActivity().invalidateOptionsMenu();
        }
        mItem = response;
        bindContent();
    }

    @Synthetic
    void downloadFileAndRenderPdf(String url) {
        mFileDownloader.downloadFile(url, PDF_MIME_TYPE, new FileDownloader.FileDownloaderCallback() {
            @Override
            public void onFailure(Call call, IOException e) {
                offerExternalApp(url);
            }

            @Override
            public void onSuccess(String filePath) {
                reloadPdf(url, filePath);
            }
        });
    }

    static class ReadabilityCallback implements ReadabilityClient.Callback {
        private final WeakReference<WebFragment> mReadabilityFragment;

        @Synthetic
        ReadabilityCallback(WebFragment webFragment) {
            mReadabilityFragment = new WeakReference<>(webFragment);
        }

        @Override
        public void onResponse(String content) {
            if (mReadabilityFragment.get() != null && mReadabilityFragment.get().isAttached()) {
                mReadabilityFragment.get().onParsed(content);
            }
        }
    }

    static class ItemResponseListener implements ResponseListener<Item> {
        private final WeakReference<WebFragment> mFragment;

        @Synthetic
        ItemResponseListener(WebFragment webFragment) {
            mFragment = new WeakReference<>(webFragment);
        }

        @Override
        public void onResponse(@Nullable Item response) {
            if (mFragment.get() != null && mFragment.get().isAttached() && response != null) {
                mFragment.get().onItemLoaded(response);
            }
        }

        @Override
        public void onError(String errorMessage) {
            // do nothing
        }
    }

    static class PdfBridge {
        private final File mFile;
        private @Nullable RandomAccessFile mRandomAccessFile;
        private @Nullable Callbacks mCallback;
        private final Handler mHandler;
        // Chunk reads and file access are confined to this thread so large PDFs
        // do not jank the main thread. Serial order keeps the seekable file consistent.
        private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();

        PdfBridge(String filePath, @Nullable Callbacks callback) {
            mFile = new File(filePath);
            mCallback = callback;
            mHandler = new Handler(Looper.getMainLooper());
        }

        void handleMessageAsync(String json, WebMessagePort port) {
            try {
                mExecutor.execute(() -> {
                    String response = handleMessage(json);
                    if (response != null) {
                        mHandler.post(() -> {
                            try {
                                port.postMessage(new WebMessage(response));
                            } catch (IllegalStateException e) {
                                // Port already closed during teardown, response is moot
                            }
                        });
                    }
                });
            } catch (RejectedExecutionException e) {
                // Bridge already cleaned up, message is moot
            }
        }

        @Nullable
        String handleMessage(String json) {
            try {
                org.json.JSONObject msg = new org.json.JSONObject(json);
                String type = msg.getString("type");
                switch (type) {
                    case "getSize": {
                        org.json.JSONObject resp = new org.json.JSONObject();
                        resp.put("type", "size");
                        resp.put("value", mFile.length());
                        return resp.toString();
                    }
                    case "getChunk": {
                        long begin = msg.getLong("begin");
                        long end = msg.getLong("end");
                        String data = readChunk(begin, end);
                        org.json.JSONObject resp = new org.json.JSONObject();
                        resp.put("type", "chunk");
                        resp.put("requestId", msg.optLong("requestId", -1));
                        resp.put("begin", begin);
                        resp.put("data", data);
                        return resp.toString();
                    }
                    case "onLoad":
                        mHandler.post(() -> { if (mCallback != null) mCallback.onLoad(); });
                        return null;
                    case "onFailure":
                        mHandler.post(() -> { if (mCallback != null) mCallback.onFailure(); });
                        return null;
                    default:
                        return null;
                }
            } catch (org.json.JSONException e) {
                Log.e(TAG, "Failed to parse PDF message", e);
                return null;
            }
        }

        private String readChunk(long begin, long end) {
            try {
                if (begin < 0 || end <= begin) {
                    return "";
                }
                final long fileSize = mFile.length();
                if (begin >= fileSize) {
                    return "";
                }
                final long clampedEnd = Math.min(end, fileSize);
                if (mRandomAccessFile == null) {
                    mRandomAccessFile = new RandomAccessFile(mFile, "r");
                }
                final int bufferSize = (int) (clampedEnd - begin);
                byte[] data = new byte[bufferSize];
                mRandomAccessFile.seek(begin);
                mRandomAccessFile.readFully(data);
                return Base64.encodeToString(data, Base64.DEFAULT);
            } catch (IOException e) {
                Log.e(TAG, "Failed to read PDF chunk", e);
                return "";
            }
        }

        void cleanUp() {
            mCallback = null;
            // Close on the executor so pending reads finish first, then retire it
            try {
                mExecutor.execute(() -> {
                    try {
                        if (mRandomAccessFile != null) {
                            mRandomAccessFile.close();
                        }
                    } catch (IOException e) {
                        Log.e(TAG, "Failed to close PDF file", e);
                    }
                    mExecutor.shutdown();
                });
            } catch (RejectedExecutionException e) {
                // Already shut down
            }
        }

        interface Callbacks {
            void onFailure();
            void onLoad();
        }
    }
}
