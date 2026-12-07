package com.gupdate.app;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import org.json.JSONObject;

/**
 * GitHub REST 的最小客户端：带号、带版本头、限流额度回填。
 *
 * <p>原本这一坨长在 {@code ForkPane} 里，和列表渲染、卡片布局混在一起。它其实不认识界面，
 * 只认识 HTTP，所以单独拿出来——以后想在别的页面调 GitHub 也不必再复制一份。
 *
 * <p>读完 body **不 disconnect**：连接还给 keep-alive 池，对比九个仓库不用握九次手。
 */
final class ForkApi {

    static final String BASE = "https://api.github.com";

    /** 每次响应都把 X-RateLimit-Remaining 报回去，界面拿它显示"剩余额度"。 */
    interface Rate {
        void onRemaining(int left);
    }

    private ForkApi() {
    }

    /** GET 一个路径。capBytes > 0 时最多读这么多字节，用来给大响应封顶。 */
    static String raw(String token, String path, int capBytes, Rate sink) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(BASE + path).openConnection();
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("User-Agent", "G-Update-Android");
        connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        int code = connection.getResponseCode();
        reportRate(connection, sink);
        InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String body = in == null ? "" : read(in, capBytes);
        if (code != 200) throw new Exception("HTTP " + code + " " + clip(message(body), 90));
        return body;
    }

    /** POST 一个路径，返回 body。200/201/202/204 都算成功（dispatch 会回 204）。 */
    static String call(String token, String method, String path, String payload, Rate sink)
            throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(BASE + path).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(25000);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("User-Agent", "G-Update-Android");
        connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        connection.setDoOutput(true);
        byte[] data = payload == null ? new byte[0] : payload.getBytes("UTF-8");
        connection.setFixedLengthStreamingMode(data.length);
        OutputStream out = connection.getOutputStream();
        out.write(data);
        out.close();
        int code = connection.getResponseCode();
        reportRate(connection, sink);
        InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String body = in == null ? "" : read(in, 0);
        if (code != 200 && code != 201 && code != 202 && code != 204) {
            throw new Exception("HTTP " + code + " " + clip(message(body), 110)
                    + (code == 403 ? "（scope 要 repo + workflow）" : ""));
        }
        return body;
    }

    /** token 上带了哪些 scope，读 /user 的响应头即可，不额外花额度。 */
    static String scopes(String token) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(BASE + "/user").openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "G-Update-Android");
            int code = connection.getResponseCode();
            String value = connection.getHeaderField("X-OAuth-Scopes");
            if (code != 200 || value == null) return "";
            return value.trim();
        } catch (Throwable ignored) {
            return "";
        } finally {
            try {
                if (connection != null) connection.disconnect();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void reportRate(HttpURLConnection connection, Rate sink) {
        if (sink == null) return;
        String remain = connection.getHeaderField("X-RateLimit-Remaining");
        if (remain == null) return;
        try {
            sink.onRemaining(Integer.parseInt(remain.trim()));
        } catch (Throwable ignored) {
        }
    }

    /** GitHub 的错误正文是 {"message": "..."}，抠不出就退回原文前 80 字。 */
    static String message(String body) {
        try {
            return new JSONObject(body).optString("message", clip(body, 80));
        } catch (Throwable error) {
            return clip(body, 80);
        }
    }

    static String clip(String text, int max) {
        if (text == null) return "";
        String flat = text.replace('\n', ' ').trim();
        return flat.length() <= max ? flat : flat.substring(0, max) + "…";
    }

    static String read(InputStream in, int cap) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int total = 0;
        try {
            int got;
            while ((got = in.read(chunk)) > 0) {
                if (cap > 0 && total + got > cap) {
                    buffer.write(chunk, 0, Math.max(0, cap - total));
                    break;
                }
                buffer.write(chunk, 0, got);
                total += got;
            }
        } finally {
            in.close();
        }
        return buffer.toString("UTF-8");
    }
}