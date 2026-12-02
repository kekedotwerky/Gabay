package com.example.gabay.fragments.pages;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageInfo;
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
import androidx.annotation.OptIn;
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
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker;
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker;
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult;

import org.json.JSONArray;
import org.json.JSONObject;
import org.pytorch.IValue;
import org.pytorch.LiteModuleLoader;
import org.pytorch.Module;
import org.pytorch.Tensor;
import org.tensorflow.lite.DataType;
import org.tensorflow.lite.Interpreter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
    private ImageButton ttsButton, switchCameraButton;
    private Button switchModelButton, addSpaceButton, clearSentenceButton, doneButton;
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
    private volatile PoseLandmarker poseLandmarker;
    private volatile HandLandmarker handLandmarker;
    private volatile FaceLandmarker faceLandmarker;

    // ---------------------------------------------------------- Conformer (Basic Words)
    private volatile Module conformerModule;
    private volatile String[] conformerLabels;
    private final ArrayDeque<float[]> conformerFrameHistory = new ArrayDeque<>();
    private int conformerHandFrames = 0;
    private static final int CONFORMER_FRAME_COUNT = 32;
    private static final int CONFORMER_RAW_FEATURE_COUNT = 267;
    private static final int CONFORMER_IN_FEATURE_COUNT = 534;
    private static final int CONFORMER_MIN_HAND_FRAMES = 8;
    private static final float CONFORMER_CONFIDENCE_THRESHOLD = 0.25f;

    private static final int[] FACE_KEY_IDX = {
            1, 4, 33, 61, 133, 145, 159, 263, 291, 362, 374, 386,
            0, 13, 14, 17, 78, 308, 46, 52, 53, 65, 70, 276, 282, 283, 295, 300,
            10, 152, 234, 454, 93, 323, 168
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
    private static final long MIN_TIME_BETWEEN_FRAMES = 100;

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

        cameraExecutor = Executors.newSingleThreadExecutor();
        modelExecutor = Executors.newSingleThreadExecutor();

        try {
            progressViewModel = new ViewModelProvider(requireActivity()).get(ProgressViewModel.class);
        } catch (Exception e) {
            Log.e(TAG, "Failed to initialize ProgressViewModel: " + e.getMessage());
        }

        // Manual "add current word" button (always allowed, even for duplicates e.g. LL)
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

        // Default mode, then load heavy models in the background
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
        if (getArguments() != null) {
            int modelIdx = getArguments().getInt("model_index", -1);
            if (modelIdx != -1) {
                currentModelIndex = modelIdx;
                if (modelsReady) {
                    switchToModel(modelIdx);
                }
            }
        }
        if (checkCameraPermission()) {
            startCamera();
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).showBottomNav();
        }
        if (textToSpeech != null) {
            textToSpeech.stop();
        }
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

        sessionId++; // cancels any model loading that is still running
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
    //  Permissions & camera
    // =====================================================================

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == CAMERA_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCamera();
            } else if (getContext() != null) {
                Toast.makeText(getContext(), "Camera permission is required for AI sign detection", Toast.LENGTH_LONG).show();
            }
        }
    }

    private boolean checkCameraPermission() {
        if (getContext() == null) return false;
        return ContextCompat.checkSelfPermission(getContext(), Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestCameraPermission() {
        requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION_REQUEST_CODE);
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
        resetDetectionState();
        startCamera();
    }

    // =====================================================================
    //  Model loading / releasing
    // =====================================================================

    private void loadModels(final Context ctx, final int session) {
        Module conformer = null;
        try {
            conformer = LiteModuleLoader.load(assetFilePath(ctx, "asl_citizen_150_model.ptl"));
            Log.d(TAG, "PyTorch Conformer model loaded");
        } catch (Throwable e) {
            Log.e(TAG, "Failed to load asl_citizen_150_model.ptl: " + e.getMessage(), e);
        }

        String[] cLabels;
        try {
            cLabels = loadConformerLabels(ctx, "labels.json");
            Log.d(TAG, "Loaded " + cLabels.length + " labels from labels.json");
        } catch (Throwable e) {
            Log.e(TAG, "Failed to load labels.json: " + e.getMessage(), e);
            cLabels = new String[150];
            Arrays.fill(cLabels, "UNKNOWN");
        }

        Interpreter.Options options = new Interpreter.Options();
        options.setNumThreads(4);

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
        final PoseLandmarker pose = createPoseLandmarker(ctx);
        final FaceLandmarker face = createFaceLandmarker(ctx);

        synchronized (modelLock) {
            if (session != sessionId) {
                // Fragment view was destroyed while loading
                closeModels(conformer, alphabet, numbers, hand, pose, face);
                return;
            }
            conformerModule = conformer;
            conformerLabels = cLabels;
            tfliteFSLAlphabet = alphabet;
            tfliteNumbers10 = numbers;
            FSL_alphabet_labels = aLabels;
            handLandmarker = hand;
            poseLandmarker = pose;
            faceLandmarker = face;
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
            closeModels(conformerModule, tfliteFSLAlphabet, tfliteNumbers10,
                    handLandmarker, poseLandmarker, faceLandmarker);
            conformerModule = null;
            tfliteFSLAlphabet = null;
            tfliteNumbers10 = null;
            handLandmarker = null;
            poseLandmarker = null;
            faceLandmarker = null;
        }
    }

    private void closeModels(@Nullable Module conformer, @Nullable Interpreter alphabet, @Nullable Interpreter numbers,
                             @Nullable HandLandmarker hand, @Nullable PoseLandmarker pose, @Nullable FaceLandmarker face) {
        try { if (conformer != null) conformer.destroy(); } catch (Throwable ignored) { }
        try { if (alphabet != null) alphabet.close(); } catch (Throwable ignored) { }
        try { if (numbers != null) numbers.close(); } catch (Throwable ignored) { }
        try { if (hand != null) hand.close(); } catch (Throwable ignored) { }
        try { if (pose != null) pose.close(); } catch (Throwable ignored) { }
        try { if (face != null) face.close(); } catch (Throwable ignored) { }
    }

    @Nullable
    private HandLandmarker createHandLandmarker(Context ctx) {
        try {
            BaseOptions baseOptions = BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build();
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

    @Nullable
    private PoseLandmarker createPoseLandmarker(Context ctx) {
        try {
            BaseOptions baseOptions = BaseOptions.builder().setModelAssetPath("pose_landmarker_lite.task").build();
            PoseLandmarker.PoseLandmarkerOptions options = PoseLandmarker.PoseLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setRunningMode(RunningMode.IMAGE)
                    .build();
            return PoseLandmarker.createFromOptions(ctx, options);
        } catch (Throwable e) {
            Log.e(TAG, "Failed to initialize pose landmarker", e);
            return null;
        }
    }

    @Nullable
    private FaceLandmarker createFaceLandmarker(Context ctx) {
        try {
            BaseOptions baseOptions = BaseOptions.builder().setModelAssetPath("face_landmarker.task").build();
            FaceLandmarker.FaceLandmarkerOptions options = FaceLandmarker.FaceLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setRunningMode(RunningMode.IMAGE)
                    .setNumFaces(1)
                    .build();
            return FaceLandmarker.createFromOptions(ctx, options);
        } catch (Throwable e) {
            Log.e(TAG, "Failed to initialize face landmarker", e);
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

    private static byte[] readAllBytes(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] data = new byte[8192];
        int count;
        while ((count = input.read(data)) != -1) {
            output.write(data, 0, count);
        }
        return output.toByteArray();
    }

    private static String[] loadTextLabels(Context ctx, String assetPath) throws IOException {
        try (InputStream input = ctx.getAssets().open(assetPath)) {
            String content = new String(readAllBytes(input), "UTF-8");
            List<String> list = new ArrayList<>();
            for (String line : content.split("\\r?\\n")) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty()) list.add(trimmed);
            }
            return list.toArray(new String[0]);
        }
    }

    private static String[] loadAlphabetLabels(Context ctx) {
        try {
            String[] loaded = loadTextLabels(ctx, ALPHABET_LABELS_ASSET);
            if (loaded.length == ALPHABET_CLASS_COUNT) return loaded;
        } catch (Exception e) {
            Log.w(TAG, "Could not read " + ALPHABET_LABELS_ASSET + ". Using default A-Z.", e);
        }
        return DEFAULT_ALPHABET_LABELS.clone();
    }

    private static String[] loadConformerLabels(Context ctx, String fileName) throws IOException {
        try (InputStream input = ctx.getAssets().open(fileName)) {
            JSONObject jsonObject = new JSONObject(new String(readAllBytes(input), "UTF-8"));
            JSONArray jsonArray = jsonObject.getJSONArray("labels");
            String[] labels = new String[jsonArray.length()];
            for (int i = 0; i < jsonArray.length(); i++) {
                labels[i] = jsonArray.getString(i).trim();
            }
            if (labels.length == 0) throw new IOException("labels.json has no labels");
            if (labels.length != 150) {
                Log.w(TAG, "Expected 150 labels, found " + labels.length);
            }
            return labels;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Could not load Conformer labels: " + e.getMessage(), e);
        }
    }

    private static ByteBuffer loadModelFile(Context ctx, String assetName) throws IOException {
        try (AssetFileDescriptor fd = ctx.getAssets().openFd(assetName);
             FileInputStream stream = new FileInputStream(fd.getFileDescriptor());
             FileChannel channel = stream.getChannel()) {
            return channel.map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getDeclaredLength());
        } catch (IOException compressedAsset) {
            // Asset is compressed inside the APK, so read it fully into a direct buffer
            try (InputStream input = ctx.getAssets().open(assetName)) {
                byte[] bytes = readAllBytes(input);
                ByteBuffer buffer = ByteBuffer.allocateDirect(bytes.length);
                buffer.order(ByteOrder.nativeOrder());
                buffer.put(bytes);
                buffer.rewind();
                return buffer;
            }
        }
    }

    private static String assetFilePath(Context context, String assetName) throws IOException {
        File file = new File(context.getFilesDir(), assetName);
        boolean upToDate = file.exists() && file.length() > 0;
        if (upToDate) {
            try {
                PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
                if (file.lastModified() < info.lastUpdateTime) {
                    upToDate = false; // app was updated, copy the new model
                }
            } catch (Exception ignored) {
            }
        }
        if (upToDate) return file.getAbsolutePath();

        try (InputStream is = context.getAssets().open(assetName);
             OutputStream os = new FileOutputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = is.read(buffer)) != -1) {
                os.write(buffer, 0, read);
            }
            os.flush();
        }
        return file.getAbsolutePath();
    }

    // =====================================================================
    //  Image conversion helpers
    // =====================================================================

    @OptIn(markerClass = ExperimentalGetImage.class)
    @Nullable
    private Bitmap toBitmap(ImageProxy imageProxy) {
        Image image = imageProxy.getImage();
        if (image == null) return null;

        int width = image.getWidth();
        int height = image.getHeight();
        Image.Plane[] planes = image.getPlanes();

        if (planes.length == 1) {
            ByteBuffer buffer = planes[0].getBuffer().duplicate();
            int rowStride = planes[0].getRowStride();
            int pixelStride = planes[0].getPixelStride();

            // Fast path: tightly packed RGBA
            if (pixelStride == 4 && rowStride == width * 4) {
                buffer.rewind();
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                bitmap.copyPixelsFromBuffer(buffer);
                return bitmap;
            }

            if (pixelStride < 3) return null;
            int[] pixels = new int[width * height];
            int base = buffer.position();
            for (int row = 0; row < height; row++) {
                int rowOffset = base + row * rowStride;
                for (int col = 0; col < width; col++) {
                    int index = rowOffset + col * pixelStride;
                    int r = buffer.get(index) & 0xFF;
                    int g = buffer.get(index + 1) & 0xFF;
                    int b = buffer.get(index + 2) & 0xFF;
                    int a = pixelStride >= 4 ? (buffer.get(index + 3) & 0xFF) : 0xFF;
                    pixels[row * width + col] = (a << 24) | (r << 16) | (g << 8) | b;
                }
            }
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
            return bitmap;
        }

        if (planes.length < 3) {
            Log.e(TAG, "Camera image has fewer than 3 planes");
            return null;
        }

        ByteBuffer yBuffer = planes[0].getBuffer().duplicate();
        ByteBuffer uBuffer = planes[1].getBuffer().duplicate();
        ByteBuffer vBuffer = planes[2].getBuffer().duplicate();
        int yRowStride = planes[0].getRowStride();
        int yPixelStride = planes[0].getPixelStride();
        int uRowStride = planes[1].getRowStride();
        int uPixelStride = planes[1].getPixelStride();
        int vRowStride = planes[2].getRowStride();
        int vPixelStride = planes[2].getPixelStride();

        byte[] nv21 = new byte[width * height * 3 / 2];
        int outputIndex = 0;
        for (int row = 0; row < height; row++) {
            for (int col = 0; col < width; col++) {
                nv21[outputIndex++] = yBuffer.get(row * yRowStride + col * yPixelStride);
            }
        }
        for (int row = 0; row < height / 2; row++) {
            for (int col = 0; col < width / 2; col++) {
                nv21[outputIndex++] = vBuffer.get(row * vRowStride + col * vPixelStride);
                nv21[outputIndex++] = uBuffer.get(row * uRowStride + col * uPixelStride);
            }
        }

        YuvImage yuvImage = new YuvImage(nv21, ImageFormat.NV21, width, height, null);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        yuvImage.compressToJpeg(new Rect(0, 0, width, height), 90, out);
        byte[] imageBytes = out.toByteArray();
        return BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length);
    }

    private Bitmap rotateBitmap(Bitmap source, int rotationDegrees) {
        if (source == null || rotationDegrees == 0) return source;
        Matrix matrix = new Matrix();
        matrix.postRotate(rotationDegrees);
        return Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, true);
    }

    private ByteBuffer convertBitmapToByteBuffer(Bitmap bitmap, Interpreter model, int rotationDegrees) {
        Bitmap processedBitmap = rotateBitmap(bitmap, rotationDegrees);

        int[] shape = model.getInputTensor(0).shape();
        boolean isNchw = shape.length == 4 && shape[1] == 3 && shape[2] > 3 && shape[3] > 3;
        int inputSize = isNchw ? shape[2] : shape[1];
        int channels = isNchw ? shape[1] : 3;
        Bitmap resizedBitmap = Bitmap.createScaledBitmap(processedBitmap, inputSize, inputSize, true);

        int[] intValues = new int[inputSize * inputSize];
        resizedBitmap.getPixels(intValues, 0, resizedBitmap.getWidth(), 0, 0,
                resizedBitmap.getWidth(), resizedBitmap.getHeight());

        DataType dataType = model.getInputTensor(0).dataType();
        boolean isFloat = (dataType == DataType.FLOAT32);
        int bytesPerValue = isFloat ? 4 : 1;

        ByteBuffer byteBuffer = ByteBuffer.allocateDirect(bytesPerValue * inputSize * inputSize * channels);
        byteBuffer.order(ByteOrder.nativeOrder());

        if (isNchw) {
            for (int channel = 0; channel < channels; channel++) {
                for (int pixelValue : intValues) {
                    int value = channel == 0 ? ((pixelValue >> 16) & 0xFF)
                            : channel == 1 ? ((pixelValue >> 8) & 0xFF)
                            : (pixelValue & 0xFF);
                    if (isFloat) {
                        byteBuffer.putFloat(value / 255.0f);
                    } else {
                        byteBuffer.put((byte) value);
                    }
                }
            }
        } else {
            for (int pixelValue : intValues) {
                int r = (pixelValue >> 16) & 0xFF;
                int g = (pixelValue >> 8) & 0xFF;
                int b = pixelValue & 0xFF;
                if (isFloat) {
                    byteBuffer.putFloat(r / 255.0f);
                    byteBuffer.putFloat(g / 255.0f);
                    byteBuffer.putFloat(b / 255.0f);
                } else {
                    byteBuffer.put((byte) r);
                    byteBuffer.put((byte) g);
                    byteBuffer.put((byte) b);
                }
            }
        }
        byteBuffer.rewind();

        if (processedBitmap != bitmap && !processedBitmap.isRecycled()) {
            if (resizedBitmap != processedBitmap) processedBitmap.recycle();
        }
        if (resizedBitmap != bitmap && !resizedBitmap.isRecycled()) {
            resizedBitmap.recycle();
        }
        return byteBuffer;
    }

    private int getMaxProbIndex(float[] probs) {
        int maxIndex = -1;
        float maxProb = -Float.MAX_VALUE;
        for (int i = 0; i < probs.length; i++) {
            if (probs[i] > maxProb) {
                maxProb = probs[i];
                maxIndex = i;
            }
        }
        return maxIndex;
    }

    private float[] toProbabilities(float[] scores) {
        boolean looksLikeProbs = true;
        float sum = 0f;
        for (float s : scores) {
            if (s < 0f || s > 1f) {
                looksLikeProbs = false;
                break;
            }
            sum += s;
        }
        if (looksLikeProbs && Math.abs(sum - 1f) < 0.02f) {
            return scores;
        }
        float maxLogit = scores[0];
        for (float s : scores) maxLogit = Math.max(maxLogit, s);
        float sumExp = 0f;
        float[] probs = new float[scores.length];
        for (int i = 0; i < scores.length; i++) {
            probs[i] = (float) Math.exp(scores[i] - maxLogit);
            sumExp += probs[i];
        }
        for (int i = 0; i < probs.length; i++) probs[i] /= sumExp;
        return probs;
    }

    // =====================================================================
    //  Frame analysis (runs on the camera thread)
    // =====================================================================

    private void analyzeFrame(ImageProxy imageProxy) {
        long now = System.currentTimeMillis();
        if (!modelsReady || now - lastAnalysisTime < MIN_TIME_BETWEEN_FRAMES) {
            imageProxy.close();
            return;
        }
        lastAnalysisTime = now;

        // Each analyze* method closes the imageProxy exactly once in its finally block
        switch (currentModelIndex) {
            case 0:
                analyzeConformerFrame(imageProxy);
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
        try {
            int rotation = imageProxy.getImageInfo().getRotationDegrees();
            bitmap = toBitmap(imageProxy);
            if (bitmap == null) return;

            ByteBuffer input = convertBitmapToByteBuffer(bitmap, model, rotation);
            int outputSize = model.getOutputTensor(0).shape()[1];
            float[][] output = new float[1][outputSize];
            model.run(input, output);

            int maxIdx = getMaxProbIndex(output[0]);
            if (maxIdx < 0 || maxIdx >= labels.length) return;
            float confidence = output[0][maxIdx];
            String predictedLabel = labels[maxIdx];

            boolean confident = confidence >= CONFIDENCE_THRESHOLD;
            boolean stable;
            synchronized (recentPredictions) {
                if (stabilityModelIndex != modelIndex) {
                    recentPredictions.clear();
                    stabilityModelIndex = modelIndex;
                }
                if (confident) {
                    recentPredictions.addLast(predictedLabel);
                    while (recentPredictions.size() > STABILITY_WINDOW) {
                        recentPredictions.removeFirst();
                    }
                } else {
                    recentPredictions.clear();
                }
                int matches = 0;
                for (String label : recentPredictions) {
                    if (label.equals(predictedLabel)) matches++;
                }
                stable = confident && matches >= REQUIRED_MATCHES;
            }

            if (!confident) {
                showStatus("UNKNOWN (Unspecified)", "", modelIndex, true);
            } else if (!stable) {
                showStatus("Hold your sign steady...", "", modelIndex, true);
            } else {
                onLabelAccepted(predictedLabel, confidence, modelIndex);
            }
        } catch (Throwable e) {
            Log.e(TAG, "Numbers frame prediction failed", e);
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            imageProxy.close();
        }
    }

    // ------------------------------------------------------------ Alphabet
    private void analyzeAlphabetFrame(ImageProxy imageProxy) {
        final int modelIndex = 1;
        final Interpreter model = tfliteFSLAlphabet;
        final HandLandmarker hand = handLandmarker;
        final String[] labels = FSL_alphabet_labels;

        if (model == null) {
            showStatus("Alphabet model error", "", modelIndex, true);
            imageProxy.close();
            return;
        }
        if (hand == null) {
            showStatus("Hand detector unavailable", "", modelIndex, true);
            imageProxy.close();
            return;
        }

        Bitmap bitmap = null;
        Bitmap detectionBitmap = null;
        MPImage mpImage = null;
        try {
            bitmap = toBitmap(imageProxy);
            if (bitmap == null) return;

            detectionBitmap = rotateBitmap(bitmap, imageProxy.getImageInfo().getRotationDegrees());
            mpImage = new BitmapImageBuilder(detectionBitmap).build();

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
                showStatus("Show your hand", "", modelIndex, true);
                return;
            }

            // Wrist-centered, scale-normalized landmarks (63 values)
            float wristX = handLandmarks.get(0).x();
            float wristY = handLandmarks.get(0).y();
            float wristZ = handLandmarks.get(0).z();
            boolean mirror = ALPHABET_MIRROR_FRONT_CAMERA && currentLensFacing == CameraSelector.LENS_FACING_FRONT;

            float maxDist = 0.0001f;
            float[] centered = new float[63];
            int idx = 0;
            for (int i = 0; i < 21; i++) {
                NormalizedLandmark lm = handLandmarks.get(i);
                float cx = lm.x() - wristX;
                float cy = lm.y() - wristY;
                float cz = lm.z() - wristZ;
                if (mirror) cx = -cx;
                centered[idx++] = cx;
                centered[idx++] = cy;
                centered[idx++] = cz;
                float dist = (float) Math.sqrt(cx * cx + cy * cy);
                if (dist > maxDist) maxDist = dist;
            }

            if (alphabetInputBuffer == null) {
                alphabetInputBuffer = ByteBuffer.allocateDirect(4 * 63);
                alphabetInputBuffer.order(ByteOrder.nativeOrder());
            }
            alphabetInputBuffer.clear();
            for (float v : centered) {
                alphabetInputBuffer.putFloat(v / maxDist);
            }
            alphabetInputBuffer.rewind();

            float[][] output = new float[1][ALPHABET_CLASS_COUNT];
            model.run(alphabetInputBuffer, output);

            float[] smoothed = smoothAlphabetProbabilities(output[0]);
            int maxIdx = getMaxProbIndex(smoothed);
            if (maxIdx < 0 || maxIdx >= labels.length) return;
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

    // ------------------------------------------------------------ Basic Words (Conformer)
    private void analyzeConformerFrame(ImageProxy imageProxy) {
        final int modelIndex = 0;
        final Module module = conformerModule;
        final String[] labels = conformerLabels;
        final PoseLandmarker pose = poseLandmarker;
        final HandLandmarker hand = handLandmarker;
        final FaceLandmarker face = faceLandmarker;

        if (module == null || labels == null) {
            showStatus("Basic Words model error", "", modelIndex, true);
            imageProxy.close();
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

            List<NormalizedLandmark> poseLms = null;
            if (pose != null) {
                try {
                    PoseLandmarkerResult poseResult = pose.detect(mpImage);
                    if (poseResult != null && !poseResult.landmarks().isEmpty()) {
                        poseLms = poseResult.landmarks().get(0);
                    }
                } catch (Throwable e) {
                    Log.e(TAG, "Pose detection error: " + e.getMessage());
                }
            }

            List<List<NormalizedLandmark>> handLmsList = null;
            if (hand != null) {
                try {
                    HandLandmarkerResult handResult = hand.detect(mpImage);
                    if (handResult != null && !handResult.landmarks().isEmpty()) {
                        handLmsList = handResult.landmarks();
                    }
                } catch (Throwable e) {
                    Log.e(TAG, "Hand detection error: " + e.getMessage());
                }
            }

            List<NormalizedLandmark> faceLms = null;
            if (face != null) {
                try {
                    FaceLandmarkerResult faceResult = face.detect(mpImage);
                    if (faceResult != null && !faceResult.faceLandmarks().isEmpty()) {
                        faceLms = faceResult.faceLandmarks().get(0);
                    }
                } catch (Throwable e) {
                    Log.e(TAG, "Face detection error: " + e.getMessage());
                }
            }

            updateOverlay(handLmsList, poseLms);

            boolean handVisible = handLmsList != null && !handLmsList.isEmpty();
            float[] rawFeatures = extractConformerRawFeatures(poseLms, handLmsList, faceLms);

            // 32-frame window (+ velocity) -> [1, 32, 534]
            float[] conformerInput = buildConformerInput(rawFeatures, handVisible);
            if (conformerInput == null) return;

            Tensor inputTensor = Tensor.fromBlob(conformerInput,
                    new long[]{1, CONFORMER_FRAME_COUNT, CONFORMER_IN_FEATURE_COUNT});
            IValue outputIValue = module.forward(IValue.from(inputTensor));
            float[] scores = outputIValue.toTensor().getDataAsFloatArray();
            if (scores.length == 0) return;

            float[] probs = toProbabilities(scores);
            int bestIdx = getMaxProbIndex(probs);
            if (bestIdx < 0 || bestIdx >= labels.length) return;
            float confidence = probs[bestIdx];

            if (confidence >= CONFORMER_CONFIDENCE_THRESHOLD) {
                onLabelAccepted(labels[bestIdx], confidence, modelIndex);
            } else {
                showStatus("UNKNOWN (Unspecified)",
                        String.format(Locale.US, "Confidence: %.1f%%", confidence * 100f), modelIndex, true);
            }
        } catch (Throwable e) {
            Log.e(TAG, "Conformer analysis failed", e);
        } finally {
            closeQuietly(mpImage);
            if (rotatedBitmap != null && rotatedBitmap != bitmap && !rotatedBitmap.isRecycled()) {
                rotatedBitmap.recycle();
            }
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            imageProxy.close();
        }
    }

    private void closeQuietly(@Nullable MPImage image) {
        if (image == null) return;
        try {
            image.close();
        } catch (Exception ignored) {
        }
    }

    private float[] extractConformerRawFeatures(@Nullable List<NormalizedLandmark> poseLms,
                                                @Nullable List<List<NormalizedLandmark>> handLmsList,
                                                @Nullable List<NormalizedLandmark> faceLms) {
        float[] raw = new float[CONFORMER_RAW_FEATURE_COUNT]; // 89 landmarks * 3
        int idx = 0;

        // 1. Shoulders & arms: pose landmarks 11..22 -> 36 values
        for (int i = 11; i <= 22; i++) {
            if (poseLms != null && i < poseLms.size() && poseLms.get(i) != null) {
                NormalizedLandmark lm = poseLms.get(i);
                raw[idx++] = lm.x();
                raw[idx++] = lm.y();
                raw[idx++] = lm.z();
            } else {
                idx += 3;
            }
        }

        // 2. Hands: 21 left + 21 right -> 126 values (matched to pose wrists)
        List<NormalizedLandmark> leftHand = null;
        List<NormalizedLandmark> rightHand = null;

        NormalizedLandmark poseLeftWrist = (poseLms != null && poseLms.size() > 15) ? poseLms.get(15) : null;
        NormalizedLandmark poseRightWrist = (poseLms != null && poseLms.size() > 16) ? poseLms.get(16) : null;

        if (handLmsList != null && !handLmsList.isEmpty()) {
            if (poseLeftWrist != null && poseRightWrist != null && handLmsList.size() <= 2) {
                if (handLmsList.size() == 2) {
                    List<NormalizedLandmark> h0 = handLmsList.get(0);
                    List<NormalizedLandmark> h1 = handLmsList.get(1);
                    NormalizedLandmark w0 = h0.get(0);
                    NormalizedLandmark w1 = h1.get(0);

                    float dist0L = sqDist(w0, poseLeftWrist);
                    float dist1R = sqDist(w1, poseRightWrist);
                    float dist1L = sqDist(w1, poseLeftWrist);
                    float dist0R = sqDist(w0, poseRightWrist);

                    if ((dist0L + dist1R) <= (dist1L + dist0R)) {
                        leftHand = h0;
                        rightHand = h1;
                    } else {
                        leftHand = h1;
                        rightHand = h0;
                    }
                } else {
                    List<NormalizedLandmark> h0 = handLmsList.get(0);
                    NormalizedLandmark w0 = h0.get(0);
                    if (sqDist(w0, poseLeftWrist) <= sqDist(w0, poseRightWrist)) {
                        leftHand = h0;
                    } else {
                        rightHand = h0;
                    }
                }
            } else {
                for (List<NormalizedLandmark> h : handLmsList) {
                    if (h != null && !h.isEmpty()) {
                        float wristX = h.get(0).x();
                        if (wristX < 0.5f) {
                            if (leftHand == null) leftHand = h; else if (rightHand == null) rightHand = h;
                        } else {
                            if (rightHand == null) rightHand = h; else if (leftHand == null) leftHand = h;
                        }
                    }
                }
            }
        }

        for (int i = 0; i < 21; i++) {
            if (leftHand != null && i < leftHand.size() && leftHand.get(i) != null) {
                NormalizedLandmark lm = leftHand.get(i);
                raw[idx++] = lm.x();
                raw[idx++] = lm.y();
                raw[idx++] = lm.z();
            } else {
                idx += 3;
            }
        }
        for (int i = 0; i < 21; i++) {
            if (rightHand != null && i < rightHand.size() && rightHand.get(i) != null) {
                NormalizedLandmark lm = rightHand.get(i);
                raw[idx++] = lm.x();
                raw[idx++] = lm.y();
                raw[idx++] = lm.z();
            } else {
                idx += 3;
            }
        }

        // 3. Face keypoints: 35 landmarks -> 105 values
        for (int i = 0; i < FACE_KEY_IDX.length; i++) {
            int targetIdx = FACE_KEY_IDX[i];
            if (faceLms != null && targetIdx < faceLms.size() && faceLms.get(targetIdx) != null) {
                NormalizedLandmark lm = faceLms.get(targetIdx);
                raw[idx++] = lm.x();
                raw[idx++] = lm.y();
                raw[idx++] = lm.z();
            } else {
                idx += 3;
            }
        }

        // Shoulder-centered and shoulder-scaled normalization
        float lShX = raw[0], lShY = raw[1], lShZ = raw[2];
        float rShX = raw[3], rShY = raw[4], rShZ = raw[5];

        boolean validSh = (Math.abs(lShX) + Math.abs(lShY) + Math.abs(lShZ) > 0f)
                && (Math.abs(rShX) + Math.abs(rShY) + Math.abs(rShZ) > 0f);

        float centerX = validSh ? (lShX + rShX) / 2.0f : 0.5f;
        float centerY = validSh ? (lShY + rShY) / 2.0f : 0.5f;
        float centerZ = validSh ? (lShZ + rShZ) / 2.0f : 0.0f;

        float dx = lShX - rShX;
        float dy = lShY - rShY;
        float scale = (float) Math.sqrt(dx * dx + dy * dy);
        if (!validSh || scale <= 1e-3f) {
            scale = 0.25f;
        }

        for (int i = 0; i < raw.length; i += 3) {
            if (Math.abs(raw[i]) + Math.abs(raw[i + 1]) + Math.abs(raw[i + 2]) > 0f) {
                raw[i] = (raw[i] - centerX) / scale;
                raw[i + 1] = (raw[i + 1] - centerY) / scale;
                raw[i + 2] = (raw[i + 2] - centerZ) / scale;
            } else {
                raw[i] = 0f;
                raw[i + 1] = 0f;
                raw[i + 2] = 0f;
            }
        }
        return raw;
    }

    private float sqDist(NormalizedLandmark a, NormalizedLandmark b) {
        float dx = a.x() - b.x();
        float dy = a.y() - b.y();
        return dx * dx + dy * dy;
    }

    /**
     * Collects frames into a 32-frame window and returns the model input once the window is full.
     * A window only starts when a hand is visible, and is discarded if hands were barely seen,
     * so idle camera frames never produce random words in the sentence.
     */
    @Nullable
    private float[] buildConformerInput(@Nullable float[] rawFeatures, boolean handVisible) {
        if (rawFeatures == null || rawFeatures.length != CONFORMER_RAW_FEATURE_COUNT) return null;

        final int WAITING = 0, CAPTURING = 1, DISCARDED = 2, READY = 3;
        int state;
        int size = 0;
        float[] result = null;

        synchronized (conformerFrameHistory) {
            if (conformerFrameHistory.isEmpty() && !handVisible) {
                state = WAITING;
            } else {
                conformerFrameHistory.addLast(rawFeatures.clone());
                if (handVisible) conformerHandFrames++;
                size = conformerFrameHistory.size();

                if (size < CONFORMER_FRAME_COUNT) {
                    state = CAPTURING;
                } else {
                    if (conformerHandFrames < CONFORMER_MIN_HAND_FRAMES) {
                        state = DISCARDED;
                    } else {
                        result = new float[CONFORMER_FRAME_COUNT * CONFORMER_IN_FEATURE_COUNT];
                        int outIdx = 0;
                        float[] prevFrame = null;
                        for (float[] currFrame : conformerFrameHistory) {
                            for (int i = 0; i < CONFORMER_RAW_FEATURE_COUNT; i++) {
                                result[outIdx++] = currFrame[i];
                            }
                            for (int i = 0; i < CONFORMER_RAW_FEATURE_COUNT; i++) {
                                result[outIdx++] = (prevFrame != null) ? (currFrame[i] - prevFrame[i]) : 0.0f;
                            }
                            prevFrame = currFrame;
                        }
                        state = READY;
                    }
                    conformerFrameHistory.clear();
                    conformerHandFrames = 0;
                }
            }
        }

        switch (state) {
            case WAITING:
                showStatus("Show your hands", "Waiting for a sign...", 0, false);
                break;
            case CAPTURING:
                showStatus(String.format(Locale.US, "Capturing %d / %d", size, CONFORMER_FRAME_COUNT),
                        "Hold sign steady...", 0, false);
                break;
            case DISCARDED:
                showStatus("Hands not detected", "Try the sign again", 0, true);
                break;
            default:
                break;
        }
        return result;
    }

    // =====================================================================
    //  Mode switching / state reset
    // =====================================================================

    private void resetDetectionState() {
        synchronized (conformerFrameHistory) {
            conformerFrameHistory.clear();
            conformerHandFrames = 0;
        }
        clearAlphabetHistory();
        synchronized (recentPredictions) {
            recentPredictions.clear();
            stabilityModelIndex = -1;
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
                break;
            case 1:
                if (modelIndicatorText != null) modelIndicatorText.setText("Alphabet Mode");
                if (instructionText != null) instructionText.setText("Place your hand in the center box and show a letter (A-Z)");
                if (switchModelButton != null) switchModelButton.setText("Switch model to Numbers");
                break;
            default:
                if (modelIndicatorText != null) modelIndicatorText.setText("Numbers Mode");
                if (instructionText != null) instructionText.setText("Place your hand in the center box and show a number (0-9)");
                if (switchModelButton != null) switchModelButton.setText("Switch model to Basic Words");
                break;
        }

        if (predictionText != null) {
            if (!modelsReady) {
                predictionText.setText("Loading models...");
            } else if (idx == 1 && tfliteFSLAlphabet == null) {
                predictionText.setText("Model error");
            } else {
                predictionText.setText("...");
            }
        }
        if (confidenceText != null) confidenceText.setText("");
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

    private void updateOverlay(@Nullable final List<List<NormalizedLandmark>> hands,
                               @Nullable final List<NormalizedLandmark> pose) {
        final boolean mirror = currentLensFacing == CameraSelector.LENS_FACING_FRONT;
        runOnUi(() -> {
            if (landmarkOverlay != null) {
                landmarkOverlay.setLandmarks(hands, pose, mirror);
            }
        });
    }

    /** Shows a transient status (not a recognized word). Never added to history or sentence. */
    private void showStatus(final String main, final String confidence, final int modelIndex, final boolean force) {
        runOnUi(() -> {
            if (currentModelIndex != modelIndex) return;
            if (!force && System.currentTimeMillis() < resultHoldUntil) return;
            if (predictionText != null) {
                predictionText.setText(main);
                predictionText.setVisibility(View.VISIBLE);
            }
            if (confidenceText != null) confidenceText.setText(confidence);
        });
    }

    /** Called when the model confidently recognized a real label. */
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
                confidenceText.setText(String.format(Locale.US, "Confidence: %.1f%%", confidence * 100f));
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

    // =====================================================================
    //  Text to speech
    // =====================================================================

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

    // =====================================================================
    //  History, sentence and progress (main thread)
    // =====================================================================

    private void addRecognitionHistoryItem(String word, float confidence) {
        if (getContext() == null || !isValidLabel(word)) return;

        long now = System.currentTimeMillis();
        boolean sameRecent = word.equalsIgnoreCase(lastHistoryLabel) && now - lastHistoryTime < HISTORY_COOLDOWN_MS;
        lastHistoryLabel = word;
        lastHistoryTime = now;

        if (!sameRecent) {
            String modeName = (currentModelIndex == 0) ? "Basic Words" : (currentModelIndex == 1) ? "Alphabet" : "Numbers";
            try {
                RecognitionHistoryManager.getInstance(getContext()).addHistoryItem(word, confidence, modeName);
            } catch (Exception e) {
                Log.e(TAG, "Failed to save history", e);
            }
            updatePracticeProgress(word);
        }
        appendToFormedSentence(word, false);
    }

    /**
     * Adds a word to the sentence, e.g. "SORRY" then "PLEASE" gives "SORRY PLEASE".
     * Automatic detection will not repeat the same word while the sign is still being held.
     * The manual button passes force = true to allow intentional repeats (e.g. L L).
     */
    private void appendToFormedSentence(@Nullable String word, boolean force) {
        if (!isValidLabel(word)) return;

        synchronized (sentenceWordsList) {
            String cleanWord = word.trim().toUpperCase(Locale.US);
            long now = System.currentTimeMillis();

            if (!force && !sentenceWordsList.isEmpty()) {
                String last = sentenceWordsList.get(sentenceWordsList.size() - 1);
                long window = (currentModelIndex == 0) ? WORD_DUPLICATE_WINDOW_MS : LETTER_DUPLICATE_WINDOW_MS;
                if (last.equals(cleanWord) && now - lastAppendTime < window) {
                    lastAppendTime = now; // still holding the same sign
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
                formedSentenceText.setHint("Detected words will connect here...");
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

    private void updatePracticeProgress(String word) {
        if (progressViewModel == null || !isValidLabel(word)) return;

        try {
            int targetChapter = (chapterNumber >= 1 && chapterNumber <= 5) ? chapterNumber : 1;

            boolean counts = false;
            if (currentModelIndex == 2) { // Numbers
                counts = word.matches("[0-9]");
                if (counts) recognizedNumbersSet.add(word);
            } else if (currentModelIndex == 1) { // Alphabet
                counts = word.length() == 1 && Character.isLetter(word.charAt(0));
                if (counts) recognizedAlphabetSet.add(word.toUpperCase(Locale.US));
            } else { // Basic Words
                counts = true;
                recognizedWordsSet.add(word.toUpperCase(Locale.US));
            }

            if (!counts) return;

            int maxLevels = progressViewModel.getMaxLevelsForChapter(targetChapter);
            int currentLevels = progressViewModel.getChapterProgress(targetChapter);
            int levels = Math.min(maxLevels, currentLevels + 1);
            if (levels > currentLevels) {
                progressViewModel.updateChapterProgress(targetChapter, levels);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to update progress", e);
        }
    }
}