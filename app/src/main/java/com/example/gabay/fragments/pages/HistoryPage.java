package com.example.gabay.fragments.pages;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.example.gabay.R;
import com.example.gabay.utils.RecognitionHistoryManager;

import java.util.List;
import java.util.Locale;

public class HistoryPage extends Fragment {

    private TextView fullSentenceText;
    private TextView logListText;
    private Button speakAllBtn;
    private Button copyTextBtn;
    private Button clearAllBtn;

    private TextToSpeech textToSpeech;
    private boolean ttsReady = false;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_history_page, container, false);

        fullSentenceText = view.findViewById(R.id.historyFullSentenceText);
        logListText = view.findViewById(R.id.historyLogListText);
        speakAllBtn = view.findViewById(R.id.historySpeakAllBtn);
        copyTextBtn = view.findViewById(R.id.historyCopyTextBtn);
        clearAllBtn = view.findViewById(R.id.historyClearAllBtn);

        textToSpeech = new TextToSpeech(getContext(), status -> {
            if (status == TextToSpeech.SUCCESS && textToSpeech != null) {
                textToSpeech.setLanguage(Locale.US);
                ttsReady = true;
            }
        });

        if (speakAllBtn != null) {
            speakAllBtn.setOnClickListener(v -> speakSentence());
        }

        if (copyTextBtn != null) {
            copyTextBtn.setOnClickListener(v -> copySentenceToClipboard());
        }

        if (clearAllBtn != null) {
            clearAllBtn.setOnClickListener(v -> clearHistory());
        }

        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        loadHistoryData();
    }

    private void loadHistoryData() {
        if (getContext() == null) return;
        RecognitionHistoryManager manager = RecognitionHistoryManager.getInstance(getContext());
        List<RecognitionHistoryManager.HistoryItem> list = manager.getHistoryList();
        String fullSentence = manager.getFullSentence();

        if (fullSentenceText != null) {
            if (fullSentence.isEmpty()) {
                fullSentenceText.setText("No signs detected yet");
            } else {
                fullSentenceText.setText(fullSentence);
            }
        }

        if (logListText != null) {
            if (list.isEmpty()) {
                logListText.setText("No history logs available.");
            } else {
                StringBuilder details = new StringBuilder();
                for (RecognitionHistoryManager.HistoryItem item : list) {
                    details.append("• ").append(item.word)
                            .append(String.format(Locale.US, " (%.0f%%)", item.confidence * 100f))
                            .append(" - ").append(item.mode)
                            .append(" [").append(item.timestamp).append("]\n");
                }
                logListText.setText(details.toString().trim());
            }
        }
    }

    private void speakSentence() {
        if (getContext() == null) return;
        String sentence = RecognitionHistoryManager.getInstance(getContext()).getFullSentence();
        if (sentence.isEmpty()) {
            Toast.makeText(getContext(), "No words to speak", Toast.LENGTH_SHORT).show();
            return;
        }

        if (ttsReady && textToSpeech != null) {
            textToSpeech.speak(sentence, TextToSpeech.QUEUE_FLUSH, null, null);
        } else {
            Toast.makeText(getContext(), sentence, Toast.LENGTH_SHORT).show();
        }
    }

    private void copySentenceToClipboard() {
        if (getContext() == null) return;
        String sentence = RecognitionHistoryManager.getInstance(getContext()).getFullSentence();
        if (sentence.isEmpty()) {
            Toast.makeText(getContext(), "No text to copy", Toast.LENGTH_SHORT).show();
            return;
        }

        ClipboardManager clipboard = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newPlainText("Recognized Sentence", sentence);
        if (clipboard != null) {
            clipboard.setPrimaryClip(clip);
            Toast.makeText(getContext(), "Sentence copied to clipboard!", Toast.LENGTH_SHORT).show();
        }
    }

    private void clearHistory() {
        if (getContext() == null) return;
        RecognitionHistoryManager.getInstance(getContext()).clearHistory();
        loadHistoryData();
        Toast.makeText(getContext(), "History cleared!", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
        }
    }
}
