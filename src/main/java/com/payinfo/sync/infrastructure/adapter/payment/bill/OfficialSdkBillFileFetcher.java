package com.payinfo.sync.infrastructure.adapter.payment.bill;

import com.alipay.api.internal.util.WebUtils;
import com.huifu.adapay.core.util.HttpClientUtils;
import com.payinfo.sync.infrastructure.adapter.payment.config.PaymentGatewayProperties;
import org.apache.http.HttpEntity;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.springframework.stereotype.Component;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Map;

@Component
public class OfficialSdkBillFileFetcher {

    private final PaymentGatewayProperties properties;

    public OfficialSdkBillFileFetcher(PaymentGatewayProperties properties) {
        this.properties = properties;
    }

    /**
     * Fetches an Alipay bill file through Alipay SDK network utilities instead of a raw JDK/Spring HTTP client.
     *
     * @param downloadUrl short-lived Alipay bill URL returned by the official SDK API
     * @return response body stream; caller must close it
     */
    public InputStream fetchAlipay(String downloadUrl) {
        HttpURLConnection connection = null;
        try {
            URI downloadUri = httpUri(downloadUrl, "Alipay");
            connection = WebUtils.getConnection(
                    downloadUri.toURL(),
                    "GET",
                    "application/octet-stream",
                    Map.of("User-Agent", "alipay-sdk-java")
            );
            connection.setConnectTimeout((int) properties.getHttp().getConnectTimeout().toMillis());
            connection.setReadTimeout((int) properties.getHttp().getReadTimeout().toMillis());
            int statusCode = connection.getResponseCode();
            if (statusCode < 200 || statusCode >= 300) {
                throw new IllegalStateException("Alipay bill download failed with HTTP status " + statusCode);
            }
            return new ConnectionClosingInputStream(connection.getInputStream(), connection);
        } catch (IOException ex) {
            if (connection != null) {
                connection.disconnect();
            }
            throw new IllegalStateException("Alipay SDK bill file fetch failed.", ex);
        }
    }

    /**
     * Fetches an AdaPay bill file through the AdaPay SDK HTTP utility.
     *
     * @param downloadUrl AdaPay bill file URL returned by the official SDK API
     * @return response body stream
     */
    public InputStream fetchAdapay(String downloadUrl) {
        CloseableHttpResponse response = null;
        try {
            URI downloadUri = httpUri(downloadUrl, "AdaPay");
            CloseableHttpClient httpClient = HttpClientUtils.getHttpClient(downloadUri.toString());
            HttpGet request = new HttpGet(downloadUri);
            request.setConfig(RequestConfig.custom()
                    .setConnectTimeout((int) properties.getHttp().getConnectTimeout().toMillis())
                    .setSocketTimeout((int) properties.getHttp().getReadTimeout().toMillis())
                    .setConnectionRequestTimeout((int) properties.getHttp().getReadTimeout().toMillis())
                    .build());
            response = httpClient.execute(request);
            int statusCode = response.getStatusLine().getStatusCode();
            if (statusCode < 200 || statusCode >= 300) {
                throw new IllegalStateException("AdaPay bill download failed with HTTP status " + statusCode);
            }
            HttpEntity entity = response.getEntity();
            if (entity == null) {
                throw new IllegalStateException("AdaPay bill download returned empty response body.");
            }
            return new ResponseClosingInputStream(entity.getContent(), response);
        } catch (IOException ex) {
            closeQuietly(response);
            throw new IllegalStateException("AdaPay SDK bill file fetch failed.", ex);
        } catch (RuntimeException ex) {
            closeQuietly(response);
            throw ex;
        }
    }

    private static URI httpUri(String downloadUrl, String providerName) {
        URI uri = URI.create(downloadUrl);
        String scheme = uri.getScheme();
        if (uri.getHost() == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            throw new IllegalArgumentException(providerName + " bill download URL must be http(s).");
        }
        return uri;
    }

    private static final class ConnectionClosingInputStream extends FilterInputStream {

        private final HttpURLConnection connection;

        private ConnectionClosingInputStream(InputStream delegate, HttpURLConnection connection) {
            super(delegate);
            this.connection = connection;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                connection.disconnect();
            }
        }
    }

    private static final class ResponseClosingInputStream extends FilterInputStream {

        private final CloseableHttpResponse response;

        private ResponseClosingInputStream(InputStream delegate, CloseableHttpResponse response) {
            super(delegate);
            this.response = response;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                response.close();
            }
        }
    }

    private static void closeQuietly(CloseableHttpResponse response) {
        if (response == null) {
            return;
        }
        try {
            response.close();
        } catch (IOException ignored) {
            // Closing best-effort response after failed SDK download.
        }
    }
}
