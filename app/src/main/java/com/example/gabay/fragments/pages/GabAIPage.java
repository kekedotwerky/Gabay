package com.example.gabay.fragments.pages;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.media.Image;
import android.os.Bundle;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ExperimentalGetImage;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.example.gabay.R;
import com.example.gabay.activities.MainActivity;
import com.example.gabay.utils.LandmarkOverlayView;
import com.example.gabay.utils.RecognitionHistoryManager;
import com.example.gabay.viewmodels.ProgressViewModel;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;

import org.tensorflow.lite.Interpreter;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class GabAIPage extends Fragment {

    private static final String TAG = "GabAIPage";
    private static final int CAMERA_PERMISSION_REQUEST_CODE = 1001;

    // ------------------------------------------------------------------ views
    private PreviewView cameraPreview;
    private TextView predictionText, modelIndicatorText, instructionText, formedSentenceText, confidenceText;
    private TextView handStatusChip, cameraFacingChip, techStatsText, altPredictionChip1, altPredictionChip2;
    private ImageButton ttsButton, switchCameraButton, historyButton;
    private Button switchModelButton, addSpaceButton, clearSentenceButton, doneButton, addSentenceButton, deleteCharButton;
    private LandmarkOverlayView landmarkOverlay;

    // ------------------------------------------------------------- executors
    private ExecutorService cameraExecutor;
    private ExecutorService modelExecutor;
    private ProcessCameraProvider cameraProvider;
    private int currentLensFacing = CameraSelector.LENS_FACING_FRONT;

    // ---------------------------------------------------------- model state
    private final Object modelLock = new Object();
    private volatile int sessionId = 0;
    private volatile boolean modelsReady = false;
    private volatile int currentModelIndex = 0; // 0 = Basic Words, 1 = Alphabet, 2 = Numbers
    private int chapterNumber = 1;

    // ---------------------------------------------------------- text to speech
    private TextToSpeech textToSpeech;
    private boolean textToSpeechReady;
    private String lastSpokenText;
    private long lastSpokenTime;
    private static final long MIN_TIME_BETWEEN_SPEECH_MS = 1500L;
    private static final long REPEAT_SPEECH_MS = 4000L;

    // ---------------------------------------------------------- progress
    private ProgressViewModel progressViewModel;
    private final Set<String> recognizedNumbersSet = new HashSet<>();
    private final Set<String> recognizedAlphabetSet = new HashSet<>();
    private final Set<String> recognizedWordsSet = new HashSet<>();

    // ---------------------------------------------------------- sentence
    private final List<String> sentenceWordsList = new ArrayList<>();
    private volatile String lastDetectedLabel = null;
    private long lastAppendTime = 0L;
    private static final long WORD_DUPLICATE_WINDOW_MS = 6000L;
    private static final long LETTER_DUPLICATE_WINDOW_MS = 2500L;

    // ---------------------------------------------------------- history
    private String lastHistoryLabel = null;
    private long lastHistoryTime = 0L;
    private static final long HISTORY_COOLDOWN_MS = 2500L;

    // ---------------------------------------------------------- result display
    private volatile long resultHoldUntil = 0L;
    private static final long RESULT_HOLD_MS = 1500L;

    // ---------------------------------------------------------- MediaPipe
    private volatile HandLandmarker handLandmarker;

    // ---------------------------------------------------------- SENYAS Basic Words (Pure TFLite)
    private volatile Interpreter tfliteSenyasBasicWords;
    private volatile String[] senyasLabels;
    private final ArrayDeque<float[]> senyasFrameHistory = new ArrayDeque<>();
    private int senyasHandFrames = 0;
    private static final int SENYAS_SEQ_LEN = 30;
    private static final int SENYAS_FEATURE_DIM = 276;
    private static final int SENYAS_MIN_HAND_FRAMES = 6;
    private static final float SENYAS_CONFIDENCE_THRESHOLD = 0.65f;
    private static final int[][] SENYAS_BONE_PAIRS = {
            {0, 1}, {1, 2}, {2, 3}, {3, 4},
            {0, 5}, {5, 6}, {6, 7}, {7, 8},
            {0, 9}, {9, 10}, {10, 11}, {11, 12},
            {0, 13}, {13, 14}, {14, 15}, {15, 16},
            {0, 17}, {17, 18}, {18, 19}, {19, 20},
            {5, 9}, {9, 13}, {13, 17}
    };

    // ---------------------------------------------------------- Alphabet
    private volatile Interpreter tfliteFSLAlphabet;
    private static final int ALPHABET_CLASS_COUNT = 26;
    private static final float ALPHABET_CONFIDENCE_THRESHOLD = 0.60f;
    private static final int ALPHABET_SMOOTHING_FRAMES = 3;
    private static final boolean ALPHABET_MIRROR_FRONT_CAMERA = true;
    private static final String ALPHABET_LABELS_ASSET = "handsign_outputs/labels.txt";
    private static final String ALPHABET_MODEL_ASSET = "handsign_outputs/handsign_landmark_mlp.tflite";
    private static final String[] DEFAULT_ALPHABET_LABELS = {
            "A", "B", "C", "D", "E", "F", "G", "H", "I", "J",
            "K", "L", "M", "N", "O", "P", "Q", "R", "S", "T",
            "U", "V", "W", "X", "Y", "Z"
    };
    private volatile String[] FSL_alphabet_labels = DEFAULT_ALPHABET_LABELS.clone();
    private ByteBuffer alphabetInputBuffer;
    private final ArrayDeque<float[]> alphabetProbHistory = new ArrayDeque<>();

    // ---------------------------------------------------------- Numbers
    private volatile Interpreter tfliteNumbers10;
    private final String[] FSL_numbers10_labels = {"0", "1", "2", "3", "4", "5", "6", "7", "8", "9"};
    private static final float CONFIDENCE_THRESHOLD = 0.45f;
    private static final int STABILITY_WINDOW = 3;
    private static final int REQUIRED_MATCHES = 2;
    private final ArrayDeque<String> recentPredictions = new ArrayDeque<>();
    private int stabilityModelIndex = -1;

    // ---------------------------------------------------------- frame throttle
    private long lastAnalysisTime = 0;
    private static final long MIN_TIME_BETWEEN_FRAMES = 33;

    // =====================================================================
    //  Lifecycle
    // =====================================================================

    public static GabAIPage newInstance(int modelIndex, int chapterNumber) {
        GabAIPage page = new GabAIPage();
        Bundle args = new Bundle();
        args.putInt("model_index", modelIndex);
        args.putInt("chapter_number", chapterNumber);
        page.setArguments(args);
        return page;
    }

    public static GabAIPage newInstance(int modelIndex) {
        return newInstance(modelIndex, 1);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_gabai_page, container, false);

        if (getArguments() != null) {
            currentModelIndex = getArguments().getInt("model_index", 0);
            chapterNumber = getArguments().getInt("chapter_number", 1);
        }

        cameraPreview = root.findViewById(R.id.cameraPreview);
        predictionText = root.findViewById(R.id.predictionText);
        confidenceText = root.findViewById(R.id.confidenceText);
        modelIndicatorText = root.findViewById(R.id.modelIndicatorText);
        instructionText = root.findViewById(R.id.instructionText);
        landmarkOverlay = root.findViewById(R.id.landmarkOverlay);
        ttsButton = root.findViewById(R.id.ttsButton);
        switchModelButton = root.findViewById(R.id.switchModelButton);
        doneButton = root.findViewById(R.id.doneButton);
        switchCameraButton = root.findViewById(R.id.switchCameraButton);
        formedSentenceText = root.findViewById(R.id.formedSentenceText);
        addSpaceButton = root.findViewById(R.id.addSpaceButton);
        clearSentenceButton = root.findViewById(R.id.clearSentenceButton);
        handStatusChip = root.findViewById(R.id.handStatusChip);
        cameraFacingChip = root.findViewById(R.id.cameraFacingChip);
        techStatsText = root.findViewById(R.id.techStatsText);
        altPredictionChip1 = root.findViewById(R.id.altPredictionChip1);
        altPredictionChip2 = root.findViewById(R.id.altPredictionChip2);
        addSentenceButton = root.findViewById(R.id.addSentenceButton);
        deleteCharButton = root.findViewById(R.id.deleteCharButton);
        historyButton = root.findViewById(R.id.historyButton);

        cameraExecutor = Executors.newSingleThreadExecutor();
        modelExecutor = Executors.newSingleThreadExecutor();

        try {
            progressViewModel = new ViewModelProvider(requireActivity()).get(ProgressViewModel.class);
        } catch (Exception e) {
            Log.e(TAG, "Failed to initialize ProgressViewModel: " + e.getMessage());
        }

        if (addSpaceButton != null) {
            addSpaceButton.setOnClickListener(v -> {
                String label = lastDetectedLabel;
                if (isValidLabel(label)) {
                    appendToFormedSentence(label, true);
                } else if (getContext() != null) {
                    Toast.makeText(getContext(), "No detected word yet", Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (clearSentenceButton != null) {
            clearSentenceButton.setOnClickListener(v -> {
                clearFormedSentence();
                if (getContext() != null) {
                    Toast.makeText(getContext(), "Sentence cleared", Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (addSentenceButton != null) {
            addSentenceButton.setOnClickListener(v -> {
                String label = lastDetectedLabel;
                if (isValidLabel(label)) {
                    appendToFormedSentence(label, true);
                } else if (getContext() != null) {
                    Toast.makeText(getContext(), "No detected word yet", Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (deleteCharButton != null) {
            deleteCharButton.setOnClickListener(v -> deleteLastWordFromSentence());
        }

        if (historyButton != null) {
            historyButton.setOnClickListener(v -> {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).navigateToHistoryTab();
                }
            });
        }

        // Text to speech
        textToSpeech = new TextToSpeech(requireContext().getApplicationContext(), status -> {
            if (status == TextToSpeech.SUCCESS && textToSpeech != null) {
                int result = textToSpeech.setLanguage(Locale.US);
                textToSpeechReady = result != TextToSpeech.LANG_MISSING_DATA
                        && result != TextToSpeech.LANG_NOT_SUPPORTED;
            } else {
                textToSpeechReady = false;
            }
        });

        if (ttsButton != null) {
            ttsButton.setOnClickListener(v -> {
                String sentence = getFormedSentence();
                if (!sentence.isEmpty()) {
                    speakPrediction(sentence, true);
                } else if (isValidLabel(lastDetectedLabel)) {
                    speakPrediction(lastDetectedLabel, true);
                }
            });
        }

        if (switchModelButton != null) {
            switchModelButton.setOnClickListener(v -> switchToModel((currentModelIndex + 1) % 3));
        }
        if (doneButton != null) {
            doneButton.setOnClickListener(v -> {
                String sentence = getFormedSentence();
                String modeName = (currentModelIndex == 0) ? "Basic Words" : (currentModelIndex == 1) ? "Alphabet" : "Numbers";

                if (!sentence.isEmpty()) {
                    RecognitionHistoryManager.getInstance(requireContext()).addHistoryItem(sentence, 0.95f, modeName);
                } else if (isValidLabel(lastDetectedLabel)) {
                    RecognitionHistoryManager.getInstance(requireContext()).addHistoryItem(lastDetectedLabel, 0.90f, modeName);
                }

                if (progressViewModel != null) {
                    int maxLevels = progressViewModel.getMaxLevelsForChapter(chapterNumber);
                    progressViewModel.updateChapterProgress(chapterNumber, maxLevels);
                    progressViewModel.markChapterQuizCompleted(chapterNumber);
                    if (getContext() != null) {
                        Toast.makeText(getContext(), "Chapter " + chapterNumber + " completed! 100%", Toast.LENGTH_SHORT).show();
                    }
                }

                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).navigateToHistoryTab();
                } else {
                    if (getParentFragmentManager().getBackStackEntryCount() > 0) {
                        getParentFragmentManager().popBackStack();
                    }
                }
            });
        }
        if (switchCameraButton != null) {
            switchCameraButton.setOnClickListener(v -> switchCamera());
        }

        modelsReady = false;
        switchToModel(currentModelIndex);

        final Context appContext = requireContext().getApplicationContext();
        final int session = ++sessionId;
        modelExecutor.execute(() -> loadModels(appContext, session));

        return root;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (!checkCameraPermission()) {
            requestCameraPermission();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).hideBottomNav();
        }
        if (checkCameraPermission()) {
            startCamera();
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        stopCameraSafely();
    }

    @Override
    public void onStop() {
        super.onStop();
        stopCameraSafely();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();

        sessionId++;
        stopCameraSafely();

        shutdownAndAwait(cameraExecutor, 1500);
        cameraExecutor = null;
        if (modelExecutor != null) {
            modelExecutor.shutdownNow();
            modelExecutor = null;
        }

        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
            textToSpeech = null;
        }
        textToSpeechReady = false;
        lastSpokenText = null;

        releaseModels();

        cameraPreview = null;
        predictionText = null;
        confidenceText = null;
        modelIndicatorText = null;
        instructionText = null;
        formedSentenceText = null;
        landmarkOverlay = null;
        ttsButton = null;
        addSpaceButton = null;
        clearSentenceButton = null;
        switchModelButton = null;
        doneButton = null;
        switchCameraButton = null;
        handStatusChip = null;
        cameraFacingChip = null;
        techStatsText = null;
        altPredictionChip1 = null;
        altPredictionChip2 = null;
        addSentenceButton = null;
        deleteCharButton = null;
        historyButton = null;
    }

    private void shutdownAndAwait(@Nullable ExecutorService executor, long millis) {
        if (executor == null) return;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(millis, TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    // =====================================================================
    //  Permissions & Camera setup
    // =====================================================================

    private boolean checkCameraPermission() {
        Context ctx = getContext();
        return ctx != null && ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestCameraPermission() {
        requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION_REQUEST_CODE);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == CAMERA_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCamera();
            } else {
                if (getContext() != null) {
                    Toast.makeText(getContext(), "Camera permission required for sign recognition", Toast.LENGTH_LONG).show();
                }
            }
        }
    }

    private void startCamera() {
        final Context ctx = getContext();
        if (ctx == null || cameraPreview == null) return;

        final ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(ctx);
        future.addListener(() -> {
            try {
                if (!isAdded() || getView() == null || cameraPreview == null) return;
                final ExecutorService executor = cameraExecutor;
                if (executor == null || executor.isShutdown()) return;

                cameraProvider = future.get();

                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(cameraPreview.getSurfaceProvider());

                ImageAnalysis imageAnalysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build();
                imageAnalysis.setAnalyzer(executor, this::analyzeFrame);

                CameraSelector cameraSelector = new CameraSelector.Builder()
                        .requireLensFacing(currentLensFacing)
                        .build();

                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalysis);
                Log.d(TAG, "Camera started, lens facing: " + currentLensFacing);
            } catch (Exception e) {
                Log.e(TAG, "Camera binding failed", e);
                if (isAdded() && getContext() != null) {
                    Toast.makeText(getContext(), "Unable to start camera", Toast.LENGTH_SHORT).show();
                }
            }
        }, ContextCompat.getMainExecutor(ctx));
    }

    private void stopCameraSafely() {
        try {
            if (cameraProvider != null) {
                cameraProvider.unbindAll();
                Log.d(TAG, "Camera stopped safely");
            }
        } catch (Exception e) {
            Log.e(TAG, "Error unbinding camera: " + e.getMessage());
        }
    }

    private void switchCamera() {
        if (cameraProvider == null) {
            if (getContext() != null) {
                Toast.makeText(getContext(), "Camera not initialized", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        currentLensFacing = (currentLensFacing == CameraSelector.LENS_FACING_FRONT)
                ? CameraSelector.LENS_FACING_BACK
                : CameraSelector.LENS_FACING_FRONT;
        updateCameraFacingChip();
        resetDetectionState();
        startCamera();
    }

    private void updateCameraFacingChip() {
        if (cameraFacingChip != null) {
            if (currentLensFacing == CameraSelector.LENS_FACING_FRONT) {
                cameraFacingChip.setText("FRONT CAMERA");
            } else {
                cameraFacingChip.setText("BACK CAMERA");
            }
        }
    }

    // =====================================================================
    //  Model loading / releasing
    // =====================================================================

    private void loadModels(final Context ctx, final int session) {
        Interpreter.Options options = new Interpreter.Options();
        options.setNumThreads(4);

        Interpreter senyas = null;
        try {
            senyas = new Interpreter(loadModelFile(ctx, "senyas_model.tflite"), options);
            Log.d(TAG, "SENYAS Basic Words model loaded successfully");
        } catch (Throwable e) {
            Log.e(TAG, "Failed to load senyas_model.tflite: " + e.getMessage(), e);
        }

        String[] senyasLabelsList;
        try {
            senyasLabelsList = loadTextLabels(ctx, "senyas_labels.txt");
            Log.d(TAG, "Loaded " + senyasLabelsList.length + " labels from senyas_labels.txt");
        } catch (Throwable e) {
            Log.e(TAG, "Failed to load senyas_labels.txt: " + e.getMessage(), e);
            senyasLabelsList = new String[50];
            for (int i = 0; i < 50; i++) senyasLabelsList[i] = String.valueOf(i);
        }

        Interpreter alphabet = null;
        String alphabetError = null;
        final String alphabetAsset = findAlphabetModelAsset(ctx);
        try {
            alphabet = new Interpreter(loadModelFile(ctx, alphabetAsset), options);
        } catch (Throwable e) {
            Log.e(TAG, "Failed to load alphabet model: " + e.getMessage(), e);
            alphabetError = describeAlphabetLoadError(alphabetAsset, e);
        }

        Interpreter numbers = null;
        try {
            numbers = new Interpreter(loadModelFile(ctx, "fsl_numbers10_model.tflite"), options);
        } catch (Throwable e) {
            Log.e(TAG, "Failed to load fsl_numbers10_model.tflite: " + e.getMessage(), e);
        }

        final String[] aLabels = loadAlphabetLabels(ctx);
        final HandLandmarker hand = createHandLandmarker(ctx);

        synchronized (modelLock) {
            if (session != sessionId) {
                closeModels(senyas, alphabet, numbers, hand);
                return;
            }
            tfliteSenyasBasicWords = senyas;
            senyasLabels = senyasLabelsList;
            tfliteFSLAlphabet = alphabet;
            tfliteNumbers10 = numbers;
            FSL_alphabet_labels = aLabels;
            handLandmarker = hand;
            modelsReady = true;
        }

        final String alphabetErrorFinal = alphabetError;
        runOnUi(() -> {
            if (session != sessionId) return;
            switchToModel(currentModelIndex);
            if (alphabetErrorFinal != null && getContext() != null) {
                Toast.makeText(getContext(), "Alphabet model error: " + alphabetErrorFinal, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void releaseModels() {
        synchronized (modelLock) {
            modelsReady = false;
            closeModels(tfliteSenyasBasicWords, tfliteFSLAlphabet, tfliteNumbers10, handLandmarker);
            tfliteSenyasBasicWords = null;
            tfliteFSLAlphabet = null;
            tfliteNumbers10 = null;
            handLandmarker = null;
        }
    }

    private void closeModels(@Nullable Interpreter senyas, @Nullable Interpreter alphabet, @Nullable Interpreter numbers,
                             @Nullable HandLandmarker hand) {
        try { if (senyas != null) senyas.close(); } catch (Throwable ignored) { }
        try { if (alphabet != null) alphabet.close(); } catch (Throwable ignored) { }
        try { if (numbers != null) numbers.close(); } catch (Throwable ignored) { }
        try { if (hand != null) hand.close(); } catch (Throwable ignored) { }
    }

    @Nullable
    private HandLandmarker createHandLandmarker(Context ctx) {
        try {
            BaseOptions baseOptions = BaseOptions.builder().setModelAssetPath("handsign_outputs/hand_landmarker.task").build();
            HandLandmarker.HandLandmarkerOptions options = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setRunningMode(RunningMode.IMAGE)
                    .setNumHands(2)
                    .build();
            return HandLandmarker.createFromOptions(ctx, options);
        } catch (Throwable e) {
            Log.e(TAG, "Failed to initialize hand detector", e);
            return null;
        }
    }

    // =====================================================================
    //  Asset helpers
    // =====================================================================

    private static String findAlphabetModelAsset(Context ctx) {
        try {
            String[] assets = ctx.getAssets().list("handsign_outputs");
            if (assets != null) {
                for (String name : assets) {
                    if (name.startsWith("handsign_landmark_mlp") && name.endsWith(".tflite")) {
                        return "handsign_outputs/" + name;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not list alphabet assets", e);
        }
        return ALPHABET_MODEL_ASSET;
    }

    private static String describeAlphabetLoadError(String assetName, Throwable e) {
        String message = e.getMessage() != null ? e.getMessage() : e.getClass().getName();
        if (message.contains("version '12'") || message.contains("FULLY_CONNECTED")) {
            return "TensorFlow Lite library is too old. Use org.tensorflow:tensorflow-lite:2.17.0 or newer.";
        }
        if (message.contains("not a valid TensorFlow Lite model")) {
            return assetName + " is corrupted or is not a valid .tflite file.";
        }
        return message;
    }

    private static String[] loadTextLabels(Context ctx, String assetPath) throws IOException {
        try (InputStream is = ctx.getAssets().open(assetPath)) {
            String content = new String(readAllBytes(is), "UTF-8");
            String[] lines = content.split("\\r?\\n");
            List<String> result = new ArrayList<>();
            for (String line : lines) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
            return result.toArray(new String[0]);
        }
    }

    private static String[] loadAlphabetLabels(Context ctx) {
        try {
            return loadTextLabels(ctx, ALPHABET_LABELS_ASSET);
        } catch (Throwable e) {
            Log.w(TAG, "Could not load alphabet labels from " + ALPHABET_LABELS_ASSET + ", fallback used", e);
            return DEFAULT_ALPHABET_LABELS.clone();
        }
    }

    private static byte[] readAllBytes(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] data = new byte[8192];
        int count;
        while ((count = input.read(data)) != -1) {
            output.write(data, 0, count);
        }
        return output.toByteArray();
    }

    private static ByteBuffer loadModelFile(Context ctx, String assetName) throws IOException {
        try (InputStream is = ctx.getAssets().open(assetName)) {
            byte[] bytes = readAllBytes(is);
            ByteBuffer buffer = ByteBuffer.allocateDirect(bytes.length);
            buffer.order(ByteOrder.nativeOrder());
            buffer.put(bytes);
            buffer.rewind();
            return buffer;
        }
    }

    // =====================================================================
    //  Frame Analysis Routing
    // =====================================================================

    private void analyzeFrame(ImageProxy imageProxy) {
        long now = System.currentTimeMillis();
        if (!modelsReady || now - lastAnalysisTime < MIN_TIME_BETWEEN_FRAMES) {
            imageProxy.close();
            return;
        }
        lastAnalysisTime = now;

        switch (currentModelIndex) {
            case 0:
                analyzeBasicWordsSenyasFrame(imageProxy);
                break;
            case 1:
                analyzeAlphabetFrame(imageProxy);
                break;
            default:
                analyzeNumbersFrame(imageProxy);
                break;
        }
    }

    // ------------------------------------------------------------ Numbers
    private void analyzeNumbersFrame(ImageProxy imageProxy) {
        final int modelIndex = 2;
        final Interpreter model = tfliteNumbers10;
        final String[] labels = FSL_numbers10_labels;

        if (model == null) {
            showStatus("Numbers model error", "", modelIndex, true);
            imageProxy.close();
            return;
        }

        Bitmap bitmap = null;
        Bitmap rotatedBitmap = null;
        Bitmap detectionBitmap = null;
        MPImage mpImage = null;
        try {
            bitmap = toBitmap(imageProxy);
            if (bitmap == null) return;

            int rotationDegrees = imageProxy.getImageInfo().getRotationDegrees();
            rotatedBitmap = rotateBitmap(bitmap, rotationDegrees);
            mpImage = new BitmapImageBuilder(rotatedBitmap).build();

            List<NormalizedLandmark> handLandmarks = extractHandLandmarks(mpImage);
            if (handLandmarks != null) {
                updateOverlay(Collections.singletonList(handLandmarks), null);
            } else {
                updateOverlay(null, null);
            }

            detectionBitmap = cropHandRegion(rotatedBitmap, handLandmarks);
            if (detectionBitmap == null) {
                resetStabilityFilter();
                showStatus("Show hand", "", modelIndex, true);
                return;
            }

            ByteBuffer input = convertBitmapToByteBuffer(detectionBitmap, model, 0);
            float[][] output = new float[1][labels.length];
            model.run(input, output);

            int maxIdx = getMaxIndex(output[0]);
            float confidence = output[0][maxIdx];
            boolean confident = confidence >= CONFIDENCE_THRESHOLD;

            String candidate = confident ? labels[maxIdx] : "UNKNOWN";
            String stablePrediction = updateStabilityFilter(candidate, modelIndex);

            if (isValidLabel(stablePrediction) && confident) {
                onLabelAccepted(stablePrediction, confidence, modelIndex);
            } else {
                showStatus(confident ? candidate : "UNKNOWN",
                        String.format(Locale.US, "Confidence: %.1f%%", confidence * 100f), modelIndex, false);
            }
        } catch (Throwable e) {
            Log.e(TAG, "Numbers prediction failed", e);
            showStatus("Numbers model error", "", modelIndex, true);
        } finally {
            closeQuietly(mpImage);
            if (detectionBitmap != null && detectionBitmap != bitmap && !detectionBitmap.isRecycled()) {
                detectionBitmap.recycle();
            }
            if (rotatedBitmap != null && rotatedBitmap != bitmap && !rotatedBitmap.isRecycled()) {
                rotatedBitmap.recycle();
            }
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            imageProxy.close();
        }
    }

    private void resetStabilityFilter() {
        recentPredictions.clear();
        stabilityModelIndex = -1;
    }

    private String updateStabilityFilter(String prediction, int modelIndex) {
        if (stabilityModelIndex != modelIndex) {
            recentPredictions.clear();
            stabilityModelIndex = modelIndex;
        }

        recentPredictions.addLast(prediction);
        while (recentPredictions.size() > STABILITY_WINDOW) {
            recentPredictions.removeFirst();
        }

        if (recentPredictions.size() < STABILITY_WINDOW) {
            return "UNKNOWN";
        }

        int count = 0;
        for (String p : recentPredictions) {
            if (p.equals(prediction)) count++;
        }

        return (count >= REQUIRED_MATCHES) ? prediction : "UNKNOWN";
    }

    // ------------------------------------------------------------ Alphabet
    private void analyzeAlphabetFrame(ImageProxy imageProxy) {
        final int modelIndex = 1;
        final Interpreter model = tfliteFSLAlphabet;
        final String[] labels = FSL_alphabet_labels;

        if (model == null) {
            showStatus("Alphabet model error", "", modelIndex, true);
            imageProxy.close();
            return;
        }

        final HandLandmarker hand = handLandmarker;
        if (hand == null) {
            showStatus("Hand detector unavailable", "", modelIndex, true);
            imageProxy.close();
            return;
        }

        Bitmap bitmap = null;
        Bitmap rotatedBitmap = null;
        Bitmap detectionBitmap = null;
        MPImage mpImage = null;
        try {
            bitmap = toBitmap(imageProxy);
            if (bitmap == null) return;

            int rotationDegrees = imageProxy.getImageInfo().getRotationDegrees();
            rotatedBitmap = rotateBitmap(bitmap, rotationDegrees);
            mpImage = new BitmapImageBuilder(rotatedBitmap).build();

            HandLandmarkerResult handResult = hand.detect(mpImage);
            List<NormalizedLandmark> handLandmarks = null;
            if (handResult != null && !handResult.landmarks().isEmpty()) {
                handLandmarks = handResult.landmarks().get(0);
            }

            List<List<NormalizedLandmark>> overlayHands = null;
            if (handLandmarks != null) {
                overlayHands = Collections.singletonList(handLandmarks);
            }
            updateOverlay(overlayHands, null);

            if (handLandmarks == null || handLandmarks.size() < 21) {
                clearAlphabetHistory();
                showStatus("Show your hand", "", modelIndex, true);
                return;
            }

            float wristX = handLandmarks.get(0).x();
            float wristY = handLandmarks.get(0).y();
            float wristZ = handLandmarks.get(0).z();

            float maxDist = 0.0001f;
            float[] relCoords = new float[63];

            boolean isFrontCamera = currentLensFacing == CameraSelector.LENS_FACING_FRONT;
            boolean mirrorX = ALPHABET_MIRROR_FRONT_CAMERA && isFrontCamera;

            for (int i = 0; i < 21; i++) {
                NormalizedLandmark lm = handLandmarks.get(i);
                float dx = lm.x() - wristX;
                if (mirrorX) dx = -dx;
                float dy = lm.y() - wristY;
                float dz = lm.z() - wristZ;

                relCoords[i * 3] = dx;
                relCoords[i * 3 + 1] = dy;
                relCoords[i * 3 + 2] = dz;

                float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (dist > maxDist) maxDist = dist;
            }

            if (alphabetInputBuffer == null) {
                alphabetInputBuffer = ByteBuffer.allocateDirect(4 * 63);
                alphabetInputBuffer.order(ByteOrder.nativeOrder());
            }
            alphabetInputBuffer.clear();

            for (float v : relCoords) {
                alphabetInputBuffer.putFloat(v / maxDist);
            }
            alphabetInputBuffer.rewind();

            float[][] output = new float[1][labels.length];
            model.run(alphabetInputBuffer, output);

            float[] smoothed = smoothAlphabetProbabilities(output[0]);
            int maxIdx = getMaxIndex(smoothed);
            float confidence = smoothed[maxIdx];

            if (confidence < ALPHABET_CONFIDENCE_THRESHOLD) {
                showStatus("UNKNOWN (Unspecified)", "", modelIndex, true);
            } else {
                onLabelAccepted(labels[maxIdx], confidence, modelIndex);
            }
        } catch (Throwable e) {
            Log.e(TAG, "Alphabet prediction failed", e);
            showStatus("Alphabet error", "", modelIndex, true);
        } finally {
            closeQuietly(mpImage);
            if (detectionBitmap != null && detectionBitmap != bitmap && !detectionBitmap.isRecycled()) {
                detectionBitmap.recycle();
            }
            if (rotatedBitmap != null && rotatedBitmap != bitmap && !rotatedBitmap.isRecycled()) {
                rotatedBitmap.recycle();
            }
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            imageProxy.close();
        }
    }

    private void clearAlphabetHistory() {
        synchronized (alphabetProbHistory) {
            alphabetProbHistory.clear();
        }
    }

    private float[] smoothAlphabetProbabilities(float[] latest) {
        synchronized (alphabetProbHistory) {
            alphabetProbHistory.addLast(latest.clone());
            while (alphabetProbHistory.size() > ALPHABET_SMOOTHING_FRAMES) {
                alphabetProbHistory.removeFirst();
            }
            float[] smoothed = new float[latest.length];
            int count = alphabetProbHistory.size();
            for (float[] probs : alphabetProbHistory) {
                for (int i = 0; i < probs.length; i++) smoothed[i] += probs[i];
            }
            for (int i = 0; i < smoothed.length; i++) smoothed[i] /= count;
            return smoothed;
        }
    }

    // ------------------------------------------------------------ Basic Words (SENYAS TFLite)
    private void analyzeBasicWordsSenyasFrame(ImageProxy imageProxy) {
        final int modelIndex = 0;
        final Interpreter model = tfliteSenyasBasicWords;
        final String[] labels = senyasLabels;

        if (model == null || labels == null || labels.length == 0) {
            imageProxy.close();
            showStatus("Basic Words model error", "", modelIndex, true);
            return;
        }

        final HandLandmarker hand = handLandmarker;
        if (hand == null) {
            imageProxy.close();
            showStatus("Hand detector unavailable", "", modelIndex, true);
            return;
        }

        Bitmap bitmap = null;
        Bitmap rotatedBitmap = null;
        MPImage mpImage = null;
        try {
            bitmap = toBitmap(imageProxy);
            if (bitmap == null) return;

            rotatedBitmap = rotateBitmap(bitmap, imageProxy.getImageInfo().getRotationDegrees());
            mpImage = new BitmapImageBuilder(rotatedBitmap).build();

            List<List<NormalizedLandmark>> handLmsList = null;
            try {
                HandLandmarkerResult handResult = hand.detect(mpImage);
                if (handResult != null && !handResult.landmarks().isEmpty()) {
                    handLmsList = handResult.landmarks();
                }
            } catch (Throwable e) {
                Log.e(TAG, "Hand detection error: " + e.getMessage());
            }

            updateOverlay(handLmsList, null);

            boolean handVisible = handLmsList != null && !handLmsList.isEmpty();
            float[] frameFeatures = extractSenyasFrameFeatures(handLmsList);

            int size = 0;
            ByteBuffer inputBuffer = null;

            synchronized (senyasFrameHistory) {
                if (senyasFrameHistory.isEmpty() && !handVisible) {
                    showStatus("Show your hands", "Waiting for a sign...", modelIndex, false);
                    return;
                }

                senyasFrameHistory.addLast(frameFeatures);
                if (handVisible) senyasHandFrames++;

                size = senyasFrameHistory.size();
                if (size < SENYAS_SEQ_LEN) {
                    showStatus(String.format(Locale.US, "Capturing %d / %d", size, SENYAS_SEQ_LEN),
                            "Hold sign steady...", modelIndex, false);
                    return;
                }

                if (senyasHandFrames < SENYAS_MIN_HAND_FRAMES) {
                    senyasFrameHistory.clear();
                    senyasHandFrames = 0;
                    showStatus("Hands not detected", "Try the sign again", modelIndex, true);
                    return;
                }

                inputBuffer = ByteBuffer.allocateDirect(1 * SENYAS_SEQ_LEN * SENYAS_FEATURE_DIM * 4);
                inputBuffer.order(ByteOrder.nativeOrder());
                for (float[] frame : senyasFrameHistory) {
                    for (float val : frame) {
                        inputBuffer.putFloat(val);
                    }
                }
                inputBuffer.rewind();

                senyasFrameHistory.clear();
                senyasHandFrames = 0;
            }

            if (inputBuffer == null) return;

            float[][] output = new float[1][labels.length];
            model.run(inputBuffer, output);

            float[] probs = output[0];
            int bestIdx = 0;
            float confidence = probs[0];

            for (int i = 1; i < probs.length; i++) {
                if (probs[i] > confidence) {
                    confidence = probs[i];
                    bestIdx = i;
                }
            }

            updateAlternativePredictionChips(probs, labels, bestIdx);

            if (confidence >= SENYAS_CONFIDENCE_THRESHOLD) {
                onLabelAccepted(labels[bestIdx], confidence, modelIndex);
            } else {
                showStatus(
                        "Hold your sign steady...",
                        String.format(Locale.US, "Confidence: %.0f%%", confidence * 100f),
                        modelIndex,
                        true
                );
            }
        } catch (Throwable e) {
            Log.e(TAG, "SENYAS Basic Words analysis failed", e);
            showStatus("Basic Words error", "", modelIndex, true);
        } finally {
            closeQuietly(mpImage);
            if (rotatedBitmap != null && rotatedBitmap != bitmap && !rotatedBitmap.isRecycled()) {
                rotatedBitmap.recycle();
            }
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            imageProxy.close();
        }
    }

    private void updateAlternativePredictionChips(float[] probs, String[] labels, int bestIdx) {
        if (probs == null || labels == null || probs.length < 3) return;

        int alt1 = -1, alt2 = -1;
        float max1 = -1f, max2 = -1f;

        for (int i = 0; i < probs.length; i++) {
            if (i == bestIdx) continue;
            if (probs[i] > max1) {
                max2 = max1;
                alt2 = alt1;
                max1 = probs[i];
                alt1 = i;
            } else if (probs[i] > max2) {
                max2 = probs[i];
                alt2 = i;
            }
        }

        final int idx1 = alt1;
        final float score1 = max1;
        final int idx2 = alt2;
        final float score2 = max2;

        runOnUi(() -> {
            if (altPredictionChip1 != null && idx1 >= 0 && idx1 < labels.length) {
                altPredictionChip1.setText(String.format(Locale.US, "%s (%.1f%%)", labels[idx1], score1 * 100f));
                altPredictionChip1.setVisibility(View.VISIBLE);
            }
            if (altPredictionChip2 != null && idx2 >= 0 && idx2 < labels.length) {
                altPredictionChip2.setText(String.format(Locale.US, "%s (%.1f%%)", labels[idx2], score2 * 100f));
                altPredictionChip2.setVisibility(View.VISIBLE);
            }
        });
    }

    private float[] extractSenyasFrameFeatures(@Nullable List<List<NormalizedLandmark>> handLandmarksList) {
        float[] features = new float[SENYAS_FEATURE_DIM];

        if (handLandmarksList == null || handLandmarksList.isEmpty()) {
            return features;
        }

        List<NormalizedLandmark> leftHand = null;
        List<NormalizedLandmark> rightHand = null;

        if (handLandmarksList.size() == 1) {
            List<NormalizedLandmark> h = handLandmarksList.get(0);
            if (h != null && !h.isEmpty()) {
                float wristX = h.get(0).x();
                if (wristX < 0.5f) {
                    leftHand = h;
                } else {
                    rightHand = h;
                }
            }
        } else if (handLandmarksList.size() >= 2) {
            List<NormalizedLandmark> h0 = handLandmarksList.get(0);
            List<NormalizedLandmark> h1 = handLandmarksList.get(1);
            if (h0 != null && !h0.isEmpty() && h1 != null && !h1.isEmpty()) {
                if (h0.get(0).x() < h1.get(0).x()) {
                    leftHand = h0;
                    rightHand = h1;
                } else {
                    leftHand = h1;
                    rightHand = h0;
                }
            }
        }

        if (leftHand != null && leftHand.size() >= 21) {
            populateHandFeatures(leftHand, features, 0);
        }
        if (rightHand != null && rightHand.size() >= 21) {
            populateHandFeatures(rightHand, features, 138);
        }

        return features;
    }

    private void populateHandFeatures(List<NormalizedLandmark> hand, float[] out, int offset) {
        NormalizedLandmark wrist = hand.get(0);
        float wx = wrist.x();
        float wy = wrist.y();
        float wz = wrist.z();

        for (int i = 0; i < 21; i++) {
            NormalizedLandmark lm = hand.get(i);
            out[offset + i * 3] = lm.x() - wx;
            out[offset + i * 3 + 1] = lm.y() - wy;
            out[offset + i * 3 + 2] = lm.z() - wz;
        }

        out[offset + 63] = wx;
        out[offset + 64] = wy;
        out[offset + 65] = wz;

        NormalizedLandmark indexMcp = hand.get(5);
        NormalizedLandmark pinkyMcp = hand.get(17);

        float v1x = indexMcp.x() - wx;
        float v1y = indexMcp.y() - wy;
        float v1z = indexMcp.z() - wz;

        float v2x = pinkyMcp.x() - wx;
        float v2y = pinkyMcp.y() - wy;
        float v2z = pinkyMcp.z() - wz;

        float nx = v1y * v2z - v1z * v2y;
        float ny = v1z * v2x - v1x * v2z;
        float nz = v1x * v2y - v1y * v2x;

        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len > 1e-6f) {
            nx /= len;
            ny /= len;
            nz /= len;
        } else {
            nx = 0f; ny = 0f; nz = 0f;
        }

        out[offset + 66] = nx;
        out[offset + 67] = ny;
        out[offset + 68] = nz;

        for (int p = 0; p < SENYAS_BONE_PAIRS.length; p++) {
            int idxA = SENYAS_BONE_PAIRS[p][0];
            int idxB = SENYAS_BONE_PAIRS[p][1];

            NormalizedLandmark gA = hand.get(idxA);
            NormalizedLandmark gB = hand.get(idxB);

            out[offset + 69 + p * 3] = gB.x() - gA.x();
            out[offset + 69 + p * 3 + 1] = gB.y() - gA.y();
            out[offset + 69 + p * 3 + 2] = gB.z() - gA.z();
        }
    }

    private void closeQuietly(@Nullable MPImage image) {
        if (image == null) return;
        try {
            image.close();
        } catch (Exception ignored) {
        }
    }

    // =====================================================================
    //  Image & Landmark utilities
    // =====================================================================

    @Nullable
    private List<NormalizedLandmark> extractHandLandmarks(MPImage mpImage) {
        final HandLandmarker hand = handLandmarker;
        if (hand == null) return null;
        try {
            HandLandmarkerResult result = hand.detect(mpImage);
            if (result != null && !result.landmarks().isEmpty()) {
                return result.landmarks().get(0);
            }
        } catch (Throwable e) {
            Log.e(TAG, "extractHandLandmarks failed", e);
        }
        return null;
    }

    @Nullable
    private Bitmap cropHandRegion(Bitmap bitmap, @Nullable List<NormalizedLandmark> landmarks) {
        if (landmarks == null || landmarks.isEmpty() || bitmap == null) return null;
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();

        float minX = 1f, minY = 1f, maxX = 0f, maxY = 0f;
        for (NormalizedLandmark lm : landmarks) {
            if (lm.x() < minX) minX = lm.x();
            if (lm.y() < minY) minY = lm.y();
            if (lm.x() > maxX) maxX = lm.x();
            if (lm.y() > maxY) maxY = lm.y();
        }

        int padding = 20;
        int left = Math.max(0, (int) (minX * width) - padding);
        int top = Math.max(0, (int) (minY * height) - padding);
        int right = Math.min(width, (int) (maxX * width) + padding);
        int bottom = Math.min(height, (int) (maxY * height) + padding);

        int cropW = right - left;
        int cropH = bottom - top;
        if (cropW <= 0 || cropH <= 0) return null;

        return Bitmap.createBitmap(bitmap, left, top, cropW, cropH);
    }

    private ByteBuffer convertBitmapToByteBuffer(Bitmap bitmap, Interpreter model, int rotationDegrees) {
        int inputSize = 224;
        try {
            int[] inputShape = model.getInputTensor(0).shape();
            if (inputShape.length >= 3) {
                inputSize = inputShape[1];
            }
        } catch (Exception ignored) {
        }

        Bitmap resized = Bitmap.createScaledBitmap(bitmap, inputSize, inputSize, true);
        ByteBuffer byteBuffer = ByteBuffer.allocateDirect(4 * inputSize * inputSize * 3);
        byteBuffer.order(ByteOrder.nativeOrder());

        int[] intValues = new int[inputSize * inputSize];
        resized.getPixels(intValues, 0, resized.getWidth(), 0, 0, resized.getWidth(), resized.getHeight());

        for (int pixel : intValues) {
            float r = ((pixel >> 16) & 0xFF) / 255.0f;
            float g = ((pixel >> 8) & 0xFF) / 255.0f;
            float b = (pixel & 0xFF) / 255.0f;
            byteBuffer.putFloat(r);
            byteBuffer.putFloat(g);
            byteBuffer.putFloat(b);
        }

        if (resized != bitmap) resized.recycle();
        byteBuffer.rewind();
        return byteBuffer;
    }

    @ExperimentalGetImage
    private Bitmap toBitmap(ImageProxy imageProxy) {
        Image image = imageProxy.getImage();
        if (image == null) return null;
        try {
            if (image.getFormat() == ImageFormat.YUV_420_888) { // NV21/YUV_420_888
                return yuv420ToBitmap(imageProxy);
            }
            Image.Plane[] planes = image.getPlanes();
            ByteBuffer buffer = planes[0].getBuffer().duplicate();
            int width = imageProxy.getWidth();
            int height = imageProxy.getHeight();

            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            buffer.rewind();
            bitmap.copyPixelsFromBuffer(buffer);
            return bitmap;
        } catch (Exception e) {
            Log.e(TAG, "toBitmap failed", e);
            return null;
        }
    }

    private Bitmap yuv420ToBitmap(ImageProxy imageProxy) {
        Image image = imageProxy.getImage();
        if (image == null) return null;
        byte[] nv21 = yuv420ToNv21(image);
        YuvImage yuvImage = new YuvImage(nv21, ImageFormat.NV21, imageProxy.getWidth(), imageProxy.getHeight(), null);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        yuvImage.compressToJpeg(new Rect(0, 0, imageProxy.getWidth(), imageProxy.getHeight()), 100, out);
        byte[] imageBytes = out.toByteArray();
        return BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length);
    }

    private byte[] yuv420ToNv21(Image image) {
        Image.Plane yPlane = image.getPlanes()[0];
        Image.Plane uPlane = image.getPlanes()[1];
        Image.Plane vPlane = image.getPlanes()[2];

        ByteBuffer yBuffer = yPlane.getBuffer();
        ByteBuffer uBuffer = uPlane.getBuffer();
        ByteBuffer vBuffer = vPlane.getBuffer();

        int ySize = yBuffer.remaining();
        int uSize = uBuffer.remaining();
        int vSize = vBuffer.remaining();

        byte[] nv21 = new byte[ySize + (image.getWidth() * image.getHeight() / 2)];
        yBuffer.get(nv21, 0, ySize);

        int uvIndex = ySize;
        int rowStride = vPlane.getRowStride();
        int pixelStride = vPlane.getPixelStride();
        int width = image.getWidth();
        int height = image.getHeight();

        for (int row = 0; row < height / 2; row++) {
            for (int col = 0; col < width / 2; col++) {
                int vIndex = row * rowStride + col * pixelStride;
                int uIndex = row * uPlane.getRowStride() + col * uPlane.getPixelStride();
                if (vIndex < vSize) {
                    nv21[uvIndex++] = vBuffer.get(vIndex);
                }
                if (uIndex < uSize) {
                    nv21[uvIndex++] = uBuffer.get(uIndex);
                }
            }
        }
        return nv21;
    }

    private Bitmap rotateBitmap(Bitmap bitmap, int rotationDegrees) {
        if (rotationDegrees == 0 || bitmap == null) return bitmap;
        Matrix matrix = new Matrix();
        matrix.postRotate(rotationDegrees);
        if (currentLensFacing == CameraSelector.LENS_FACING_FRONT) {
            matrix.postScale(-1f, 1f, bitmap.getWidth() / 2f, bitmap.getHeight() / 2f);
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
    }

    private int getMaxIndex(float[] array) {
        if (array == null || array.length == 0) return 0;
        int maxIdx = 0;
        for (int i = 1; i < array.length; i++) {
            if (array[i] > array[maxIdx]) maxIdx = i;
        }
        return maxIdx;
    }

    // =====================================================================
    //  UI helpers
    // =====================================================================

    private void runOnUi(Runnable action) {
        Activity activity = getActivity();
        if (activity == null || !isAdded()) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            activity.runOnUiThread(action);
        }
    }

    private void updateHandStatus(boolean handDetected) {
        runOnUi(() -> {
            if (handStatusChip != null) {
                if (handDetected) {
                    handStatusChip.setText("HAND DETECTED");
                    handStatusChip.setBackgroundResource(R.drawable.bg_chip_hand_detected);
                    handStatusChip.setTextColor(android.graphics.Color.parseColor("#34D399"));
                } else {
                    handStatusChip.setText("NO HAND");
                    handStatusChip.setBackgroundResource(R.drawable.bg_chip_no_hand);
                    handStatusChip.setTextColor(android.graphics.Color.parseColor("#10B981"));
                }
            }
        });
    }

    private void updateOverlay(@Nullable final List<List<NormalizedLandmark>> hands,
                               @Nullable final List<NormalizedLandmark> pose) {
        // Frame is already mirrored/rotated in rotateBitmap() for front camera.
        final boolean mirror = false;
        final boolean handDetected = hands != null && !hands.isEmpty();
        runOnUi(() -> {
            if (landmarkOverlay != null) {
                landmarkOverlay.setLandmarks(hands, pose, mirror);
            }
            updateHandStatus(handDetected);
        });
    }

    private void showStatus(final String main, final String confidence, final int modelIndex, final boolean force) {
        runOnUi(() -> {
            if (currentModelIndex != modelIndex) return;
            if (!force && System.currentTimeMillis() < resultHoldUntil) return;
            if (predictionText != null) {
                predictionText.setText(main);
                predictionText.setVisibility(View.VISIBLE);
            }
            if (confidenceText != null) {
                confidenceText.setText(confidence.isEmpty() ? "0%" : confidence);
            }
        });
    }

    private void onLabelAccepted(final String label, final float confidence, final int modelIndex) {
        runOnUi(() -> {
            if (currentModelIndex != modelIndex || !isValidLabel(label)) return;

            resultHoldUntil = System.currentTimeMillis() + RESULT_HOLD_MS;
            lastDetectedLabel = label;

            if (predictionText != null) {
                predictionText.setText(label);
                predictionText.setVisibility(View.VISIBLE);
            }
            if (confidenceText != null) {
                confidenceText.setText(String.format(Locale.US, "%.0f%%", confidence * 100f));
            }

            addRecognitionHistoryItem(label, confidence);
            speakPrediction(label, false);
        });
    }

    private boolean isValidLabel(@Nullable String label) {
        if (label == null) return false;
        String t = label.trim();
        return !t.isEmpty() && !t.equals("...") && !t.equalsIgnoreCase("UNKNOWN");
    }

    private synchronized void speakPrediction(@Nullable String text, boolean force) {
        if (!isValidLabel(text)) return;
        if (textToSpeech == null || !textToSpeechReady) return;

        final String normalized = text.trim();
        long now = System.currentTimeMillis();

        if (!force) {
            if (now - lastSpokenTime < MIN_TIME_BETWEEN_SPEECH_MS) return;
            if (normalized.equalsIgnoreCase(lastSpokenText) && now - lastSpokenTime < REPEAT_SPEECH_MS) return;
        }

        lastSpokenText = normalized;
        lastSpokenTime = now;
        try {
            textToSpeech.speak(normalized, TextToSpeech.QUEUE_FLUSH, null, "gabai_tts");
        } catch (Exception e) {
            Log.e(TAG, "TTS failed", e);
        }
    }

    private void addRecognitionHistoryItem(String word, float confidence) {
        if (getContext() == null || !isValidLabel(word)) return;

        long now = System.currentTimeMillis();
        boolean sameRecent = word.equalsIgnoreCase(lastHistoryLabel) && now - lastHistoryTime < HISTORY_COOLDOWN_MS;
        if (sameRecent) return;

        lastHistoryLabel = word;
        lastHistoryTime = now;

        String modeName = (currentModelIndex == 0) ? "Basic Words" : (currentModelIndex == 1) ? "Alphabet" : "Numbers";
        RecognitionHistoryManager.getInstance(getContext()).addHistoryItem(word, confidence, modeName);
        appendToFormedSentence(word, false);
        updatePracticeProgress(word);
    }

    private void appendToFormedSentence(@Nullable String word, boolean force) {
        if (!isValidLabel(word)) return;

        synchronized (sentenceWordsList) {
            String cleanWord = word.trim().toUpperCase(Locale.US);
            long now = System.currentTimeMillis();

            if (!force && !sentenceWordsList.isEmpty()) {
                String last = sentenceWordsList.get(sentenceWordsList.size() - 1);
                long window = (currentModelIndex == 0) ? WORD_DUPLICATE_WINDOW_MS : LETTER_DUPLICATE_WINDOW_MS;
                if (last.equals(cleanWord) && now - lastAppendTime < window) {
                    lastAppendTime = now;
                    return;
                }
            }
            sentenceWordsList.add(cleanWord);
            lastAppendTime = now;
        }
        updateSentenceDisplay();
    }

    private void updateSentenceDisplay() {
        runOnUi(() -> {
            if (formedSentenceText == null) return;
            String sentence = getFormedSentence();
            if (sentence.isEmpty()) {
                formedSentenceText.setText("");
                formedSentenceText.setHint("Detected words connect here...");
            } else {
                formedSentenceText.setText(sentence);
            }
        });
    }

    private String getFormedSentence() {
        synchronized (sentenceWordsList) {
            StringBuilder sb = new StringBuilder();
            for (String w : sentenceWordsList) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(w);
            }
            return sb.toString();
        }
    }

    private void clearFormedSentence() {
        synchronized (sentenceWordsList) {
            sentenceWordsList.clear();
            lastAppendTime = 0L;
        }
        updateSentenceDisplay();
    }

    private void deleteLastWordFromSentence() {
        synchronized (sentenceWordsList) {
            if (!sentenceWordsList.isEmpty()) {
                sentenceWordsList.remove(sentenceWordsList.size() - 1);
            }
        }
        updateSentenceDisplay();
    }

    private void updatePracticeProgress(String word) {
        if (progressViewModel == null || !isValidLabel(word)) return;

        try {
            int targetChapter = (chapterNumber >= 1 && chapterNumber <= 5) ? chapterNumber : 1;

            boolean counts = false;
            if (currentModelIndex == 2) {
                counts = word.matches("[0-9]");
                if (counts) recognizedNumbersSet.add(word);
            } else if (currentModelIndex == 1) {
                counts = word.length() == 1 && Character.isLetter(word.charAt(0));
                if (counts) recognizedAlphabetSet.add(word.toUpperCase(Locale.US));
            } else {
                counts = true;
                recognizedWordsSet.add(word.toUpperCase(Locale.US));
            }

            if (counts) {
                int totalRecognized = 0;
                if (currentModelIndex == 2) totalRecognized = recognizedNumbersSet.size();
                else if (currentModelIndex == 1) totalRecognized = recognizedAlphabetSet.size();
                else totalRecognized = recognizedWordsSet.size();

                int currentProgress = progressViewModel.getChapterProgress(targetChapter);
                if (totalRecognized > currentProgress) {
                    progressViewModel.updateChapterProgress(targetChapter, totalRecognized);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error updating practice progress: " + e.getMessage());
        }
    }

    private void resetDetectionState() {
        recentPredictions.clear();
        stabilityModelIndex = -1;
        alphabetProbHistory.clear();
        synchronized (senyasFrameHistory) {
            senyasFrameHistory.clear();
            senyasHandFrames = 0;
        }
        lastSpokenText = null;
        lastSpokenTime = 0;
        resultHoldUntil = 0L;
        lastAnalysisTime = 0;
    }

    private void switchToModel(int modelIndex) {
        int idx = ((modelIndex % 3) + 3) % 3;
        currentModelIndex = idx;
        resetDetectionState();
        lastDetectedLabel = null;
        updateOverlay(null, null);

        switch (idx) {
            case 0:
                if (modelIndicatorText != null) modelIndicatorText.setText("Basic Words Mode");
                if (instructionText != null) instructionText.setText("Place your hands in view and perform a basic sign");
                if (switchModelButton != null) switchModelButton.setText("Switch model to Alphabet");
                if (techStatsText != null) techStatsText.setText("Sequence Buffer: 30 Frames | Latency: 2.08 ms | Threshold: >65%");
                break;
            case 1:
                if (modelIndicatorText != null) modelIndicatorText.setText("Alphabet Mode");
                if (instructionText != null) instructionText.setText("Place your hand in the center box and show a letter (A-Z)");
                if (switchModelButton != null) switchModelButton.setText("Switch model to Numbers");
                if (techStatsText != null) techStatsText.setText("Smoothing: 3 Frames | Threshold: >60%");
                break;
            default:
                if (modelIndicatorText != null) modelIndicatorText.setText("Numbers Mode");
                if (instructionText != null) instructionText.setText("Place your hand in the center box and show a number (0-9)");
                if (switchModelButton != null) switchModelButton.setText("Switch model to Basic Words");
                if (techStatsText != null) techStatsText.setText("Stability Window: 3 Frames | Threshold: >45%");
                break;
        }

        if (predictionText != null) {
            if (!modelsReady) {
                predictionText.setText("Loading models...");
            } else if (idx == 0 && tfliteSenyasBasicWords == null) {
                predictionText.setText("Basic Words error");
            } else if (idx == 1 && tfliteFSLAlphabet == null) {
                predictionText.setText("Alphabet error");
            } else if (idx == 2 && tfliteNumbers10 == null) {
                predictionText.setText("Numbers error");
            } else {
                predictionText.setText("Show hand sign...");
            }
        }
        if (confidenceText != null) confidenceText.setText("0%");
    }
}
