package io.github.mxmilkiib.materialistic;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;

import io.github.mxmilkiib.materialistic.data.HackerNewsClient;
import io.github.mxmilkiib.materialistic.data.RestServiceFactory;
import okhttp3.Interceptor;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class NetworkModuleTest {

    @Test
    public void cacheOverrideUsesValidHeaderValue() throws IOException {
        Request request = new Request.Builder()
                .url("https://" + HackerNewsClient.HOST + "/v0/topstories.json")
                .build();
        Response response = responseFor(request);
        Interceptor.Chain chain = mock(Interceptor.Chain.class);
        when(chain.request()).thenReturn(request);
        when(chain.proceed(request)).thenReturn(response);

        Response result = new NetworkModule.CacheOverrideNetworkInterceptor().intercept(chain);

        assertEquals(RestServiceFactory.CACHE_CONTROL_MAX_AGE_30M_VALUE,
                result.header("Cache-Control"));
    }

    @Test
    public void cacheOverrideIgnoresOtherHosts() throws IOException {
        Request request = new Request.Builder()
                .url("https://example.com/story")
                .build();
        Response response = responseFor(request);
        Interceptor.Chain chain = mock(Interceptor.Chain.class);
        when(chain.request()).thenReturn(request);
        when(chain.proceed(request)).thenReturn(response);

        Response result = new NetworkModule.CacheOverrideNetworkInterceptor().intercept(chain);

        assertNull(result.header("Cache-Control"));
    }

    private static Response responseFor(Request request) {
        return new Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .build();
    }
}
