package dev.local.predict;

import org.json.*;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;

final class Decision {
    static final String[] MODES = {"仅本地", "仅对比（桌面保持本地）", "混合排序", "决策模型"};
    static final String[] CATEGORIES = {"游戏","音频","视频","图片","社交","新闻","地图","效率","无障碍"};

    static String request(List<Predictor.Event> events, int[] candidates,
                          int[] categories, long now) throws JSONException {
        JSONObject state = new JSONObject();
        JSONArray apps = new JSONArray(), recent = new JSONArray(), questions = new JSONArray();
        for (int i = 0; i < candidates.length; i++) {
            int count = 0;
            long last = -1;
            for (Predictor.Event event : events) {
                if (event.app == candidates[i]) {
                    count++;
                    last = Math.max(0, (now - event.time) / 60000);
                }
            }
            int category = categories[i];
            String id = "app" + i;
            apps.put(new JSONObject().put("编号", id).put("类别",
                    category >= 0 && category < CATEGORIES.length ? CATEGORIES[category] : "其他")
                    .put("样本次数", count).put("距上次打开分钟", last));
            questions.put(new JSONObject().put("type", "predicate").put("name", id)
                    .put("instructions", "根据候选顺序、频次和最近切换，用户接下来最可能打开的是 " + id + " 吗？"));
        }
        for (int j = Math.max(0, events.size()-6); j < events.size(); j++) {
            String id = "其他";
            for (int i = 0; i < candidates.length; i++)
                if (events.get(j).app == candidates[i]) id = "app" + i;
            recent.put(id);
        }
        state.put("本地候选按可能性降序", apps).put("最近切换从旧到新", recent);
        return new JSONObject().put("model", "decision").put("input", state.toString())
                .put("questions", questions).toString();
    }

    static double[] parse(String body, int n) throws JSONException {
        JSONArray answers = new JSONObject(body).getJSONArray("answers");
        if (answers.length() != n) throw new JSONException("count");
        double[] scores = new double[n];
        Arrays.fill(scores, -1);
        for (int i = 0; i < n; i++) {
            JSONObject answer = answers.getJSONObject(i);
            String name = answer.getString("name");
            if (!"predicate".equals(answer.getString("type")) || !name.matches("app[0-9]"))
                throw new JSONException("question");
            int index = name.charAt(3) - '0';
            Object p = answer.get("probability");
            if (index >= n || scores[index] >= 0 || !(p instanceof Number))
                throw new JSONException("probability");
            double score = ((Number)p).doubleValue();
            if (!(score >= 0 && score <= 1)) throw new JSONException("range");
            scores[index] = score;
        }
        return scores;
    }

    static <T> List<T> rank(List<T> apps, double[] scores, boolean mix) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < apps.size(); i++) order.add(i);
        order.sort((a,b) -> Double.compare(scores[b], scores[a]));
        if (mix) {
            // Average ranks instead of assuming independent predicate scores sum to one.
            int[] sum = new int[apps.size()];
            for (int i = 0; i < order.size(); i++) sum[order.get(i)] = i + order.get(i);
            Collections.sort(order);
            order.sort(Comparator.comparingInt(i -> sum[i]));
        }
        List<T> result = new ArrayList<>();
        for (int i : order.subList(0, Math.min(4, order.size()))) result.add(apps.get(i));
        return result;
    }

    static double[] call(String key, String payload, int n) throws Exception {
        HttpsURLConnection http = (HttpsURLConnection)
                new URL("https://api.llm.ustc.edu.cn/v1/decisions").openConnection();
        try {
            http.setInstanceFollowRedirects(false);
            http.setConnectTimeout(2000);
            http.setReadTimeout(3500);
            http.setRequestMethod("POST");
            http.setRequestProperty("Content-Type", "application/json");
            http.setRequestProperty("Authorization", "Bearer " + key);
            http.setDoOutput(true);
            byte[] data = payload.getBytes(StandardCharsets.UTF_8);
            http.setFixedLengthStreamingMode(data.length);
            try (OutputStream out = http.getOutputStream()) { out.write(data); }
            int code = http.getResponseCode();
            if (code != 200) throw new Status(code);
            try (InputStream in = http.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int read;
                while ((read = in.read(buf)) != -1) {
                    if (bytes.size()+read > 65536) throw new IOException();
                    bytes.write(buf, 0, read);
                }
                return parse(bytes.toString("UTF-8"), n);
            }
        } finally { http.disconnect(); }
    }

    static final class Status extends IOException {
        final int code;
        Status(int code) { this.code = code; }
    }

    static String error(Exception e) {
        if (e instanceof Status) return "平台返回 HTTP " + ((Status)e).code;
        if (e instanceof JSONException) return "返回格式不匹配";
        if (e instanceof IOException) return "网络异常或超时";
        return "请重新配置密钥";
    }
}
