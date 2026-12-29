package dev.layali.tv;

import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;

import java.util.concurrent.TimeUnit;

import okhttp3.ConnectionPool;
import okhttp3.OkHttpClient;

/**
 * One OkHttp client for the whole app: connections stay alive and are
 * reused between channel switches (no new TCP+TLS handshake per zap),
 * HTTP/2 is negotiated when offered, redirects are followed. Built once.
 * Also the IPTV transport-stream extraction flags: start on recovery-point
 * frames and detect access units without AUD markers.
 */
public final class SharedHttp {
    private static OkHttpClient client;

    private SharedHttp() {}

    static synchronized OkHttpClient client() {
        if (client == null) {
            client = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .retryOnConnectionFailure(true)
                    .connectionPool(new ConnectionPool(5, 5, TimeUnit.MINUTES))
                    .build();
        }
        return client;
    }

    /** Channel streams: pooled OkHttp source with the given user agent. */
    public static OkHttpDataSource.Factory channel(String userAgent) {
        return new OkHttpDataSource.Factory(client()).setUserAgent(userAgent);
    }

    /** Media factory for IPTV transport streams. */
    public static DefaultMediaSourceFactory mediaFactory(DataSource.Factory http) {
        DefaultExtractorsFactory ex = new DefaultExtractorsFactory()
                .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
                        | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS);
        return new DefaultMediaSourceFactory(http, ex);
    }
}
