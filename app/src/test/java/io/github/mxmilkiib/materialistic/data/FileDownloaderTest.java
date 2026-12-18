package io.github.mxmilkiib.materialistic.data;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.OkHttpClient;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class FileDownloaderTest {

    private FileDownloader fileDownloader;
    private File cacheDir;

    @Before
    public void setUp() {
        Call.Factory callFactory = new OkHttpClient();
        cacheDir = RuntimeEnvironment.getApplication().getCacheDir();
        fileDownloader = new FileDownloader(RuntimeEnvironment.getApplication(), callFactory);
    }

    @Test
    public void cacheFileNameUsesUrlPathWithoutQuery() {
        String fileName = FileDownloader.getCacheFileName("http://example.com/document.pdf?download=1");
        assertTrue(fileName.endsWith("-document.pdf"));
        assertFalse(fileName.contains("?"));
    }

    @Test
    public void cacheFileNameDisambiguatesSameBaseName() {
        assertNotEquals(
                FileDownloader.getCacheFileName("http://one.example.com/document.pdf"),
                FileDownloader.getCacheFileName("http://two.example.com/document.pdf"));
    }

    @Test
    public void cacheFileNameRemainsSinglePathSegment() {
        String fileName = FileDownloader.getCacheFileName("http://example.com/../../etc/passwd");
        assertFalse(fileName.contains("/"));
        assertFalse(fileName.contains("\\"));
    }

    @Test
    public void cachedFileReturnsImmediately() throws Exception {
        String url = "http://example.com/cached.txt";
        File existing = new File(cacheDir, FileDownloader.getCacheFileName(url));
        existing.createNewFile();

        CountDownLatch latch = new CountDownLatch(1);
        String[] result = new String[1];

        fileDownloader.downloadFile(url, "text/plain",
                new FileDownloader.FileDownloaderCallback() {
                    @Override
                    public void onFailure(Call call, IOException e) {
                        result[0] = "failure";
                        latch.countDown();
                    }

                    @Override
                    public void onSuccess(String filePath) {
                        result[0] = filePath;
                        latch.countDown();
                    }
                });

        ShadowLooper.runUiThreadTasks();
        assertTrue("Callback should fire immediately for cached file",
                latch.await(5, TimeUnit.SECONDS));
        assertTrue("Should return cached file path",
                existing.getPath().equals(result[0]));

        existing.delete();
    }

    @Test
    public void emptyUrlPathUsesFallbackFileName() {
        assertTrue(FileDownloader.getCacheFileName("http://example.com/").endsWith("-download"));
    }
}
