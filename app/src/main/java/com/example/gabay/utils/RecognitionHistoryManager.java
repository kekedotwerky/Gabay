package com.example.gabay.utils;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class RecognitionHistoryManager {

    private static final String PREF_NAME = "GabAI_History_Prefs";
    private static final String KEY_HISTORY = "history_json_array";
    private static RecognitionHistoryManager instance;

    public static class HistoryItem {
        public final String word;
        public final float confidence;
        public final String timestamp;
        public final String mode;
        public final long epochTime;

        public HistoryItem(String word, float confidence, String timestamp, String mode, long epochTime) {
            this.word = word;
            this.confidence = confidence;
            this.timestamp = timestamp;
            this.mode = mode;
            this.epochTime = epochTime;
        }

        public JSONObject toJsonObject() {
            JSONObject json = new JSONObject();
            try {
                json.put("word", word);
                json.put("confidence", (double) confidence);
                json.put("timestamp", timestamp);
                json.put("mode", mode);
                json.put("epochTime", epochTime);
            } catch (Exception ignored) {
            }
            return json;
        }

        public static HistoryItem fromJsonObject(JSONObject json) {
            try {
                String w = json.optString("word", "");
                float c = (float) json.optDouble("confidence", 0.85);
                String t = json.optString("timestamp", "");
                String m = json.optString("mode", "Basic Words");
                long et = json.optLong("epochTime", System.currentTimeMillis());
                return new HistoryItem(w, c, t, m, et);
            } catch (Exception e) {
                return null;
            }
        }
    }

    private final SharedPreferences preferences;
    private final List<HistoryItem> historyList = new ArrayList<>();

    private RecognitionHistoryManager(Context context) {
        preferences = context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        loadFromPreferences();
    }

    public static synchronized RecognitionHistoryManager getInstance(Context context) {
        if (instance == null) {
            instance = new RecognitionHistoryManager(context);
        }
        return instance;
    }

    private synchronized void loadFromPreferences() {
        historyList.clear();
        String jsonString = preferences.getString(KEY_HISTORY, "[]");
        try {
            JSONArray array = new JSONArray(jsonString);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                HistoryItem item = HistoryItem.fromJsonObject(obj);
                if (item != null) {
                    historyList.add(item);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private synchronized void saveToPreferences() {
        try {
            JSONArray array = new JSONArray();
            for (HistoryItem item : historyList) {
                array.put(item.toJsonObject());
            }
            preferences.edit().putString(KEY_HISTORY, array.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public synchronized void addHistoryItem(String word, float confidence, String mode) {
        if (word == null || word.trim().isEmpty() || word.equals("UNKNOWN") || word.startsWith("Capturing")) return;

        long now = System.currentTimeMillis();
        String timeStr = new SimpleDateFormat("hh:mm:ss a", Locale.US).format(new Date(now));

        // Prevent rapid duplicate additions within 2 seconds
        if (!historyList.isEmpty()) {
            HistoryItem last = historyList.get(0);
            if (last.word.equalsIgnoreCase(word) && (now - last.epochTime) < 2000) {
                return;
            }
        }

        historyList.add(0, new HistoryItem(word, confidence, timeStr, mode, now));
        if (historyList.size() > 100) {
            historyList.remove(historyList.size() - 1);
        }
        saveToPreferences();
    }

    public synchronized List<HistoryItem> getHistoryList() {
        return new ArrayList<>(historyList);
    }

    public synchronized String getFullSentence() {
        StringBuilder sb = new StringBuilder();
        for (int i = historyList.size() - 1; i >= 0; i--) {
            sb.append(historyList.get(i).word).append(" ");
        }
        return sb.toString().trim();
    }

    public synchronized void clearHistory() {
        historyList.clear();
        saveToPreferences();
    }
}
