package com.example.gabay.activities;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.AttributeSet;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.lifecycle.ViewModelProvider;

import com.example.gabay.R;
import com.example.gabay.fragments.pages.GabAIPage;
import com.example.gabay.fragments.pages.HistoryPage;
import com.example.gabay.fragments.pages.HomePage;
import com.example.gabay.fragments.pages.ProfilePage;
import com.example.gabay.services.SupabaseJavaService;
import com.example.gabay.utils.FragmentStateManager;
import com.example.gabay.utils.SessionTracker;
import com.example.gabay.viewmodels.ProgressViewModel;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

public class MainActivity extends AppCompatActivity {

    private Map<Integer, Fragment> fragmentCache;
    private Fragment currentFragment;
    private FragmentManager fragmentManager;
    private FragmentStateManager fragmentStateManager;

    private ProgressViewModel progressViewModel;

    private android.widget.TextView actionBarTitle;
    private android.view.View actionBarContainer;
    private android.widget.TextView backButton;
    private View navContainer;
    private CurvedNavBar curvedNav;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        super.onCreate(savedInstanceState);
        setTheme(R.style.Theme_Gabay);

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        // The whole screen (action bar + fragment container + curved nav) is built in code.
        buildUi();

        progressViewModel = new ViewModelProvider(this).get(ProgressViewModel.class);

        restoreSupabaseAuthentication();

        fragmentManager = getSupportFragmentManager();
        fragmentCache = new HashMap<>();
        fragmentStateManager = new FragmentStateManager(fragmentManager);

        // Apply window insets to action bar for proper status bar handling
        if (actionBarContainer != null) {
            ViewCompat.setOnApplyWindowInsetsListener(actionBarContainer, (v, insets) -> {
                Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                v.setPadding(0, systemBars.top, 0, 0);
                return insets;
            });
        }

        // Keep the curved nav above the system navigation bar / gesture area
        if (navContainer != null) {
            final int basePaddingBottom = navContainer.getPaddingBottom();
            ViewCompat.setOnApplyWindowInsetsListener(navContainer, (v, insets) -> {
                Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(),
                        v.getPaddingRight(), basePaddingBottom + systemBars.bottom);
                return insets;
            });
        }

        if (backButton != null) {
            backButton.setOnClickListener(v -> onBackPressed());
        }

        fragmentManager.addOnBackStackChangedListener(this::updateActionBarForTopFragment);

        curvedNav.setOnTabSelectedListener(this::showTab);

        // default page
        curvedNav.setSelectedIndex(CurvedNavBar.TAB_HOME, false, true);

        // Start session tracking
        SessionTracker.getInstance(this).startSession();
    }

    public void navigateToHistoryTab() {
        if (curvedNav != null) {
            curvedNav.setSelectedIndex(CurvedNavBar.TAB_HISTORY, true, true);
        }
    }

    // ------------------------------------------------------------------
    // UI built in code (replaces activity_main.xml)
    // ------------------------------------------------------------------

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipChildren(false);
        root.setClipToPadding(false);

        // ---- Custom action bar (only shown for chapter screens) ----
        LinearLayout actionBar = new LinearLayout(this);
        actionBar.setId(R.id.custom_action_bar_container);
        actionBar.setOrientation(LinearLayout.VERTICAL);
        actionBar.setBackgroundColor(Color.WHITE);
        actionBar.setVisibility(View.GONE);

        FrameLayout barRow = new FrameLayout(this);
        actionBar.addView(barRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));

        TextView back = new TextView(this);
        back.setId(R.id.levels_back_button);
        back.setText("\u2190");
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        back.setTextColor(0xFF2B1B3D);
        back.setGravity(Gravity.CENTER);
        back.setClickable(true);
        back.setFocusable(true);
        back.setContentDescription("Back");
        FrameLayout.LayoutParams backParams = new FrameLayout.LayoutParams(
                dp(48), dp(48), Gravity.START | Gravity.CENTER_VERTICAL);
        backParams.setMarginStart(dp(4));
        barRow.addView(back, backParams);

        TextView title = new TextView(this);
        title.setId(R.id.action_bar_title);
        title.setTextColor(0xFF2B1B3D);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTypeface(null, Typeface.BOLD);
        barRow.addView(title, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        root.addView(actionBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- Fragment container ----
        // Content area: the page fills it, and the nav floats over the bottom of it,
        // so the page's own background shows around the nav (no white strip).
        FrameLayout content = new FrameLayout(this);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout fragmentContainer = new FrameLayout(this);
        fragmentContainer.setId(R.id.fragment_container);
        content.addView(fragmentContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- Curved bottom navigation ----
        FrameLayout navHolder = new FrameLayout(this);
        navHolder.setId(R.id.coordinatorNavContainer);
        navHolder.setClipChildren(false);
        navHolder.setClipToPadding(false);
        navHolder.setPadding(dp(12), 0, dp(12), 0);

        CurvedNavBar nav = new CurvedNavBar(this);
        navHolder.addView(nav, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        content.addView(navHolder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));

        setContentView(root);

        actionBarContainer = actionBar;
        actionBarTitle = title;
        backButton = back;
        navContainer = navHolder;
        curvedNav = nav;
    }

    private void restoreSupabaseAuthentication() {
        SharedPreferences prefs = getSharedPreferences("AuthPrefs", MODE_PRIVATE);
        String accessToken = prefs.getString("access_token", null);

        if (accessToken != null && !accessToken.isEmpty()) {
            // Parse the JWT to get user ID
            try {
                String userId = parseUserIdFromToken(accessToken);
                SupabaseJavaService.setAccessToken(accessToken, userId);
                Log.d("MainActivity", "SupabaseService restored with saved token");
            } catch (Exception e) {
                Log.e("MainActivity", "Failed to restore SupabaseService: " + e.getMessage());
            }
        }
    }

    private String parseUserIdFromToken(String token) {
        try {
            // JWT format: header.payload.signature
            String[] parts = token.split("\\.");
            if (parts.length >= 2) {
                // Decode the payload (second part)
                String payload = new String(android.util.Base64.decode(parts[1], android.util.Base64.URL_SAFE));
                JSONObject json = new JSONObject(payload);
                return json.getString("sub"); // "sub" claim contains user ID
            }
        } catch (Exception e) {
            Log.e("MainActivity", "Error parsing token: " + e.getMessage());
        }
        return null;
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        fragmentStateManager.saveState(outState);
    }

    @Override
    protected void onRestoreInstanceState(Bundle savedInstanceState) {
        super.onRestoreInstanceState(savedInstanceState);
        fragmentStateManager.restoreState(savedInstanceState);
    }

    /** Called by the curved nav when a tab is tapped. */
    private void showTab(int index) {
        Fragment selectedFragment = getOrCreateFragment(index);

        if (selectedFragment != null && selectedFragment != currentFragment) {
            switchFragment(selectedFragment);
        }
    }

    /** Programmatically select a tab: 0 = Home, 1 = History, 2 = Profile. */
    public void selectTab(int index) {
        if (curvedNav != null) {
            curvedNav.setSelectedIndex(index, true, true);
        }
    }

    public void hideBottomNav() {
        if (navContainer != null) {
            navContainer.setVisibility(android.view.View.GONE);
        }
    }

    public void showBottomNav() {
        if (navContainer != null) {
            navContainer.setVisibility(android.view.View.VISIBLE);
        }
    }

    private Fragment getOrCreateFragment(int index) {
        // Check if fragment exists in cache
        if (fragmentCache.containsKey(index)) {
            return fragmentCache.get(index);
        }

        // Create new fragment if not cached
        Fragment newFragment = null;
        String tag = getFragmentTag(index);

        if (index == CurvedNavBar.TAB_HOME) {
            newFragment = fragmentStateManager.getOrCreateFragment(HomePage.class, tag);
        } else if (index == CurvedNavBar.TAB_HISTORY) {
            newFragment = fragmentStateManager.getOrCreateFragment(HistoryPage.class, tag);
        } else if (index == CurvedNavBar.TAB_PROFILE) {
            newFragment = fragmentStateManager.getOrCreateFragment(ProfilePage.class, tag);
        }

        if (newFragment != null) {
            fragmentCache.put(index, newFragment);
        }

        return newFragment;
    }

    private String getFragmentTag(int index) {
        if (index == CurvedNavBar.TAB_HOME) return "home_fragment";
        if (index == CurvedNavBar.TAB_HISTORY) return "history_fragment";
        if (index == CurvedNavBar.TAB_PROFILE) return "profile_fragment";
        return "unknown_fragment";
    }

    public void switchFragment(Fragment fragment) {
        FragmentTransaction transaction = fragmentManager.beginTransaction();

        transaction.setCustomAnimations(
                R.anim.fade_in,
                R.anim.fade_out,
                R.anim.fade_in,
                R.anim.fade_out
        );

        // Hide current fragment if it exists
        if (currentFragment != null && currentFragment.isAdded()) {
            transaction.hide(currentFragment);
        }

        // Show the new fragment (add if not already added)
        if (!fragment.isAdded()) {
            transaction.add(R.id.fragment_container, fragment, getFragmentTagFromFragment(fragment));
        } else {
            transaction.show(fragment);
        }

        transaction.commitNow();
        currentFragment = fragment;
        fragmentStateManager.setCurrentFragment(fragment);

        // Update action bar
        updateActionBarForFragment(fragment);
    }

    // Helper method to get tag from fragment
    private String getFragmentTagFromFragment(Fragment fragment) {
        if (fragment instanceof HomePage) return "home_fragment";
        if (fragment instanceof HistoryPage) return "history_fragment";
        if (fragment instanceof GabAIPage) return "gabai_fragment";
        if (fragment instanceof ProfilePage) return "profile_fragment";
        return "unknown_fragment";
    }

    private void updateActionBarForFragment(Fragment fragment) {
        if (actionBarContainer == null) return;

        if (fragment instanceof com.example.gabay.fragments.chapters.Chapter1) {
            showActionBarWithTitleAndBackButton("Chapter 1");
        } else if (fragment instanceof com.example.gabay.fragments.chapters.Chapter2) {
            showActionBarWithTitleAndBackButton("Chapter 2");
        } else if (fragment instanceof com.example.gabay.fragments.chapters.Chapter3) {
            showActionBarWithTitleAndBackButton("Chapter 3");
        } else if (fragment instanceof com.example.gabay.fragments.chapters.Chapter4) {
            showActionBarWithTitleAndBackButton("Chapter 4");
        } else if (fragment instanceof com.example.gabay.fragments.chapters.Chapter5) {
            showActionBarWithTitleAndBackButton("Chapter 5");
        } else {
            // Main bottom nav pages and any other fragments: hide action bar
            hideActionBar();
        }
    }

    public void showActionBarWithTitleAndBackButton(String title) {
        showActionBarWithTitle(title, null);

        // Ensure back button is visible and functional
        if (backButton != null) {
            backButton.setVisibility(View.VISIBLE);
        }
    }

    public void showActionBarWithTitle(String title) {
        showActionBarWithTitle(title, null);
    }

    public void showActionBarWithTitle(String title, String subtitle) {
        if (actionBarContainer != null) {
            actionBarContainer.setVisibility(android.view.View.VISIBLE);
        }
        if (actionBarTitle != null) {
            actionBarTitle.setText(title);
        }
    }

    public void hideActionBar() {
        if (actionBarContainer != null) {
            actionBarContainer.setVisibility(android.view.View.GONE);
        }
    }

    public void showActionBar() {
        if (actionBarContainer != null) {
            actionBarContainer.setVisibility(View.VISIBLE);
        }
    }

    private void updateActionBarForTopFragment() {
        Fragment top = fragmentManager.findFragmentById(R.id.fragment_container);
        if (top != null) {
            updateActionBarForFragment(top);
        } else {
            hideActionBar();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Resume session tracking when app comes to foreground
        SessionTracker.getInstance(this).resumeSession();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // End session when app goes to background
        SessionTracker.getInstance(this).endSession();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // End session and clear tracking
        SessionTracker.getInstance(this).endSession();

        // Clear fragment cache and state manager to prevent memory leaks
        if (fragmentCache != null) {
            fragmentCache.clear();
        }
        if (fragmentStateManager != null) {
            fragmentStateManager.clearFragments();
        }
    }

    // ==================================================================
    // Curved bottom navigation bar (notch + floating circle)
    // ==================================================================

    public static class CurvedNavBar extends FrameLayout {

        public interface OnTabSelectedListener {
            void onTabSelected(int index);
        }

        public static final int TAB_HOME = 0;
        public static final int TAB_HISTORY = 1;
        public static final int TAB_PROFILE = 2;

        private static final int TAB_COUNT = 3;
        private static final int[] ICONS = {
                R.drawable.ic_home,
                R.drawable.ic_time_notif,
                R.drawable.ic_profileid
        };
        private static final String[] LABELS = {"Home", "History", "Profile"};

        private static final int COLOR_ACTIVE = 0xFF6A12B5;
        private static final int COLOR_ICON_INACTIVE = 0xFF8A93A6;
        private static final int COLOR_LABEL_INACTIVE = 0xFF6B7385;
        private static final int COLOR_BAR = 0xFFFFFFFF;
        private static final int COLOR_BAR_SHADOW = 0x33000000;
        private static final long SLIDE_DURATION = 420L;

        private float density;
        private float barTop;
        private float barBottomInset;
        private float edgeInset;
        private float sidePad;
        private float cornerRadius;
        private float notchHalfWidth;
        private float notchDepth;
        private float circleSize;
        private float circleTop;
        private float totalHeight;

        private BarView barView;
        private final LinearLayout[] tabs = new LinearLayout[TAB_COUNT];
        private final ImageView[] tabIcons = new ImageView[TAB_COUNT];
        private final TextView[] tabLabels = new TextView[TAB_COUNT];
        private ImageView circle;

        private float notchX;
        private int selectedIndex = -1;
        private ValueAnimator slideAnimator;
        private OnTabSelectedListener listener;

        public CurvedNavBar(@NonNull Context context) {
            super(context);
            init(context);
        }

        public CurvedNavBar(@NonNull Context context, @Nullable AttributeSet attrs) {
            super(context, attrs);
            init(context);
        }

        public CurvedNavBar(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
            super(context, attrs, defStyleAttr);
            init(context);
        }

        private float dp(float value) {
            return value * density;
        }

        private void init(Context context) {
            density = getResources().getDisplayMetrics().density;

            barTop = dp(46);
            barBottomInset = dp(12);
            edgeInset = dp(8);
            sidePad = dp(20);
            cornerRadius = dp(22);
            notchHalfWidth = dp(34);
            notchDepth = dp(20);
            circleSize = dp(52);
            circleTop = dp(6);
            totalHeight = barTop + dp(64) + barBottomInset;

            setClipChildren(false);
            setClipToPadding(false);

            barView = new BarView(context);
            addView(barView, new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            TypedValue ripple = new TypedValue();
            context.getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless, ripple, true);

            for (int i = 0; i < TAB_COUNT; i++) {
                final int index = i;

                LinearLayout tab = new LinearLayout(context);
                tab.setOrientation(LinearLayout.VERTICAL);
                tab.setGravity(Gravity.CENTER_HORIZONTAL);
                tab.setPadding(0, Math.round(dp(8)), 0, 0);
                tab.setClickable(true);
                tab.setFocusable(true);
                tab.setContentDescription(LABELS[i]);
                if (ripple.resourceId != 0) {
                    tab.setBackgroundResource(ripple.resourceId);
                }
                tab.setOnClickListener(v -> setSelectedIndex(index, true, true));
                // Press feedback: shrink on touch, spring back on release
                tab.setOnTouchListener((v, event) -> {
                    int action = event.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        v.animate().cancel();
                        v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(90L)
                                .setInterpolator(new DecelerateInterpolator()).start();
                    } else if (action == MotionEvent.ACTION_UP
                            || action == MotionEvent.ACTION_CANCEL) {
                        v.animate().cancel();
                        v.animate().scaleX(1f).scaleY(1f).setDuration(240L)
                                .setInterpolator(new OvershootInterpolator(2.5f)).start();
                    }
                    return false;
                });

                ImageView icon = new ImageView(context);
                icon.setImageResource(ICONS[i]);
                icon.setColorFilter(COLOR_ICON_INACTIVE);
                icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                tab.addView(icon, new LinearLayout.LayoutParams(
                        Math.round(dp(22)), Math.round(dp(22))));

                TextView label = new TextView(context);
                label.setText(LABELS[i]);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                label.setTextColor(COLOR_LABEL_INACTIVE);
                label.setTypeface(null, Typeface.NORMAL);
                label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                labelParams.topMargin = Math.round(dp(8));
                tab.addView(label, labelParams);

                tabs[i] = tab;
                tabIcons[i] = icon;
                tabLabels[i] = label;

                addView(tab, new LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            circle = new ImageView(context);
            circle.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int pad = Math.round(dp(16));
            circle.setPadding(pad, pad, pad, pad);
            circle.setImageResource(ICONS[0]);
            circle.setColorFilter(COLOR_ACTIVE);
            circle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

            GradientDrawable circleBg = new GradientDrawable();
            circleBg.setShape(GradientDrawable.OVAL);
            circleBg.setColor(Color.WHITE);
            circle.setBackground(circleBg);
            circle.setElevation(dp(8));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                circle.setOutlineSpotShadowColor(Color.BLACK);
                circle.setOutlineAmbientShadowColor(COLOR_BAR_SHADOW);
            }
            addView(circle, new LayoutParams(
                    Math.round(circleSize), Math.round(circleSize)));
        }

        public void setOnTabSelectedListener(@Nullable OnTabSelectedListener listener) {
            this.listener = listener;
        }

        public int getSelectedIndex() {
            return selectedIndex;
        }

        public void setSelectedIndex(int index, boolean animate, boolean notify) {
            if (index < 0 || index >= TAB_COUNT) return;
            if (index == selectedIndex) return;

            final int previous = selectedIndex;
            selectedIndex = index;

            final boolean doAnimate = animate && previous >= 0 && getWidth() > 0;

            for (int i = 0; i < TAB_COUNT; i++) {
                final boolean active = (i == index);
                final TextView label = tabLabels[i];
                final int fromColor = label.getCurrentTextColor();
                final int toColor = active ? COLOR_ACTIVE : COLOR_LABEL_INACTIVE;

                label.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
                tabs[i].setSelected(active);

                float targetAlpha = active ? 0f : 1f;
                float targetScale = active ? 0.6f : 1f;
                ImageView icon = tabIcons[i];
                icon.animate().cancel();

                if (doAnimate) {
                    // Label color fades smoothly
                    ValueAnimator colorAnim = ValueAnimator.ofObject(
                            new ArgbEvaluator(), fromColor, toColor);
                    colorAnim.setDuration(260L);
                    colorAnim.addUpdateListener(
                            a -> label.setTextColor((Integer) a.getAnimatedValue()));
                    colorAnim.start();

                    // Icon fades + scales in/out
                    icon.animate()
                            .alpha(targetAlpha)
                            .scaleX(targetScale)
                            .scaleY(targetScale)
                            .setDuration(240L)
                            .setInterpolator(new DecelerateInterpolator())
                            .start();
                } else {
                    label.setTextColor(toColor);
                    icon.setAlpha(targetAlpha);
                    icon.setScaleX(targetScale);
                    icon.setScaleY(targetScale);
                }
            }

            circle.setImageResource(ICONS[index]);
            circle.setColorFilter(COLOR_ACTIVE);

            if (slideAnimator != null) {
                slideAnimator.cancel();
                slideAnimator = null;
            }

            if (doAnimate) {
                circle.animate().cancel();
                circle.setTranslationY(0f);
                circle.setScaleX(0.8f);
                circle.setScaleY(0.8f);
                circle.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(SLIDE_DURATION + 120L)
                        .setInterpolator(new OvershootInterpolator(1.6f))
                        .start();

                // The circle glides to the new tab and arcs up slightly on the way
                final float lift = dp(6);
                slideAnimator = ValueAnimator.ofFloat(notchX, centerX(index));
                slideAnimator.setDuration(SLIDE_DURATION);
                slideAnimator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
                slideAnimator.addUpdateListener(animation -> {
                    notchX = (float) animation.getAnimatedValue();
                    circle.setTranslationY(
                            -lift * (float) Math.sin(Math.PI * animation.getAnimatedFraction()));
                    applyNotch();
                });
                slideAnimator.start();
            } else {
                circle.setTranslationY(0f);
                notchX = centerX(index);
                applyNotch();
            }

            if (notify && listener != null) {
                listener.onTabSelected(index);
            }
        }

        private float centerX(int index) {
            float usable = getWidth() - 2f * sidePad;
            return sidePad + (index + 0.5f) * usable / TAB_COUNT;
        }

        private void applyNotch() {
            float min = centerX(0);
            float max = centerX(TAB_COUNT - 1);
            float x = Math.max(min, Math.min(max, notchX));
            barView.setNotchCenter(x);
            circle.setTranslationX(x - centerX(0));
        }

        private static int exactly(int px) {
            return MeasureSpec.makeMeasureSpec(px, MeasureSpec.EXACTLY);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int h = Math.round(totalHeight);
            setMeasuredDimension(w, h);

            barView.measure(exactly(w), exactly(h));

            int tabW = Math.round((w - 2f * sidePad) / TAB_COUNT);
            int tabH = Math.round(h - barTop - barBottomInset);
            for (int i = 0; i < TAB_COUNT; i++) {
                tabs[i].measure(exactly(tabW), exactly(tabH));
            }
            circle.measure(exactly(Math.round(circleSize)), exactly(Math.round(circleSize)));
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int w = right - left;
            int h = bottom - top;

            barView.layout(0, 0, w, h);

            float tabW = (w - 2f * sidePad) / TAB_COUNT;
            for (int i = 0; i < TAB_COUNT; i++) {
                int l = Math.round(sidePad + tabW * i);
                int t = Math.round(barTop);
                tabs[i].layout(l, t, l + tabs[i].getMeasuredWidth(), t + tabs[i].getMeasuredHeight());
            }

            int circleLeft = Math.round(centerX(0) - circleSize / 2f);
            int circleTopPx = Math.round(circleTop);
            circle.layout(circleLeft, circleTopPx,
                    circleLeft + circle.getMeasuredWidth(),
                    circleTopPx + circle.getMeasuredHeight());

            if (slideAnimator == null || !slideAnimator.isRunning()) {
                notchX = centerX(selectedIndex >= 0 ? selectedIndex : 0);
            }
            applyNotch();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (slideAnimator != null) {
                slideAnimator.cancel();
                slideAnimator = null;
            }
            super.onDetachedFromWindow();
        }

        /** Draws the white bar with the curved notch. */
        private class BarView extends View {

            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path path = new Path();
            private final RectF oval = new RectF();
            private float notchCenter;

            BarView(Context context) {
                super(context);
                setLayerType(LAYER_TYPE_SOFTWARE, null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(COLOR_BAR);
                paint.setShadowLayer(dp(12), 0f, dp(4), COLOR_BAR_SHADOW);
            }

            void setNotchCenter(float x) {
                notchCenter = x;
                invalidate();
            }

            @Override
            protected void onDraw(Canvas canvas) {
                float l = edgeInset;
                float r = getWidth() - edgeInset;
                float top = barTop;
                float bottom = getHeight() - barBottomInset;
                float rad = cornerRadius;
                float cx = notchCenter;
                float hw = notchHalfWidth;
                float bowl = top + notchDepth;

                path.reset();
                path.moveTo(l + rad, top);
                path.lineTo(cx - hw, top);
                path.cubicTo(cx - hw * 0.6f, top, cx - hw * 0.7f, bowl, cx, bowl);
                path.cubicTo(cx + hw * 0.7f, bowl, cx + hw * 0.6f, top, cx + hw, top);
                path.lineTo(r - rad, top);

                oval.set(r - 2 * rad, top, r, top + 2 * rad);
                path.arcTo(oval, 270f, 90f);
                path.lineTo(r, bottom - rad);

                oval.set(r - 2 * rad, bottom - 2 * rad, r, bottom);
                path.arcTo(oval, 0f, 90f);
                path.lineTo(l + rad, bottom);

                oval.set(l, bottom - 2 * rad, l + 2 * rad, bottom);
                path.arcTo(oval, 90f, 90f);
                path.lineTo(l, top + rad);

                oval.set(l, top, l + 2 * rad, top + 2 * rad);
                path.arcTo(oval, 180f, 90f);
                path.close();

                canvas.drawPath(path, paint);
            }
        }
    }
}