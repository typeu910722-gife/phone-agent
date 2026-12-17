package com.yz.phoneagent;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** 可替換的大腦：每個名稱對應一組 端點 / 模型 / 金鑰，存在 SharedPreferences。 */
final class Brain {
    static final String[] NAMES = {"nvidia", "grok", "gpt", "claude"};
    static final String[] LABELS = {"NVIDIA", "Grok", "GPT", "Claude"};

    static String label(String b) {
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(b)) return LABELS[i];
        return b;
    }

    static String defUrl(String b) {
        switch (b) {
            case "grok": return "https://api.x.ai/v1";
            case "gpt": return "https://api.openai.com/v1";
            case "claude": return "https://api.anthropic.com/v1";
            default: return "https://integrate.api.nvidia.com/v1";
        }
    }

    static String defModel(String b) {
        switch (b) {
            case "grok": return "grok-4";
            case "gpt": return "gpt-4o-mini";
            case "claude": return "claude-haiku-5-5";
            default: return "qwen/qwen4-35b-a3b";
        }
    }

    static String url(SharedPreferences p, String b) { return p.getString("url_" + b, defUrl(b)); }
    static String model(SharedPreferences p, String b) { return p.getString("model_" + b, defModel(b)); }
    static String key(SharedPreferences p, String b) { return p.getString("key_" + b, ""); }

    static String chat(SharedPreferences p, String brain, String system, String user) throws Exception {
        String base = url(p, brain).replaceAll("/+$", "");
        String key = key(p, brain);
        if (key.isEmpty()) throw new IOException("還沒設定「" + brain + "」的 API 金鑰");
        JSONObject body = new JSONObject();
        body.put("model", model(p, brain));
        body.put("max_tokens", 700);
        if (base.contains("anthropic.com")) {
            body.put("system", system);
            body.put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", user)));
            String out = post(base + "/messages", body.toString(),
                    new String[]{"x-api-key", key, "anthropic-version", "2023-06-01"});
            JSONArray parts = new JSONObject(out).getJSONArray("content");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) sb.append(parts.getJSONObject(i).optString("text", ""));
            return sb.toString();
        }
        body.put("temperature", 0.2);
        body.put("messages", new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", system))
                .put(new JSONObject().put("role", "user").put("content", user)));
        String out = post(base + "/chat/completions", body.toString(), new String[]{"Authorization", "Bearer " + key});
        return new JSONObject(out).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "");
    }

    private static String[] auth(String base, String key) {
        return base.contains("anthropic.com") ? new String[]{"x-api-key", key, "anthropic-version", "2023-06-01"}
                : new String[]{"Authorization", "Bearer " + key};
    }

    /** 端點上可用的模型名稱。 */
    static java.util.List<String> models(SharedPreferences p, String brain) throws Exception {
        String base = url(p, brain).replaceAll("/+$", "");
        JSONArray data = new JSONObject(post(base + "/models", null, auth(base, key(p, brain)))).getJSONArray("data");
        java.util.List<String> out = new java.util.ArrayList<>();
        for (int i = 0; i < data.length(); i++) out.add(data.getJSONObject(i).optString("id"));
        java.util.Collections.sort(out);
        return out;
    }

    /** 連線診斷：先列模型，再送一句話。回傳給人看的結果。 */
    static String test(SharedPreferences p, String brain) {
        String base = url(p, brain).replaceAll("/+$", ""), model = model(p, brain);
        StringBuilder sb = new StringBuilder("端點：" + base + "\n模型：" + model + "\n金鑰：" + (key(p, brain).isEmpty() ? "未填" : "已填（" + key(p, brain).length() + " 字元）") + "\n\n");
        try {
            java.util.List<String> m = models(p, brain);
            sb.append("① 列出模型：成功，共 ").append(m.size()).append(" 個；清單中").append(m.contains(model) ? "有" : "沒有").append("這個模型\n");
        } catch (Exception e) { sb.append("① 列出模型：失敗 — ").append(e.getMessage()).append("\n"); }
        try {
            String r = chat(p, brain, "你是助理。", "請只回「收到」兩個字。");
            sb.append("② 對話：成功 — ").append(r.length() > 60 ? r.substring(0, 60) : r);
        } catch (Exception e) { sb.append("② 對話：失敗 — ").append(e.getMessage()); }
        return sb.toString();
    }

    private static String post(String url, String json, String[] headers) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(90000);
            for (int i = 0; i + 1 < headers.length; i += 2) c.setRequestProperty(headers[i], headers[i + 1]);
            if (json != null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream o = c.getOutputStream()) { o.write(json.getBytes("UTF-8")); }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            if (in != null) {
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) buf.write(b, 0, n);
                in.close();
            }
            String text = buf.toString("UTF-8");
            if (code >= 400) throw new IOException("HTTP " + code + "：" + (text.length() > 200 ? text.substring(0, 200) : text));
            return text;
        } finally {
            c.disconnect();
        }
    }

    private Brain() {}
}
