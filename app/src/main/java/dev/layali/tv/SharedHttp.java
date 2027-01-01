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
        DefaultMediaSourceFactory f = new DefaultMediaSourceFactory(http, ex);
        // v1.151: ExoPlayer internal retries multiplied 456 errors
        // (48 load errors / 12 failures). Limit/auth answers never retry.
        f.setLoadErrorHandlingPolicy(
                new androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
                    @Override public long getRetryDelayMsFor(
                            androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo info) {
                        Throwable t = info.exception;
                        while (t != null) {
                            if (t instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                                int code = ((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) t).responseCode;
                                if (code == 401 || code == 403 || code == 429
                                        || code == 456 || code == 458 || code == 509)
                                    return androidx.media3.common.C.TIME_UNSET;
                            }
                            t = t.getCause();
                        }
                        return super.getRetryDelayMsFor(info);
                    }
                });
        return f;
    }
}
