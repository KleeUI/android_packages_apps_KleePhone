package org.kleeui.phone;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.icu.text.Transliterator;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.telecom.TelecomManager;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.view.animation.PathInterpolator;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PhoneActivity extends Activity {
    private static final int GREEN = 0xff5aa654;
    private static final int WHITE = 0xffeeeeee;
    private static final int MUTED = 0xff999999;
    private static final int RED = 0xffec635e;
    private static final int ROLE_REQUEST = 12;
    private static final int ACCESS_REQUEST = 13;
    private static final int CALL_REQUEST = 14;
    private static final int STAR_REQUEST = 15;
    private static final int EDITOR_ACCESS_REQUEST = 16;
    private static final int EDITOR_REQUEST = 17;
    private static final String STATE_PENDING_EDITOR = "pendingContactEditor";
    private static final PathInterpolator EASE = new PathInterpolator(.2f, .74f, .2f, 1);
    private final String[] titles = new String[3];
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::load;
    private final ContentObserver observer = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) {
            main.removeCallbacks(refresh);
            main.postDelayed(refresh, 120);
        }
    };
    private final ArrayList<Row> rows = new ArrayList<>();
    private final Map<String, Integer> sections = new LinkedHashMap<>();
    private final int[] listPosition = new int[3];
    private final int[] listOffset = new int[3];
    private FrameLayout root, scene, page, detail;
    private LinearLayout chrome;
    private ListView list;
    private RowAdapter adapter;
    private PhoneDock dock;
    private PhoneKeypad keypad;
    private IconButton fab;
    private LinearLayout rail;
    private TextView heading;
    private EditText search;
    private View searchContainer, filters;
    private boolean missed, padOpen, watching, detailClosing;
    private boolean edgeCandidate, edgeDragging, ignoreSearch;
    private float edgeX, edgeY;
    private int tab, loadGeneration;
    private int accent, background, surface, surfaceHigh, outline;
    private List<PhoneData.Contact> contacts = List.of();
    private List<PhoneData.Recent> recents = List.of();
    private Map<Long, String> contactSections = Map.of();
    private PhoneData.Contact pendingStar;
    private boolean pendingStarValue;
    private Intent pendingEditor;
    private String pendingNumber;
    private boolean pendingVideo;
    private android.animation.ValueAnimator dialIconAnimation;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        titles[0] = getString(R.string.app_name);
        titles[1] = getString(R.string.tab_contacts);
        titles[2] = getString(R.string.tab_favorites);
        createInterface();
        if (state != null) {
            pendingEditor = state.getParcelable(STATE_PENDING_EDITOR);
            missed = state.getBoolean("missed");
            selectTab(state.getInt("tab"), false);
            keypad.setNumber(state.getString("number", ""));
            if (state.getBoolean("pad")) openPad(false);
        } else {
            handlePhoneIntent(getIntent());
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handlePhoneIntent(intent);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("tab", tab);
        state.putBoolean("missed", missed);
        state.putBoolean("pad", padOpen);
        state.putString("number", keypad.getNumber());
        state.putParcelable(STATE_PENDING_EDITOR, pendingEditor);
    }

    @Override protected void onStart() {
        super.onStart();
        registerObservers();
        load();
    }

    @Override protected void onStop() {
        if (watching) getContentResolver().unregisterContentObserver(observer);
        watching = false;
        main.removeCallbacks(refresh);
        super.onStop();
    }

    @Override protected void onDestroy() {
        cancelDialIcon();
        main.removeCallbacksAndMessages(null);
        worker.shutdownNow();
        super.onDestroy();
    }

    private void createInterface() {
        accent = getColor(R.color.phone_accent);
        background = getColor(R.color.phone_background);
        surface = getColor(R.color.phone_surface);
        surfaceHigh = getColor(R.color.phone_surface_high);
        outline = getColor(R.color.phone_outline);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setNavigationBarContrastEnforced(false);
        root = new FrameLayout(this);
        root.setBackgroundColor(background);
        scene = new FrameLayout(this);
        root.addView(scene, frame(-1, -1, Gravity.FILL));
        page = new FrameLayout(this);
        scene.addView(page, frame(-1, -1, Gravity.FILL));
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setVerticalScrollBarEnabled(false);
        list.setItemsCanFocus(true);
        page.addView(list, frame(-1, -1, Gravity.FILL));

        filters = createFilters();
        list.addHeaderView(filters, null, false);
        adapter = new RowAdapter();
        list.setAdapter(adapter);
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(android.widget.AbsListView view, int state) {}
            @Override public void onScroll(android.widget.AbsListView view, int first, int visible, int total) {
                View top = list.getChildAt(0);
                if (chrome != null && first == 0 && top == filters) {
                    filters.setAlpha(Math.max(0f, Math.min(1f, (top.getBottom() - chrome.getBottom()) / (float) dp(45))));
                }
            }
        });
        rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER);
        TextView index = label("#\nA\nB\nC\nD\nE\nF\nG\nH\nI\nJ\nK\nL\nM\nN\nO\nP\nQ\nR\nS\nT\nU\nV\nW\nX\nY\nZ", 8, MUTED, false);
        index.setGravity(Gravity.CENTER);
        index.setIncludeFontPadding(false);
        rail.addView(index, new LinearLayout.LayoutParams(dp(22), -2));
        index.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) return true;
            String[] letters = index.getText().toString().split("\n");
            int position = Math.min(letters.length - 1, Math.max(0,
                    (int) (event.getY() * letters.length / Math.max(1, index.getHeight()))));
            Integer row = sections.get(letters[position]);
            if (row != null) list.setSelectionFromTop(row + 1, list.getPaddingTop());
            return true;
        });
        FrameLayout.LayoutParams railParams = frame(dp(22), -1, Gravity.END);
        railParams.bottomMargin = dp(78);
        railParams.topMargin = dp(144);
        page.addView(rail, railParams);

        chrome = column();
        chrome.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{background, withAlpha(background, .98f), withAlpha(background, .9f),
                        withAlpha(background, 0f)}));
        page.addView(chrome, frame(-1, -2, Gravity.TOP));
        LinearLayout header = row();
        header.setPadding(dp(16), 0, dp(16), 0);
        heading = label(titles[0], 25, WHITE, true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -1, 1));
        heading.setGravity(Gravity.CENTER_VERTICAL);
        IconButton add = button("add", R.string.add, surface, WHITE, 21);
        add.setOnClickListener(v -> openContactEditor(false, null));
        header.addView(add, square(40));
        add.setVisibility(View.GONE);
        IconButton menu = button("menu", R.string.menu, surface, WHITE, 21);
        menu.setOnClickListener(this::showMenu);
        LinearLayout.LayoutParams menuParams = square(40);
        menuParams.leftMargin = dp(6);
        header.addView(menu, menuParams);
        chrome.addView(header, new LinearLayout.LayoutParams(-1, dp(56)));
        chrome.setTag(add);
        searchContainer = createSearch();
        chrome.addView(searchContainer, new LinearLayout.LayoutParams(-1, dp(47)));

        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{withAlpha(background, 0f), withAlpha(background, .46f),
                        withAlpha(background, .96f)}));
        scene.addView(shade, frame(-1, dp(82), Gravity.BOTTOM));
        keypad = new PhoneKeypad(this, () -> closePad(true), number -> place(number, false));
        keypad.setVisibility(View.GONE);
        scene.addView(keypad, frame(-1, -2, Gravity.BOTTOM));
        fab = button("keypad", R.string.keypad, GREEN, 0xffeef7e9, 27);
        fab.setOnClickListener(v -> openPad(true));
        scene.addView(fab, frame(dp(54), dp(54), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        dock = new PhoneDock(this, titles, indexValue -> selectTab(indexValue, true));
        dock.setBackdrop(scene);
        root.addView(dock, frame(dp(230), dp(54), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            root.setPadding(safe.left, 0, safe.right, 0);
            chrome.setPadding(0, safe.top + dp(4), 0, dp(7));
            updatePageInsets(safe.top);
            bottom(dock, safe.bottom + dp(8));
            bottom(fab, safe.bottom + dp(77));
            keypad.setDockClearance(safe.bottom + dp(77));
            if (detail != null) detail.getChildAt(0).setPadding(0, safe.top + dp(4), 0, safe.bottom);
            return insets;
        });
        root.setFocusableInTouchMode(true);
        setContentView(root);
        root.requestFocus();
        selectTab(0, false);
    }

    private void updatePageInsets(int top) {
        list.setPadding(0, top + dp(tab == 1 ? 102 : 63), 0, dp(86));
    }

    private View createFilters() {
        FrameLayout outer = new FrameLayout(this);
        outer.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, dp(48)));
        FrameLayout pill = new FrameLayout(this);
        pill.setBackground(round(surface, 25, outline));
        pill.setPadding(dp(4), dp(4), dp(4), dp(4));
        FrameLayout.LayoutParams p = frame(-1, dp(39), Gravity.TOP);
        p.setMargins(dp(16), 0, dp(16), 0);
        outer.addView(pill, p);
        View marker = new View(this);
        marker.setBackground(round(surfaceHigh, 22, 0));
        pill.addView(marker, frame(0, -1, Gravity.TOP | Gravity.LEFT));
        LinearLayout labels = row();
        ColorStateList filterColors = new ColorStateList(
                new int[][]{{android.R.attr.state_selected}, {}}, new int[]{accent, WHITE});
        for (int i = 0; i < 2; i++) {
            boolean target = i == 1;
            TextView label = label(getString(target ? R.string.missed_calls : R.string.all_calls), 13, WHITE, true);
            label.setTextColor(filterColors);
            label.setGravity(Gravity.CENTER);
            label.setFocusable(true);
            label.setOnClickListener(v -> {
                if (missed == target) return;
                missed = target;
                updateFilters(true);
                fillRows();
                list.setSelection(0);
                list.animate().alpha(.72f).setDuration(68).withEndAction(
                        () -> list.animate().alpha(1f).setDuration(155).start()).start();
            });
            labels.addView(label, new LinearLayout.LayoutParams(0, -1, 1));
        }
        pill.addView(labels, frame(-1, -1, Gravity.FILL));
        pill.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int width = (r - l - pill.getPaddingLeft() - pill.getPaddingRight()) / 2;
            if (marker.getLayoutParams().width != width) {
                marker.getLayoutParams().width = width;
                marker.requestLayout();
                marker.setTranslationX(missed ? width : 0);
            }
        });
        outer.setTag(pill);
        return outer;
    }

    private void updateFilters(boolean animated) {
        FrameLayout pill = (FrameLayout) filters.getTag();
        View marker = pill.getChildAt(0);
        LinearLayout labels = (LinearLayout) pill.getChildAt(1);
        labels.getChildAt(0).setSelected(!missed);
        labels.getChildAt(1).setSelected(missed);
        float x = missed ? marker.getLayoutParams().width : 0;
        if (animated) marker.animate().translationX(x).setInterpolator(EASE).setDuration(235).start();
        else marker.setTranslationX(x);
    }

    private View createSearch() {
        FrameLayout container = new FrameLayout(this);
        LinearLayout field = row();
        field.setBackground(round(surface, 24, 0));
        IconButton lens = new IconButton("search", MUTED, 15);
        field.addView(lens, new LinearLayout.LayoutParams(dp(34), -1));
        search = new EditText(this);
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setPadding(0, 0, dp(12), 0);
        search.setTextColor(WHITE);
        search.setHintTextColor(MUTED);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        field.addView(search, new LinearLayout.LayoutParams(0, -1, 1));
        FrameLayout.LayoutParams pad = frame(-1, dp(38), Gravity.TOP);
        pad.setMargins(dp(16), 0, dp(16), 0);
        container.addView(field, pad);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (tab == 1 && !ignoreSearch) {
                    fillRows();
                    list.setSelection(0);
                }
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        return container;
    }

    private void selectTab(int target, boolean animate) {
        if (target < 0 || target >= titles.length) return;
        if (target == tab && animate) return;
        rememberListPosition();
        if (target != tab) {
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(search.getWindowToken(), 0);
            search.clearFocus();
            ignoreSearch = true;
            search.setText("");
            ignoreSearch = false;
        }
        if (target != 0 && padOpen) closePad(false);
        tab = target;
        dock.setSelected(tab);
        heading.setText(titles[tab]);
        searchContainer.setVisibility(tab == 1 ? View.VISIBLE : View.GONE);
        ((View) chrome.getTag()).setVisibility(tab == 0 ? View.GONE : View.VISIBLE);
        filters.setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
        filters.getLayoutParams().height = tab == 0 ? dp(48) : 0;
        filters.requestLayout();
        filters.setAlpha(1);
        updateFilters(false);
        fab.setVisibility(tab == 0 && !padOpen ? View.VISIBLE : View.GONE);
        WindowInsets insets = root.getRootWindowInsets();
        updatePageInsets(insets == null ? dp(24) : insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()).top);
        fillRows();
        restoreListPosition();
        if (animate) {
            list.animate().cancel();
            list.setAlpha(.58f);
            list.setTranslationY(dp(4));
            list.animate().alpha(1).translationY(0).setInterpolator(EASE).setDuration(200).start();
        }
    }

    private void rememberListPosition() {
        View first = list.getChildAt(0);
        if (first != null) {
            listPosition[tab] = list.getFirstVisiblePosition();
            listOffset[tab] = first.getTop() - list.getPaddingTop();
        }
    }

    private void restoreListPosition() {
        list.setSelectionFromTop(listPosition[tab], listOffset[tab]);
    }

    private void fillRows() {
        rows.clear();
        sections.clear();
        if (tab == 0) {
            for (PhoneData.RecentGroup group : PhoneData.groupRecents(recents, missed)) {
                PhoneData.Recent call = group.latest;
                PhoneData.Contact contact = PhoneData.findContact(contacts, call.number);
                String title = callerName(call, contact);
                if (group.calls.size() > 1) title += " (" + group.calls.size() + ")";
                String subtitle = contact != null && !TextUtils.isEmpty(contact.label)
                        ? contact.label + " · " + call.formattedNumber
                        : (!TextUtils.isEmpty(call.name) ? call.formattedNumber : call.label);
                rows.add(new Row(title, subtitle, shortDate(call.date), null, contact, call, false));
            }
            if (rows.isEmpty()) {
                empty(!isDefault() ? R.string.default_phone : !granted(Manifest.permission.READ_CALL_LOG)
                        ? R.string.authorize : missed ? R.string.no_missed : R.string.no_calls);
            }
        } else {
            String query = tab == 1 ? search.getText().toString().trim().toLowerCase(Locale.getDefault()) : "";
            if (tab == 1 && query.isEmpty()) {
                rows.add(new Row(getString(R.string.my_card), getString(R.string.contact_profile), "", null, null, null, true));
            }
            for (PhoneData.Contact contact : contacts) {
                if ((tab == 2 && !contact.starred) || !matches(contact, query)) continue;
                if (tab == 1 && query.isEmpty()) {
                    String section = contactSections.getOrDefault(contact.id, "#");
                    if (!sections.containsKey(section)) {
                        sections.put(section, rows.size());
                        rows.add(new Row(section, "", "", null, null, null, false));
                    }
                }
                rows.add(new Row(contact.name, "", "", contact.photoUri, contact, null, false));
            }
            if (rows.isEmpty() || rows.size() == 1 && rows.get(0).profile) {
                empty(tab == 2 ? R.string.no_favorites : query.isEmpty() ? R.string.no_contacts : R.string.no_results);
            }
        }
        rail.setVisibility(tab == 1 && !sections.isEmpty() ? View.VISIBLE : View.GONE);
        search.setHint(getString(R.string.search_contacts, contacts.size()));
        adapter.notifyDataSetChanged();
    }

    private boolean matches(PhoneData.Contact contact, String query) {
        if (query.isEmpty() || contact.name.toLowerCase(Locale.getDefault()).contains(query)) return true;
        for (PhoneData.PhoneNumber number : contact.numbers) {
            if (number.number.contains(query) || number.formattedNumber.contains(query)) return true;
        }
        return false;
    }

    private static String sectionOf(String name) {
        if (!name.isEmpty()) {
            char letter = Character.toUpperCase(name.charAt(0));
            if (letter >= 'A' && letter <= 'Z') return String.valueOf(letter);
        }
        return "#";
    }

    private void empty(int message) {
        rows.add(new Row(getString(message), "", "", null, null, null, false));
    }

    private String callerName(PhoneData.Recent recent, PhoneData.Contact contact) {
        if (contact != null) return contact.name;
        if (!TextUtils.isEmpty(recent.name)) return recent.name;
        return TextUtils.isEmpty(recent.formattedNumber) ? getString(R.string.unknown) : recent.formattedNumber;
    }

    private String shortDate(long epoch) {
        LocalDate date = Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()).toLocalDate();
        LocalDate today = LocalDate.now();
        if (date.equals(today)) return DateFormat.getTimeFormat(this).format(new Date(epoch));
        if (date.equals(today.minusDays(1))) return getString(R.string.yesterday);
        String format = DateFormat.getBestDateTimePattern(Locale.getDefault(), date.getYear() == today.getYear() ? "Md" : "yMd");
        return DateFormat.format(format, epoch).toString();
    }

    private void registerObservers() {
        if (watching) return;
        ContentResolver content = getContentResolver();
        if (granted(Manifest.permission.READ_CONTACTS)) {
            content.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer);
            watching = true;
        }
        if (granted(Manifest.permission.READ_CALL_LOG)) {
            content.registerContentObserver(CallLog.Calls.CONTENT_URI, true, observer);
            watching = true;
        }
    }

    private void load() {
        if (worker.isShutdown()) return;
        int generation = ++loadGeneration;
        worker.execute(() -> {
            List<PhoneData.Contact> newContacts = PhoneData.loadContacts(this);
            List<PhoneData.Recent> newRecents = PhoneData.loadRecents(this);
            Collator sort = Collator.getInstance(Locale.getDefault());
            ArrayList<PhoneData.Contact> ordered = new ArrayList<>(newContacts);
            Map<Long, String> indexes = new LinkedHashMap<>();
            Transliterator latin = Transliterator.getInstance("Han-Latin; Latin-ASCII");
            for (PhoneData.Contact contact : ordered) {
                String section = sectionOf(contact.name);
                if ("#".equals(section) && !contact.name.isEmpty()
                        && Character.isLetter(contact.name.codePointAt(0))) {
                    section = sectionOf(latin.transliterate(contact.name));
                }
                indexes.put(contact.id, section);
            }
            ordered.sort((a, b) -> {
                int section = indexes.get(a.id).compareTo(indexes.get(b.id));
                return section == 0 ? sort.compare(a.name, b.name) : section;
            });
            main.post(() -> {
                if (isDestroyed() || generation != loadGeneration) return;
                rememberListPosition();
                contacts = ordered;
                recents = newRecents;
                contactSections = indexes;
                fillRows();
                restoreListPosition();
            });
        });
    }

    private void handlePhoneIntent(Intent intent) {
        String action = intent.getAction();
        Uri data = intent.getData();
        boolean view = Intent.ACTION_VIEW.equals(action);
        boolean telephone = data != null && "tel".equals(data.getScheme());
        boolean history = view && CallLog.Calls.CONTENT_TYPE.equals(intent.getType());
        if (!history && !Intent.ACTION_DIAL.equals(action) && !(view && telephone)) return;

        if (detail != null) {
            detail.animate().cancel();
            root.removeView(detail);
            detail = null;
            detailClosing = false;
            scene.animate().cancel();
            scene.setTranslationX(0);
            scene.setAlpha(1);
            dock.animate().cancel();
            dock.setAlpha(1);
            dock.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            scene.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        }

        if (history) {
            closePad(false);
            missed = false;
            selectTab(0, false);
            listPosition[0] = 0;
            listOffset[0] = 0;
            restoreListPosition();
            return;
        }

        selectTab(0, false);
        keypad.setNumber(telephone ? data.getSchemeSpecificPart() : "");
        openPad(false);
    }

    private void openPad(boolean animate) {
        if (padOpen || tab != 0) return;
        padOpen = true;
        cancelDialIcon();
        keypad.animate().cancel();
        fab.animate().cancel();
        fab.setTranslationY(0);
        fab.morph = 0;
        fab.setVisibility(animate ? View.VISIBLE : View.GONE);
        keypad.setVisibility(View.VISIBLE);
        keypad.setTranslationY(0);
        if (!animate || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            fab.setVisibility(View.GONE);
            keypad.getCallButton().setAlpha(1);
            return;
        }
        View call = keypad.getCallButton();
        call.setAlpha(0);
        keypad.setTranslationY(dp(395));
        keypad.post(() -> {
            if (!padOpen) return;
            keypad.setTranslationY(keypad.getHeight());
            keypad.animate().translationY(0).setInterpolator(EASE).setDuration(330).start();
            animateDialIcon(true);
        });
    }

    private void closePad(boolean animate) {
        if (!padOpen) return;
        padOpen = false;
        View call = keypad.getCallButton();
        call.animate().cancel();
        call.setAlpha(1);
        keypad.animate().cancel();
        fab.animate().cancel();
        fab.setScaleX(1);
        fab.setScaleY(1);
        fab.setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
        fab.setAlpha(1);
        if (!animate || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            cancelDialIcon();
            fab.morph = 0;
            fab.invalidate();
            keypad.setVisibility(View.GONE);
            keypad.setTranslationY(0);
            return;
        }
        call.setAlpha(0);
        animateDialIcon(false);
        keypad.animate().translationY(keypad.getHeight()).setInterpolator(EASE).setDuration(270)
                .withEndAction(() -> {
                    if (padOpen) return;
                    keypad.setVisibility(View.GONE);
                    keypad.setTranslationY(0);
                }).start();
    }

    private void cancelDialIcon() {
        if (dialIconAnimation != null) {
            android.animation.ValueAnimator previous = dialIconAnimation;
            dialIconAnimation = null;
            previous.cancel();
        }
        fab.setClickable(true);
    }

    private void animateDialIcon(boolean opening) {
        cancelDialIcon();
        fab.setClickable(false);
        fab.morph = opening ? 0 : 1;
        dialIconAnimation = android.animation.ValueAnimator.ofFloat(fab.morph, opening ? 1 : 0);
        dialIconAnimation.setInterpolator(EASE);
        dialIconAnimation.setDuration(opening ? 330 : 250);
        dialIconAnimation.addUpdateListener(animation -> {
            fab.morph = (float) animation.getAnimatedValue();
            fab.invalidate();
        });
        dialIconAnimation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                if (dialIconAnimation != animator || padOpen != opening) return;
                dialIconAnimation = null;
                fab.setClickable(true);
                if (opening) {
                    fab.setVisibility(View.GONE);
                    keypad.getCallButton().setAlpha(1);
                }
            }
        });
        dialIconAnimation.start();
    }

    private void showMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        if (!isDefault()) menu.getMenu().add(R.string.default_phone).setOnMenuItemClickListener(item -> {
            requestRole();
            return true;
        });
        menu.getMenu().add(R.string.authorize).setOnMenuItemClickListener(item -> {
            requestAccess();
            return true;
        });
        if (tab == 0) menu.getMenu().add(R.string.keypad).setOnMenuItemClickListener(item -> {
            if (padOpen) closePad(true); else openPad(true);
            return true;
        });
        menu.show();
    }

    private boolean isDefault() {
        RoleManager roles = getSystemService(RoleManager.class);
        return roles.isRoleAvailable(RoleManager.ROLE_DIALER) && roles.isRoleHeld(RoleManager.ROLE_DIALER);
    }

    private void requestRole() {
        RoleManager roles = getSystemService(RoleManager.class);
        if (roles.isRoleAvailable(RoleManager.ROLE_DIALER) && !isDefault()) {
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_DIALER), ROLE_REQUEST);
        }
    }

    private void requestAccess() {
        ArrayList<String> permissions = new ArrayList<>();
        if (!granted(Manifest.permission.READ_CONTACTS)) permissions.add(Manifest.permission.READ_CONTACTS);
        if (isDefault() && !granted(Manifest.permission.READ_CALL_LOG)) permissions.add(Manifest.permission.READ_CALL_LOG);
        if (isDefault() && Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!permissions.isEmpty()) requestPermissions(permissions.toArray(new String[0]), ACCESS_REQUEST);
    }

    private boolean granted(String permission) { return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == ROLE_REQUEST && result == RESULT_OK) requestAccess();
        if (code == EDITOR_REQUEST && result == RESULT_OK) closeDetails();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == CALL_REQUEST) {
            String number = pendingNumber;
            pendingNumber = null;
            if (number != null && granted(Manifest.permission.CALL_PHONE)) place(number, pendingVideo);
        }
        if (code == STAR_REQUEST) {
            PhoneData.Contact contact = pendingStar;
            pendingStar = null;
            if (contact != null && granted(Manifest.permission.WRITE_CONTACTS)) changeFavorite(contact, pendingStarValue);
        }
        if (code == EDITOR_ACCESS_REQUEST) {
            Intent editor = pendingEditor;
            pendingEditor = null;
            if (editor != null && granted(Manifest.permission.READ_CONTACTS)
                    && granted(Manifest.permission.WRITE_CONTACTS)) {
                startActivityForResult(editor, EDITOR_REQUEST);
                return;
            }
            if (editor != null) {
                Toast.makeText(this, R.string.contact_editor_permission, Toast.LENGTH_SHORT).show();
            }
        }
        if (code == ACCESS_REQUEST || code == EDITOR_ACCESS_REQUEST) {
            if (watching) getContentResolver().unregisterContentObserver(observer);
            watching = false;
            registerObservers();
            load();
        }
    }

    private void place(String number, boolean video) {
        if (TextUtils.isEmpty(number)) return;
        if (!granted(Manifest.permission.CALL_PHONE)) {
            pendingNumber = number;
            pendingVideo = video;
            requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, CALL_REQUEST);
            return;
        }
        try {
            Bundle extras = new Bundle();
            if (video) extras.putInt(TelecomManager.EXTRA_START_CALL_WITH_VIDEO_STATE,
                    android.telecom.VideoProfile.STATE_BIDIRECTIONAL);
            getSystemService(TelecomManager.class).placeCall(Uri.fromParts("tel", number, null), extras);
        } catch (SecurityException | IllegalArgumentException error) {
            Toast.makeText(this, R.string.call_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void editContact(PhoneData.Contact contact) {
        external(new Intent(Intent.ACTION_EDIT, contact.lookupUri));
    }

    private void openContactEditor(boolean profile, String number) {
        if (pendingEditor != null) return;
        Intent editor = new Intent(this, ContactEditorActivity.class)
                .putExtra(ContactEditorActivity.EXTRA_PROFILE, profile);
        if (!TextUtils.isEmpty(number)) editor.putExtra(ContactsContract.Intents.Insert.PHONE, number);

        ArrayList<String> permissions = new ArrayList<>();
        if (!granted(Manifest.permission.READ_CONTACTS)) permissions.add(Manifest.permission.READ_CONTACTS);
        if (!granted(Manifest.permission.WRITE_CONTACTS)) permissions.add(Manifest.permission.WRITE_CONTACTS);
        if (permissions.isEmpty()) {
            startActivityForResult(editor, EDITOR_REQUEST);
        } else {
            pendingEditor = editor;
            requestPermissions(permissions.toArray(new String[0]), EDITOR_ACCESS_REQUEST);
        }
    }

    private void showAddContactOptions(View anchor, String number) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(R.string.contact_create).setOnMenuItemClickListener(item -> {
            openContactEditor(false, number);
            return true;
        });
        menu.getMenu().add(R.string.contact_add_existing).setOnMenuItemClickListener(item -> {
            external(new Intent(Intent.ACTION_INSERT_OR_EDIT)
                    .setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE)
                    .putExtra(ContactsContract.Intents.Insert.PHONE, number));
            return true;
        });
        menu.show();
    }

    private void external(Intent intent) {
        try { startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException exception) {
            Toast.makeText(this, R.string.no_external_app, Toast.LENGTH_SHORT).show();
        }
    }

    private void changeFavorite(PhoneData.Contact contact, boolean starred) {
        if (!granted(Manifest.permission.WRITE_CONTACTS)) {
            pendingStar = contact;
            pendingStarValue = starred;
            requestPermissions(new String[]{Manifest.permission.WRITE_CONTACTS}, STAR_REQUEST);
            return;
        }
        worker.execute(() -> {
            if (PhoneData.setStarred(this, contact, starred)) main.post(this::load);
        });
    }

    private void showDetails(Row item) {
        if (detail != null) return;
        detailClosing = false;
        closePad(false);
        PhoneData.Contact contact = item.contact;
        PhoneData.Recent recent = item.call;
        String name = recent == null ? item.title : callerName(recent, contact);
        String number = recent == null ? contact.number : recent.number;
        FrameLayout panel = new FrameLayout(this);
        panel.setBackgroundColor(background);
        panel.setClickable(true);
        detail = panel;
        LinearLayout screen = column();
        WindowInsets insets = root.getRootWindowInsets();
        if (insets != null) {
            android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            screen.setPadding(0, safe.top + dp(4), 0, safe.bottom);
        }
        panel.addView(screen, frame(-1, -1, Gravity.FILL));
        LinearLayout top = row();
        top.setPadding(dp(16), 0, dp(16), 0);
        IconButton back = button("back", R.string.back, surface, WHITE, 23);
        top.addView(back, square(40));
        back.setOnClickListener(v -> closeDetails());
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        if (contact != null) {
            IconButton edit = button("edit", R.string.edit, surface, WHITE, 22);
            edit.setOnClickListener(v -> editContact(contact));
            top.addView(edit, square(40));
            boolean[] selected = {contact.starred};
            IconButton star = button(selected[0] ? "star" : "star_outline",
                    selected[0] ? R.string.remove_favorite : R.string.add_favorite,
                    surface, selected[0] ? accent : WHITE, 23);
            star.setOnClickListener(v -> {
                boolean next = !selected[0];
                changeFavorite(contact, next);
                if (granted(Manifest.permission.WRITE_CONTACTS)) {
                    selected[0] = next;
                    star.icon = next ? "star" : "star_outline";
                    star.tint = next ? accent : WHITE;
                    star.setContentDescription(getString(next ? R.string.remove_favorite : R.string.add_favorite));
                    star.invalidate();
                }
            });
            LinearLayout.LayoutParams p = square(40);
            p.leftMargin = dp(8);
            top.addView(star, p);
        } else if (recent != null && recent.canDial()) {
            IconButton add = button("add", R.string.add, surface, WHITE, 21);
            add.setOnClickListener(v -> showAddContactOptions(v, number));
            top.addView(add, square(40));
        }
        screen.addView(top, new LinearLayout.LayoutParams(-1, dp(56)));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout body = column();
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(dp(16), dp(27), dp(16), dp(25));
        scroll.addView(body);
        View icon = avatar(name, contact == null ? null : contact.photoUri, 112);
        body.addView(icon, new LinearLayout.LayoutParams(dp(112), dp(112)));
        TextView displayName = label(name, 33, WHITE, true);
        displayName.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nameSize = new LinearLayout.LayoutParams(-1, -2);
        nameSize.topMargin = dp(20);
        body.addView(displayName, nameSize);
        if (!number.isEmpty()) {
            LinearLayout actions = row();
            actions.setGravity(Gravity.CENTER);
            detailButton(actions, "phone", R.string.call_phone, () -> place(number, false));
            detailButton(actions, "video", R.string.video_call, () -> place(number, true));
            detailButton(actions, "message", R.string.message,
                    () -> external(new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(70));
            p.topMargin = dp(16);
            body.addView(actions, p);
        }
        if (contact != null) {
            for (PhoneData.PhoneNumber value : contact.numbers) {
                addNumberCard(body, value.formattedNumber, value.label, () -> place(value.number, false));
            }
        } else if (!number.isEmpty()) {
            addNumberCard(body, recent.formattedNumber, recent.label, () -> place(number, false));
        }
        LinearLayout history = column();
        body.addView(history, new LinearLayout.LayoutParams(-1, -2));
        if (!number.isEmpty()) worker.execute(() -> {
            List<PhoneData.Recent> entries = PhoneData.loadHistory(this, number);
            main.post(() -> {
                if (detail != panel || entries.isEmpty()) return;
                TextView title = label(getString(R.string.call_history), 14, MUTED, false);
                title.setPadding(dp(10), dp(21), 0, dp(10));
                history.addView(title);
                LinearLayout card = column();
                card.setBackground(round(surface, 19, outline));
                for (PhoneData.Recent entry : entries) {
                    String kind = getString(entry.isMissed() ? R.string.missed_calls :
                            entry.type == CallLog.Calls.OUTGOING_TYPE ? R.string.outgoing : R.string.incoming);
                    TextView line = label(shortDate(entry.date) + "   ·   " + kind + "   ·   "
                            + getString(R.string.call_duration, entry.duration), 14,
                            entry.isMissed() ? RED : WHITE, false);
                    line.setPadding(dp(12), 0, dp(12), 0);
                    line.setGravity(Gravity.CENTER_VERTICAL);
                    card.addView(line, new LinearLayout.LayoutParams(-1, dp(46)));
                }
                history.addView(card, new LinearLayout.LayoutParams(-1, -2));
            });
        });
        root.addView(panel, frame(-1, -1, Gravity.FILL));
        panel.setTranslationX(root.getWidth());
        panel.animate().translationX(0).setInterpolator(EASE).setDuration(290).start();
        scene.animate().translationX(-dp(23)).alpha(.78f).setDuration(290).setInterpolator(EASE).start();
        dock.animate().alpha(0).setDuration(160).start();
        dock.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        scene.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        panel.setAccessibilityPaneTitle(name);
    }

    private void detailButton(LinearLayout actions, String icon, int caption, Runnable click) {
        IconButton control = button(icon, caption, surfaceHigh, WHITE, 26);
        LinearLayout.LayoutParams p = square(54);
        p.leftMargin = p.rightMargin = dp(15);
        actions.addView(control, p);
        control.setOnClickListener(v -> click.run());
    }

    private void addNumberCard(LinearLayout body, String number, String type, Runnable click) {
        LinearLayout card = column();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(7), dp(12), dp(7));
        card.setBackground(ripple(round(surface, 19, outline)));
        card.addView(label(number, 16, WHITE, false));
        if (!type.isEmpty()) card.addView(label(type, 13, MUTED, false));
        card.setOnClickListener(v -> click.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(67));
        p.topMargin = dp(9);
        body.addView(card, p);
    }

    private void closeDetails() {
        if (detail == null || detailClosing) return;
        detailClosing = true;
        FrameLayout panel = detail;
        scene.animate().translationX(0).alpha(1).setInterpolator(EASE).setDuration(265).start();
        dock.animate().alpha(1).setDuration(240).start();
        panel.animate().translationX(root.getWidth()).setInterpolator(EASE).setDuration(265)
                .withEndAction(() -> {
                    root.removeView(panel);
                    if (detail == panel) detail = null;
                    detailClosing = false;
                    dock.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                    scene.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                }).start();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (detail != null && !detailClosing) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    edgeX = event.getX();
                    edgeY = event.getY();
                    edgeCandidate = edgeX < dp(28);
                    edgeDragging = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    float x = event.getX() - edgeX;
                    float y = Math.abs(event.getY() - edgeY);
                    if (edgeCandidate && !edgeDragging && y > dp(20) && y > x) edgeCandidate = false;
                    if (edgeCandidate && !edgeDragging && x > dp(12) && x > y * 1.3f) {
                        edgeDragging = true;
                        detail.animate().cancel();
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                    }
                    if (edgeDragging) {
                        detail.setTranslationX(Math.max(0, x));
                        float progress = Math.min(1, Math.max(0, x / Math.max(1, root.getWidth())));
                        scene.setTranslationX(-dp(23) * (1 - progress));
                        scene.setAlpha(.78f + .22f * progress);
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    edgeCandidate = false;
                    if (edgeDragging) {
                        edgeDragging = false;
                        if (event.getActionMasked() == MotionEvent.ACTION_UP && detail.getTranslationX() > root.getWidth() * .22f) {
                            closeDetails();
                        } else {
                            detail.animate().translationX(0).setInterpolator(EASE).setDuration(220).start();
                            scene.animate().translationX(-dp(23)).alpha(.78f).setDuration(220).start();
                        }
                        return true;
                    }
                    break;
                default:
                    break;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public void onBackPressed() {
        if (detail != null) closeDetails();
        else if (padOpen) closePad(true);
        else if (tab != 0) selectTab(0, true);
        else super.onBackPressed();
    }

    private View avatar(String name, Uri uri, int size) {
        FrameLayout icon = new FrameLayout(this);
        icon.setBackground(round(surfaceHigh, size, 0));
        icon.setClipToOutline(true);
        if (name.isEmpty()) {
            icon.addView(new IconButton("person", WHITE, size * .64f), frame(-1, -1, Gravity.FILL));
        } else {
            String initial = name.substring(0, name.offsetByCodePoints(0, 1));
            TextView text = label(initial, size * .38f, WHITE, true);
            text.setGravity(Gravity.CENTER);
            icon.addView(text, frame(-1, -1, Gravity.FILL));
        }
        if (uri != null) {
            android.widget.ImageView photo = new android.widget.ImageView(this);
            photo.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            try { photo.setImageURI(uri); } catch (SecurityException ignored) {}
            if (photo.getDrawable() != null) icon.addView(photo, frame(-1, -1, Gravity.FILL));
        }
        return icon;
    }

    private LinearLayout row() {
        LinearLayout view = new LinearLayout(this);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private TextView label(String text, float size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        if (bold) view.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        return view;
    }

    private GradientDrawable round(int color, int radius, int stroke) {
        GradientDrawable draw = new GradientDrawable();
        draw.setColor(color);
        draw.setCornerRadius(dp(radius));
        if (stroke != 0) draw.setStroke(Math.max(1, dp(1)), stroke);
        return draw;
    }

    private RippleDrawable ripple(android.graphics.drawable.Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x44ffffff), content, round(Color.WHITE, 0, 0));
    }

    private IconButton button(String icon, int description, int fill, int tint, float size) {
        IconButton button = new IconButton(icon, tint, size);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x55ffffff),
                round(fill, 60, fill == GREEN ? 0 : outline), null));
        button.setContentDescription(getString(description));
        button.setFocusable(true);
        button.setClickable(true);
        return button;
    }

    private FrameLayout.LayoutParams frame(int width, int height, int gravity) {
        return new FrameLayout.LayoutParams(width, height, gravity);
    }

    private LinearLayout.LayoutParams square(int size) {
        return new LinearLayout.LayoutParams(dp(size), dp(size));
    }

    private void bottom(View view, int margin) {
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (p.bottomMargin != margin) {
            p.bottomMargin = margin;
            view.setLayoutParams(p);
        }
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class IconButton extends View {
        String icon;
        float morph;
        private int tint;
        private final int size;
        private final RectF bounds = new RectF();

        IconButton(String icon, int tint, float size) {
            super(PhoneActivity.this);
            this.icon = icon;
            this.tint = tint;
            this.size = dp(size);
        }

        @Override protected void onDraw(Canvas canvas) {
            float x = (getWidth() - size) / 2f;
            float y = (getHeight() - size) / 2f;
            bounds.set(x, y, x + size, y + size);
            if (morph == 0) {
                PhoneIcon.draw(canvas, icon, bounds, tint);
            } else {
                PhoneIcon.draw(canvas, icon, bounds, withAlpha(tint, 1 - morph));
                PhoneIcon.draw(canvas, "phone", bounds, withAlpha(tint, morph));
            }
        }
    }

    private static int withAlpha(int color, float fraction) {
        return (color & 0x00ffffff) | (Math.round(Color.alpha(color) * fraction) << 24);
    }

    private static final class Row {
        final String title, subtitle, date;
        final Uri photo;
        final PhoneData.Contact contact;
        final PhoneData.Recent call;
        final boolean profile;

        Row(String title, String subtitle, String date, Uri photo, PhoneData.Contact contact,
                PhoneData.Recent call, boolean profile) {
            this.title = title;
            this.subtitle = subtitle;
            this.date = date;
            this.photo = photo;
            this.contact = contact;
            this.call = call;
            this.profile = profile;
        }
    }

    private final class RowAdapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Row getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            Row item = getItem(position);
            if (item.contact == null && item.call == null && !item.profile) {
                boolean section = item.title.length() == 1 && tab == 1;
                TextView text = label(item.title, section ? 12 : 15, MUTED, false);
                text.setGravity(section ? Gravity.CENTER_VERTICAL : Gravity.CENTER);
                text.setPadding(dp(16), 0, dp(16), 0);
                text.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, dp(section ? 29 : 76)));
                if (tab == 0 && !isDefault()) {
                    text.setTextColor(accent);
                    text.setOnClickListener(v -> requestRole());
                } else if (tab == 0 && !granted(Manifest.permission.READ_CALL_LOG)) {
                    text.setTextColor(accent);
                    text.setOnClickListener(v -> requestAccess());
                } else if (tab == 1 && !granted(Manifest.permission.READ_CONTACTS) && !section) {
                    text.setText(R.string.authorize);
                    text.setTextColor(accent);
                    text.setOnClickListener(v -> requestAccess());
                }
                return text;
            }
            FrameLayout outer = new FrameLayout(PhoneActivity.this);
            outer.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, dp(item.profile ? 82 : 62)));
            LinearLayout line = row();
            line.setPadding(dp(item.call == null ? 16 : 40), 0, dp(tab == 1 ? 24 : 10), 0);
            FrameLayout.LayoutParams inner = frame(-1, -1, Gravity.FILL);
            if (item.profile) {
                inner.setMargins(dp(16), dp(3), dp(24), dp(12));
                line.setPadding(dp(11), 0, dp(8), 0);
                line.setBackground(ripple(round(surface, 22, 0)));
            } else {
                line.setBackground(ripple(null));
            }
            outer.addView(line, inner);
            if (item.call == null) {
                int size = item.profile ? 50 : 36;
                View portrait = avatar(item.profile ? "" : item.title, item.photo, size);
                LinearLayout.LayoutParams picture = square(size);
                picture.rightMargin = dp(10);
                line.addView(portrait, picture);
            }
            LinearLayout texts = column();
            texts.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = label(item.title, 16, item.call != null && item.call.isMissed() ? RED : WHITE, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(name);
            if (!item.subtitle.isEmpty()) {
                TextView subtitle = label(item.subtitle, 13, item.profile ? accent : MUTED, false);
                subtitle.setSingleLine(true);
                subtitle.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
                p.topMargin = dp(5);
                texts.addView(subtitle, p);
            }
            line.addView(texts, new LinearLayout.LayoutParams(0, -1, 1));
            if (!item.date.isEmpty()) {
                TextView date = label(item.date, 13, MUTED, false);
                date.setSingleLine(true);
                line.addView(date);
            }
            if (item.call != null || tab == 2) {
                IconButton info = new IconButton("detail", item.contact != null ? accent : WHITE, 22);
                info.setContentDescription(getString(R.string.detail) + " " + item.title);
                info.setOnClickListener(v -> showDetails(item));
                info.setFocusable(true);
                line.addView(info, new LinearLayout.LayoutParams(dp(43), -1));
            }
            if (!item.profile) {
                View separator = new View(PhoneActivity.this);
                separator.setBackgroundColor(withAlpha(outline, .5f));
                FrameLayout.LayoutParams p = frame(-1, 1, Gravity.BOTTOM);
                p.leftMargin = dp(item.call == null ? 62 : 40);
                p.rightMargin = dp(tab == 1 ? 23 : 16);
                outer.addView(separator, p);
            }
            line.setOnClickListener(v -> {
                if (item.profile) openContactEditor(true, null);
                else if (item.call != null && item.call.canDial()) place(item.call.number, false);
                else showDetails(item);
            });
            return outer;
        }
    }
}
