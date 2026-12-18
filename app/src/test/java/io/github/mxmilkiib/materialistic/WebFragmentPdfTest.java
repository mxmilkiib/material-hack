package io.github.mxmilkiib.materialistic;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import io.github.mxmilkiib.materialistic.data.FileDownloader;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class WebFragmentPdfTest {

    @Test
    public void pdfDownloadUsesTriggeredUrl() {
        WebFragment fragment = new WebFragment();
        fragment.mFileDownloader = mock(FileDownloader.class);
        String pdfUrl = "https://example.com/followed.pdf";

        fragment.downloadFileAndRenderPdf(pdfUrl);

        verify(fragment.mFileDownloader).downloadFile(eq(pdfUrl), eq("application/pdf"),
                any(FileDownloader.FileDownloaderCallback.class));
    }
}
