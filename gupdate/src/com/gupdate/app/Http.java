package com.gupdate.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Minimal blocking GET used by one-off calls (StarList) that live outside the checker. */
final class Http {

    /** Body plus whether the Link header advertises another page. */
    static final class Response {
        final String body;
        final boolean hasNext;

        Response(String body, boolean hasNext) {
            this.body = body;
            this.hasNext = hasNext;
        }
    }

    private Http() {
    }

    /** Downloads a release asset into memory, capped, following GitHub's CDN redirect. */
    static byte[] download(String url, String token, long maxBytes) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(60000);
        connection.setRequestProperty("Accept", "application/octet-stream");
        connection.setRequestProperty("User-Agent", "KeiUpdate");
        if (token != null && !token.isEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer " + token.trim());
        }
        try {
            int code = connection.getResponseCode();
            if (code != 200) {
                throw new IOException(code == 403 ? "下载被限流" : "下载失败 HTTP " + code);
            }
            long length = connection.getContentLengthLong();
            if (length > maxBytes) {
                throw new IOException("安装包 " + (length / 1024 / 1024) + " MB，超过上限");
            }
            InputStream input = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[32768];
            int read;
            long total = 0;
            try {
                while ((read = input.read(chunk)) > 0) {
                    total += read;
                    if (total > maxBytes) throw new IOException("安装包超过上限");
                    buffer.write(chunk, 0, read);
                }
            } finally {
                input.close();
            }
            return buffer.toByteArray();
        } finally {
            connection.disconnect();
        }
    }

    static String get(String url, String token) throws IOException {
        return getResponse(url, token, "application/vnd.github+json").body;
    }

    static Response getWeb(String url, String token) throws IOException {
        return getResponse(url, token, "text/html,application/xhtml+xml");
    }

    static Response getResponse(String url, String token, String accept) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("Accept", accept);
        connection.setRequestProperty("User-Agent", "KeiUpdate");
        if (token != null && !token.isEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer " + token.trim());
        }
        try {
            int code = connection.getResponseCode();
            if (code != 200) {
                throw new IOException(code == 401
                        ? "token 无效或已过期"
                        : code == 403 ? "GitHub 限流或权限不足" : "HTTP " + code);
            }
            InputStream input = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            try {
                while ((read = input.read(chunk)) > 0) {
                    buffer.write(chunk, 0, read);
                    if (buffer.size() > 8 * 1024 * 1024) throw new IOException("响应过大");
                }
            } finally {
                input.close();
            }
            String link = connection.getHeaderField("Link");
            boolean hasNext = link != null && link.toLowerCase().contains("rel=\"next\"");
            return new Response(new String(buffer.toByteArray(), StandardCharsets.UTF_8), hasNext);
        } finally {
            connection.disconnect();
        }
    }
}