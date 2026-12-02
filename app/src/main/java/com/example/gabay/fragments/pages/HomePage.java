package com.example.gabay.fragments.pages;

import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.example.gabay.R;
import com.example.gabay.activities.MainActivity;
import com.example.gabay.fragments.BaseFragment;
import com.example.gabay.fragments.chapters.Chapter1;
import com.example.gabay.fragments.chapters.Chapter2;
import com.example.gabay.fragments.chapters.Chapter3;
import com.example.gabay.fragments.chapters.Chapter4;
import com.example.gabay.fragments.chapters.Chapter5;
import com.example.gabay.utils.LayoutPerformanceMonitor;
import com.example.gabay.viewmodels.ProgressViewModel;

public class HomePage extends BaseFragment {

    private ConstraintLayout mainContentContainer;
    private View progressCardView;
    private TextView userTitleTextView;
    private TextView lessonsTitleTextView;
    private TextView todoDescTextView;
    private android.widget.ProgressBar progressBar;

    private SwipeRefreshLayout swipeRefreshLayout;
    private ProgressViewModel progressViewModel;
    private CardView[] chapterCards;

    private HorizontalScrollView chaptersScrollView;
    private final Handler autoScrollHandler = new Handler(android.os.Looper.getMainLooper());
    private Runnable autoScrollRunnable;
    private int autoScrollDirection = 1;
    private boolean isUserScrolling = false;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {


        View view = inflater.inflate(R.layout.fragment_home_page, container, false);
        mainContentContainer = view.findViewById(R.id.main);
        ConstraintLayout mainLayout = view.findViewById(R.id.main); // ✅ inner layout
        swipeRefreshLayout = view.findViewById(R.id.swipeRefreshLayout);

        userTitleTextView = view.findViewById(R.id.user_greet);
        lessonsTitleTextView = view.findViewById(R.id.lessons_title);
        swipeRefreshLayout = view.findViewById(R.id.swipeRefreshLayout);
        chaptersScrollView = view.findViewById(R.id.chapters_horizontal_scroll);
        setupAutoScroll();

        swipeRefreshLayout.setColorSchemeResources(R.color.secondaryColor);
        swipeRefreshLayout.setProgressBackgroundColorSchemeResource(R.color.primaryColor);


        swipeRefreshLayout.setOnRefreshListener(() -> {
            Log.d("HomePage", "User swiped to refresh");

            if (progressViewModel != null) {
                if (progressViewModel != null) {
                    progressViewModel.refreshAllData();
                }
            }
            new Handler().postDelayed(() -> swipeRefreshLayout.setRefreshing(false), 1500);
        });

        return view;
    }

    @Override
    protected void initializeViews() {
        // Make sure this uses activity scope
        progressViewModel = new ViewModelProvider(requireActivity()).get(ProgressViewModel.class);

        Log.d("ProgressDebug", "HomePage: ProgressViewModel initialized with requireActivity()");
        initializeChapterCards();
        setupProgressObservers();
        verifyViewModelInstance();
        loadUserProfile();

        if (rootView != null) {
            LayoutPerformanceMonitor.analyzeLayout(rootView);
        }
    }

    private void verifyViewModelInstance() {
        if (progressViewModel != null) {
            Log.d("ProgressDebug", "HomePage: ViewModel instance = " + progressViewModel.toString());
            Log.d("ProgressDebug", "HomePage: ViewModel hashCode = " + progressViewModel.hashCode());

            // FIX: Use getChapterProgressObject() instead of getChapterProgress()
            ProgressViewModel.ChapterProgress progress = progressViewModel.getChapterProgressObject(1);
            if (progress != null) {
                Log.d("ProgressDebug", "HomePage: Current Chapter 1 progress = " +
                        progress.getCompletedLevels() + "/" + progress.getMaxLevels());
            }
        } else {
            Log.e("ProgressDebug", "HomePage: ProgressViewModel is NULL in verifyViewModelInstance");
        }
    }

    @Override
    protected void setupProgressTracking() {
        updateProgressDisplay();
    }

    @Override
    public void onResume() {
        super.onResume();
        Log.d("ProgressDebug", "HomePage: onResume() called");
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).hideActionBar();
        }

        updateProgressDisplay();
        loadUserProfile(); //reload profile data
    }

    @Override
    public void onPause() {
        super.onPause();
        Log.d("ProgressDebug", "HomePage: onPause() called");
    }

    @Override
    public void onStart() {
        super.onStart();
        Log.d("ProgressDebug", "HomePage: onStart() called");
    }

    @Override
    public void onStop() {
        super.onStop();
        Log.d("ProgressDebug", "HomePage: onStop() called");
    }
    private void loadUserProfile() {
        if (progressViewModel != null) {
            progressViewModel.loadUserProfileFromSupabase();
            Log.d("ProgressDebug", "HomePage: Loading user profile from Supabase");
        } else {
            Log.e("ProgressDebug", "HomePage: ProgressViewModel is null, cannot load profile");
        }
    }
    /**
     * The username entered during account creation is stored in AuthPrefs as
     * "saved_username". Show that exact username on the home page first, then
     * fall back to the profile from Supabase or a generic label.
     */
    private String resolveUsername(ProgressViewModel.UserProfile profile) {
        if (getContext() != null) {
            android.content.SharedPreferences prefs = getContext()
                    .getSharedPreferences("AuthPrefs", android.content.Context.MODE_PRIVATE);
            String savedUsername = prefs.getString("saved_username", null);
            if (savedUsername != null && !savedUsername.trim().isEmpty()) {
                return savedUsername.trim();
            }
        }

        if (profile != null && profile.getUsername() != null
                && !profile.getUsername().trim().isEmpty()
                && !profile.getUsername().equalsIgnoreCase("User")) {
            return profile.getUsername().trim();
        }

        return "User";
    }

    @Override
    protected void updateProgressDisplay() {
        if (!isFragmentActive() || progressViewModel == null) return;

        // Update user title with the username saved during sign-up.
        ProgressViewModel.UserProfile profile = progressViewModel.getUserProfile().getValue();
        if (userTitleTextView != null) {
            userTitleTextView.setText(resolveUsername(profile) + "!");
        }

        updateProgressCard();
        updateChapterCardsProgress();
        updateHorizontalChapterCards();
    }

    private void setupProgressObservers() {
        if (progressViewModel == null) {
            Log.d("ProgressDebug", "HomePage: ProgressViewModel is NULL in setupProgressObservers");
            progressViewModel = getActivityViewModel(ProgressViewModel.class);
        }

        Log.d("ProgressDebug", "HomePage: Setting up progress observers");

        progressViewModel.getTotalProgress().observe(getViewLifecycleOwner(), totalProgress -> {
            Log.d("ProgressDebug", "HomePage: Total progress changed to " + totalProgress + "%");
            if (isFragmentActive() && progressBar != null && todoDescTextView != null) {
                progressBar.setProgress(totalProgress != null ? totalProgress : 0);
                todoDescTextView.setText((totalProgress != null ? totalProgress : 0) + "%");
            }
        });

        progressViewModel.getProgressUpdateEvent().observe(getViewLifecycleOwner(), shouldUpdate -> {
            if (shouldUpdate != null && shouldUpdate) {
                Log.d("ProgressDebug", "HomePage: Progress update event received, refreshing data...");

                // Refresh all data from Supabase
                progressViewModel.refreshAllData();

                // Mark the event as handled
                progressViewModel.markProgressUpdateHandled();
            }
        });

        progressViewModel.getAllChapterProgress().observe(getViewLifecycleOwner(), progressMap -> {
            Log.d("ProgressDebug", "HomePage: Chapter progress map updated");
            if (progressMap != null) {
                for (int chapter : progressMap.keySet()) {
                    Log.d("ProgressDebug", "Chapter " + chapter + ": " + progressMap.get(chapter) + " levels");
                }
            }

            if (isFragmentActive()) {
                Log.d("ProgressDebug", "HomePage: Updating chapter cards from progress change");
                updateChapterCardsProgress();
                updateHorizontalChapterCards();
            }
        });

        progressViewModel.getUserProfile().observe(getViewLifecycleOwner(), profile -> {
            Log.d("ProgressDebug", "HomePage: UserProfile LiveData triggered");
            if (isFragmentActive() && userTitleTextView != null) {
                userTitleTextView.setText(resolveUsername(profile) + "!");
            }
        });

        Log.d("ProgressDebug", "HomePage: All observers set up successfully");
    }

    private void updateProgressCard() {
        updateHorizontalChapterCards();
    }

    private void updateChapterCardsProgress() {
        if (progressViewModel == null || getView() == null) return;

        int[] chapterCardIds = {
                R.id.chpt1, R.id.chpt2, R.id.chpt3, R.id.chpt4, R.id.chpt5
        };

        for (int i = 0; i < chapterCardIds.length; i++) {
            int chapterNumber = i + 1;
            ProgressViewModel.ChapterProgress progress = progressViewModel.getChapterProgressObject(chapterNumber);
            CardView chapterCard = getView().findViewById(chapterCardIds[i]);

            if (chapterCard != null) {
                TextView percentageTextView = chapterCard.findViewById(R.id.chapter_progress);
                if (progress != null && percentageTextView != null) {
                    int progressPercent = progress.getProgressPercentage();

                    if (progressPercent > 0) {
                        percentageTextView.setText(progressPercent + "%");
                        setProgressColor(percentageTextView, progressPercent);
                    } else {
                        percentageTextView.setText("0%");
                    }
                }
            }
        }
    }

    private void setProgressColor(TextView textView, int progressPercent) {
        int colorRes;

        if (progressPercent == 0) {
            colorRes = R.color.wrongAnswerColor; // not started
        } else if (progressPercent <= 33) {
            colorRes = R.color.wrongAnswerColor; // just started (1-33%)
        } else if (progressPercent <= 66) {
            colorRes = R.color.secondaryColor; // halfway (34-66%)
        } else if (progressPercent < 100) {
            colorRes = R.color.secondaryColor; // almost done (67-99%)
        } else {
            colorRes = R.color.correctAnswerColor; // completed (100%)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            textView.setTextColor(getResources().getColor(colorRes, getContext().getTheme()));
        } else {
            textView.setTextColor(getResources().getColor(colorRes));
        }
    }

    private int getChapterStringResource(int chapterNumber) {
        switch (chapterNumber) {
            case 1: return R.string.chapter_1;
            case 2: return R.string.chapter_2;
            case 3: return R.string.chapter_3;
            case 4: return R.string.chapter_4;
            case 5: return R.string.chapter_5;
            default: return R.string.chapter_1;
        }
    }

    private void updateHorizontalChapterCards() {
        if (progressViewModel == null || getView() == null) return;

        int[] horizontalCardIds = {
                R.id.h_chpt1, R.id.h_chpt2, R.id.h_chpt3, R.id.h_chpt4, R.id.h_chpt5
        };

        String[] chapterTitles = {
                "Chapter 1 · Filipino Alphabet",
                "Chapter 2 · Common Greetings",
                "Chapter 3 · Numbers",
                "Chapter 4 · Questions",
                "Chapter 5 · Family & People"
        };

        for (int i = 0; i < horizontalCardIds.length; i++) {
            int chapterNumber = i + 1;
            ProgressViewModel.ChapterProgress progress = progressViewModel.getChapterProgressObject(chapterNumber);
            View card = getView().findViewById(horizontalCardIds[i]);

            if (card != null) {
                TextView titleView = card.findViewById(R.id.horizontal_chapter_title);
                ProgressBar progressBarView = card.findViewById(R.id.horizontal_chapter_progress_bar);
                TextView percentageView = card.findViewById(R.id.horizontal_chapter_percentage);

                if (titleView != null) {
                    titleView.setText(chapterTitles[i]);
                }

                if (progress != null) {
                    int percent = progress.getProgressPercentage();
                    if (percentageView != null) {
                        percentageView.setText(percent + "%");
                    }
                    if (progressBarView != null) {
                        progressBarView.setProgress(percent);
                    }
                }

                View.OnClickListener openChapterListener = v -> {
                    Fragment chapterFrag = null;
                    switch (chapterNumber) {
                        case 1: chapterFrag = GabAIPage.newInstance(1, 1); break;
                        case 2: chapterFrag = GabAIPage.newInstance(0, 2); break;
                        case 3: chapterFrag = GabAIPage.newInstance(2, 3); break;
                        case 4: chapterFrag = GabAIPage.newInstance(0, 4); break;
                        case 5: chapterFrag = GabAIPage.newInstance(0, 5); break;
                    }
                    if (chapterFrag != null && getActivity() instanceof MainActivity) {
                        MainActivity activity = (MainActivity) getActivity();
                        String title = getString(getChapterStringResource(chapterNumber));
                        activity.showActionBarWithTitle(title);
                        activity.getSupportFragmentManager().beginTransaction()
                                .replace(R.id.fragment_container, chapterFrag)
                                .addToBackStack(null)
                                .commit();
                    }
                };

                card.setOnClickListener(openChapterListener);
                View startBtn = card.findViewById(R.id.start_lesson_button);
                if (startBtn != null) {
                    startBtn.setOnClickListener(openChapterListener);
                }
            }
        }
    }
    private void initializeChapterCards() {
        if (!isFragmentActive() || rootView == null) return; // Added null check for rootView

        int[] cardIds = {R.id.chpt1, R.id.chpt2, R.id.chpt3, R.id.chpt4, R.id.chpt5};
        chapterCards = new CardView[cardIds.length];

        // CORRECT: Use an integer array for resource IDs
        int[] subtitleResIds = {
                R.string.chapter1_subtitle,
                R.string.chapter2_subtitle,
                R.string.chapter3_subtitle,
                R.string.chapter4_subtitle,
                R.string.chapter5_subtitle
        };

        for (int i = 0; i < cardIds.length; i++) {
            chapterCards[i] = rootView.findViewById(cardIds[i]);
            if (chapterCards[i] != null) {
                TextView titleView = chapterCards[i].findViewById(R.id.chapter_title);
                TextView subtitleView = chapterCards[i].findViewById(R.id.chapter_subtitle);

                // CORRECT: Use the formatted string resource for the title
                if (titleView != null) {
                    // getString will format "Chapter %1$d" into "Chapter 1", "Kabanata 1", etc.
                    titleView.setText(getString(R.string.chapter_title_format, i + 1));
                }

                // CORRECT: Use the integer resource ID directly for the subtitle
                if (subtitleView != null) {
                    // setText(int) will look up the correct string from resources
                    subtitleView.setText(subtitleResIds[i]);
                }

                final int chapterNumber = i + 1;
                chapterCards[i].setOnClickListener(v -> loadChapter(chapterNumber));
            }
        }
    }


    private void loadChapter(int chapterNumber) {
        if (!isFragmentActive()) return;

        if (progressViewModel != null) {
            progressViewModel.setCurrentProgress(chapterNumber, 1);
        }

        AppCompatActivity activity = (AppCompatActivity) getActivity();
        if (activity == null) return;

        Fragment selectedChapter = null;

        switch (chapterNumber) {
            case 1: selectedChapter = GabAIPage.newInstance(1, 1); break;
            case 2: selectedChapter = GabAIPage.newInstance(0, 2); break;
            case 3: selectedChapter = GabAIPage.newInstance(2, 3); break;
            case 4: selectedChapter = GabAIPage.newInstance(0, 4); break;
            case 5: selectedChapter = GabAIPage.newInstance(0, 5); break;
            default: return;
        }

        if (selectedChapter != null) {
            if (activity instanceof MainActivity) {
                String title = getString(getChapterStringResource(chapterNumber));
                ((MainActivity) activity).showActionBarWithTitle(title);
            }

            activity.getSupportFragmentManager().beginTransaction()
                    .replace(R.id.fragment_container, selectedChapter)
                    .addToBackStack(null)
                    .commit();
        }
    }

    @Override
    protected void cleanupResources() {
        stopAutoScroll();
        // for cleaning up any resources specific to HomePage
        mainContentContainer = null;
        progressCardView = null;
        userTitleTextView = null;
        lessonsTitleTextView = null;
        todoDescTextView = null;
        progressBar = null;
        chapterCards = null; // Changed from chapterButtons
        progressViewModel = null;
        chaptersScrollView = null;
    }

    private void setupAutoScroll() {
        if (chaptersScrollView == null) return;

        chaptersScrollView.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_MOVE:
                    isUserScrolling = true;
                    stopAutoScroll();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    isUserScrolling = false;
                    v.performClick();
                    autoScrollHandler.postDelayed(this::startAutoScroll, 4000);
                    break;
            }
            return false;
        });

        startAutoScroll();
    }

    private void startAutoScroll() {
        if (isUserScrolling || chaptersScrollView == null) return;
        stopAutoScroll();

        autoScrollRunnable = new Runnable() {
            @Override
            public void run() {
                if (!isFragmentActive() || chaptersScrollView == null || isUserScrolling) return;

                View child = chaptersScrollView.getChildAt(0);
                if (child == null) return;

                int maxScroll = Math.max(0, child.getWidth() - chaptersScrollView.getWidth());
                if (maxScroll <= 0) return;

                int currentX = chaptersScrollView.getScrollX();
                if (currentX >= maxScroll) {
                    autoScrollDirection = -1; // slowly swipe left
                } else if (currentX <= 0) {
                    autoScrollDirection = 1; // slowly swipe right
                }

                int step = Math.max(1, Math.round(getResources().getDisplayMetrics().density));
                int nextX = Math.max(0, Math.min(maxScroll, currentX + autoScrollDirection * step));
                chaptersScrollView.scrollTo(nextX, 0);

                chaptersScrollView.postOnAnimation(this);
            }
        };

        chaptersScrollView.postOnAnimation(autoScrollRunnable);
    }

    private void stopAutoScroll() {
        if (autoScrollRunnable != null) {
            autoScrollHandler.removeCallbacks(autoScrollRunnable);
            if (chaptersScrollView != null) {
                chaptersScrollView.removeCallbacks(autoScrollRunnable);
            }
        }
    }
}
